package com.studio;

import com.studio.ai.MockAiClients;
import com.studio.domain.Asset;
import com.studio.domain.StoryBible;
import com.studio.pipeline.ConsistencyEngine;
import com.studio.pipeline.ProductionPipeline;
import com.studio.store.InMemoryStore;
import com.studio.store.JdbcProjectStore;
import com.studio.store.ProjectStore;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ConcurrentModificationException;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

class JdbcProjectStoreTest {

    private static final String H2_URL = "jdbc:h2:mem:studio;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
    private static final String PREMISE = "Yuvraj meets Sachin at Shivaji Park";
    private static final String NEW_OUTFIT = "Blue Mumbai cricket jersey, white pants";

    // Each test uses its own project id, so they can share one in-memory database.
    private final JdbcProjectStore store = new JdbcProjectStore(H2_URL);

    @Test
    void fullPipelineRunIsPersistedAndReadBackFromSql() {
        String projectId = "P-SQL-FULL";
        InMemoryStore memory = new InMemoryStore();
        ProductionPipeline memoryPipeline = pipeline(memory);
        ProductionPipeline sqlPipeline = pipeline(store);

        // The pipeline behaves identically on either store.
        ProductionPipeline.ProductionResult expected = memoryPipeline.produce(projectId, PREMISE);
        ProductionPipeline.ProductionResult actual = sqlPipeline.produce(projectId, PREMISE);
        assertEquals(expected.storyboards(), actual.storyboards());
        assertEquals(expected.videos(), actual.videos());
        assertEquals(expected.attemptsByShot(), actual.attemptsByShot());

        // A fresh store instance holds nothing in memory: all of this is read back from SQL.
        JdbcProjectStore reloaded = new JdbcProjectStore(H2_URL);
        assertEquals(actual.screenplay(), reloaded.getScreenplay(projectId).orElseThrow());
        assertEquals(assetsById(actual.storyBible()), assetsById(reloaded.getStoryBible(projectId).orElseThrow()));
        assertEquals(actual.storyboards(), List.copyOf(reloaded.getAllStoryboards(projectId)));
        assertEquals(actual.videos().get(0), reloaded.getVideo(projectId, "EP-1").orElseThrow());

        // Surgical regeneration, which reads its inputs back from the store, matches too.
        ProductionPipeline.RevisionSummary expectedRevision =
                memoryPipeline.reviseAssetAndRegenerate(projectId, "Yuvi", NEW_OUTFIT, 152);
        ProductionPipeline.RevisionSummary actualRevision =
                sqlPipeline.reviseAssetAndRegenerate(projectId, "Yuvi", NEW_OUTFIT, 152);
        assertEquals(expectedRevision, actualRevision);
        assertEquals(List.of("SH-1", "SH-3", "SH-4"), actualRevision.regeneratedShotIds());
        assertEquals(memory.getStoryboard(projectId, "EP-1"), reloaded.getStoryboard(projectId, "EP-1"));
    }

    @Test
    void databaseRejectsTwoAssetsClaimingTheSameName() throws SQLException {
        pipeline(store).produce("P-SQL-ALIAS", PREMISE);
        pipeline(store).produce("P-SQL-ALIAS-2", PREMISE);

        // Canonical names and aliases are stored normalized and resolve to one asset each.
        assertEquals("CHAR-001", queryString(
                "SELECT asset_id FROM asset_aliases WHERE project_id = ? AND normalized_alias = ?", "P-SQL-ALIAS", "yuvraj"));
        assertEquals("CHAR-002", queryString(
                "SELECT asset_id FROM asset_aliases WHERE project_id = ? AND normalized_alias = ?", "P-SQL-ALIAS", "master blaster"));

        // Giving Sachin (CHAR-002) Yuvraj's alias, or Yuvraj Sachin's canonical name, breaks the primary key.
        try (Connection conn = DriverManager.getConnection(H2_URL)) {
            SQLException aliasClash = assertThrows(SQLException.class,
                    () -> insertAlias(conn, "P-SQL-ALIAS", "yuvi", "CHAR-002"));
            assertEquals("23505", aliasClash.getSQLState()); // unique_violation
            SQLException canonicalClash = assertThrows(SQLException.class,
                    () -> insertAlias(conn, "P-SQL-ALIAS", "sachin tendulkar", "CHAR-001"));
            assertEquals("23505", canonicalClash.getSQLState());
        }

        // Uniqueness is scoped per project: the second project owns the same names independently.
        assertEquals("CHAR-001", queryString(
                "SELECT asset_id FROM asset_aliases WHERE project_id = ? AND normalized_alias = ?", "P-SQL-ALIAS-2", "yuvi"));
    }

    @Test
    void revisionBasedOnStaleVersionIsRejectedByOptimisticLock() throws SQLException {
        String projectId = "P-SQL-LOCK";
        pipeline(store).produce(projectId, PREMISE);

        // Two editors both load Yuvraj at v1.
        Asset editorA = currentAsset(projectId, "Yuvi");
        Asset editorB = currentAsset(projectId, "Yuvi");

        store.reviseAsset(projectId, editorA.revise("Red jersey", 152, "https://cdn.studio.mock/refs/a.png", 1L));
        assertThrows(ConcurrentModificationException.class, () ->
                store.reviseAsset(projectId, editorB.revise("Green jersey", 152, "https://cdn.studio.mock/refs/b.png", 2L)));

        // Editor A's revision stands; editor B's never landed.
        assertEquals("2", queryString("SELECT version FROM assets WHERE project_id = ? AND id = ?", projectId, editorA.id()));
        assertEquals("Red jersey", currentAsset(projectId, "Yuvi").visualProfile());
    }

    @Test
    void revisionMarksOnlyDependentFramesStaleInSql() throws SQLException {
        String projectId = "P-SQL-STALE";
        pipeline(store).produce(projectId, PREMISE);
        Asset yuvraj = currentAsset(projectId, "Yuvi");

        int newlyStale = store.reviseAsset(projectId,
                yuvraj.revise(NEW_OUTFIT, 152, "https://cdn.studio.mock/refs/char-001_v2.png", 7L));

        // Yuvraj appears in SH-1, SH-3 and SH-4; SH-2 (Sachin only) is untouched.
        assertEquals(3, newlyStale);
        assertEquals(Map.of("SH-1", "STALE", "SH-2", "GENERATED", "SH-3", "STALE", "SH-4", "STALE"),
                frameStatuses(projectId));
        assertEquals("2", queryString("SELECT version FROM assets WHERE project_id = ? AND id = ?", projectId, yuvraj.id()));
    }

    @Test
    void failedInvalidationRollsBackTheVersionBump() throws SQLException {
        String projectId = "P-SQL-ATOMIC";
        pipeline(store).produce(projectId, PREMISE);
        Asset yuvraj = currentAsset(projectId, "Yuvi");

        // Make the STALE update fail (for this project only), after the asset UPDATE has already run.
        execute("ALTER TABLE storyboard_frames ADD CONSTRAINT no_stale_for_atomic_test "
                + "CHECK (status <> 'STALE' OR project_id <> '" + projectId + "')");
        try {
            assertThrows(IllegalStateException.class, () -> store.reviseAsset(projectId,
                    yuvraj.revise(NEW_OUTFIT, 152, "https://cdn.studio.mock/refs/char-001_v2.png", 7L)));
        } finally {
            execute("ALTER TABLE storyboard_frames DROP CONSTRAINT no_stale_for_atomic_test");
        }

        // Both statements rolled back together: still v1, no frame marked STALE.
        assertEquals("1", queryString("SELECT version FROM assets WHERE project_id = ? AND id = ?", projectId, yuvraj.id()));
        assertFalse(frameStatuses(projectId).containsValue("STALE"));
    }

    @Test
    void projectsWithOverlappingIdsStayIsolated() throws SQLException {
        String shivaji = "P-SQL-ISO-SHIVAJI";
        String kabir = "P-SQL-ISO-KABIR";
        // Both projects get CHAR-001, EP-1, SC-1 and SH-1 ... from the same store and pipeline.
        ProductionPipeline sqlPipeline = pipeline(store);
        sqlPipeline.produce(shivaji, PREMISE);
        sqlPipeline.produce(kabir, "Detective Kabir hunts a stolen brass compass across Old Delhi");

        assertEquals(1, store.getScreenplay(shivaji).orElseThrow().episodes().size());
        assertEquals(2, store.getScreenplay(kabir).orElseThrow().episodes().size());
        Asset yuvraj = currentAsset(shivaji, "CHAR-001");
        Asset detective = currentAsset(kabir, "CHAR-001");
        assertEquals("Yuvraj", yuvraj.canonicalName());
        assertEquals("Kabir Rathore", detective.canonicalName());

        // Revising Kabir's CHAR-001 touches only Kabir's frames, never Shivaji Park's CHAR-001 or SH-1.
        int newlyStale = store.reviseAsset(kabir,
                detective.revise("Detective in a navy raincoat", 178, "https://cdn.studio.mock/refs/kabir_v2.png", 9L));
        assertEquals(6, newlyStale); // every Kabir shot except SH-3 (the pickpocket alone)
        assertEquals("STALE", frameStatuses(kabir).get("SH-1"));
        assertEquals("GENERATED", frameStatuses(kabir).get("SH-3"));
        assertFalse(frameStatuses(shivaji).containsValue("STALE"));
        assertEquals(yuvraj, currentAsset(shivaji, "CHAR-001"));
        assertEquals("2", queryString("SELECT version FROM assets WHERE project_id = ? AND id = ?", kabir, "CHAR-001"));
        assertEquals("1", queryString("SELECT version FROM assets WHERE project_id = ? AND id = ?", shivaji, "CHAR-001"));
    }

    private static ProductionPipeline pipeline(ProjectStore store) {
        return new ProductionPipeline(
                new MockAiClients.MockLlmClient(),
                new MockAiClients.MockImageGenerator(true),
                new MockAiClients.MockVideoGenerator(),
                new ConsistencyEngine(),
                store
        );
    }

    private Asset currentAsset(String projectId, String nameOrId) {
        StoryBible bible = store.getStoryBible(projectId).orElseThrow();
        return bible.findById(nameOrId).or(() -> bible.findByNameOrAlias(nameOrId)).orElseThrow();
    }

    private static Map<String, Asset> assetsById(StoryBible bible) {
        return bible.allAssets().stream().collect(Collectors.toMap(Asset::id, Function.identity()));
    }

    private static void insertAlias(Connection conn, String projectId, String normalizedAlias, String assetId)
            throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO asset_aliases (project_id, normalized_alias, asset_id, alias) VALUES (?, ?, ?, ?)")) {
            ps.setString(1, projectId);
            ps.setString(2, normalizedAlias);
            ps.setString(3, assetId);
            ps.setString(4, normalizedAlias);
            ps.executeUpdate();
        }
    }

    private static Map<String, String> frameStatuses(String projectId) throws SQLException {
        Map<String, String> statuses = new TreeMap<>();
        try (Connection conn = DriverManager.getConnection(H2_URL);
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT shot_id, status FROM storyboard_frames WHERE project_id = ?")) {
            ps.setString(1, projectId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    statuses.put(rs.getString("shot_id"), rs.getString("status"));
                }
            }
        }
        return statuses;
    }

    private static String queryString(String sql, String... params) throws SQLException {
        try (Connection conn = DriverManager.getConnection(H2_URL);
             PreparedStatement ps = conn.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) {
                ps.setString(i + 1, params[i]);
            }
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        }
    }

    private static void execute(String sql) throws SQLException {
        try (Connection conn = DriverManager.getConnection(H2_URL);
             Statement statement = conn.createStatement()) {
            statement.execute(sql);
        }
    }
}

package com.studio.store;

import com.studio.domain.Asset;
import com.studio.domain.Screenplay;
import com.studio.domain.StoryBible;
import com.studio.domain.Storyboard;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collection;
import java.util.ConcurrentModificationException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * {@link ProjectStore} on plain JDBC, written for PostgreSQL (tests run it on H2 in PostgreSQL mode).
 * Every public method runs in its own transaction on a fresh connection; put a connection pool
 * behind {@link #connect()} for production traffic.
 */
public final class JdbcProjectStore implements ProjectStore {

    private final String jdbcUrl;
    private final String user;
    private final String password;

    /** Credentials, if any, travel in the URL (e.g. {@code ?user=...&password=...}). */
    public JdbcProjectStore(String jdbcUrl) {
        this(jdbcUrl, null, null);
    }

    public JdbcProjectStore(String jdbcUrl, String user, String password) {
        this.jdbcUrl = jdbcUrl;
        this.user = user;
        this.password = password;
        initSchema();
    }

    /**
     * Accepts either a JDBC URL ({@code jdbc:postgresql://host:5432/db?user=u&password=p}) or the
     * {@code postgres://user:pass@host:5432/db} form most hosting providers put in DATABASE_URL.
     */
    public static JdbcProjectStore fromDatabaseUrl(String databaseUrl) {
        if (databaseUrl.startsWith("jdbc:")) {
            return new JdbcProjectStore(databaseUrl);
        }
        URI uri = URI.create(databaseUrl);
        if (!"postgres".equals(uri.getScheme()) && !"postgresql".equals(uri.getScheme())) {
            throw new IllegalArgumentException("DATABASE_URL must be a jdbc: or postgres:// URL");
        }
        String[] credentials = uri.getUserInfo() == null ? new String[0] : uri.getUserInfo().split(":", 2);
        String jdbcUrl = "jdbc:postgresql://" + uri.getHost()
                + (uri.getPort() == -1 ? "" : ":" + uri.getPort())
                + uri.getRawPath()
                + (uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery());
        return new JdbcProjectStore(
                jdbcUrl,
                credentials.length > 0 ? credentials[0] : null,
                credentials.length > 1 ? credentials[1] : null
        );
    }

    // ------------------------------------------------------------------ Screenplay

    @Override
    public void saveScreenplay(Screenplay screenplay) {
        String projectId = screenplay.projectId();
        write(conn -> {
            if (update(conn, "UPDATE projects SET premise = ? WHERE id = ?", screenplay.premise(), projectId) == 0) {
                update(conn, "INSERT INTO projects (id, premise) VALUES (?, ?)", projectId, screenplay.premise());
            }
            // A new screenplay replaces the old one; FK cascades drop the storyboards and videos built on it.
            update(conn, "DELETE FROM episodes WHERE project_id = ?", projectId);

            List<Object[]> episodes = new ArrayList<>();
            List<Object[]> scenes = new ArrayList<>();
            List<Object[]> shots = new ArrayList<>();
            List<Object[]> refs = new ArrayList<>();
            for (Screenplay.Episode episode : screenplay.episodes()) {
                episodes.add(row(projectId, episode.id(), episode.number(), episode.title()));
                for (Screenplay.Scene scene : episode.scenes()) {
                    scenes.add(row(projectId, scene.id(), episode.id(), scene.number(), scene.locationRef(), scene.summary()));
                    for (Screenplay.Shot shot : scene.shots()) {
                        shots.add(row(projectId, shot.id(), scene.id(), shot.sequenceNumber(),
                                shot.actionDescription(), shot.cameraDirection()));
                        for (int i = 0; i < shot.assetRefs().size(); i++) {
                            refs.add(row(projectId, shot.id(), i, shot.assetRefs().get(i)));
                        }
                    }
                }
            }
            batch(conn, "INSERT INTO episodes (project_id, id, episode_number, title) VALUES (?, ?, ?, ?)", episodes);
            batch(conn, """
                    INSERT INTO scenes (project_id, id, episode_id, scene_number, location_ref, summary)
                    VALUES (?, ?, ?, ?, ?, ?)""", scenes);
            batch(conn, """
                    INSERT INTO shots (project_id, id, scene_id, sequence_number, action_description, camera_direction)
                    VALUES (?, ?, ?, ?, ?, ?)""", shots);
            batch(conn, "INSERT INTO shot_asset_refs (project_id, shot_id, ordinal, ref_name) VALUES (?, ?, ?, ?)", refs);
        });
    }

    @Override
    public Optional<Screenplay> getScreenplay(String projectId) {
        return inTransaction(conn -> {
            List<String> premise = query(conn, "SELECT premise FROM projects WHERE id = ?", rs -> rs.getString(1), projectId);
            if (premise.isEmpty()) {
                return Optional.empty();
            }

            // Load each level once, then assemble bottom-up (the domain records are immutable).
            Map<String, List<String>> refsByShot = new HashMap<>();
            forEachRow(conn, "SELECT shot_id, ref_name FROM shot_asset_refs WHERE project_id = ? ORDER BY ordinal",
                    rs -> group(refsByShot, rs.getString("shot_id")).add(rs.getString("ref_name")),
                    projectId);

            Map<String, List<Screenplay.Shot>> shotsByScene = new HashMap<>();
            forEachRow(conn, """
                    SELECT id, scene_id, sequence_number, action_description, camera_direction
                      FROM shots WHERE project_id = ? ORDER BY sequence_number""",
                    rs -> group(shotsByScene, rs.getString("scene_id")).add(new Screenplay.Shot(
                            rs.getString("id"),
                            rs.getInt("sequence_number"),
                            rs.getString("action_description"),
                            rs.getString("camera_direction"),
                            refsByShot.get(rs.getString("id"))
                    )),
                    projectId);

            Map<String, List<Screenplay.Scene>> scenesByEpisode = new HashMap<>();
            forEachRow(conn, """
                    SELECT id, episode_id, scene_number, location_ref, summary
                      FROM scenes WHERE project_id = ? ORDER BY scene_number""",
                    rs -> group(scenesByEpisode, rs.getString("episode_id")).add(new Screenplay.Scene(
                            rs.getString("id"),
                            rs.getInt("scene_number"),
                            rs.getString("location_ref"),
                            rs.getString("summary"),
                            shotsByScene.get(rs.getString("id"))
                    )),
                    projectId);

            List<Screenplay.Episode> episodes = query(conn, """
                    SELECT id, episode_number, title FROM episodes WHERE project_id = ? ORDER BY episode_number""",
                    rs -> new Screenplay.Episode(
                            rs.getString("id"),
                            rs.getInt("episode_number"),
                            rs.getString("title"),
                            scenesByEpisode.get(rs.getString("id"))
                    ),
                    projectId);
            return Optional.of(new Screenplay(projectId, premise.get(0), episodes));
        });
    }

    // ------------------------------------------------------------------ Story Bible

    @Override
    public void saveStoryBible(String projectId, StoryBible bible) {
        write(conn -> {
            update(conn, "DELETE FROM asset_aliases WHERE project_id = ?", projectId);

            Set<String> keptIds = new HashSet<>();
            List<Object[]> aliasRows = new ArrayList<>();
            for (Asset a : bible.allAssets()) {
                keptIds.add(a.id());
                aliasRows.addAll(aliasRows(projectId, a));
                // Upsert rather than delete+insert so frames referencing the asset stay intact.
                int updated = update(conn, """
                        UPDATE assets
                           SET type = ?, canonical_name = ?, visual_profile = ?, height_cm = ?,
                               ref_image_url = ?, seed = ?, locked = ?, version = ?
                         WHERE project_id = ? AND id = ?""",
                        a.type().name(), a.canonicalName(), a.visualProfile(), a.heightCm(),
                        a.referenceImageUrl(), a.seed(), a.locked(), a.version(), projectId, a.id());
                if (updated == 0) {
                    update(conn, """
                            INSERT INTO assets (project_id, id, type, canonical_name, visual_profile, height_cm,
                                                ref_image_url, seed, locked, version)
                            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                            projectId, a.id(), a.type().name(), a.canonicalName(), a.visualProfile(), a.heightCm(),
                            a.referenceImageUrl(), a.seed(), a.locked(), a.version());
                }
            }
            // Assets dropped from the bible go too (the FK refuses if a stored frame still uses one).
            for (String id : query(conn, "SELECT id FROM assets WHERE project_id = ?", rs -> rs.getString(1), projectId)) {
                if (!keptIds.contains(id)) {
                    update(conn, "DELETE FROM assets WHERE project_id = ? AND id = ?", projectId, id);
                }
            }
            // PRIMARY KEY (project_id, normalized_alias) rejects any name claimed by two assets.
            batch(conn, """
                    INSERT INTO asset_aliases (project_id, normalized_alias, asset_id, alias, is_canonical)
                    VALUES (?, ?, ?, ?, ?)""", aliasRows);
        });
    }

    @Override
    public Optional<StoryBible> getStoryBible(String projectId) {
        return inTransaction(conn -> {
            Map<String, Set<String>> aliasesByAsset = new HashMap<>();
            forEachRow(conn, "SELECT asset_id, alias FROM asset_aliases WHERE project_id = ? AND NOT is_canonical",
                    rs -> aliasesByAsset.computeIfAbsent(rs.getString("asset_id"), k -> new LinkedHashSet<>())
                            .add(rs.getString("alias")),
                    projectId);

            List<Asset> assets = query(conn, """
                    SELECT id, type, canonical_name, visual_profile, height_cm, ref_image_url, seed, locked, version
                      FROM assets WHERE project_id = ? ORDER BY id""",
                    rs -> new Asset(
                            rs.getString("id"),
                            Asset.AssetType.valueOf(rs.getString("type")),
                            rs.getString("canonical_name"),
                            aliasesByAsset.get(rs.getString("id")),
                            rs.getString("visual_profile"),
                            rs.getObject("height_cm", Integer.class),
                            rs.getString("ref_image_url"),
                            rs.getObject("seed", Long.class),
                            rs.getBoolean("locked"),
                            rs.getInt("version")
                    ),
                    projectId);
            if (assets.isEmpty()) {
                return Optional.empty();
            }
            StoryBible bible = new StoryBible();
            assets.forEach(bible::register);
            return Optional.of(bible);
        });
    }

    // ------------------------------------------------------------------ Storyboards

    @Override
    public void saveStoryboard(String projectId, Storyboard storyboard) {
        write(conn -> {
            // Replace the episode's frames; frame_asset_versions rows cascade with them.
            update(conn, "DELETE FROM storyboard_frames WHERE project_id = ? AND episode_id = ?",
                    projectId, storyboard.episodeId());

            List<Object[]> frames = new ArrayList<>();
            List<Object[]> versions = new ArrayList<>();
            for (int i = 0; i < storyboard.frames().size(); i++) {
                Storyboard.StoryboardFrame f = storyboard.frames().get(i);
                frames.add(row(projectId, f.shotId(), storyboard.episodeId(), i, f.sequenceNumber(),
                        f.groundedPrompt(), f.imageUrl(), f.previousFrameUrl(), f.status().name()));
                f.assetVersionSnapshot().forEach((assetId, version) ->
                        versions.add(row(projectId, f.shotId(), assetId, version)));
            }
            batch(conn, """
                    INSERT INTO storyboard_frames (project_id, shot_id, episode_id, ordinal, sequence_number,
                                                   grounded_prompt, image_url, previous_frame_url, status)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)""", frames);
            batch(conn, """
                    INSERT INTO frame_asset_versions (project_id, shot_id, asset_id, asset_version)
                    VALUES (?, ?, ?, ?)""", versions);
        });
    }

    @Override
    public Optional<Storyboard> getStoryboard(String projectId, String episodeId) {
        return inTransaction(conn -> loadStoryboard(conn, projectId, episodeId));
    }

    @Override
    public Collection<Storyboard> getAllStoryboards(String projectId) {
        return inTransaction(conn -> {
            List<Storyboard> boards = new ArrayList<>();
            List<String> episodeIds = query(conn,
                    "SELECT id FROM episodes WHERE project_id = ? ORDER BY episode_number", rs -> rs.getString(1), projectId);
            for (String episodeId : episodeIds) {
                loadStoryboard(conn, projectId, episodeId).ifPresent(boards::add);
            }
            return List.copyOf(boards);
        });
    }

    // ------------------------------------------------------------------ Videos

    @Override
    public void saveVideo(String projectId, Storyboard.EpisodeVideo video) {
        write(conn -> {
            update(conn, "DELETE FROM episode_videos WHERE project_id = ? AND episode_id = ?", projectId, video.episodeId());
            update(conn, "INSERT INTO episode_videos (project_id, episode_id, video_url, duration_seconds) VALUES (?, ?, ?, ?)",
                    projectId, video.episodeId(), video.videoUrl(), video.durationSeconds());

            List<Object[]> shots = new ArrayList<>();
            for (int i = 0; i < video.includedShotIds().size(); i++) {
                shots.add(row(projectId, video.episodeId(), i, video.includedShotIds().get(i)));
            }
            batch(conn, "INSERT INTO episode_video_shots (project_id, episode_id, ordinal, shot_id) VALUES (?, ?, ?, ?)", shots);
        });
    }

    @Override
    public Optional<Storyboard.EpisodeVideo> getVideo(String projectId, String episodeId) {
        return inTransaction(conn -> {
            List<String> shotIds = query(conn,
                    "SELECT shot_id FROM episode_video_shots WHERE project_id = ? AND episode_id = ? ORDER BY ordinal",
                    rs -> rs.getString(1), projectId, episodeId);
            return query(conn, "SELECT video_url, duration_seconds FROM episode_videos WHERE project_id = ? AND episode_id = ?",
                    rs -> new Storyboard.EpisodeVideo(episodeId, rs.getString("video_url"), shotIds, rs.getInt("duration_seconds")),
                    projectId, episodeId
            ).stream().findFirst();
        });
    }

    // ------------------------------------------------------------------ Asset revision

    @Override
    public int reviseAsset(String projectId, Asset revised) {
        int expectedVersion = revised.version() - 1;
        return inTransaction(conn -> {
            // Optimistic lock: matches only if nobody revised the asset since the caller read it.
            int updated = update(conn, """
                    UPDATE assets
                       SET visual_profile = ?, height_cm = ?, ref_image_url = ?, seed = ?, locked = ?,
                           version = version + 1
                     WHERE project_id = ? AND id = ? AND version = ?""",
                    revised.visualProfile(), revised.heightCm(), revised.referenceImageUrl(), revised.seed(),
                    revised.locked(), projectId, revised.id(), expectedVersion);
            if (updated == 0) {
                throw new ConcurrentModificationException("Asset " + revised.id() + " of project " + projectId
                        + " is no longer at v" + expectedVersion + " (revised concurrently?)");
            }
            // Same transaction: invalidate exactly the frames rendered with another version of this asset,
            // found through the frame_asset_versions asset index.
            return update(conn, """
                    UPDATE storyboard_frames
                       SET status = 'STALE'
                     WHERE project_id = ? AND status <> 'STALE'
                       AND shot_id IN (SELECT shot_id FROM frame_asset_versions
                                        WHERE project_id = ? AND asset_id = ? AND asset_version <> ?)""",
                    projectId, projectId, revised.id(), revised.version());
        });
    }

    // ------------------------------------------------------------------ Helpers

    private static Optional<Storyboard> loadStoryboard(Connection conn, String projectId, String episodeId)
            throws SQLException {
        Map<String, Map<String, Integer>> versionsByShot = new HashMap<>();
        forEachRow(conn, """
                SELECT v.shot_id, v.asset_id, v.asset_version
                  FROM frame_asset_versions v
                  JOIN storyboard_frames f ON f.project_id = v.project_id AND f.shot_id = v.shot_id
                 WHERE f.project_id = ? AND f.episode_id = ?""",
                rs -> versionsByShot.computeIfAbsent(rs.getString("shot_id"), k -> new HashMap<>())
                        .put(rs.getString("asset_id"), rs.getInt("asset_version")),
                projectId, episodeId);

        List<Storyboard.StoryboardFrame> frames = query(conn, """
                SELECT shot_id, sequence_number, grounded_prompt, image_url, previous_frame_url, status
                  FROM storyboard_frames WHERE project_id = ? AND episode_id = ? ORDER BY ordinal""",
                rs -> new Storyboard.StoryboardFrame(
                        rs.getString("shot_id"),
                        rs.getInt("sequence_number"),
                        rs.getString("grounded_prompt"),
                        rs.getString("image_url"),
                        rs.getString("previous_frame_url"),
                        versionsByShot.get(rs.getString("shot_id")),
                        Storyboard.FrameStatus.valueOf(rs.getString("status"))
                ),
                projectId, episodeId);
        return frames.isEmpty() ? Optional.empty() : Optional.of(new Storyboard(episodeId, frames));
    }

    /** One row per distinct normalized name: canonical name first, then aliases. */
    private static List<Object[]> aliasRows(String projectId, Asset asset) {
        Map<String, Object[]> rows = new LinkedHashMap<>();
        String canonical = Asset.normalize(asset.canonicalName());
        rows.put(canonical, row(projectId, canonical, asset.id(), asset.canonicalName(), true));
        for (String alias : asset.aliases()) {
            String normalized = Asset.normalize(alias);
            rows.putIfAbsent(normalized, row(projectId, normalized, asset.id(), alias, false));
        }
        return new ArrayList<>(rows.values());
    }

    private static <T> List<T> group(Map<String, List<T>> groups, String key) {
        return groups.computeIfAbsent(key, k -> new ArrayList<>());
    }

    private void initSchema() {
        String ddl;
        try (InputStream in = JdbcProjectStore.class.getResourceAsStream("/schema.sql")) {
            if (in == null) {
                throw new IllegalStateException("schema.sql not found on the classpath");
            }
            ddl = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        write(conn -> {
            try (Statement statement = conn.createStatement()) {
                for (String sql : ddl.replaceAll("--[^\n]*", "").split(";")) {
                    if (!sql.isBlank()) {
                        statement.execute(sql);
                    }
                }
            }
        });
    }

    private Connection connect() throws SQLException {
        return DriverManager.getConnection(jdbcUrl, user, password);
    }

    private <T> T inTransaction(SqlWork<T> work) {
        try (Connection conn = connect()) {
            conn.setAutoCommit(false);
            try {
                T result = work.run(conn);
                conn.commit();
                return result;
            } catch (SQLException | RuntimeException e) {
                conn.rollback();
                throw e;
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Database operation failed: " + e.getMessage(), e);
        }
    }

    private void write(SqlAction action) {
        inTransaction(conn -> {
            action.run(conn);
            return null;
        });
    }

    private static int update(Connection conn, String sql, Object... params) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            bind(ps, params);
            return ps.executeUpdate();
        }
    }

    private static void batch(Connection conn, String sql, List<Object[]> rows) throws SQLException {
        if (rows.isEmpty()) {
            return;
        }
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            for (Object[] row : rows) {
                bind(ps, row);
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    private static <T> List<T> query(Connection conn, String sql, RowMapper<T> mapper, Object... params)
            throws SQLException {
        List<T> results = new ArrayList<>();
        forEachRow(conn, sql, rs -> results.add(mapper.map(rs)), params);
        return results;
    }

    private static void forEachRow(Connection conn, String sql, RowHandler handler, Object... params)
            throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            bind(ps, params);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    handler.handle(rs);
                }
            }
        }
    }

    private static void bind(PreparedStatement ps, Object... params) throws SQLException {
        for (int i = 0; i < params.length; i++) {
            ps.setObject(i + 1, params[i]);
        }
    }

    private static Object[] row(Object... values) {
        return values;
    }

    @FunctionalInterface
    private interface SqlWork<T> {
        T run(Connection conn) throws SQLException;
    }

    @FunctionalInterface
    private interface SqlAction {
        void run(Connection conn) throws SQLException;
    }

    @FunctionalInterface
    private interface RowMapper<T> {
        T map(ResultSet rs) throws SQLException;
    }

    @FunctionalInterface
    private interface RowHandler {
        void handle(ResultSet rs) throws SQLException;
    }
}

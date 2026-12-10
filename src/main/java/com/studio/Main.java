package com.studio;

import com.studio.ai.MockAiClients;
import com.studio.domain.Asset;
import com.studio.domain.Screenplay;
import com.studio.domain.Storyboard;
import com.studio.pipeline.ConsistencyEngine;
import com.studio.pipeline.ProductionPipeline;
import com.studio.store.InMemoryStore;
import com.studio.store.JdbcProjectStore;
import com.studio.store.ProjectStore;

import java.util.List;

public final class Main {

    /** A scripted run: what to produce, then which asset to revise (null = the first character). */
    private record Demo(String projectId, String premise, String assetToRevise, String newVisualProfile, Integer newHeightCm) {}

    private static final Demo SHIVAJI_PARK = new Demo(
            "PROJ-SHIVAJI-PARK",
            "A boy Yuvraj is sitting on a bench in Shivaji Park in Mumbai. "
                    + "He is looking around and finds Sachin Tendulkar practising. "
                    + "He goes to him and asks for cricket tips.",
            "Yuvi", // Resolve via alias to prove deduplication works end-to-end
            "14-year-old Indian boy, athletic build, blue Mumbai cricket jersey, white track pants, sneakers",
            152);

    private static final Demo DETECTIVE_KABIR = new Demo(
            "PROJ-DETECTIVE-KABIR",
            "Detective Kabir hunts a stolen brass compass across Old Delhi",
            "The Compass", // Appears in both episodes: revision must regenerate frames in EP-1 and EP-2
            "Palm-sized antique brass compass, polished to a mirror shine, new crystal, engraved lid",
            8);

    /**
     * No args: the Shivaji Park demo. {@code --demo=all}: Shivaji Park then Detective Kabir in the same
     * store. Anything else is treated as a custom one-line premise.
     */
    public static void main(String[] args) {
        String arg = String.join(" ", args).trim();
        List<Demo> demos;
        if (arg.isEmpty()) {
            demos = List.of(SHIVAJI_PARK);
        } else if (arg.equals("--demo=all")) {
            demos = List.of(SHIVAJI_PARK, DETECTIVE_KABIR);
        } else if (arg.startsWith("--")) {
            System.err.println("Usage: [--demo=all | \"<one-line premise>\"]");
            System.exit(2);
            return;
        } else {
            demos = List.of(new Demo("PROJ-CUSTOM", arg, null, null, null));
        }

        ProjectStore store = createStore();
        var pipeline = new ProductionPipeline(
                new MockAiClients.MockLlmClient(),
                new MockAiClients.MockImageGenerator(true), // Simulate drift once on the first shot
                new MockAiClients.MockVideoGenerator(),
                new ConsistencyEngine(),
                store
        );

        System.out.println("=== AGENTIC STUDIO PIPELINE ===");
        System.out.println("Store  : " + store.getClass().getSimpleName());
        for (Demo demo : demos) {
            runDemo(pipeline, demo);
        }
        if (demos.size() > 1) {
            printIsolationCheck(store, demos);
        }
    }

    private static void runDemo(ProductionPipeline pipeline, Demo demo) {
        System.out.println("\n################ PROJECT " + demo.projectId() + " ################");
        System.out.println("Premise: " + demo.premise());

        ProductionPipeline.ProductionResult result = pipeline.produce(demo.projectId(), demo.premise());

        printScreenplay(result.screenplay());
        printStoryBible(result);
        printStoryboards(result);
        printVideos("Initial Render", result.videos());

        // Surgical regeneration: revise one asset, regenerate only the shots that used it
        System.out.println("\n=== ASSET REVISION & SURGICAL REGENERATION ===");
        Asset target = demo.assetToRevise() != null
                ? result.storyBible().findByNameOrAlias(demo.assetToRevise()).orElseThrow()
                : result.storyBible().allAssets().stream()
                        .filter(a -> a.type() == Asset.AssetType.CHARACTER).findFirst().orElseThrow();
        String newProfile = demo.newVisualProfile() != null
                ? demo.newVisualProfile()
                : target.visualProfile() + ", now wearing a bright red raincoat";
        Integer newHeight = demo.newHeightCm() != null ? demo.newHeightCm() : target.heightCm();

        ProductionPipeline.RevisionSummary revision =
                pipeline.reviseAssetAndRegenerate(demo.projectId(), target.id(), newProfile, newHeight);

        Asset revised = revision.revisedAsset();
        System.out.printf("Revised Asset : %s (%s) -> v%d | seed=%d | ref=%s%n",
                revised.id(), revised.canonicalName(), revised.version(), revised.seed(), revised.referenceImageUrl());
        System.out.println("Regenerated   : " + revision.regeneratedShotIds() + " (marked STALE -> regenerated)");
        System.out.println("Preserved     : " + revision.preservedShotIds() + " (unaffected -> untouched)");
        printVideos("Updated Render", revision.updatedVideos());
    }

    /** Same ids (CHAR-001, SH-1, EP-1) in every project; show they never mixed. */
    private static void printIsolationCheck(ProjectStore store, List<Demo> demos) {
        System.out.println("\n=== MULTI-PROJECT ISOLATION (same store) ===");
        for (Demo demo : demos) {
            Asset char1 = store.getStoryBible(demo.projectId()).orElseThrow().findById("CHAR-001").orElseThrow();
            long stale = store.getAllStoryboards(demo.projectId()).stream()
                    .flatMap(board -> board.frames().stream())
                    .filter(frame -> frame.status() == Storyboard.FrameStatus.STALE)
                    .count();
            System.out.printf("  %-22s CHAR-001 = %s v%d | episodes=%d | STALE frames=%d%n",
                    demo.projectId(), char1.canonicalName(), char1.version(),
                    store.getAllStoryboards(demo.projectId()).size(), stale);
        }
    }

    /** Zero setup by default; persists to PostgreSQL when DATABASE_URL is set. */
    private static ProjectStore createStore() {
        String databaseUrl = System.getenv("DATABASE_URL");
        return databaseUrl == null || databaseUrl.isBlank()
                ? new InMemoryStore()
                : JdbcProjectStore.fromDatabaseUrl(databaseUrl);
    }

    private static void printScreenplay(Screenplay screenplay) {
        System.out.println("\n--- [1] SCREENPLAY ---");
        for (Screenplay.Episode ep : screenplay.episodes()) {
            System.out.printf("Episode %d (%s): %s%n", ep.number(), ep.id(), ep.title());
            for (Screenplay.Scene scene : ep.scenes()) {
                System.out.printf("  Scene %d [%s] @ %s: %s%n",
                        scene.number(), scene.id(), scene.locationRef(), scene.summary());
                for (Screenplay.Shot shot : scene.shots()) {
                    System.out.printf("    Shot %d [%s] (%s) | refs=%s%n      Action: %s%n",
                            shot.sequenceNumber(), shot.id(), shot.cameraDirection(),
                            shot.assetRefs(), shot.actionDescription());
                }
            }
        }
    }

    private static void printStoryBible(ProductionPipeline.ProductionResult result) {
        System.out.println("\n--- [2] LOCKED STORY BIBLE (Deduplicated) ---");
        for (Asset asset : result.storyBible().allAssets()) {
            String height = asset.heightCm() == null ? "n/a" : asset.heightCm() + "cm";
            System.out.printf("  %s [%s] %-17s | v%d | locked=%s | height=%-5s | seed=%d%n",
                    asset.id(), asset.type(), asset.canonicalName(), asset.version(),
                    asset.locked(), height, asset.seed());
            System.out.printf("      aliases=%s | ref=%s%n", asset.aliases(), asset.referenceImageUrl());
            System.out.printf("      profile=%s%n", asset.visualProfile());
        }
    }

    private static void printStoryboards(ProductionPipeline.ProductionResult result) {
        System.out.println("\n--- [3] STORYBOARD FRAMES (Grounded + Continuity + Drift Check) ---");
        for (Storyboard board : result.storyboards()) {
            System.out.println("Episode " + board.episodeId() + ":");
            for (Storyboard.StoryboardFrame frame : board.frames()) {
                int attempts = result.attemptsByShot().getOrDefault(frame.shotId(), 1);
                String retryNote = attempts > 1 ? " [AUTO-RETRIED AFTER DRIFT: " + attempts + " attempts]" : "";
                System.out.printf("  %s [%s]%s%n", frame.shotId(), frame.status(), retryNote);
                System.out.printf("      image=%s | prev=%s%n",
                        frame.imageUrl(), frame.previousFrameUrl() == null ? "NONE" : frame.previousFrameUrl());
                System.out.printf("      versions=%s%n", frame.assetVersionSnapshot());
                System.out.printf("      prompt=%s%n", frame.groundedPrompt());
            }
        }
    }

    private static void printVideos(String label, List<Storyboard.EpisodeVideo> videos) {
        System.out.println("\n--- [4] EPISODE VIDEO (" + label + ") ---");
        for (Storyboard.EpisodeVideo video : videos) {
            System.out.printf("  %s -> %s (%ds, shots=%s)%n",
                    video.episodeId(), video.videoUrl(), video.durationSeconds(), video.includedShotIds());
        }
    }
}
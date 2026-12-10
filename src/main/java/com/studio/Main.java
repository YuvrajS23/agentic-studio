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

public final class Main {

    private static final String PROJECT_ID = "PROJ-SHIVAJI-PARK";
    private static final String PREMISE =
            "A boy Yuvraj is sitting on a bench in Shivaji Park in Mumbai. "
                    + "He is looking around and finds Sachin Tendulkar practising. "
                    + "He goes to him and asks for cricket tips.";

    public static void main(String[] args) {
        var llm = new MockAiClients.MockLlmClient();
        var imageGen = new MockAiClients.MockImageGenerator(true); // Simulate drift once on first shot
        var videoGen = new MockAiClients.MockVideoGenerator();
        var consistency = new ConsistencyEngine();
        ProjectStore store = createStore();

        var pipeline = new ProductionPipeline(llm, imageGen, videoGen, consistency, store);

        System.out.println("=== AGENTIC STUDIO PIPELINE ===");
        System.out.println("Store  : " + store.getClass().getSimpleName());
        System.out.println("Premise: " + PREMISE);

        ProductionPipeline.ProductionResult result = pipeline.produce(PROJECT_ID, PREMISE);

        printScreenplay(result.screenplay());
        printStoryBible(result);
        printStoryboards(result);
        printVideos("Initial Render", result.videos());

        // Demonstrate surgical regeneration: change Yuvraj's outfit, preserve Shot 2 (Sachin only)
        System.out.println("\n=== ASSET REVISION & SURGICAL REGENERATION ===");
        String updatedOutfit = "14-year-old Indian boy, athletic build, blue Mumbai cricket jersey, white track pants, sneakers";
        ProductionPipeline.RevisionSummary revision = pipeline.reviseAssetAndRegenerate(
                PROJECT_ID,
                "Yuvi", // Resolve via alias to prove deduplication works end-to-end
                updatedOutfit,
                152
        );

        Asset revised = revision.revisedAsset();
        System.out.printf("Revised Asset : %s (%s) -> v%d | seed=%d | ref=%s%n",
                revised.id(), revised.canonicalName(), revised.version(), revised.seed(), revised.referenceImageUrl());
        System.out.println("Regenerated   : " + revision.regeneratedShotIds() + " (marked STALE -> regenerated)");
        System.out.println("Preserved     : " + revision.preservedShotIds() + " (unaffected -> untouched)");
        printVideos("Updated Render", revision.updatedVideos());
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

    private static void printVideos(String label, java.util.List<Storyboard.EpisodeVideo> videos) {
        System.out.println("\n--- [4] EPISODE VIDEO (" + label + ") ---");
        for (Storyboard.EpisodeVideo video : videos) {
            System.out.printf("  %s -> %s (%ds, shots=%s)%n",
                    video.episodeId(), video.videoUrl(), video.durationSeconds(), video.includedShotIds());
        }
    }
}
package com.studio;

import com.studio.ai.LlmClient;
import com.studio.ai.MockAiClients;
import com.studio.domain.Asset;
import com.studio.domain.Screenplay;
import com.studio.domain.StoryBible;
import com.studio.domain.Storyboard;
import com.studio.pipeline.ConsistencyEngine;
import com.studio.pipeline.ProductionPipeline;
import com.studio.store.InMemoryStore;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConsistencyTest {

    @Test
    void aliasDeduplicationMergesDuplicateCandidatesIntoSingleAsset() {
        var engine = new ConsistencyEngine();
        var bible = new StoryBible();

        var candidates = List.of(
                new LlmClient.AssetCandidate(
                        Asset.AssetType.CHARACTER, "Yuvraj", Set.of("Yuvi"), "White t-shirt, navy pants", 152),
                new LlmClient.AssetCandidate(
                        Asset.AssetType.CHARACTER, "The boy Yuvraj", Set.of("yuvraj"), "Boy in sportswear", 152),
                new LlmClient.AssetCandidate(
                        Asset.AssetType.CHARACTER, "Sachin Tendulkar", Set.of("Sachin"), "White practice jersey", 165),
                new LlmClient.AssetCandidate(
                        Asset.AssetType.CHARACTER, "Master Blaster", Set.of("Sachin Tendulkar"), "Cricket legend", 165)
        );

        engine.ingestAndDeduplicate(bible, candidates);

        assertEquals(2, bible.allAssets().size());
        Asset yuvraj = bible.findByNameOrAlias("the boy yuvraj").orElseThrow();
        Asset sachin = bible.findByNameOrAlias("MASTER BLASTER").orElseThrow();
        assertEquals("Yuvraj", yuvraj.canonicalName());
        assertEquals("Sachin Tendulkar", sachin.canonicalName());
        assertTrue(yuvraj.aliases().contains("Yuvi"));
        assertTrue(yuvraj.aliases().contains("The boy Yuvraj"));
        assertTrue(sachin.aliases().contains("Master Blaster"));
    }

    @Test
    void unlockedAssetBlocksFrameGeneration() {
        var engine = new ConsistencyEngine();
        var bible = new StoryBible();
        Asset draft = Asset.draft("CHAR-001", Asset.AssetType.CHARACTER, "Yuvraj", Set.of("Yuvi"), "White tee", 152);
        bible.register(draft);

        IllegalStateException ex = assertThrows(
                IllegalStateException.class,
                () -> engine.resolveAndVerifyLocked(bible, List.of("Yuvi"))
        );
        assertTrue(ex.getMessage().contains("must be locked"));
    }

    @Test
    void groundedPromptInjectsLockedProfilesRelativeHeightsSeedsAndContinuity() {
        var engine = new ConsistencyEngine();
        Asset yuvraj = Asset.draft("CHAR-001", Asset.AssetType.CHARACTER, "Yuvraj", Set.of(), "White tee, navy pants", 152)
                .lock("https://cdn.studio.mock/refs/char-001.png", 11111L);
        Asset sachin = Asset.draft("CHAR-002", Asset.AssetType.CHARACTER, "Sachin Tendulkar", Set.of(), "White practice jersey", 165)
                .lock("https://cdn.studio.mock/refs/char-002.png", 22222L);

        var shot = new Screenplay.Shot("SH-3", 3, "Yuvraj asks Sachin for tips", "Two-shot", List.of("Yuvraj", "Sachin"));
        var scene = new Screenplay.Scene("SC-2", 2, "Shivaji Park", "At the practice nets", List.of(shot));

        String prompt = engine.buildGroundedPrompt(
                scene, shot, List.of(yuvraj, sachin), "https://cdn.studio.mock/frames/sh-2.png"
        );

        assertTrue(prompt.contains("seed=11111"));
        assertTrue(prompt.contains("seed=22222"));
        assertTrue(prompt.contains("Sachin Tendulkar (165cm) is 13cm taller than Yuvraj (152cm)"));
        assertTrue(prompt.contains("CONTINUITY_PREV_FRAME: https://cdn.studio.mock/frames/sh-2.png"));
    }

    @Test
    void visualDriftTriggersAutomaticRetryAndRecovers() {
        var pipeline = new ProductionPipeline(
                new MockAiClients.MockLlmClient(),
                new MockAiClients.MockImageGenerator(true),
                new MockAiClients.MockVideoGenerator(),
                new ConsistencyEngine(),
                new InMemoryStore()
        );

        ProductionPipeline.ProductionResult result = pipeline.produce("P-DRIFT", "Yuvraj meets Sachin at Shivaji Park");

        assertEquals(2, result.attemptsByShot().get("SH-1"));
        assertEquals(1, result.attemptsByShot().get("SH-2"));
        Storyboard.StoryboardFrame sh1 = result.storyboards().get(0).frames().get(0);
        assertTrue(sh1.groundedPrompt().contains("DRIFT_CORRECTION_ATTEMPT_2"));
        assertEquals(Storyboard.FrameStatus.GENERATED, sh1.status());
    }

    @Test
    void assetRevisionSurgicallyRegeneratesOnlyAffectedShots() {
        var store = new InMemoryStore();
        var pipeline = new ProductionPipeline(
                new MockAiClients.MockLlmClient(),
                new MockAiClients.MockImageGenerator(false),
                new MockAiClients.MockVideoGenerator(),
                new ConsistencyEngine(),
                store
        );

        ProductionPipeline.ProductionResult initial = pipeline.produce("P-REV", "Yuvraj meets Sachin at Shivaji Park");
        Storyboard before = initial.storyboards().get(0);
        String sh1Before = before.frames().get(0).imageUrl();
        String sh2Before = before.frames().get(1).imageUrl();
        String sh3Before = before.frames().get(2).imageUrl();

        ProductionPipeline.RevisionSummary summary = pipeline.reviseAssetAndRegenerate(
                "P-REV", "Yuvi", "Blue Mumbai cricket jersey, white pants", 152
        );

        assertEquals(2, summary.revisedAsset().version());
        assertEquals(List.of("SH-1", "SH-3", "SH-4"), summary.regeneratedShotIds());
        assertEquals(List.of("SH-2"), summary.preservedShotIds());

        Storyboard after = store.getStoryboard("P-REV", "EP-1").orElseThrow();
        assertNotEquals(sh1Before, after.frames().get(0).imageUrl());
        assertEquals(sh2Before, after.frames().get(1).imageUrl());
        assertNotEquals(sh3Before, after.frames().get(2).imageUrl());
        assertEquals(2, after.frames().get(0).assetVersionSnapshot().get(summary.revisedAsset().id()));
    }
}
package com.studio.pipeline;

import com.studio.ai.ImageGenerator;
import com.studio.ai.LlmClient;
import com.studio.ai.VideoGenerator;
import com.studio.domain.Asset;
import com.studio.domain.Screenplay;
import com.studio.domain.StoryBible;
import com.studio.domain.Storyboard;
import com.studio.store.ProjectStore;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class ProductionPipeline {

    private static final int MAX_DRIFT_RETRIES = 3;

    private final LlmClient llmClient;
    private final ImageGenerator imageGenerator;
    private final VideoGenerator videoGenerator;
    private final ConsistencyEngine consistencyEngine;
    private final ProjectStore store;

    public ProductionPipeline(
            LlmClient llmClient,
            ImageGenerator imageGenerator,
            VideoGenerator videoGenerator,
            ConsistencyEngine consistencyEngine,
            ProjectStore store
    ) {
        this.llmClient = llmClient;
        this.imageGenerator = imageGenerator;
        this.videoGenerator = videoGenerator;
        this.consistencyEngine = consistencyEngine;
        this.store = store;
    }

    public ProductionResult produce(String projectId, String premise) {
        // Agent Step 1: Idea -> Screenplay
        Screenplay screenplay = runScreenplayStep(projectId, premise);

        // Agent Step 2: Screenplay -> Deduplicated & Locked Story Bible
        StoryBible bible = runStoryBibleStep(projectId, screenplay);

        // Agent Step 3: Locked Bible -> Continuity-Chained Storyboards -> Episode Videos
        List<Storyboard> storyboards = new ArrayList<>();
        List<Storyboard.EpisodeVideo> videos = new ArrayList<>();
        Map<String, Integer> retryLog = new LinkedHashMap<>();

        for (Screenplay.Episode episode : screenplay.episodes()) {
            Storyboard storyboard = runStoryboardStep(projectId, episode, bible, retryLog);
            Storyboard.EpisodeVideo video = runVideoStep(projectId, storyboard);
            storyboards.add(storyboard);
            videos.add(video);
        }

        return new ProductionResult(screenplay, bible, List.copyOf(storyboards), List.copyOf(videos), Map.copyOf(retryLog));
    }

    public RevisionSummary reviseAssetAndRegenerate(
            String projectId,
            String assetNameOrId,
            String newVisualProfile,
            Integer newHeightCm
    ) {
        Screenplay screenplay = store.getScreenplay(projectId)
                .orElseThrow(() -> new IllegalArgumentException("Unknown project: " + projectId));
        StoryBible bible = store.getStoryBible(projectId)
                .orElseThrow(() -> new IllegalArgumentException("Missing StoryBible for project: " + projectId));

        Asset existing = bible.findById(assetNameOrId)
                .or(() -> bible.findByNameOrAlias(assetNameOrId))
                .orElseThrow(() -> new IllegalArgumentException("Unknown asset: " + assetNameOrId));

        Asset preview = new Asset(
                existing.id(),
                existing.type(),
                existing.canonicalName(),
                existing.aliases(),
                newVisualProfile,
                newHeightCm,
                null,
                null,
                false,
                existing.version() + 1
        );
        ImageGenerator.ReferenceRender newRef = imageGenerator.generateAssetReference(preview);
        Asset revised = existing.revise(newVisualProfile, newHeightCm, newRef.imageUrl(), newRef.seed());

        // One atomic store operation: optimistic version bump + mark every dependent frame STALE.
        store.reviseAsset(projectId, revised);
        StoryBible revisedBible = store.getStoryBible(projectId).orElseThrow();

        List<String> regeneratedShots = new ArrayList<>();
        List<String> preservedShots = new ArrayList<>();
        List<Storyboard.EpisodeVideo> updatedVideos = new ArrayList<>();

        for (Screenplay.Episode episode : screenplay.episodes()) {
            Storyboard current = store.getStoryboard(projectId, episode.id())
                    .orElseThrow(() -> new IllegalStateException("Missing storyboard for episode: " + episode.id()));
            Map<String, SceneShotPair> shotIndex = indexShots(episode);

            List<Storyboard.StoryboardFrame> rebuiltFrames = new ArrayList<>();
            boolean episodeChanged = false;
            String previousFrameUrl = null;

            for (Storyboard.StoryboardFrame frame : current.frames()) {
                if (frame.status() == Storyboard.FrameStatus.STALE) {
                    SceneShotPair pair = shotIndex.get(frame.shotId());
                    Storyboard.StoryboardFrame regenerated = generateShotFrame(
                            pair.scene(), pair.shot(), revisedBible, previousFrameUrl, null
                    );
                    rebuiltFrames.add(regenerated);
                    regeneratedShots.add(frame.shotId());
                    previousFrameUrl = regenerated.imageUrl();
                    episodeChanged = true;
                } else {
                    rebuiltFrames.add(frame);
                    preservedShots.add(frame.shotId());
                    previousFrameUrl = frame.imageUrl();
                }
            }

            if (episodeChanged) {
                Storyboard updatedBoard = new Storyboard(episode.id(), rebuiltFrames);
                store.saveStoryboard(projectId, updatedBoard);
                updatedVideos.add(runVideoStep(projectId, updatedBoard));
            }
        }

        return new RevisionSummary(
                revised,
                List.copyOf(regeneratedShots),
                List.copyOf(preservedShots),
                List.copyOf(updatedVideos)
        );
    }

    private Screenplay runScreenplayStep(String projectId, String premise) {
        Screenplay screenplay = llmClient.generateScreenplay(projectId, premise);
        store.saveScreenplay(screenplay);
        return screenplay;
    }

    private StoryBible runStoryBibleStep(String projectId, Screenplay screenplay) {
        StoryBible bible = new StoryBible();
        List<LlmClient.AssetCandidate> candidates = llmClient.extractAssets(screenplay);
        consistencyEngine.ingestAndDeduplicate(bible, candidates);

        for (Asset asset : List.copyOf(bible.allAssets())) {
            ImageGenerator.ReferenceRender ref = imageGenerator.generateAssetReference(asset);
            bible.update(asset.lock(ref.imageUrl(), ref.seed()));
        }

        store.saveStoryBible(projectId, bible);
        return bible;
    }

    private Storyboard runStoryboardStep(
            String projectId,
            Screenplay.Episode episode,
            StoryBible bible,
            Map<String, Integer> retryLog
    ) {
        List<Storyboard.StoryboardFrame> frames = new ArrayList<>();
        String previousFrameUrl = null;

        for (Screenplay.Scene scene : episode.scenes()) {
            for (Screenplay.Shot shot : scene.shots()) {
                Storyboard.StoryboardFrame frame = generateShotFrame(scene, shot, bible, previousFrameUrl, retryLog);
                frames.add(frame);
                previousFrameUrl = frame.imageUrl();
            }
        }

        Storyboard storyboard = new Storyboard(episode.id(), frames);
        store.saveStoryboard(projectId, storyboard);
        return storyboard;
    }

    private Storyboard.StoryboardFrame generateShotFrame(
            Screenplay.Scene scene,
            Screenplay.Shot shot,
            StoryBible bible,
            String previousFrameUrl,
            Map<String, Integer> retryLog
    ) {
        List<String> refs = new ArrayList<>();
        refs.add(scene.locationRef());
        refs.addAll(shot.assetRefs());

        List<Asset> lockedAssets = consistencyEngine.resolveAndVerifyLocked(bible, refs);
        String prompt = consistencyEngine.buildGroundedPrompt(scene, shot, lockedAssets, previousFrameUrl);

        ConsistencyEngine.GenerationResult result = consistencyEngine.generateWithDriftCheck(
                imageGenerator, shot.id(), prompt, lockedAssets, previousFrameUrl, MAX_DRIFT_RETRIES
        );
        if (retryLog != null) {
            retryLog.put(shot.id(), result.attemptsUsed());
        }

        Map<String, Integer> versionSnapshot = new LinkedHashMap<>();
        for (Asset asset : lockedAssets) {
            versionSnapshot.put(asset.id(), asset.version());
        }

        return new Storyboard.StoryboardFrame(
                shot.id(),
                shot.sequenceNumber(),
                result.finalPrompt(),
                result.render().imageUrl(),
                previousFrameUrl,
                versionSnapshot,
                Storyboard.FrameStatus.GENERATED
        );
    }

    private Storyboard.EpisodeVideo runVideoStep(String projectId, Storyboard storyboard) {
        Storyboard.EpisodeVideo video = videoGenerator.stitchEpisode(storyboard.episodeId(), storyboard.frames());
        store.saveVideo(projectId, video);
        return video;
    }

    private Map<String, SceneShotPair> indexShots(Screenplay.Episode episode) {
        Map<String, SceneShotPair> index = new LinkedHashMap<>();
        for (Screenplay.Scene scene : episode.scenes()) {
            for (Screenplay.Shot shot : scene.shots()) {
                index.put(shot.id(), new SceneShotPair(scene, shot));
            }
        }
        return index;
    }

    private record SceneShotPair(Screenplay.Scene scene, Screenplay.Shot shot) {}

    public record ProductionResult(
            Screenplay screenplay,
            StoryBible storyBible,
            List<Storyboard> storyboards,
            List<Storyboard.EpisodeVideo> videos,
            Map<String, Integer> attemptsByShot
    ) {}

    public record RevisionSummary(
            Asset revisedAsset,
            List<String> regeneratedShotIds,
            List<String> preservedShotIds,
            List<Storyboard.EpisodeVideo> updatedVideos
    ) {}
}
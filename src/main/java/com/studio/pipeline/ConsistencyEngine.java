package com.studio.pipeline;

import com.studio.ai.ImageGenerator;
import com.studio.ai.LlmClient;
import com.studio.domain.Asset;
import com.studio.domain.Screenplay;
import com.studio.domain.StoryBible;
import com.studio.domain.Storyboard;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

public final class ConsistencyEngine {

    private final Map<Asset.AssetType, Integer> idCounters = new LinkedHashMap<>();

    public void ingestAndDeduplicate(StoryBible bible, List<LlmClient.AssetCandidate> candidates) {
        for (LlmClient.AssetCandidate candidate : candidates) {
            Optional<Asset> existing = findExistingMatch(bible, candidate);
            if (existing.isPresent()) {
                Asset merged = existing.get();
                if (!Asset.normalize(merged.canonicalName()).equals(Asset.normalize(candidate.name()))) {
                    merged = merged.withAddedAlias(candidate.name());
                }
                for (String alias : candidate.aliases()) {
                    if (!Asset.normalize(merged.canonicalName()).equals(Asset.normalize(alias))) {
                        merged = merged.withAddedAlias(alias);
                    }
                }
                bible.update(merged);
            } else {
                String id = nextAssetId(candidate.type());
                Asset draft = Asset.draft(
                        id,
                        candidate.type(),
                        candidate.name(),
                        candidate.aliases(),
                        candidate.visualProfile(),
                        candidate.heightCm()
                );
                bible.register(draft);
            }
        }
    }

    public List<Asset> resolveAndVerifyLocked(StoryBible bible, List<String> assetRefs) {
        Map<String, Asset> resolved = new LinkedHashMap<>();
        for (String ref : assetRefs) {
            Asset asset = bible.findById(ref)
                    .or(() -> bible.findByNameOrAlias(ref))
                    .orElseThrow(() -> new IllegalStateException("Unregistered asset reference: " + ref));
            if (!asset.locked()) {
                throw new IllegalStateException("Asset " + asset.id() + " (" + asset.canonicalName() + ") must be locked before frame generation");
            }
            resolved.putIfAbsent(asset.id(), asset);
        }
        return List.copyOf(resolved.values());
    }

    public String buildGroundedPrompt(
            Screenplay.Scene scene,
            Screenplay.Shot shot,
            List<Asset> lockedAssets,
            String previousFrameUrl
    ) {
        StringBuilder sb = new StringBuilder();
        sb.append("SCENE: ").append(scene.summary()).append(" | ");
        sb.append("CAMERA: ").append(shot.cameraDirection()).append(" | ");
        sb.append("ACTION: ").append(shot.actionDescription()).append(" | ");

        String lockedBlock = lockedAssets.stream()
                .map(a -> String.format(
                        "%s[%s v%d, seed=%d, ref=%s]: %s",
                        a.canonicalName(), a.id(), a.version(), a.seed(), a.referenceImageUrl(), a.visualProfile()
                ))
                .collect(Collectors.joining("; "));
        sb.append("LOCKED_ASSETS: ").append(lockedBlock).append(" | ");

        String heightCues = buildRelativeHeightCues(lockedAssets);
        if (!heightCues.isEmpty()) {
            sb.append("PROPORTIONS: ").append(heightCues).append(" | ");
        }

        sb.append("CONTINUITY_PREV_FRAME: ")
                .append(previousFrameUrl == null ? "NONE (opening shot)" : previousFrameUrl);
        return sb.toString();
    }

    public GenerationResult generateWithDriftCheck(
            ImageGenerator imageGenerator,
            String shotId,
            String groundedPrompt,
            List<Asset> lockedAssets,
            String previousFrameUrl,
            int maxAttempts
    ) {
        long primarySeed = lockedAssets.stream()
                .filter(a -> a.type() == Asset.AssetType.CHARACTER)
                .findFirst()
                .or(() -> lockedAssets.stream().findFirst())
                .map(Asset::seed)
                .orElse(42L);

        Set<String> expectedIds = lockedAssets.stream()
                .map(Asset::id)
                .collect(Collectors.toCollection(LinkedHashSet::new));

        String currentPrompt = groundedPrompt;
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            ImageGenerator.FrameRender render = imageGenerator.generateFrame(
                    shotId, currentPrompt, lockedAssets, previousFrameUrl, primarySeed, attempt
            );
            if (!hasDrift(render, expectedIds)) {
                return new GenerationResult(render, currentPrompt, attempt);
            }
            currentPrompt = groundedPrompt + " | [DRIFT_CORRECTION_ATTEMPT_" + (attempt + 1)
                    + ": strictly enforce locked visual profiles and relative heights]";
        }

        throw new IllegalStateException(
                "Visual drift persisted for shot " + shotId + " after " + maxAttempts + " attempts"
        );
    }

    public Storyboard invalidateAffectedFrames(Storyboard storyboard, String revisedAssetId, int newVersion) {
        List<Storyboard.StoryboardFrame> updated = storyboard.frames().stream()
                .map(frame -> frame.isAffectedBy(revisedAssetId, newVersion) ? frame.markStale() : frame)
                .toList();
        return new Storyboard(storyboard.episodeId(), updated);
    }

    private boolean hasDrift(ImageGenerator.FrameRender render, Set<String> expectedAssetIds) {
        return !render.proportionsValid() || !render.detectedAssetIds().containsAll(expectedAssetIds);
    }

    private String buildRelativeHeightCues(List<Asset> lockedAssets) {
        List<Asset> measurable = lockedAssets.stream()
                .filter(a -> a.heightCm() != null)
                .toList();
        if (measurable.size() < 2) {
            return measurable.isEmpty()
                    ? ""
                    : measurable.get(0).canonicalName() + " (" + measurable.get(0).heightCm() + "cm)";
        }

        List<String> cues = new ArrayList<>();
        for (int i = 0; i < measurable.size(); i++) {
            for (int j = i + 1; j < measurable.size(); j++) {
                Asset a = measurable.get(i);
                Asset b = measurable.get(j);
                int diff = a.heightCm() - b.heightCm();
                if (diff == 0) {
                    cues.add(a.canonicalName() + " (" + a.heightCm() + "cm) same height as " + b.canonicalName());
                } else if (diff > 0) {
                    cues.add(a.canonicalName() + " (" + a.heightCm() + "cm) is " + diff + "cm taller than "
                            + b.canonicalName() + " (" + b.heightCm() + "cm)");
                } else {
                    cues.add(b.canonicalName() + " (" + b.heightCm() + "cm) is " + (-diff) + "cm taller than "
                            + a.canonicalName() + " (" + a.heightCm() + "cm)");
                }
            }
        }
        return String.join("; ", cues);
    }

    private Optional<Asset> findExistingMatch(StoryBible bible, LlmClient.AssetCandidate candidate) {
        Optional<Asset> byName = bible.findByNameOrAlias(candidate.name());
        if (byName.isPresent()) {
            return byName;
        }
        for (String alias : candidate.aliases()) {
            Optional<Asset> byAlias = bible.findByNameOrAlias(alias);
            if (byAlias.isPresent()) {
                return byAlias;
            }
        }
        return Optional.empty();
    }

    private String nextAssetId(Asset.AssetType type) {
        int next = idCounters.merge(type, 1, Integer::sum);
        String prefix = switch (type) {
            case CHARACTER -> "CHAR";
            case LOCATION -> "LOC";
            case PROP -> "PROP";
        };
        return String.format("%s-%03d", prefix, next);
    }

    public record GenerationResult(
            ImageGenerator.FrameRender render,
            String finalPrompt,
            int attemptsUsed
    ) {}
}
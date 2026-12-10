package com.studio.domain;

import java.util.List;
import java.util.Map;
import java.util.Objects;

public record Storyboard(
        String episodeId,
        List<StoryboardFrame> frames
) {
    public Storyboard {
        if (episodeId == null || episodeId.isBlank()) {
            throw new IllegalArgumentException("episodeId must not be blank");
        }
        frames = frames == null ? List.of() : List.copyOf(frames);
    }

    /** Returns a copy in which every frame rendered with a different version of {@code assetId} is STALE. */
    public Storyboard invalidateFramesUsing(String assetId, int currentVersion) {
        List<StoryboardFrame> updated = frames.stream()
                .map(frame -> frame.isAffectedBy(assetId, currentVersion) ? frame.markStale() : frame)
                .toList();
        return new Storyboard(episodeId, updated);
    }

    public enum FrameStatus {
        GENERATED, STALE
    }

    public record StoryboardFrame(
            String shotId,
            int sequenceNumber,
            String groundedPrompt,
            String imageUrl,
            String previousFrameUrl,
            Map<String, Integer> assetVersionSnapshot,
            FrameStatus status
    ) {
        public StoryboardFrame {
            if (shotId == null || shotId.isBlank()) {
                throw new IllegalArgumentException("shotId must not be blank");
            }
            if (sequenceNumber <= 0) {
                throw new IllegalArgumentException("sequenceNumber must be > 0");
            }
            if (groundedPrompt == null || groundedPrompt.isBlank()) {
                throw new IllegalArgumentException("groundedPrompt must not be blank");
            }
            if (imageUrl == null || imageUrl.isBlank()) {
                throw new IllegalArgumentException("imageUrl must not be blank");
            }
            Objects.requireNonNull(status, "status must not be null");
            assetVersionSnapshot = assetVersionSnapshot == null
                    ? Map.of()
                    : Map.copyOf(assetVersionSnapshot);
        }

        public boolean isAffectedBy(String assetId, int currentVersion) {
            Integer usedVersion = assetVersionSnapshot.get(assetId);
            return usedVersion != null && usedVersion != currentVersion;
        }

        public StoryboardFrame markStale() {
            if (this.status == FrameStatus.STALE) {
                return this;
            }
            return new StoryboardFrame(
                    shotId,
                    sequenceNumber,
                    groundedPrompt,
                    imageUrl,
                    previousFrameUrl,
                    assetVersionSnapshot,
                    FrameStatus.STALE
            );
        }
    }

    public record EpisodeVideo(
            String episodeId,
            String videoUrl,
            List<String> includedShotIds,
            int durationSeconds
    ) {
        public EpisodeVideo {
            if (episodeId == null || episodeId.isBlank()) {
                throw new IllegalArgumentException("episodeId must not be blank");
            }
            if (videoUrl == null || videoUrl.isBlank()) {
                throw new IllegalArgumentException("videoUrl must not be blank");
            }
            if (durationSeconds <= 0) {
                throw new IllegalArgumentException("durationSeconds must be > 0");
            }
            Objects.requireNonNull(includedShotIds, "includedShotIds must not be null");
            if (includedShotIds.isEmpty()) {
                throw new IllegalArgumentException("EpisodeVideo must include at least one shot");
            }
            includedShotIds = List.copyOf(includedShotIds);
        }
    }
}
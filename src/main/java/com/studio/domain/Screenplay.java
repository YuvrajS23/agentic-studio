package com.studio.domain;

import java.util.List;
import java.util.Objects;

public record Screenplay(
        String projectId,
        String premise,
        List<Episode> episodes
) {
    public Screenplay {
        requireNonBlank(projectId, "projectId");
        requireNonBlank(premise, "premise");
        Objects.requireNonNull(episodes, "episodes must not be null");
        if (episodes.isEmpty()) {
            throw new IllegalArgumentException("Screenplay must have at least one episode");
        }
        episodes = List.copyOf(episodes);
    }

    public record Episode(
            String id,
            int number,
            String title,
            List<Scene> scenes
    ) {
        public Episode {
            requireNonBlank(id, "episode id");
            requirePositive(number, "episode number");
            requireNonBlank(title, "episode title");
            Objects.requireNonNull(scenes, "scenes must not be null");
            if (scenes.isEmpty()) {
                throw new IllegalArgumentException("Episode must have at least one scene");
            }
            scenes = List.copyOf(scenes);
        }
    }

    public record Scene(
            String id,
            int number,
            String locationRef,
            String summary,
            List<Shot> shots
    ) {
        public Scene {
            requireNonBlank(id, "scene id");
            requirePositive(number, "scene number");
            requireNonBlank(locationRef, "locationRef");
            requireNonBlank(summary, "scene summary");
            Objects.requireNonNull(shots, "shots must not be null");
            if (shots.isEmpty()) {
                throw new IllegalArgumentException("Scene must have at least one shot");
            }
            shots = List.copyOf(shots);
        }
    }

    public record Shot(
            String id,
            int sequenceNumber,
            String actionDescription,
            String cameraDirection,
            List<String> assetRefs
    ) {
        public Shot {
            requireNonBlank(id, "shot id");
            requirePositive(sequenceNumber, "sequenceNumber");
            requireNonBlank(actionDescription, "actionDescription");
            requireNonBlank(cameraDirection, "cameraDirection");
            assetRefs = assetRefs == null ? List.of() : List.copyOf(assetRefs);
        }
    }

    private static void requireNonBlank(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
    }

    private static void requirePositive(int value, String field) {
        if (value <= 0) {
            throw new IllegalArgumentException(field + " must be > 0");
        }
    }
}
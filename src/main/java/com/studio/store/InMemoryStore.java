package com.studio.store;

import com.studio.domain.Screenplay;
import com.studio.domain.StoryBible;
import com.studio.domain.Storyboard;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public final class InMemoryStore {

    private final Map<String, Screenplay> screenplays = new ConcurrentHashMap<>();
    private final Map<String, StoryBible> bibles = new ConcurrentHashMap<>();
    private final Map<String, Map<String, Storyboard>> storyboards = new ConcurrentHashMap<>();
    private final Map<String, Map<String, Storyboard.EpisodeVideo>> videos = new ConcurrentHashMap<>();

    public void saveScreenplay(Screenplay screenplay) {
        screenplays.put(screenplay.projectId(), screenplay);
    }

    public Optional<Screenplay> getScreenplay(String projectId) {
        return Optional.ofNullable(screenplays.get(projectId));
    }

    public void saveStoryBible(String projectId, StoryBible bible) {
        bibles.put(projectId, bible);
    }

    public Optional<StoryBible> getStoryBible(String projectId) {
        return Optional.ofNullable(bibles.get(projectId));
    }

    public void saveStoryboard(String projectId, Storyboard storyboard) {
        storyboards.computeIfAbsent(projectId, k -> new LinkedHashMap<>())
                .put(storyboard.episodeId(), storyboard);
    }

    public Optional<Storyboard> getStoryboard(String projectId, String episodeId) {
        return Optional.ofNullable(storyboards.getOrDefault(projectId, Map.of()).get(episodeId));
    }

    public Collection<Storyboard> getAllStoryboards(String projectId) {
        return Collections.unmodifiableCollection(storyboards.getOrDefault(projectId, Map.of()).values());
    }

    public void saveVideo(String projectId, Storyboard.EpisodeVideo video) {
        videos.computeIfAbsent(projectId, k -> new LinkedHashMap<>())
                .put(video.episodeId(), video);
    }

    public Optional<Storyboard.EpisodeVideo> getVideo(String projectId, String episodeId) {
        return Optional.ofNullable(videos.getOrDefault(projectId, Map.of()).get(episodeId));
    }
}
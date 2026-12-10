package com.studio.store;

import com.studio.domain.Asset;
import com.studio.domain.Screenplay;
import com.studio.domain.StoryBible;
import com.studio.domain.Storyboard;

import java.util.Collection;
import java.util.Collections;
import java.util.ConcurrentModificationException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public final class InMemoryStore implements ProjectStore {

    private final Map<String, Screenplay> screenplays = new ConcurrentHashMap<>();
    private final Map<String, StoryBible> bibles = new ConcurrentHashMap<>();
    private final Map<String, Map<String, Storyboard>> storyboards = new ConcurrentHashMap<>();
    private final Map<String, Map<String, Storyboard.EpisodeVideo>> videos = new ConcurrentHashMap<>();

    @Override
    public void saveScreenplay(Screenplay screenplay) {
        screenplays.put(screenplay.projectId(), screenplay);
    }

    @Override
    public Optional<Screenplay> getScreenplay(String projectId) {
        return Optional.ofNullable(screenplays.get(projectId));
    }

    @Override
    public void saveStoryBible(String projectId, StoryBible bible) {
        bibles.put(projectId, bible);
    }

    @Override
    public Optional<StoryBible> getStoryBible(String projectId) {
        return Optional.ofNullable(bibles.get(projectId));
    }

    @Override
    public void saveStoryboard(String projectId, Storyboard storyboard) {
        storyboards.computeIfAbsent(projectId, k -> new LinkedHashMap<>())
                .put(storyboard.episodeId(), storyboard);
    }

    @Override
    public Optional<Storyboard> getStoryboard(String projectId, String episodeId) {
        return Optional.ofNullable(storyboards.getOrDefault(projectId, Map.of()).get(episodeId));
    }

    @Override
    public Collection<Storyboard> getAllStoryboards(String projectId) {
        return Collections.unmodifiableCollection(storyboards.getOrDefault(projectId, Map.of()).values());
    }

    @Override
    public void saveVideo(String projectId, Storyboard.EpisodeVideo video) {
        videos.computeIfAbsent(projectId, k -> new LinkedHashMap<>())
                .put(video.episodeId(), video);
    }

    @Override
    public Optional<Storyboard.EpisodeVideo> getVideo(String projectId, String episodeId) {
        return Optional.ofNullable(videos.getOrDefault(projectId, Map.of()).get(episodeId));
    }

    @Override
    public synchronized int reviseAsset(String projectId, Asset revised) {
        StoryBible bible = getStoryBible(projectId)
                .orElseThrow(() -> new IllegalArgumentException("Missing StoryBible for project: " + projectId));
        Asset stored = bible.findById(revised.id())
                .orElseThrow(() -> new IllegalArgumentException("Unknown asset: " + revised.id()));
        int expectedVersion = revised.version() - 1;
        if (stored.version() != expectedVersion) {
            throw new ConcurrentModificationException(
                    "Asset " + revised.id() + " is at v" + stored.version() + ", expected v" + expectedVersion);
        }
        bible.update(revised);

        int newlyStale = 0;
        for (Map.Entry<String, Storyboard> entry : storyboards.getOrDefault(projectId, Map.of()).entrySet()) {
            Storyboard before = entry.getValue();
            Storyboard after = before.invalidateFramesUsing(revised.id(), revised.version());
            newlyStale += staleCount(after) - staleCount(before);
            entry.setValue(after);
        }
        return newlyStale;
    }

    private static int staleCount(Storyboard storyboard) {
        return (int) storyboard.frames().stream()
                .filter(f -> f.status() == Storyboard.FrameStatus.STALE)
                .count();
    }
}

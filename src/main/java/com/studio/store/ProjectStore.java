package com.studio.store;

import com.studio.domain.Asset;
import com.studio.domain.Screenplay;
import com.studio.domain.StoryBible;
import com.studio.domain.Storyboard;

import java.util.Collection;
import java.util.Optional;

/**
 * Persistence port for a project's production artifacts. The pipeline depends only on this
 * interface; {@link InMemoryStore} (zero setup) and {@link JdbcProjectStore} (PostgreSQL) implement it.
 */
public interface ProjectStore {

    void saveScreenplay(Screenplay screenplay);

    Optional<Screenplay> getScreenplay(String projectId);

    void saveStoryBible(String projectId, StoryBible bible);

    Optional<StoryBible> getStoryBible(String projectId);

    void saveStoryboard(String projectId, Storyboard storyboard);

    Optional<Storyboard> getStoryboard(String projectId, String episodeId);

    Collection<Storyboard> getAllStoryboards(String projectId);

    void saveVideo(String projectId, Storyboard.EpisodeVideo video);

    Optional<Storyboard.EpisodeVideo> getVideo(String projectId, String episodeId);

    /**
     * Atomically commits an asset revision and invalidates the frames that depend on it.
     * <p>
     * {@code revised} must come from {@link Asset#revise} on the version the caller read, so the
     * stored asset is expected to be at {@code revised.version() - 1}. If it is not (someone else
     * revised it first), nothing is written and a {@link java.util.ConcurrentModificationException}
     * is thrown. Otherwise the asset is updated and every storyboard frame rendered with an older
     * version of it is marked {@link Storyboard.FrameStatus#STALE}, as one unit.
     *
     * @return the number of frames newly marked STALE
     */
    int reviseAsset(String projectId, Asset revised);
}

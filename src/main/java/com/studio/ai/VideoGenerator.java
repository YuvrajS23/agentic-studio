package com.studio.ai;

import com.studio.domain.Storyboard;

import java.util.List;

public interface VideoGenerator {

    Storyboard.EpisodeVideo stitchEpisode(String episodeId, List<Storyboard.StoryboardFrame> frames);
}
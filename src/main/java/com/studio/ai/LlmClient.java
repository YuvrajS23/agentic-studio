package com.studio.ai;

import com.studio.domain.Asset;
import com.studio.domain.Screenplay;

import java.util.List;
import java.util.Set;

public interface LlmClient {

    Screenplay generateScreenplay(String projectId, String premise);

    List<AssetCandidate> extractAssets(Screenplay screenplay);

    record AssetCandidate(
            Asset.AssetType type,
            String name,
            Set<String> aliases,
            String visualProfile,
            Integer heightCm
    ) {}
}
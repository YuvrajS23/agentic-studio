package com.studio.ai;

import com.studio.domain.Asset;

import java.util.List;
import java.util.Set;

public interface ImageGenerator {

    ReferenceRender generateAssetReference(Asset asset);

    FrameRender generateFrame(
            String shotId,
            String groundedPrompt,
            List<Asset> lockedAssets,
            String previousFrameUrl,
            long primarySeed,
            int attempt
    );

    record ReferenceRender(String imageUrl, long seed) {}

    record FrameRender(
            String imageUrl,
            Set<String> detectedAssetIds,
            boolean proportionsValid
    ) {}
}
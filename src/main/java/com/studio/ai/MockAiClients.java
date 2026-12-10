package com.studio.ai;

import com.studio.domain.Asset;
import com.studio.domain.Screenplay;
import com.studio.domain.Storyboard;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

public final class MockAiClients {

    private MockAiClients() {}

    public static final class MockLlmClient implements LlmClient {

        @Override
        public Screenplay generateScreenplay(String projectId, String premise) {
            var shot1 = new Screenplay.Shot(
                    "SH-1",
                    1,
                    "Yuvraj sits on a weathered wooden bench in Shivaji Park, scanning the dusty cricket grounds.",
                    "Medium wide, warm morning sunlight",
                    List.of("Yuvi", "Wooden Park Bench")
            );
            var shot2 = new Screenplay.Shot(
                    "SH-2",
                    2,
                    "Across the practice nets, Sachin Tendulkar plays a crisp cover drive with his willow bat.",
                    "Telephoto POV, shallow depth of field",
                    List.of("Master Blaster", "Cricket Bat")
            );
            var shot3 = new Screenplay.Shot(
                    "SH-3",
                    3,
                    "Yuvraj walks eagerly up to Sachin Tendulkar beside the nets and asks for batting tips.",
                    "Two-shot, eye-level tracking",
                    List.of("Yuvraj", "Sachin", "Cricket Bat")
            );
            var shot4 = new Screenplay.Shot(
                    "SH-4",
                    4,
                    "Sachin Tendulkar demonstrates the straight-drive grip while Yuvraj watches closely.",
                    "Close two-shot, over-the-shoulder",
                    List.of("The boy Yuvraj", "Sachin Tendulkar", "Cricket Bat")
            );

            var scene1 = new Screenplay.Scene(
                    "SC-1",
                    1,
                    "Shivaji Park",
                    "Morning at Shivaji Park: Yuvraj spots Sachin Tendulkar practicing at the nets.",
                    List.of(shot1, shot2)
            );
            var scene2 = new Screenplay.Scene(
                    "SC-2",
                    2,
                    "Shivaji Park",
                    "At the practice nets: Yuvraj approaches Sachin Tendulkar for cricket tips.",
                    List.of(shot3, shot4)
            );
            var episode1 = new Screenplay.Episode(
                    "EP-1",
                    1,
                    "Morning at Shivaji Park",
                    List.of(scene1, scene2)
            );
            return new Screenplay(projectId, premise, List.of(episode1));
        }

        @Override
        public List<AssetCandidate> extractAssets(Screenplay screenplay) {
            return List.of(
                    new AssetCandidate(
                            Asset.AssetType.CHARACTER,
                            "Yuvraj",
                            Set.of("Yuvi"),
                            "14-year-old Indian boy, athletic build, white cotton t-shirt, navy track pants, sneakers",
                            152
                    ),
                    // Intentional duplicate mention to exercise alias deduplication
                    new AssetCandidate(
                            Asset.AssetType.CHARACTER,
                            "The boy Yuvraj",
                            Set.of("Yuvraj"),
                            "14-year-old boy in casual sportswear",
                            152
                    ),
                    new AssetCandidate(
                            Asset.AssetType.CHARACTER,
                            "Sachin Tendulkar",
                            Set.of("Sachin"),
                            "Indian cricket legend, curly dark hair, white practice jersey, batting pads and gloves",
                            165
                    ),
                    // Intentional alias duplicate
                    new AssetCandidate(
                            Asset.AssetType.CHARACTER,
                            "Master Blaster",
                            Set.of("Sachin Tendulkar"),
                            "Veteran batter in white cricket kit",
                            165
                    ),
                    new AssetCandidate(
                            Asset.AssetType.LOCATION,
                            "Shivaji Park",
                            Set.of("Shivaji Park Mumbai"),
                            "Iconic red-soil cricket maidan in Dadar, Mumbai with practice nets, banyan trees, golden morning haze",
                            null
                    ),
                    new AssetCandidate(
                            Asset.AssetType.PROP,
                            "Wooden Park Bench",
                            Set.of("Park Bench"),
                            "Weathered teak-and-cast-iron municipal park bench along the maidan perimeter",
                            85
                    ),
                    new AssetCandidate(
                            Asset.AssetType.PROP,
                            "Cricket Bat",
                            Set.of("Willow Bat"),
                            "Classic English willow cricket bat with white grip and red-ball knock marks",
                            86
                    )
            );
        }
    }

    public static final class MockImageGenerator implements ImageGenerator {

        private boolean driftPending;

        public MockImageGenerator(boolean simulateDriftOnce) {
            this.driftPending = simulateDriftOnce;
        }

        @Override
        public ReferenceRender generateAssetReference(Asset asset) {
            long seed = Math.abs((long) Objects.hash(asset.id(), asset.visualProfile(), asset.version())) % 90_000L + 10_000L;
            String slug = asset.id().toLowerCase() + "_v" + asset.version();
            return new ReferenceRender("https://cdn.studio.mock/refs/" + slug + "_s" + seed + ".png", seed);
        }

        @Override
        public FrameRender generateFrame(
                String shotId,
                String groundedPrompt,
                List<Asset> lockedAssets,
                String previousFrameUrl,
                long primarySeed,
                int attempt
        ) {
            Set<String> assetIds = lockedAssets.stream()
                    .map(Asset::id)
                    .collect(Collectors.toCollection(LinkedHashSet::new));

            if (driftPending) {
                driftPending = false;
                String driftedUrl = "https://cdn.studio.mock/frames/" + shotId.toLowerCase() + "_a" + attempt + "_drifted.png";
                return new FrameRender(driftedUrl, assetIds, false);
            }

            int promptHash = Math.abs(Objects.hash(groundedPrompt, previousFrameUrl, primarySeed)) % 10_000;
            String url = "https://cdn.studio.mock/frames/" + shotId.toLowerCase()
                    + "_a" + attempt + "_h" + promptHash + ".png";
            return new FrameRender(url, assetIds, true);
        }
    }

    public static final class MockVideoGenerator implements VideoGenerator {

        private static final int SECONDS_PER_SHOT = 5;

        @Override
        public Storyboard.EpisodeVideo stitchEpisode(String episodeId, List<Storyboard.StoryboardFrame> frames) {
            List<String> shotIds = frames.stream()
                    .map(Storyboard.StoryboardFrame::shotId)
                    .toList();
            int versionHash = Math.abs(frames.stream()
                    .map(Storyboard.StoryboardFrame::imageUrl)
                    .collect(Collectors.joining("|"))
                    .hashCode()) % 10_000;
            String url = "https://cdn.studio.mock/videos/" + episodeId.toLowerCase() + "_r" + versionHash + ".mp4";
            return new Storyboard.EpisodeVideo(episodeId, url, shotIds, frames.size() * SECONDS_PER_SHOT);
        }
    }
}
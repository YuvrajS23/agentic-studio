package com.studio.ai;

import com.studio.domain.Asset;
import com.studio.domain.Screenplay;
import com.studio.domain.Storyboard;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

public final class MockAiClients {

    private MockAiClients() {}

    /**
     * Deterministic stand-in for an LLM. The premise picks a scripted scenario: the Shivaji Park
     * story (the default demo), a two-episode Detective Kabir mystery, or, for any other one-liner,
     * a generic two-episode template built around names found in the premise.
     */
    public static final class MockLlmClient implements LlmClient {

        private enum Scenario { SHIVAJI_PARK, DETECTIVE_KABIR, GENERIC }

        private static Scenario scenarioFor(String premise) {
            String p = premise.toLowerCase(Locale.ROOT);
            if (p.contains("shivaji") || p.contains("sachin")) {
                return Scenario.SHIVAJI_PARK;
            }
            if (p.contains("kabir") || p.contains("brass compass")) {
                return Scenario.DETECTIVE_KABIR;
            }
            return Scenario.GENERIC;
        }

        @Override
        public Screenplay generateScreenplay(String projectId, String premise) {
            List<Screenplay.Episode> episodes = switch (scenarioFor(premise)) {
                case SHIVAJI_PARK -> shivajiParkEpisodes();
                case DETECTIVE_KABIR -> detectiveKabirEpisodes();
                case GENERIC -> genericEpisodes(GenericCast.from(premise), premise);
            };
            return new Screenplay(projectId, premise, episodes);
        }

        @Override
        public List<AssetCandidate> extractAssets(Screenplay screenplay) {
            return switch (scenarioFor(screenplay.premise())) {
                case SHIVAJI_PARK -> shivajiParkAssets();
                case DETECTIVE_KABIR -> detectiveKabirAssets();
                case GENERIC -> genericAssets(GenericCast.from(screenplay.premise()), screenplay.premise());
            };
        }

        // ------------------------------------------------------------ Shivaji Park (default demo)

        private static List<Screenplay.Episode> shivajiParkEpisodes() {
            var scene1 = new Screenplay.Scene("SC-1", 1, "Shivaji Park",
                    "Morning at Shivaji Park: Yuvraj spots Sachin Tendulkar practicing at the nets.", List.of(
                    shot("SH-1", 1, "Yuvraj sits on a weathered wooden bench in Shivaji Park, scanning the dusty cricket grounds.",
                            "Medium wide, warm morning sunlight", "Yuvi", "Wooden Park Bench"),
                    shot("SH-2", 2, "Across the practice nets, Sachin Tendulkar plays a crisp cover drive with his willow bat.",
                            "Telephoto POV, shallow depth of field", "Master Blaster", "Cricket Bat")));
            var scene2 = new Screenplay.Scene("SC-2", 2, "Shivaji Park",
                    "At the practice nets: Yuvraj approaches Sachin Tendulkar for cricket tips.", List.of(
                    shot("SH-3", 3, "Yuvraj walks eagerly up to Sachin Tendulkar beside the nets and asks for batting tips.",
                            "Two-shot, eye-level tracking", "Yuvraj", "Sachin", "Cricket Bat"),
                    shot("SH-4", 4, "Sachin Tendulkar demonstrates the straight-drive grip while Yuvraj watches closely.",
                            "Close two-shot, over-the-shoulder", "The boy Yuvraj", "Sachin Tendulkar", "Cricket Bat")));
            return List.of(new Screenplay.Episode("EP-1", 1, "Morning at Shivaji Park", List.of(scene1, scene2)));
        }

        private static List<AssetCandidate> shivajiParkAssets() {
            return List.of(
                    new AssetCandidate(Asset.AssetType.CHARACTER, "Yuvraj", Set.of("Yuvi"),
                            "14-year-old Indian boy, athletic build, white cotton t-shirt, navy track pants, sneakers", 152),
                    // Intentional duplicate mention to exercise alias deduplication
                    new AssetCandidate(Asset.AssetType.CHARACTER, "The boy Yuvraj", Set.of("Yuvraj"),
                            "14-year-old boy in casual sportswear", 152),
                    new AssetCandidate(Asset.AssetType.CHARACTER, "Sachin Tendulkar", Set.of("Sachin"),
                            "Indian cricket legend, curly dark hair, white practice jersey, batting pads and gloves", 165),
                    // Intentional alias duplicate
                    new AssetCandidate(Asset.AssetType.CHARACTER, "Master Blaster", Set.of("Sachin Tendulkar"),
                            "Veteran batter in white cricket kit", 165),
                    new AssetCandidate(Asset.AssetType.LOCATION, "Shivaji Park", Set.of("Shivaji Park Mumbai"),
                            "Iconic red-soil cricket maidan in Dadar, Mumbai with practice nets, banyan trees, golden morning haze", null),
                    new AssetCandidate(Asset.AssetType.PROP, "Wooden Park Bench", Set.of("Park Bench"),
                            "Weathered teak-and-cast-iron municipal park bench along the maidan perimeter", 85),
                    new AssetCandidate(Asset.AssetType.PROP, "Cricket Bat", Set.of("Willow Bat"),
                            "Classic English willow cricket bat with white grip and red-ball knock marks", 86)
            );
        }

        // ------------------------------------------------------------ Detective Kabir (two episodes)

        private static List<Screenplay.Episode> detectiveKabirEpisodes() {
            var theft = new Screenplay.Scene("SC-1", 1, "Chandni Chowk",
                    "An antique shop in Chandni Chowk: Meher Sethi reports her stolen brass compass.", List.of(
                    shot("SH-1", 1, "Meher Sethi recounts the theft while Detective Kabir jots notes.",
                            "Medium two-shot, dusty shop light", "Meher", "Detective Kabir", "Notebook"),
                    shot("SH-2", 2, "Kabir studies a faded photograph of the stolen compass.",
                            "Insert close-up, shallow focus", "Kabir", "The Compass")));
            var chase = new Screenplay.Scene("SC-2", 2, "Old Delhi Bazaar",
                    "The spice lanes: Kabir spots the pickpocket fleeing with the compass.", List.of(
                    shot("SH-3", 3, "Chhotu slips through the spice market, the compass glinting in his fist.",
                            "Handheld tracking, crowded lane", "Chhotu", "Brass Compass"),
                    shot("SH-4", 4, "Kabir pushes through the crowd after the pickpocket.",
                            "Low-angle chase, whip pan", "Kabir Rathore", "The Pickpocket")));
            var cornered = new Screenplay.Scene("SC-3", 1, "Jama Masjid Steps",
                    "Dusk on the Jama Masjid steps: Kabir corners the thief.", List.of(
                    shot("SH-5", 1, "Kabir corners the young thief on the sandstone steps and holds out his hand for the compass.",
                            "Wide, golden hour silhouette", "Inspector Rathore", "Young Thief", "Stolen Compass"),
                    shot("SH-6", 2, "Kabir checks the thief's story against his notebook.",
                            "Over-the-shoulder close-up", "Detective Kabir", "Notebook")));
            var returned = new Screenplay.Scene("SC-4", 2, "Chandni Chowk",
                    "Back at the antique shop: the compass comes home.", List.of(
                    shot("SH-7", 3, "Kabir places the brass compass back in Meher's hands.",
                            "Close two-shot, warm lamplight", "Kabir", "Meher Sethi", "Brass Compass")));
            return List.of(
                    new Screenplay.Episode("EP-1", 1, "The Vanishing Compass", List.of(theft, chase)),
                    new Screenplay.Episode("EP-2", 2, "Steps of Jama Masjid", List.of(cornered, returned))
            );
        }

        private static List<AssetCandidate> detectiveKabirAssets() {
            return List.of(
                    new AssetCandidate(Asset.AssetType.CHARACTER, "Kabir Rathore", Set.of("Detective Kabir", "Kabir"),
                            "Lean 40-year-old detective, salt-and-pepper stubble, rumpled khaki trench coat, round spectacles", 178),
                    // Same character under his rank in Episode 2: must merge, not create a second Kabir
                    new AssetCandidate(Asset.AssetType.CHARACTER, "Inspector Rathore", Set.of("Kabir Rathore"),
                            "Detective in a trench coat", 178),
                    new AssetCandidate(Asset.AssetType.CHARACTER, "Meher Sethi", Set.of("Meher"),
                            "Elderly antique dealer, silver bun, maroon shawl, reading glasses on a chain", 158),
                    new AssetCandidate(Asset.AssetType.CHARACTER, "The Pickpocket", Set.of("Chhotu"),
                            "Wiry 12-year-old boy, oversized striped shirt, bare feet, quick eyes", 140),
                    // Alias duplicate that introduces the "Young Thief" name used in Episode 2
                    new AssetCandidate(Asset.AssetType.CHARACTER, "Chhotu", Set.of("Young Thief"),
                            "Street kid in a striped shirt", 140),
                    new AssetCandidate(Asset.AssetType.LOCATION, "Chandni Chowk", Set.of("Old Delhi Bazaar"),
                            "Crowded Old Delhi market lanes, tangled overhead wires, spice sacks, antique shopfronts", null),
                    new AssetCandidate(Asset.AssetType.LOCATION, "Jama Masjid Steps", Set.of("Masjid Steps"),
                            "Broad red sandstone steps of Jama Masjid at dusk, pigeons, long shadows", null),
                    new AssetCandidate(Asset.AssetType.PROP, "Brass Compass", Set.of("The Compass", "Stolen Compass"),
                            "Palm-sized antique brass compass, engraved lid, cracked crystal, green verdigris on the hinge", 8),
                    new AssetCandidate(Asset.AssetType.PROP, "Detective's Notebook", Set.of("Notebook"),
                            "Dog-eared black pocket notebook held shut with a rubber band", 14)
            );
        }

        // ------------------------------------------------------------ Generic fallback (any premise)

        /** Protagonist and setting pulled from the premise's capitalised words, with safe defaults. */
        private record GenericCast(String protagonist, String location) {

            private static final Set<String> NOT_NAMES = Set.of(
                    "A", "An", "The", "In", "On", "At", "Of", "And", "But", "When", "While", "After", "Before",
                    "One", "Once", "His", "Her", "Their", "It", "This", "That", "Then");
            private static final Pattern PLACE = Pattern.compile(
                    "\\b(?:in|at|across|near|through)\\s+((?:[A-Z][\\p{L}'-]*\\s?)+)");
            private static final Pattern WORD = Pattern.compile("\\b[A-Z][\\p{L}'-]*");

            static GenericCast from(String premise) {
                Matcher place = PLACE.matcher(premise);
                String location = place.find() ? place.group(1).trim() : "The Setting";

                Matcher word = WORD.matcher(premise);
                while (word.find()) {
                    String candidate = word.group();
                    if (!NOT_NAMES.contains(candidate) && !location.contains(candidate)) {
                        return new GenericCast(candidate, location);
                    }
                }
                return new GenericCast("The Protagonist", location);
            }
        }

        private static List<Screenplay.Episode> genericEpisodes(GenericCast cast, String premise) {
            String hero = cast.protagonist();
            String place = cast.location();
            var setup = new Screenplay.Scene("SC-1", 1, place, "Opening in " + place + ": " + premise, List.of(
                    shot("SH-1", 1, hero + " is introduced in " + place + ", notebook in hand.",
                            "Establishing wide", hero, "Worn Notebook"),
                    shot("SH-2", 2, "A stranger crosses " + hero + "'s path and sets the story in motion.",
                            "Medium two-shot", "The Stranger", "The Hero")));
            var payoff = new Screenplay.Scene("SC-2", 1, place, "Resolution in " + place + ": " + premise, List.of(
                    shot("SH-3", 1, hero + " confronts the stranger, the notebook open between them.",
                            "Over-the-shoulder two-shot", hero, "Stranger", "Notebook"),
                    shot("SH-4", 2, hero + " closes the notebook, the story resolved.",
                            "Slow push-in close-up", "The Hero", "Worn Notebook")));
            return List.of(
                    new Screenplay.Episode("EP-1", 1, "Part One: The Setup", List.of(setup)),
                    new Screenplay.Episode("EP-2", 2, "Part Two: The Payoff", List.of(payoff))
            );
        }

        private static List<AssetCandidate> genericAssets(GenericCast cast, String premise) {
            return List.of(
                    new AssetCandidate(Asset.AssetType.CHARACTER, cast.protagonist(), Set.of("The Hero"),
                            "Protagonist of the story \"" + premise + "\", consistent face, outfit and hairstyle", 170),
                    new AssetCandidate(Asset.AssetType.CHARACTER, "The Stranger", Set.of("Stranger"),
                            "Mysterious figure in a long grey coat and wide-brimmed hat", 180),
                    new AssetCandidate(Asset.AssetType.LOCATION, cast.location(), Set.of(),
                            "Signature setting of the story: " + cast.location(), null),
                    new AssetCandidate(Asset.AssetType.PROP, "Worn Notebook", Set.of("Notebook"),
                            "Weathered leather notebook with a frayed ribbon bookmark", 20)
            );
        }

        private static Screenplay.Shot shot(String id, int sequence, String action, String camera, String... assetRefs) {
            return new Screenplay.Shot(id, sequence, action, camera, List.of(assetRefs));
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
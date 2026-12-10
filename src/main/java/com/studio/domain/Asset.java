package com.studio.domain;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

public record Asset(
        String id,
        AssetType type,
        String canonicalName,
        Set<String> aliases,
        String visualProfile,
        Integer heightCm,
        String referenceImageUrl,
        Long seed,
        boolean locked,
        int version
) {
    public enum AssetType {
        CHARACTER, LOCATION, PROP
    }

    public Asset {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("Asset id must not be blank");
        }
        Objects.requireNonNull(type, "Asset type must not be null");
        if (canonicalName == null || canonicalName.isBlank()) {
            throw new IllegalArgumentException("Asset canonicalName must not be blank");
        }
        if (visualProfile == null || visualProfile.isBlank()) {
            throw new IllegalArgumentException("Asset visualProfile must not be blank");
        }
        if (heightCm != null && heightCm <= 0) {
            throw new IllegalArgumentException("heightCm must be positive when provided");
        }
        if (version < 1) {
            throw new IllegalArgumentException("Asset version must be >= 1");
        }
        if (locked) {
            if (referenceImageUrl == null || referenceImageUrl.isBlank()) {
                throw new IllegalStateException("Locked asset must have a referenceImageUrl");
            }
            if (seed == null) {
                throw new IllegalStateException("Locked asset must have a generation seed");
            }
        }

        canonicalName = canonicalName.trim();
        visualProfile = visualProfile.trim();
        aliases = aliases == null
                ? Set.of()
                : aliases.stream()
                        .filter(Objects::nonNull)
                        .map(String::trim)
                        .filter(s -> !s.isBlank())
                        .collect(Collectors.toUnmodifiableSet());
    }

    public static Asset draft(
            String id,
            AssetType type,
            String canonicalName,
            Set<String> aliases,
            String visualProfile,
            Integer heightCm
    ) {
        return new Asset(id, type, canonicalName, aliases, visualProfile, heightCm, null, null, false, 1);
    }

    public Asset lock(String referenceImageUrl, long seed) {
        if (this.locked) {
            throw new IllegalStateException("Asset " + id + " is already locked; use revise() to update.");
        }
        return new Asset(id, type, canonicalName, aliases, visualProfile, heightCm, referenceImageUrl, seed, true, version);
    }

    public Asset revise(String newVisualProfile, Integer newHeightCm, String newReferenceImageUrl, long newSeed) {
        return new Asset(
                id,
                type,
                canonicalName,
                aliases,
                newVisualProfile,
                newHeightCm,
                newReferenceImageUrl,
                newSeed,
                true,
                version + 1
        );
    }

    public Asset withAddedAlias(String alias) {
        if (alias == null || alias.isBlank()) {
            return this;
        }
        Set<String> updated = new LinkedHashSet<>(aliases);
        updated.add(alias.trim());
        return new Asset(id, type, canonicalName, updated, visualProfile, heightCm, referenceImageUrl, seed, locked, version);
    }

    public Set<String> allNormalizedNames() {
        Set<String> names = new LinkedHashSet<>();
        names.add(normalize(canonicalName));
        aliases.forEach(a -> names.add(normalize(a)));
        return Set.copyOf(names);
    }

    public static String normalize(String raw) {
        return raw.trim().toLowerCase(Locale.ROOT);
    }
}
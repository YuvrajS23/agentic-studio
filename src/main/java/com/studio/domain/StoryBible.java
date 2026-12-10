package com.studio.domain;

import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

public final class StoryBible {

    private final Map<String, Asset> assetsById = new LinkedHashMap<>();
    private final Map<String, String> nameIndex = new HashMap<>();

    public void register(Asset asset) {
        if (assetsById.containsKey(asset.id())) {
            throw new IllegalArgumentException("Duplicate asset id: " + asset.id());
        }
        assertNoNameCollision(asset);
        assetsById.put(asset.id(), asset);
        indexNames(asset);
    }

    public void update(Asset updated) {
        Asset existing = assetsById.get(updated.id());
        if (existing == null) {
            throw new IllegalArgumentException("Unknown asset id: " + updated.id());
        }
        boolean visualsChanged = !existing.visualProfile().equals(updated.visualProfile())
                || !java.util.Objects.equals(existing.heightCm(), updated.heightCm())
                || !java.util.Objects.equals(existing.referenceImageUrl(), updated.referenceImageUrl())
                || !java.util.Objects.equals(existing.seed(), updated.seed());

        if (existing.locked() && visualsChanged && updated.version() <= existing.version()) {
            throw new IllegalStateException(
                    "Locked asset " + updated.id() + " cannot change visuals without incrementing version"
            );
        }

        assertNoNameCollision(updated);
        removeNames(existing);
        assetsById.put(updated.id(), updated);
        indexNames(updated);
    }

    public Optional<Asset> findById(String id) {
        return Optional.ofNullable(assetsById.get(id));
    }

    public Optional<Asset> findByNameOrAlias(String name) {
        if (name == null || name.isBlank()) {
            return Optional.empty();
        }
        String id = nameIndex.get(Asset.normalize(name));
        return id == null ? Optional.empty() : Optional.ofNullable(assetsById.get(id));
    }

    public Collection<Asset> allAssets() {
        return Collections.unmodifiableCollection(assetsById.values());
    }

    public Map<String, Integer> currentVersions() {
        Map<String, Integer> versions = new LinkedHashMap<>();
        assetsById.forEach((id, asset) -> versions.put(id, asset.version()));
        return Collections.unmodifiableMap(versions);
    }

    private void assertNoNameCollision(Asset candidate) {
        for (String normalized : candidate.allNormalizedNames()) {
            String ownerId = nameIndex.get(normalized);
            if (ownerId != null && !ownerId.equals(candidate.id())) {
                throw new IllegalArgumentException(
                        "Name/alias '" + normalized + "' already belongs to asset " + ownerId
                );
            }
        }
    }

    private void indexNames(Asset asset) {
        for (String normalized : asset.allNormalizedNames()) {
            nameIndex.put(normalized, asset.id());
        }
    }

    private void removeNames(Asset asset) {
        for (String normalized : asset.allNormalizedNames()) {
            nameIndex.remove(normalized, asset.id());
        }
    }
}
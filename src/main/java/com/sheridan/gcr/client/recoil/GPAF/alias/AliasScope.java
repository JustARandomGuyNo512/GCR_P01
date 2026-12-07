package com.sheridan.gcr.client.recoil.GPAF.alias;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class AliasScope {
    public static final AliasScope EMPTY = new AliasScope(List.of());

    private final List<AliasDefinition> definitions;
    private final Map<String, AliasDefinition> byName = new HashMap<>();

    public AliasScope(List<AliasDefinition> definitions) {
        this.definitions = List.copyOf(definitions);
        for (AliasDefinition definition : this.definitions) {
            if (byName.putIfAbsent(definition.name(), definition) != null) {
                throw new IllegalArgumentException("Duplicate alias: " + definition.name());
            }
        }
    }

    public List<AliasDefinition> definitions() {
        return definitions;
    }

    public AliasDefinition find(String name) {
        return byName.get(name);
    }

    /** Appends when oldName is null and replaces the existing row otherwise. */
    public AliasScope withAlias(String oldName, AliasDefinition alias) {
        var updated = new ArrayList<>(definitions);
        if (oldName == null) {
            updated.add(alias);
        } else {
            AliasDefinition old = find(oldName);
            if (old == null) {
                throw new IllegalArgumentException("Unknown alias: " + oldName);
            }
            updated.set(definitions.indexOf(old), alias);
        }
        return new AliasScope(updated);
    }

    public AliasScope withoutAlias(String name) {
        AliasDefinition removed = find(name);
        if (removed == null) {
            return this;
        }
        var updated = new ArrayList<>(definitions);
        updated.remove(removed);
        return new AliasScope(updated);
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof AliasScope scope && definitions.equals(scope.definitions);
    }

    @Override
    public int hashCode() {
        return definitions.hashCode();
    }
}

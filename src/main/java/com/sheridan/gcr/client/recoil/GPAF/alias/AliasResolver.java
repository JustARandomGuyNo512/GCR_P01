package com.sheridan.gcr.client.recoil.GPAF.alias;

import com.sheridan.gcr.client.recoil.GPAF.variables.VariableRegistry;

import java.util.Objects;

public final class AliasResolver {
    private final VariableRegistry registry;
    private final AliasScope local;
    private final AliasScope global;

    public AliasResolver(VariableRegistry registry, AliasScope local, AliasScope global) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.local = Objects.requireNonNull(local, "local");
        this.global = Objects.requireNonNull(global, "global");
    }

    public AliasDefinition resolve(String name) {
        var alias = find(name);
        if (alias == null) {
            throw new IllegalArgumentException("Unknown alias: " + name);
        }
        return alias;
    }

    /** Finds the effective alias and validates its target, or returns null for an undefined name. */
    public AliasDefinition find(String name) {
        AliasDefinition alias = local.find(name);
        if (alias == null) {
            alias = global.find(name);
        }
        if (alias == null) {
            return null;
        }
        for (var variable : registry.variables(alias.namespace())) {
            if (variable.name().equals(alias.variableName())) {
                return alias;
            }
        }
        throw new IllegalArgumentException("Alias " + name + " targets an unknown variable: "
                + alias.namespace() + "." + alias.variableName());
    }

    public double get(String name) {
        AliasDefinition alias = resolve(name);
        return registry.get(alias.namespace(), alias.variableName());
    }

    public String transform(String name) {
        AliasDefinition alias = resolve(name);
        return registry.transform(alias.namespace(), alias.variableName());
    }
}

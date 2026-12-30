package com.sheridan.gcr.client.recoil.GPAF.variables;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class VariableRegistry {
    private final Map<String, VariableProvider> providers = new LinkedHashMap<>();

    public void register(VariableProvider provider) {
        String namespace = provider.namespace();
        VariableDefinition.requireIdentifier(namespace, "Namespace");
        if (providers.containsKey(namespace)) {
            throw new IllegalArgumentException("Variable namespace already registered: " + namespace);
        }
        providers.put(namespace, provider);
    }

    public List<String> namespaces() {
        return Collections.unmodifiableList(new ArrayList<>(providers.keySet()));
    }

    public boolean contains(String namespace, String name) {
        VariableProvider provider = providers.get(namespace);
        if (provider == null) {
            return false;
        }
        return findDefinition(provider, name) != null;
    }

    public VariableProvider provider(String namespace) {
        VariableProvider provider = providers.get(namespace);
        if (provider == null) {
            throw new IllegalArgumentException("Unknown variable namespace: " + namespace);
        }
        return provider;
    }

    public List<VariableDefinition> variables(String namespace) {
        return provider(namespace).variables();
    }

    public double get(String namespace, String name) {
        VariableProvider provider = provider(namespace);
        VariableDefinition definition = requireDefinition(provider, name);
        double value = provider.get(name);
        String problem = definition.valueProblem(value);
        if (problem != null) {
            throw new IllegalStateException("Preview value of " + namespace + "." + name + " " + problem);
        }
        return value;
    }

    public String transform(String namespace, String name) {
        VariableProvider provider = provider(namespace);
        requireDefinition(provider, name);
        String expression = provider.transform(name);
        if (expression == null || expression.isBlank()) {
            throw new IllegalStateException("No Java expression for " + namespace + "." + name);
        }
        return expression;
    }

    private static VariableDefinition findDefinition(VariableProvider provider, String name) {
        for (VariableDefinition definition : provider.variables()) {
            if (definition.name.equals(name)) {
                return definition;
            }
        }
        return null;
    }

    private static VariableDefinition requireDefinition(VariableProvider provider, String name) {
        VariableDefinition definition = findDefinition(provider, name);
        if (definition == null) {
            throw new IllegalArgumentException("Unknown variable: " + provider.namespace() + "." + name);
        }
        return definition;
    }
}

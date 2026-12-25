package com.sheridan.gcr.client.recoil.GPAF.variables;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class VariableRegistry {
    private record Entry(VariableProvider provider, List<VariableDefinition> variables,
                         Map<String, VariableDefinition> byName) {}

    private final Map<String, Entry> namespaces = new LinkedHashMap<>();

    public void register(VariableProvider provider) {
        String namespace = provider.namespace();
        VariableDefinition.requireIdentifier(namespace, "Namespace");
        if (namespaces.containsKey(namespace)) {
            throw new IllegalArgumentException("Variable namespace already registered: " + namespace);
        }
        List<VariableDefinition> variables = List.copyOf(provider.variables());
        Map<String, VariableDefinition> byName = new LinkedHashMap<>();
        for (VariableDefinition variable : variables) {
            if (byName.putIfAbsent(variable.name(), variable) != null) {
                throw new IllegalArgumentException("Duplicate variable: " + namespace + "." + variable.name());
            }
        }
        namespaces.put(namespace, new Entry(provider, variables, byName));
    }

    public List<String> namespaces() {
        return List.copyOf(namespaces.keySet());
    }

    public boolean contains(String namespace, String name) {
        Entry entry = namespaces.get(namespace);
        return entry != null && entry.byName().containsKey(name);
    }

    public VariableProvider provider(String namespace) {
        return entry(namespace).provider();
    }

    public List<VariableDefinition> variables(String namespace) {
        return entry(namespace).variables();
    }

    public double get(String namespace, String name) {
        Entry entry = entry(namespace);
        VariableDefinition variable = definition(entry, name);
        double value = entry.provider().get(name);
        String problem = variable.valueProblem(value);
        if (problem != null) {
            throw new IllegalStateException("Preview value of " + namespace + "." + name + " " + problem);
        }
        return value;
    }

    public String transform(String namespace, String name) {
        Entry entry = entry(namespace);
        definition(entry, name);
        String expression = entry.provider().transform(name);
        if (expression == null || expression.isBlank()) {
            throw new IllegalStateException("No Java expression for " + namespace + "." + name);
        }
        return expression;
    }

    private Entry entry(String namespace) {
        Entry entry = namespaces.get(namespace);
        if (entry == null) {
            throw new IllegalArgumentException("Unknown variable namespace: " + namespace);
        }
        return entry;
    }

    private static VariableDefinition definition(Entry entry, String name) {
        VariableDefinition definition = entry.byName().get(name);
        if (definition == null) {
            throw new IllegalArgumentException("Unknown variable: " + entry.provider().namespace() + "." + name);
        }
        return definition;
    }
}

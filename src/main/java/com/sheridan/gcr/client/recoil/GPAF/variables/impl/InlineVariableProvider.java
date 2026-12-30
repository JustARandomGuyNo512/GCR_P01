package com.sheridan.gcr.client.recoil.GPAF.variables.impl;

import com.sheridan.gcr.client.recoil.GPAF.variables.MutableVariableProvider;
import com.sheridan.gcr.client.recoil.GPAF.variables.VariableDefinition;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Built-in inline constant variable pool (singleton).
 */
public final class InlineVariableProvider implements MutableVariableProvider {
    public static final String NAMESPACE = "INLINE";
    public static final InlineVariableProvider INSTANCE = new InlineVariableProvider();

    private final Map<String, VariableDefinition> variables = new LinkedHashMap<>();

    public InlineVariableProvider() {}

    public InlineVariableProvider(List<VariableDefinition> definitions) {
        load(definitions);
    }

    public void load(List<VariableDefinition> definitions) {
        variables.clear();
        if (definitions != null) {
            for (VariableDefinition definition : definitions) {
                add(definition);
            }
        }
    }

    public void clear() {
        variables.clear();
    }

    @Override
    public String namespace() {
        return NAMESPACE;
    }

    @Override
    public List<VariableDefinition> variables() {
        return List.copyOf(variables.values());
    }

    @Override
    public double get(String name) {
        VariableDefinition variable = variables.get(name);
        if (variable == null) {
            throw new IllegalArgumentException("Unknown variable: " + NAMESPACE + "." + name);
        }
        return variable.defaultValue;
    }

    @Override
    public String transform(String name) {
        return Double.toString(get(name));
    }

    @Override
    public void add(VariableDefinition definition) {
        if (definition.source != VariableDefinition.Source.INLINE) {
            throw new IllegalArgumentException("Expected an inline variable: " + definition.name);
        }
        if (variables.containsKey(definition.name)) {
            throw new IllegalArgumentException("Duplicate variable: " + NAMESPACE + "." + definition.name);
        }
        variables.put(definition.name, definition);
    }

    @Override
    public void update(String oldName, VariableDefinition definition) {
        if (definition.source != VariableDefinition.Source.INLINE) {
            throw new IllegalArgumentException("Expected an inline variable: " + definition.name);
        }
        if (!variables.containsKey(oldName)) {
            throw new IllegalArgumentException("Unknown variable: " + NAMESPACE + "." + oldName);
        }
        if (!oldName.equals(definition.name) && variables.containsKey(definition.name)) {
            throw new IllegalArgumentException("Duplicate variable: " + NAMESPACE + "." + definition.name);
        }
        Map<String, VariableDefinition> rebuilt = new LinkedHashMap<>();
        for (Map.Entry<String, VariableDefinition> entry : variables.entrySet()) {
            if (entry.getKey().equals(oldName)) {
                rebuilt.put(definition.name, definition);
            } else {
                rebuilt.put(entry.getKey(), entry.getValue());
            }
        }
        variables.clear();
        variables.putAll(rebuilt);
    }

    @Override
    public void remove(String name) {
        if (variables.remove(name) == null) {
            throw new IllegalArgumentException("Unknown variable: " + NAMESPACE + "." + name);
        }
    }
}

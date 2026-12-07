package com.sheridan.gcr.client.recoil.GPAF.variables;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class InlineVariableProvider implements VariableProvider {
    public static final String NAMESPACE = "CONST";

    private final Map<String, VariableDefinition> variables = new LinkedHashMap<>();
    private final List<VariableDefinition> definitions;

    public InlineVariableProvider(List<VariableDefinition> definitions) {
        this.definitions = List.copyOf(definitions);
        for (VariableDefinition definition : this.definitions) {
            if (definition.source() != VariableDefinition.Source.INLINE) {
                throw new IllegalArgumentException("Expected an inline variable: " + definition.name());
            }
            if (variables.putIfAbsent(definition.name(), definition) != null) {
                throw new IllegalArgumentException("Duplicate variable: " + NAMESPACE + "." + definition.name());
            }
        }
    }

    @Override
    public String namespace() {
        return NAMESPACE;
    }

    @Override
    public List<VariableDefinition> variables() {
        return definitions;
    }

    @Override
    public double get(String name) {
        VariableDefinition variable = variables.get(name);
        if (variable == null) {
            throw new IllegalArgumentException("Unknown variable: " + NAMESPACE + "." + name);
        }
        return variable.defaultValue();
    }

    @Override
    public String transform(String name) {
        return Double.toString(get(name));
    }

    @Override
    public boolean canAddCustomVariable() {
        return true;
    }
}

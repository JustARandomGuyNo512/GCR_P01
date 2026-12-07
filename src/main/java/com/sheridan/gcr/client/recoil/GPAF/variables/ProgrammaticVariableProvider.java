package com.sheridan.gcr.client.recoil.GPAF.variables;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.DoubleSupplier;

public final class ProgrammaticVariableProvider implements VariableProvider {
    public record Binding(VariableDefinition definition, DoubleSupplier value, String javaExpression) {
        public Binding {
            if (definition.source() != VariableDefinition.Source.PROGRAMMATIC) {
                throw new IllegalArgumentException("Expected a programmatic variable: " + definition.name());
            }
            Objects.requireNonNull(value, "value");
            if (javaExpression == null || javaExpression.isBlank()) {
                throw new IllegalArgumentException("No Java expression for " + definition.name());
            }
        }
    }

    private final String namespace;
    private final Map<String, Binding> bindings = new LinkedHashMap<>();
    private final List<VariableDefinition> variables;

    public ProgrammaticVariableProvider(String namespace, List<Binding> bindings) {
        VariableDefinition.requireIdentifier(namespace, "Namespace");
        this.namespace = namespace;
        for (Binding binding : bindings) {
            String name = binding.definition().name();
            if (this.bindings.putIfAbsent(name, binding) != null) {
                throw new IllegalArgumentException("Duplicate variable: " + namespace + "." + name);
            }
        }
        variables = this.bindings.values().stream().map(Binding::definition).toList();
    }

    @Override
    public String namespace() {
        return namespace;
    }

    @Override
    public List<VariableDefinition> variables() {
        return variables;
    }

    @Override
    public double get(String name) {
        return binding(name).value().getAsDouble();
    }

    @Override
    public String transform(String name) {
        return binding(name).javaExpression();
    }

    private Binding binding(String name) {
        Binding binding = bindings.get(name);
        if (binding == null) {
            throw new IllegalArgumentException("Unknown variable: " + namespace + "." + name);
        }
        return binding;
    }
}

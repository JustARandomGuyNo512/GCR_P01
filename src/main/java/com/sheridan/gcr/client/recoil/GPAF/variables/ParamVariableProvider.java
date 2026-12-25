package com.sheridan.gcr.client.recoil.GPAF.variables;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** New parameters export by name through the target's numeric data.get(String) accessor. */
public final class ParamVariableProvider implements VariableProvider {
    public static final String NAMESPACE = "PARAM";

    /** A data reader for projects saved with an explicit binding. */
    public record Binding(String id, String description, String javaExpression) {
        public Binding {
            VariableDefinition.requireIdentifier(id, "Parameter binding ID");
            Objects.requireNonNull(description, "description");
            if (javaExpression == null || javaExpression.isBlank()) {
                throw new IllegalArgumentException("Missing Java expression for parameter binding " + id);
            }
        }
    }

    public record Entry(VariableDefinition definition, String bindingId) {
        public Entry {
            if (definition.source() != VariableDefinition.Source.PARAM) {
                throw new IllegalArgumentException("Expected a parameter variable: " + definition.name());
            }
            if (bindingId != null) {
                VariableDefinition.requireIdentifier(bindingId, "Parameter binding ID");
            }
        }
    }

    private final String namespace;
    private final List<VariableDefinition> definitions;
    private final Map<String, Entry> entries = new LinkedHashMap<>();
    private final Map<String, Binding> bindings = new LinkedHashMap<>();

    public ParamVariableProvider(List<Entry> entries, List<Binding> bindings) {
        this(NAMESPACE, entries, bindings);
    }

    public ParamVariableProvider(String namespace, List<Entry> entries, List<Binding> bindings) {
        this.namespace = namespace;
        for (Entry entry : entries) {
            String name = entry.definition().name();
            if (this.entries.putIfAbsent(name, entry) != null) {
                throw new IllegalArgumentException("Duplicate variable: " + namespace + "." + name);
            }
        }
        definitions = this.entries.values().stream().map(Entry::definition).toList();
        for (Binding binding : bindings) {
            if (this.bindings.putIfAbsent(binding.id(), binding) != null) {
                throw new IllegalArgumentException("Duplicate parameter binding: " + binding.id());
            }
        }
    }

    @Override
    public String namespace() {
        return namespace;
    }

    @Override
    public List<VariableDefinition> variables() {
        return definitions;
    }

    @Override
    public double get(String name) {
        return entry(name).definition().defaultValue();
    }

    @Override
    public String transform(String name) {
        String id = entry(name).bindingId();
        if (id == null) {
            return "data.get(\"" + name + "\")";
        }
        Binding binding = bindings.get(id);
        if (binding == null) {
            throw new IllegalStateException("Parameter binding unavailable for " + namespace + "." + name + ": " + id);
        }
        return binding.javaExpression();
    }

    @Override
    public boolean canAddCustomVariable() {
        return NAMESPACE.equals(namespace);
    }

    private Entry entry(String name) {
        Entry entry = entries.get(name);
        if (entry == null) {
            throw new IllegalArgumentException("Unknown variable: " + namespace + "." + name);
        }
        return entry;
    }
}

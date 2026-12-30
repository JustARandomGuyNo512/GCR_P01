package com.sheridan.gcr.client.recoil.GPAF.variables.impl;

import com.sheridan.gcr.client.recoil.GPAF.variables.MutableVariableProvider;
import com.sheridan.gcr.client.recoil.GPAF.variables.VariableDefinition;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Built-in parameter variable pool (singleton). Exports as {@code data.get("<name>")}.
 */
public final class ParamVariableProvider implements MutableVariableProvider {
    public static final String NAMESPACE = "PARAM";
    public static final ParamVariableProvider INSTANCE = new ParamVariableProvider();

    /** Saved parameter entry (keeps legacy bindingId field for JSON compatibility). */
    public static class Entry {
        public final VariableDefinition definition;
        public final String bindingId;

        public Entry(VariableDefinition definition, String bindingId) {
            if (definition.source != VariableDefinition.Source.PARAM) {
                throw new IllegalArgumentException("Expected a parameter variable: " + definition.name);
            }
            if (bindingId != null) {
                VariableDefinition.requireIdentifier(bindingId, "Parameter binding ID");
            }
            this.definition = definition;
            this.bindingId = bindingId;
        }

        public VariableDefinition definition() {
            return definition;
        }

        public String bindingId() {
            return bindingId;
        }

        @Override
        public boolean equals(Object other) {
            if (this == other) {
                return true;
            }
            if (!(other instanceof Entry that)) {
                return false;
            }
            return Objects.equals(definition, that.definition) && Objects.equals(bindingId, that.bindingId);
        }

        @Override
        public int hashCode() {
            return Objects.hash(definition, bindingId);
        }
    }

    private final Map<String, Entry> entries = new LinkedHashMap<>();

    public ParamVariableProvider() {}

    public ParamVariableProvider(List<Entry> initialEntries) {
        load(initialEntries);
    }

    public void load(List<Entry> initialEntries) {
        entries.clear();
        if (initialEntries != null) {
            for (Entry entry : initialEntries) {
                String name = entry.definition.name;
                if (this.entries.containsKey(name)) {
                    throw new IllegalArgumentException("Duplicate variable: " + NAMESPACE + "." + name);
                }
                this.entries.put(name, entry);
            }
        }
    }

    public List<Entry> entries() {
        return Collections.unmodifiableList(new ArrayList<>(entries.values()));
    }

    public void clear() {
        entries.clear();
    }

    @Override
    public String namespace() {
        return NAMESPACE;
    }

    @Override
    public List<VariableDefinition> variables() {
        List<VariableDefinition> list = new ArrayList<>(entries.size());
        for (Entry entry : entries.values()) {
            list.add(entry.definition);
        }
        return Collections.unmodifiableList(list);
    }

    @Override
    public double get(String name) {
        return requireEntry(name).definition.defaultValue;
    }

    @Override
    public String transform(String name) {
        requireEntry(name);
        return "data.get(\"" + name + "\")";
    }

    @Override
    public void add(VariableDefinition definition) {
        if (definition.source != VariableDefinition.Source.PARAM) {
            throw new IllegalArgumentException("Expected a parameter variable: " + definition.name);
        }
        if (entries.containsKey(definition.name)) {
            throw new IllegalArgumentException("Duplicate variable: " + NAMESPACE + "." + definition.name);
        }
        entries.put(definition.name, new Entry(definition, null));
    }

    @Override
    public void update(String oldName, VariableDefinition definition) {
        if (definition.source != VariableDefinition.Source.PARAM) {
            throw new IllegalArgumentException("Expected a parameter variable: " + definition.name);
        }
        Entry existing = entries.get(oldName);
        if (existing == null) {
            throw new IllegalArgumentException("Unknown variable: " + NAMESPACE + "." + oldName);
        }
        if (!oldName.equals(definition.name) && entries.containsKey(definition.name)) {
            throw new IllegalArgumentException("Duplicate variable: " + NAMESPACE + "." + definition.name);
        }
        Map<String, Entry> rebuilt = new LinkedHashMap<>();
        for (Map.Entry<String, Entry> entry : entries.entrySet()) {
            if (entry.getKey().equals(oldName)) {
                rebuilt.put(definition.name, new Entry(definition, existing.bindingId));
            } else {
                rebuilt.put(entry.getKey(), entry.getValue());
            }
        }
        entries.clear();
        entries.putAll(rebuilt);
    }

    @Override
    public void remove(String name) {
        if (entries.remove(name) == null) {
            throw new IllegalArgumentException("Unknown variable: " + NAMESPACE + "." + name);
        }
    }

    private Entry requireEntry(String name) {
        Entry entry = entries.get(name);
        if (entry == null) {
            throw new IllegalArgumentException("Unknown variable: " + NAMESPACE + "." + name);
        }
        return entry;
    }
}

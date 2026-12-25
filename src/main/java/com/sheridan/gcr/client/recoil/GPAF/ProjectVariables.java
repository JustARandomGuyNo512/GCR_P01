package com.sheridan.gcr.client.recoil.GPAF;

import com.sheridan.gcr.client.recoil.GPAF.variables.InlineVariableProvider;
import com.sheridan.gcr.client.recoil.GPAF.variables.ParamVariableProvider;
import com.sheridan.gcr.client.recoil.GPAF.variables.VariableDefinition;
import com.sheridan.gcr.client.recoil.GPAF.variables.VariableRegistry;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

record ProjectVariables(List<VariableDefinition> inline, List<ParamVariableProvider.Entry> params,
                        Map<String, Double> data) {
    static final ProjectVariables EMPTY = new ProjectVariables(List.of(), List.of(), Map.of());
    static final String PARAM_NAMESPACE = ParamVariableProvider.NAMESPACE;
    static final String DATA_NAMESPACE = "Data";

    ProjectVariables {
        inline = inline == null ? List.of() : List.copyOf(inline);
        params = params == null ? List.of() : List.copyOf(params);
        data = data == null ? Map.of() : Map.copyOf(data);
        // Validate authored definitions even when loading a project without the registered bindings.
        new InlineVariableProvider(inline);
        new ParamVariableProvider(params, List.of());
    }

    VariableRegistry registry() {
        var registry = new VariableRegistry();
        RecoilVariableProviders.addProgrammaticProviders(registry);
        registry.register(new InlineVariableProvider(inline));
        registry.register(new ParamVariableProvider(params, RecoilVariableProviders.paramBindings()));
        var entries = RecoilShot.PARAMETERS.stream().map(parameter -> {
            double value = data.getOrDefault(parameter.name(), parameter.defaultValue());
            var definition = new VariableDefinition(parameter.name(), parameter.description(), value,
                    parameter.minValue(), parameter.maxValue(), parameter.source());
            return new ParamVariableProvider.Entry(definition, null);
        }).toList();
        registry.register(new ParamVariableProvider(DATA_NAMESPACE, entries, List.of()));
        return registry;
    }

    ProjectVariables withData(String name, Double value) {
        var updated = new LinkedHashMap<>(data);
        if (value == null) {
            updated.remove(name);
        } else {
            updated.put(name, value);
        }
        return new ProjectVariables(inline, params, updated);
    }

    ProjectVariables withVariable(String namespace, String oldName, VariableDefinition definition) {
        return switch (namespace) {
            case InlineVariableProvider.NAMESPACE -> new ProjectVariables(
                    update(inline, oldName, definition, VariableDefinition::name), params, data);
            case PARAM_NAMESPACE -> {
                String legacyBinding = params.stream().filter(entry -> entry.definition().name().equals(oldName))
                        .findFirst().map(ParamVariableProvider.Entry::bindingId).orElse(null);
                var entry = new ParamVariableProvider.Entry(definition, legacyBinding);
                yield new ProjectVariables(inline, update(params, oldName, entry, p -> p.definition().name()), data);
            }
            default -> throw new IllegalArgumentException("Namespace is read-only: " + namespace);
        };
    }

    ProjectVariables withoutVariable(String namespace, String name) {
        return switch (namespace) {
            case InlineVariableProvider.NAMESPACE -> new ProjectVariables(
                    update(inline, name, null, VariableDefinition::name), params, data);
            case PARAM_NAMESPACE -> new ProjectVariables(
                    inline, update(params, name, null, p -> p.definition().name()), data);
            default -> throw new IllegalArgumentException("Namespace is read-only: " + namespace);
        };
    }

    private static <T> List<T> update(List<T> current, String name, T replacement, Function<T, String> getName) {
        var updated = new ArrayList<>(current);
        if (name == null) {
            updated.add(replacement);
            return updated;
        }
        for (int i = 0; i < updated.size(); i++) {
            if (getName.apply(updated.get(i)).equals(name)) {
                if (replacement == null) {
                    updated.remove(i);
                } else {
                    updated.set(i, replacement);
                }
                return updated;
            }
        }
        throw new IllegalArgumentException("Unknown variable: " + name);
    }
}

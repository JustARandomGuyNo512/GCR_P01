package com.sheridan.gcr.client.recoil.GPAF;

import com.sheridan.gcr.client.recoil.GPAF.variables.InlineVariableProvider;
import com.sheridan.gcr.client.recoil.GPAF.variables.ParamVariableProvider;
import com.sheridan.gcr.client.recoil.GPAF.variables.ProgrammaticVariableProvider;
import com.sheridan.gcr.client.recoil.GPAF.variables.VariableDefinition;
import com.sheridan.gcr.client.recoil.GPAF.variables.VariableProvider;
import com.sheridan.gcr.client.recoil.GPAF.variables.VariableRegistry;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Registration entry point for integrations that supply variables to the GPAF editor. */
public final class RecoilVariableProviders {
    private static final VariableRegistry PROGRAMMATIC = new VariableRegistry();
    private static final Map<String, ParamVariableProvider.Binding> PARAM_BINDINGS = new LinkedHashMap<>();

    static {
        register(new ProgrammaticVariableProvider("DEMO", List.of(
                new ProgrammaticVariableProvider.Binding(
                        new VariableDefinition("clockPhase", "Phase of a ten-second clock cycle.", 0.0, 0.0, 1.0,
                                VariableDefinition.Source.PROGRAMMATIC),
                        () -> Math.floorMod(System.currentTimeMillis(), 10_000L) / 10_000.0,
                        "Math.floorMod(System.currentTimeMillis(), 10_000L) / 10_000.0"),
                new ProgrammaticVariableProvider.Binding(
                        new VariableDefinition("pi", "Circle constant.", Math.PI, null, null,
                                VariableDefinition.Source.PROGRAMMATIC),
                        () -> Math.PI,
                        "Math.PI"))));
        registerParamBinding(new ParamVariableProvider.Binding("demoScale", "Read the scale from demo data.",
                "data.getScale()"));
        registerParamBinding(new ParamVariableProvider.Binding("demoOffset", "Read the offset from demo data.",
                "data.getOffset()"));
    }

    private RecoilVariableProviders() {}

    /** Register during editor setup. The provider owns preview values and its Java expressions. */
    public static synchronized void register(VariableProvider provider) {
        String namespace = provider.namespace();
        if (InlineVariableProvider.NAMESPACE.equals(namespace) || ParamVariableProvider.NAMESPACE.equals(namespace)) {
            throw new IllegalArgumentException("Reserved variable namespace: " + namespace);
        }
        PROGRAMMATIC.register(provider);
    }

    /** Registers a data reader for existing projects that reference its binding ID. */
    public static synchronized void registerParamBinding(ParamVariableProvider.Binding binding) {
        if (PARAM_BINDINGS.putIfAbsent(binding.id(), binding) != null) {
            throw new IllegalArgumentException("Duplicate parameter binding: " + binding.id());
        }
    }

    static synchronized List<ParamVariableProvider.Binding> paramBindings() {
        return List.copyOf(PARAM_BINDINGS.values());
    }

    static synchronized void addProgrammaticProviders(VariableRegistry registry) {
        for (String namespace : PROGRAMMATIC.namespaces()) {
            registry.register(PROGRAMMATIC.provider(namespace));
        }
    }
}

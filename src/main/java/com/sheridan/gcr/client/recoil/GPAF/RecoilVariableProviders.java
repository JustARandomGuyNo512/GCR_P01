package com.sheridan.gcr.client.recoil.GPAF;

import com.sheridan.gcr.Client;
import com.sheridan.gcr.client.recoil.GPAF.variables.VariableDefinition;
import com.sheridan.gcr.client.recoil.GPAF.variables.VariableProvider;
import com.sheridan.gcr.client.recoil.GPAF.variables.VariableRegistry;
import com.sheridan.gcr.client.recoil.GPAF.variables.impl.DataVariableProvider;
import com.sheridan.gcr.client.recoil.GPAF.variables.impl.GCRVariableProvider;
import com.sheridan.gcr.client.recoil.GPAF.variables.impl.InlineVariableProvider;
import com.sheridan.gcr.client.recoil.GPAF.variables.impl.ParamVariableProvider;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Registration, lookup, and lifecycle hook dispatch entry point for all variable pools.
 */
@OnlyIn(Dist.CLIENT)
public final class RecoilVariableProviders {
    private static final Map<String, VariableProvider> PROVIDERS = new LinkedHashMap<>();

    static {
        register(GCRVariableProvider.INSTANCE);
        register(InlineVariableProvider.INSTANCE);
        register(ParamVariableProvider.INSTANCE);
        register(DataVariableProvider.INSTANCE);
    }

    private RecoilVariableProviders() {}

    /** Registers a standalone variable pool singleton. */
    public static synchronized void register(VariableProvider provider) {
        String namespace = provider.namespace();
        VariableDefinition.requireIdentifier(namespace, "Namespace");
        if (PROVIDERS.containsKey(namespace)) {
            throw new IllegalArgumentException("Variable namespace already registered: " + namespace);
        }
        PROVIDERS.put(namespace, provider);
    }

    public static synchronized VariableProvider get(String namespace) {
        return PROVIDERS.get(namespace);
    }

    public static synchronized List<VariableProvider> all() {
        return Collections.unmodifiableList(new ArrayList<>(PROVIDERS.values()));
    }

    /** Returns a VariableRegistry directly referencing all registered singleton pools. */
    public static synchronized VariableRegistry registry() {
        VariableRegistry registry = new VariableRegistry();
        for (VariableProvider provider : PROVIDERS.values()) {
            registry.register(provider);
        }
        return registry;
    }

    public static void onShoot() {
        onShoot(System.nanoTime(), Client.WEAPON_STATUS.getFireIntervalNanos() * 1e-9);
    }

    public static void onShoot(long nowNanos, double intervalSeconds) {
        for (VariableProvider provider : all()) {
            provider.onShoot(nowNanos, intervalSeconds);
        }
    }

    public static void onGunEquip() {
        for (VariableProvider provider : all()) {
            provider.onGunEquip();
        }
    }

    public static void update(double deltaSeconds) {
        for (VariableProvider provider : all()) {
            provider.update(deltaSeconds);
        }
    }

    public static void applyDataConfig(Map<String, Double> data) {
        for (VariableProvider provider : all()) {
            provider.applyDataConfig(data);
        }
    }

    public static void applyDataConfig(VariableRegistry registry) {
        if (registry == null || !registry.namespaces().contains(DataVariableProvider.NAMESPACE)) {
            resetDataConfig();
            return;
        }
        Map<String, Double> data = new LinkedHashMap<>();
        for (VariableDefinition def : registry.variables(DataVariableProvider.NAMESPACE)) {
            data.put(def.name, registry.get(DataVariableProvider.NAMESPACE, def.name));
        }
        applyDataConfig(data);
    }

    public static void resetDataConfig() {
        for (VariableProvider provider : all()) {
            provider.resetDataConfig();
        }
    }

    /** Resets project-owned variable pools (CONST, PARAM, Data) to empty/default state. */
    public static void resetProjectPools() {
        InlineVariableProvider.INSTANCE.clear();
        ParamVariableProvider.INSTANCE.clear();
        resetDataConfig();
    }
}

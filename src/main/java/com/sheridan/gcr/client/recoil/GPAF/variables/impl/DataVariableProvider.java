package com.sheridan.gcr.client.recoil.GPAF.variables.impl;

import com.sheridan.gcr.client.recoil.GPAF.variables.VariableDefinition;
import com.sheridan.gcr.client.recoil.GPAF.variables.VariableEntry;
import com.sheridan.gcr.client.recoil.GPAF.variables.VariableProvider;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Built-in Data variable pool (singleton) for noise frequency and recoil heat tuning parameters.
 */
public final class DataVariableProvider implements VariableProvider {
    public static final String NAMESPACE = "DATA";

    public static final VariableDefinition X1HZ = param("X1HZ", 2.0, "noiseRandX1 frequency (Hz)");
    public static final VariableDefinition Y1HZ = param("Y1HZ", 2.0, "noiseRandY1 frequency (Hz)");
    public static final VariableDefinition X2HZ = param("X2HZ", 5.0, "noiseRandX2 frequency (Hz)");
    public static final VariableDefinition Y2HZ = param("Y2HZ", 5.0, "noiseRandY2 frequency (Hz)");
    public static final VariableDefinition RAND_HEAT_INC = param("randHeatInc", 0.1, "Heat added per shot");
    public static final VariableDefinition RAND_HEAT_DEC = param("randHeatDec", 0.15, "Heat lost per second");

    public static final List<VariableDefinition> PARAMETERS = Collections.unmodifiableList(List.of(
            X1HZ, Y1HZ, X2HZ, Y2HZ, RAND_HEAT_INC, RAND_HEAT_DEC
    ));

    // Must be initialized after PARAMETERS.
    public static final DataVariableProvider INSTANCE = new DataVariableProvider();

    private final Map<String, VariableEntry> vars = new LinkedHashMap<>();

    public final VariableEntry x1Hz;
    public final VariableEntry y1Hz;
    public final VariableEntry x2Hz;
    public final VariableEntry y2Hz;
    public final VariableEntry randHeatInc;
    public final VariableEntry randHeatDec;

    private DataVariableProvider() {
        x1Hz = add(X1HZ);
        y1Hz = add(Y1HZ);
        x2Hz = add(X2HZ);
        y2Hz = add(Y2HZ);
        randHeatInc = add(RAND_HEAT_INC);
        randHeatDec = add(RAND_HEAT_DEC);
    }

    private VariableEntry add(VariableDefinition def) {
        VariableEntry entry = new VariableEntry(def, "data.get(\"" + def.name + "\")");
        vars.put(def.name, entry);
        return entry;
    }

    private static VariableDefinition param(String name, double value, String description) {
        return new VariableDefinition(name, description + ". Default: " + value + ".", value,
                0.0, null, VariableDefinition.Source.PARAM);
    }

    @Override
    public void applyDataConfig(Map<String, Double> data) {
        if (data == null || data.isEmpty()) {
            resetDataConfig();
            return;
        }
        x1Hz.value = sanitize(data.get(X1HZ.name), X1HZ);
        y1Hz.value = sanitize(data.get(Y1HZ.name), Y1HZ);
        x2Hz.value = sanitize(data.get(X2HZ.name), X2HZ);
        y2Hz.value = sanitize(data.get(Y2HZ.name), Y2HZ);
        randHeatInc.value = sanitize(data.get(RAND_HEAT_INC.name), RAND_HEAT_INC);
        randHeatDec.value = sanitize(data.get(RAND_HEAT_DEC.name), RAND_HEAT_DEC);
    }

    @Override
    public void resetDataConfig() {
        x1Hz.value = X1HZ.defaultValue;
        y1Hz.value = Y1HZ.defaultValue;
        x2Hz.value = X2HZ.defaultValue;
        y2Hz.value = Y2HZ.defaultValue;
        randHeatInc.value = RAND_HEAT_INC.defaultValue;
        randHeatDec.value = RAND_HEAT_DEC.defaultValue;
    }

    public void set(String name, double value) {
        VariableEntry entry = vars.get(name);
        if (entry == null) {
            throw new IllegalArgumentException("Unknown variable: " + NAMESPACE + "." + name);
        }
        if (!Double.isFinite(value) || value < 0.0) {
            throw new IllegalArgumentException(name + " must be a non-negative finite number");
        }
        entry.value = value;
    }

    public void reset(String name) {
        VariableEntry entry = vars.get(name);
        if (entry == null) {
            throw new IllegalArgumentException("Unknown variable: " + NAMESPACE + "." + name);
        }
        entry.value = entry.definition.defaultValue;
    }

    public Map<String, Double> toMap() {
        Map<String, Double> result = new LinkedHashMap<>();
        for (VariableEntry entry : vars.values()) {
            result.put(entry.definition.name, entry.value);
        }
        return Collections.unmodifiableMap(result);
    }

    public Map<String, Double> nonDefaultMap() {
        Map<String, Double> result = new LinkedHashMap<>();
        for (VariableEntry entry : vars.values()) {
            if (Double.compare(entry.value, entry.definition.defaultValue) != 0) {
                result.put(entry.definition.name, entry.value);
            }
        }
        return Collections.unmodifiableMap(result);
    }

    private static double sanitize(Double value, VariableDefinition def) {
        return value != null && Double.isFinite(value) && value >= 0.0 ? value : def.defaultValue;
    }

    @Override
    public String namespace() {
        return NAMESPACE;
    }

    @Override
    public List<VariableDefinition> variables() {
        List<VariableDefinition> list = new ArrayList<>(vars.size());
        for (VariableEntry entry : vars.values()) {
            VariableDefinition base = entry.definition;
            list.add(new VariableDefinition(base.name, base.description, entry.value,
                    base.minValue, base.maxValue, base.source));
        }
        return Collections.unmodifiableList(list);
    }

    @Override
    public double get(String name) {
        VariableEntry entry = vars.get(name);
        if (entry == null) {
            throw new IllegalArgumentException("Unknown variable: " + NAMESPACE + "." + name);
        }
        return entry.value;
    }

    @Override
    public String transform(String name) {
        VariableEntry entry = vars.get(name);
        if (entry == null) {
            throw new IllegalArgumentException("Unknown variable: " + NAMESPACE + "." + name);
        }
        return entry.javaExpr;
    }

    @Override
    public boolean canAddCustomVariable() {
        return false;
    }
}

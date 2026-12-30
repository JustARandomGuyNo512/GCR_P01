package com.sheridan.gcr.client.recoil.GPAF.variables;

/**
 * Simple mutable variable holder for programmatic variable pools.
 */
public class VariableEntry {
    public final VariableDefinition definition;
    public final String javaExpr;
    public volatile double value;

    public VariableEntry(VariableDefinition definition, String javaExpr) {
        this.definition = definition;
        this.javaExpr = javaExpr;
        this.value = definition.defaultValue;
    }

    public VariableEntry(String name, String description, double defaultValue,
                         Double minValue, Double maxValue, String javaExpr) {
        this(new VariableDefinition(name, description, defaultValue, minValue, maxValue,
                VariableDefinition.Source.PROGRAMMATIC), javaExpr);
    }
}

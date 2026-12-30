package com.sheridan.gcr.client.recoil.GPAF.variables;

import java.util.Objects;
import java.util.regex.Pattern;

public class VariableDefinition {
    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

    public enum Source { PROGRAMMATIC, INLINE, PARAM }

    public enum Type { DOUBLE }

    public final String name;
    public final String description;
    public final double defaultValue;
    public final Double minValue;
    public final Double maxValue;
    public final Source source;

    public VariableDefinition(String name, String description, double defaultValue,
                              Double minValue, Double maxValue, Source source) {
        requireIdentifier(name, "Variable name");
        Objects.requireNonNull(description, "description");
        Objects.requireNonNull(source, "source");
        if ((minValue != null && !Double.isFinite(minValue)) || (maxValue != null && !Double.isFinite(maxValue))) {
            throw new IllegalArgumentException(name + " requires finite bounds");
        }
        if (minValue != null && maxValue != null && minValue > maxValue) {
            throw new IllegalArgumentException(name + " requires a minimum no greater than its maximum");
        }
        requireValue(defaultValue, minValue, maxValue, "Default value of " + name);
        this.name = name;
        this.description = description;
        this.defaultValue = defaultValue;
        this.minValue = minValue;
        this.maxValue = maxValue;
        this.source = source;
    }

    public String name() {
        return name;
    }

    public String description() {
        return description;
    }

    public double defaultValue() {
        return defaultValue;
    }

    public Double minValue() {
        return minValue;
    }

    public Double maxValue() {
        return maxValue;
    }

    public Source source() {
        return source;
    }

    public Type type() {
        return Type.DOUBLE;
    }

    public static void requireIdentifier(String value, String label) {
        if (value == null || !IDENTIFIER.matcher(value).matches()) {
            throw new IllegalArgumentException(label
                    + " must be an identifier using ASCII letters, digits and underscores: " + value);
        }
    }

    String valueProblem(double value) {
        return valueProblem(value, minValue, maxValue);
    }

    static void requireValue(double value, Double minValue, Double maxValue, String label) {
        String problem = valueProblem(value, minValue, maxValue);
        if (problem != null) {
            throw new IllegalArgumentException(label + " " + problem);
        }
    }

    private static String valueProblem(double value, Double minValue, Double maxValue) {
        if (!Double.isFinite(value)) {
            return "must be finite";
        }
        if (minValue != null && value < minValue) {
            return "must be at least " + minValue;
        }
        if (maxValue != null && value > maxValue) {
            return "must be at most " + maxValue;
        }
        return null;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof VariableDefinition that)) {
            return false;
        }
        return Double.compare(defaultValue, that.defaultValue) == 0
                && Objects.equals(name, that.name)
                && Objects.equals(description, that.description)
                && Objects.equals(minValue, that.minValue)
                && Objects.equals(maxValue, that.maxValue)
                && source == that.source;
    }

    @Override
    public int hashCode() {
        return Objects.hash(name, description, defaultValue, minValue, maxValue, source);
    }
}

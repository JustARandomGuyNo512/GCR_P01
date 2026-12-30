package com.sheridan.gcr.client.recoil.GPAF.variables;

import java.util.List;
import java.util.Map;

/** Supplies preview values, Java expressions, and lifecycle hooks for numeric variables in one namespace. */
public interface VariableProvider {
    String namespace();

    /** Declares the variables available in this pool. */
    List<VariableDefinition> variables();

    /** Reads the current preview value. */
    double get(String name);

    /** Returns a numeric Java expression for the exported source. */
    String transform(String name);

    default boolean canAddCustomVariable() {
        return this instanceof MutableVariableProvider;
    }

    /** Called when a shot is fired to refresh per-shot variables. */
    default void onShoot(long nowNanos, double intervalSeconds) {}

    /** Called when a weapon is equipped/switched to reset transient variables. */
    default void onGunEquip() {}

    /** Called periodically to update time-dependent variables (e.g. heat cooling). */
    default void update(double deltaSeconds) {}

    /** Applies preset Data configuration (e.g. noise frequencies, heat rates). */
    default void applyDataConfig(Map<String, Double> data) {}

    /** Resets preset Data configuration back to defaults. */
    default void resetDataConfig() {}
}

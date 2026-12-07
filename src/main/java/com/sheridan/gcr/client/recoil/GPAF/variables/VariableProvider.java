package com.sheridan.gcr.client.recoil.GPAF.variables;

import java.util.List;

/** Supplies preview values and Java source for numeric variables in one namespace. */
public interface VariableProvider {
    String namespace();

    /** Declares the variables available for the lifetime of this registration. */
    List<VariableDefinition> variables();

    /** Reads the current preview value. */
    double get(String name);

    /** Returns a numeric Java expression for the target source. */
    String transform(String name);

    default boolean canAddCustomVariable() {
        return false;
    }
}

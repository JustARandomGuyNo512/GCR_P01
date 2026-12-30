package com.sheridan.gcr.client.recoil.GPAF.variables;

/**
 * Extended interface for variable pools that allow users to add, update, and remove custom variables.
 */
public interface MutableVariableProvider extends VariableProvider {
    void add(VariableDefinition definition);

    void update(String oldName, VariableDefinition definition);

    void remove(String name);

    @Override
    default boolean canAddCustomVariable() {
        return true;
    }
}

package com.sheridan.gcr.client.recoil.GPAF.alias;

import java.util.regex.Pattern;

public record AliasDefinition(String name, String namespace, String variableName) {
    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

    public AliasDefinition {
        requireIdentifier(name, "Alias name");
        requireIdentifier(namespace, "Target namespace");
        requireIdentifier(variableName, "Target variable name");
    }

    private static void requireIdentifier(String value, String label) {
        if (value == null || !IDENTIFIER.matcher(value).matches()) {
            throw new IllegalArgumentException(label
                    + " must be an identifier using ASCII letters, digits and underscores: " + value);
        }
    }
}

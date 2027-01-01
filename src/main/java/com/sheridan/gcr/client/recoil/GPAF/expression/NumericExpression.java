package com.sheridan.gcr.client.recoil.GPAF.expression;

import com.sheridan.gcr.client.recoil.GPAF.alias.AliasDefinition;
import com.sheridan.gcr.client.recoil.GPAF.alias.AliasResolver;
import com.sheridan.gcr.client.recoil.GPAF.alias.AliasScope;
import com.sheridan.gcr.client.recoil.GPAF.alias.CompoundVariable;
import com.sheridan.gcr.client.recoil.GPAF.variables.VariableRegistry;
import net.minecraft.util.Mth;
import net.objecthunter.exp4j.Expression;
import net.objecthunter.exp4j.ExpressionBuilder;
import net.objecthunter.exp4j.function.Function;
import net.objecthunter.exp4j.function.Functions;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.ToDoubleFunction;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

public final class NumericExpression {
    public sealed interface Reference permits Reference.Variable, Reference.Compound {
        String label();

        record Variable(String label, String namespace, String variableName) implements Reference {}

        record Compound(String name) implements Reference {
            @Override
            public String label() {
                return name;
            }
        }
    }

    private static final Pattern TOKEN = Pattern.compile(
            "\\s+|(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)(?:[eE][+-]?[0-9]+)?"
                    + "|[A-Za-z_][A-Za-z_0-9]*(?:\\.[A-Za-z_][A-Za-z_0-9]*)?|[πφ]|[-+*/%^(),]");
    private static final Set<String> CONSTANTS = Set.of("pi", "e", "π", "φ");
    private static final List<Function> CUSTOM_FUNCTIONS = List.of(
            function("max", 2, args -> Math.max(args[0], args[1])),
            function("min", 2, args -> Math.min(args[0], args[1])),
            function("clamp", 3, args -> Mth.clamp(args[0], args[1], args[2])),
            function("lerp", 3, args -> Mth.lerp(args[0], args[1], args[2])),
            function("exp", 1, args -> Math.exp(args[0])),
            function("ln", 1, args -> Math.log(args[0]))
    );
    private static final Set<String> CUSTOM_FUNCTION_NAMES = CUSTOM_FUNCTIONS.stream()
            .map(Function::getName)
            .collect(Collectors.toUnmodifiableSet());

    private final List<String> fragments;
    private final List<Reference> references;
    private final double constant;

    private NumericExpression(List<String> fragments, List<Reference> references, double constant) {
        this.fragments = fragments;
        this.references = references;
        this.constant = constant;
    }

    public static NumericExpression compile(String source, AliasResolver aliases) {
        return compileInternal(source, (token, offset) -> {
            if (token.indexOf('.') >= 0) {
                throw new IllegalArgumentException("Unknown alias " + token + " at position " + (offset + 1));
            }
            AliasDefinition alias;
            try {
                alias = aliases.find(token);
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException(e.getMessage() + " at position " + (offset + 1), e);
            }
            if (alias != null) {
                return new Reference.Variable(alias.name(), alias.namespace(), alias.variableName());
            }
            CompoundVariable compound = aliases.findCompound(token);
            if (compound != null) {
                return new Reference.Compound(compound.name());
            }
            if (CONSTANTS.contains(token)) {
                return null;
            }
            throw new IllegalArgumentException("Unknown alias " + token + " at position " + (offset + 1));
        });
    }

    public static NumericExpression compileCompound(String source, VariableRegistry registry,
                                                    AliasScope globalAliases, Map<String, Integer> compoundOrders,
                                                    int currentOrder) {
        return compileInternal(source, (token, offset) -> {
            int dot = token.indexOf('.');
            if (dot >= 0) {
                String namespace = token.substring(0, dot);
                String variableName = token.substring(dot + 1);
                if (!registry.namespaces().contains(namespace)) {
                    throw new IllegalArgumentException("Unknown namespace " + namespace + " at position " + (offset + 1));
                }
                if (!registry.contains(namespace, variableName)) {
                    throw new IllegalArgumentException("Unknown variable " + token + " at position " + (offset + 1));
                }
                return new Reference.Variable(token, namespace, variableName);
            }
            if (compoundOrders != null && compoundOrders.containsKey(token)) {
                int targetOrder = compoundOrders.get(token);
                if (targetOrder < currentOrder) {
                    return new Reference.Compound(token);
                }
                throw new IllegalArgumentException("Compound variable " + token + " (order " + targetOrder
                        + ") must have a smaller order than " + currentOrder + " at position " + (offset + 1));
            }
            AliasDefinition alias = globalAliases.find(token);
            if (alias != null) {
                if (!registry.contains(alias.namespace(), alias.variableName())) {
                    throw new IllegalArgumentException("Alias " + token + " targets an unknown variable: "
                            + alias.namespace() + "." + alias.variableName() + " at position " + (offset + 1));
                }
                return new Reference.Variable(alias.name(), alias.namespace(), alias.variableName());
            }
            if (CONSTANTS.contains(token)) {
                return null;
            }
            throw new IllegalArgumentException("Unknown global alias " + token + " at position " + (offset + 1));
        });
    }

    @FunctionalInterface
    private interface IdentifierResolver {
        Reference resolve(String token, int offset);
    }

    private static NumericExpression compileInternal(String source, IdentifierResolver resolver) {
        if (source == null || source.isBlank()) {
            throw new IllegalArgumentException("Enter a numeric expression");
        }
        var tokens = TOKEN.matcher(source);
        var fragments = new ArrayList<String>();
        var references = new ArrayList<Reference>();
        int literalStart = 0;
        for (int offset = 0; offset < source.length(); offset = tokens.end()) {
            if (!tokens.region(offset, source.length()).lookingAt()) {
                throw new IllegalArgumentException("Unexpected character at position " + (offset + 1));
            }
            String token = tokens.group();
            char first = token.charAt(0);
            if (!Character.isLetter(first) && first != '_') {
                continue;
            }
            int next = tokens.end();
            while (next < source.length() && Character.isWhitespace(source.charAt(next))) {
                next++;
            }
            if (next < source.length() && source.charAt(next) == '(') {
                if (token.indexOf('.') >= 0 || !isSupportedFunction(token)) {
                    throw new IllegalArgumentException("Unknown function " + token + " at position " + (offset + 1));
                }
            } else {
                Reference reference = resolver.resolve(token, offset);
                if (reference == null) {
                    continue;
                }
                references.add(reference);
                fragments.add(source.substring(literalStart, offset));
                literalStart = tokens.end();
            }
        }
        if (references.isEmpty()) {
            return new NumericExpression(List.of(), List.of(), evaluateFinite(build(source)));
        }
        fragments.add(source.substring(literalStart));
        var expression = new NumericExpression(List.copyOf(fragments), List.copyOf(references), 0d);
        var validation = build(expression.substitute(ref -> 1d)).validate();
        if (!validation.isValid()) {
            throw new IllegalArgumentException(String.join(", ", validation.getErrors()));
        }
        return expression;
    }

    public boolean isConstant() {
        return references.isEmpty();
    }

    public List<Reference> references() {
        return references;
    }

    public double evaluate(ToDoubleFunction<Reference> values) {
        return isConstant() ? constant : evaluateFinite(build(substitute(values)));
    }

    private String substitute(ToDoubleFunction<Reference> values) {
        var result = new StringBuilder(fragments.getFirst());
        for (int i = 0; i < references.size(); i++) {
            Reference ref = references.get(i);
            double value = values.applyAsDouble(ref);
            if (!Double.isFinite(value)) {
                throw new IllegalArgumentException("Non-finite value for " + ref.label());
            }
            result.append('(').append(value).append(')').append(fragments.get(i + 1));
        }
        return result.toString();
    }

    private static boolean isSupportedFunction(String name) {
        return CUSTOM_FUNCTION_NAMES.contains(name) || Functions.getBuiltinFunction(name) != null;
    }

    private static Function function(String name, int arity, ToDoubleFunction<double[]> body) {
        return new Function(name, arity) {
            @Override
            public double apply(double... args) {
                return body.applyAsDouble(args);
            }
        };
    }

    private static Expression build(String source) {
        return new ExpressionBuilder(source)
                .implicitMultiplication(false)
                .functions(CUSTOM_FUNCTIONS)
                .build();
    }

    private static double evaluateFinite(Expression expression) {
        double value = expression.evaluate();
        if (!Double.isFinite(value)) {
            throw new IllegalArgumentException("Expression result must be finite");
        }
        return value;
    }
}

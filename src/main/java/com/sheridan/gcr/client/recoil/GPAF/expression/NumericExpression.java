package com.sheridan.gcr.client.recoil.GPAF.expression;

import com.sheridan.gcr.client.recoil.GPAF.alias.AliasDefinition;
import com.sheridan.gcr.client.recoil.GPAF.alias.AliasResolver;
import net.minecraft.util.Mth;
import net.objecthunter.exp4j.Expression;
import net.objecthunter.exp4j.ExpressionBuilder;
import net.objecthunter.exp4j.function.Function;
import net.objecthunter.exp4j.function.Functions;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.ToDoubleFunction;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

public final class NumericExpression {
    private static final Pattern TOKEN = Pattern.compile(
            "\\s+|(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)(?:[eE][+-]?[0-9]+)?"
                    + "|[A-Za-z_][A-Za-z_0-9]*|[πφ]|[-+*/%^(),]");
    private static final Set<String> CONSTANTS = Set.of("pi", "e", "π", "φ");
    private static final List<Function> CUSTOM_FUNCTIONS = List.of(
            function("max", 2, args -> Math.max(args[0], args[1])),
            function("min", 2, args -> Math.min(args[0], args[1])),
            function("clamp", 3, args -> Mth.clamp(args[0], args[1], args[2])),
            function("lerp", 3, args -> Mth.lerp(args[0], args[1], args[2])),
            function("exp", 1, args -> Math.exp(args[0]))
    );
    private static final Set<String> CUSTOM_FUNCTION_NAMES = CUSTOM_FUNCTIONS.stream()
            .map(Function::getName)
            .collect(Collectors.toUnmodifiableSet());

    private final List<String> fragments;
    private final List<AliasDefinition> references;
    private final double constant;

    private NumericExpression(List<String> fragments, List<AliasDefinition> references, double constant) {
        this.fragments = fragments;
        this.references = references;
        this.constant = constant;
    }

    public static NumericExpression compile(String source, AliasResolver aliases) {
        if (source.isBlank()) {
            throw new IllegalArgumentException("Enter a numeric expression");
        }
        var tokens = TOKEN.matcher(source);
        var fragments = new ArrayList<String>();
        var references = new ArrayList<AliasDefinition>();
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
                if (!isSupportedFunction(token)) {
                    throw new IllegalArgumentException("Unknown function " + token + " at position " + (offset + 1));
                }
            } else {
                AliasDefinition reference;
                try {
                    reference = aliases.find(token);
                } catch (IllegalArgumentException e) {
                    throw new IllegalArgumentException(e.getMessage() + " at position " + (offset + 1), e);
                }
                if (reference == null) {
                    if (CONSTANTS.contains(token)) {
                        continue;
                    }
                    throw new IllegalArgumentException("Unknown alias " + token + " at position " + (offset + 1));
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
        var validation = build(expression.substitute(alias -> 1d)).validate();
        if (!validation.isValid()) {
            throw new IllegalArgumentException(String.join(", ", validation.getErrors()));
        }
        return expression;
    }

    public boolean isConstant() {
        return references.isEmpty();
    }

    public double evaluate(ToDoubleFunction<AliasDefinition> values) {
        return isConstant() ? constant : evaluateFinite(build(substitute(values)));
    }

    private String substitute(ToDoubleFunction<AliasDefinition> values) {
        var result = new StringBuilder(fragments.getFirst());
        for (int i = 0; i < references.size(); i++) {
            double value = values.applyAsDouble(references.get(i));
            if (!Double.isFinite(value)) {
                throw new IllegalArgumentException("Non-finite value for " + references.get(i).name());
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

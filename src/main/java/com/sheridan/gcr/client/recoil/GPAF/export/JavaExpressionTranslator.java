package com.sheridan.gcr.client.recoil.GPAF.export;

import com.sheridan.gcr.client.recoil.GPAF.alias.AliasDefinition;
import com.sheridan.gcr.client.recoil.GPAF.alias.AliasResolver;
import com.sheridan.gcr.client.recoil.GPAF.alias.AliasScope;
import com.sheridan.gcr.client.recoil.GPAF.alias.CompoundVariable;
import com.sheridan.gcr.client.recoil.GPAF.variables.VariableRegistry;
import com.sheridan.gcr.client.recoil.GPAF.variables.impl.InlineVariableProvider;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * Translates GPAF math expressions (exp4j syntax) into clean, standalone Java numeric expressions.
 */
@OnlyIn(Dist.CLIENT)
final class JavaExpressionTranslator {
    private static final Pattern TOKEN = Pattern.compile(
            "\\s+|(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)(?:[eE][+-]?[0-9]+)?"
                    + "|[A-Za-z_][A-Za-z_0-9]*(?:\\.[A-Za-z_][A-Za-z_0-9]*)?|[πφ]|[-+*/%^(),]");

    private static final Set<String> MATH_UNARY = Set.of(
            "abs", "acos", "asin", "atan", "cbrt", "ceil", "cos", "cosh",
            "exp", "expm1", "floor", "log", "log10", "log1p", "sin", "sinh",
            "sqrt", "tan", "tanh", "signum", "toRadians", "toDegrees"
    );

    private static final Set<String> MATH_BINARY = Set.of("max", "min", "pow");

    private JavaExpressionTranslator() {}

    record Result(String javaCode, boolean usesMth) {}

    static Result translate(String source, AliasResolver aliases, VariableRegistry registry,
                            Function<AliasDefinition, String> aliasVariableNamer,
                            Function<CompoundVariable, String> compoundVariableNamer) {
        if (source == null || source.isBlank()) {
            return new Result("1", false);
        }
        List<Token> tokens = tokenize(source);
        var parser = new Parser(tokens, registry, name -> {
            if (name.indexOf('.') >= 0) {
                return null;
            }
            AliasDefinition alias = aliases.find(name);
            if (alias != null) {
                if (InlineVariableProvider.NAMESPACE.equals(alias.namespace())) {
                    return formatInlineNumber(registry.get(alias.namespace(), alias.variableName()));
                }
                return new VarExpr(aliasVariableNamer.apply(alias));
            }
            CompoundVariable compound = aliases.findCompound(name);
            if (compound != null) {
                return new VarExpr(compoundVariableNamer.apply(compound));
            }
            return null;
        });
        Expr expr = parser.parseExpression();
        if (!parser.atEnd()) {
            throw new IllegalArgumentException("Unexpected token '" + parser.peek().text() + "' in expression: " + source);
        }
        return new Result(expr.emit(0, false), parser.usesMth);
    }

    static Result translateCompound(String source, AliasScope globalAliases, VariableRegistry registry,
                                    Map<String, CompoundVariable> compoundsByName, int currentOrder,
                                    Function<AliasDefinition, String> globalAliasNamer,
                                    BiFunction<String, String, String> directVariableNamer,
                                    Function<CompoundVariable, String> compoundVariableNamer) {
        if (source == null || source.isBlank()) {
            throw new IllegalArgumentException("Compound variable expression cannot be blank");
        }
        List<Token> tokens = tokenize(source);
        var parser = new Parser(tokens, registry, name -> {
            int dot = name.indexOf('.');
            if (dot >= 0) {
                String namespace = name.substring(0, dot);
                String variableName = name.substring(dot + 1);
                if (!registry.contains(namespace, variableName)) {
                    throw new IllegalArgumentException("Unknown variable: " + name);
                }
                if (InlineVariableProvider.NAMESPACE.equals(namespace)) {
                    return formatInlineNumber(registry.get(namespace, variableName));
                }
                return new VarExpr(directVariableNamer.apply(namespace, variableName));
            }
            CompoundVariable targetCompound = compoundsByName == null ? null : compoundsByName.get(name);
            if (targetCompound != null) {
                if (targetCompound.order() < currentOrder) {
                    return new VarExpr(compoundVariableNamer.apply(targetCompound));
                }
                throw new IllegalArgumentException("Compound variable " + name + " (order " + targetCompound.order()
                        + ") must have a smaller order than " + currentOrder);
            }
            AliasDefinition alias = globalAliases.find(name);
            if (alias != null) {
                if (!registry.contains(alias.namespace(), alias.variableName())) {
                    throw new IllegalArgumentException("Alias " + name + " targets an unknown variable: "
                            + alias.namespace() + "." + alias.variableName());
                }
                if (InlineVariableProvider.NAMESPACE.equals(alias.namespace())) {
                    return formatInlineNumber(registry.get(alias.namespace(), alias.variableName()));
                }
                return new VarExpr(globalAliasNamer.apply(alias));
            }
            return null;
        });
        Expr expr = parser.parseExpression();
        if (!parser.atEnd()) {
            throw new IllegalArgumentException("Unexpected token '" + parser.peek().text() + "' in expression: " + source);
        }
        return new Result(expr.emit(0, false), parser.usesMth);
    }

    private enum Kind { NUMBER, IDENT, OP, LPAREN, RPAREN, COMMA }
    private record Token(Kind kind, String text) {}

    private static List<Token> tokenize(String source) {
        var matcher = TOKEN.matcher(source);
        var tokens = new ArrayList<Token>();
        for (int offset = 0; offset < source.length(); offset = matcher.end()) {
            if (!matcher.region(offset, source.length()).lookingAt()) {
                throw new IllegalArgumentException("Unexpected character at position " + (offset + 1) + " in: " + source);
            }
            String text = matcher.group();
            char first = text.charAt(0);
            if (Character.isWhitespace(first)) {
                continue;
            }
            if ((first >= '0' && first <= '9') || first == '.') {
                tokens.add(new Token(Kind.NUMBER, text));
            } else if (Character.isLetter(first) || first == '_' || first == 'π' || first == 'φ') {
                tokens.add(new Token(Kind.IDENT, text));
            } else if (first == '(') {
                tokens.add(new Token(Kind.LPAREN, text));
            } else if (first == ')') {
                tokens.add(new Token(Kind.RPAREN, text));
            } else if (first == ',') {
                tokens.add(new Token(Kind.COMMA, text));
            } else {
                tokens.add(new Token(Kind.OP, text));
            }
        }
        return tokens;
    }

    private sealed interface Expr permits NumExpr, VarExpr, UnaryExpr, BinaryExpr, CallExpr {
        boolean isIntegral();
        String emit(int parentPrec, boolean isRightOfNonAssoc);
    }

    private record NumExpr(String literal, boolean integral, boolean negative) implements Expr {
        @Override
        public boolean isIntegral() {
            return integral;
        }

        @Override
        public String emit(int parentPrec, boolean isRightOfNonAssoc) {
            if (negative && (parentPrec >= 2 || isRightOfNonAssoc)) {
                return "(" + literal + ")";
            }
            return literal;
        }
    }

    private record VarExpr(String code) implements Expr {
        @Override
        public boolean isIntegral() {
            return false;
        }

        @Override
        public String emit(int parentPrec, boolean isRightOfNonAssoc) {
            return code;
        }
    }

    private record UnaryExpr(String op, Expr operand) implements Expr {
        @Override
        public boolean isIntegral() {
            return operand.isIntegral();
        }

        @Override
        public String emit(int parentPrec, boolean isRightOfNonAssoc) {
            String inner = operand.emit(3, true);
            String code = op.equals("+") ? inner : "-" + inner;
            return (parentPrec >= 2 || isRightOfNonAssoc) ? "(" + code + ")" : code;
        }
    }

    private record BinaryExpr(String op, Expr left, Expr right) implements Expr {
        @Override
        public boolean isIntegral() {
            return !op.equals("/") && left.isIntegral() && right.isIntegral();
        }

        @Override
        public String emit(int parentPrec, boolean isRightOfNonAssoc) {
            int prec = (op.equals("+") || op.equals("-")) ? 1 : 2;
            boolean nonAssoc = op.equals("-") || op.equals("/") || op.equals("%");
            String lhs = left.emit(prec, false);
            if (op.equals("/") && left.isIntegral() && right.isIntegral()) {
                lhs = left instanceof NumExpr ? lhs + ".0" : "((double) (" + lhs + "))";
            }
            String rhs = right.emit(prec, nonAssoc);
            String code = lhs + " " + op + " " + rhs;
            boolean needParens = prec < parentPrec || (prec == parentPrec && isRightOfNonAssoc);
            return needParens ? "(" + code + ")" : code;
        }
    }

    private record CallExpr(String code, int prec) implements Expr {
        @Override
        public boolean isIntegral() {
            return false;
        }

        @Override
        public String emit(int parentPrec, boolean isRightOfNonAssoc) {
            boolean needParens = prec < parentPrec || (prec == parentPrec && isRightOfNonAssoc);
            return needParens ? "(" + code + ")" : code;
        }
    }

    private static Expr formatInlineNumber(double value) {
        if (!Double.isFinite(value)) {
            throw new IllegalArgumentException("Inline variable value must be finite");
        }
        boolean negative = value < 0.0;
        if (value == Math.rint(value) && Math.abs(value) < 1e9) {
            long rounded = Math.round(value);
            return new NumExpr(Long.toString(rounded), true, negative);
        }
        return new NumExpr(Double.toString(value), false, negative);
    }

    private static final class Parser {
        private final List<Token> tokens;
        private final VariableRegistry registry;
        private final Function<String, Expr> identifierResolver;
        private int pos;
        boolean usesMth;

        Parser(List<Token> tokens, VariableRegistry registry, Function<String, Expr> identifierResolver) {
            this.tokens = tokens;
            this.registry = registry;
            this.identifierResolver = identifierResolver;
        }

        boolean atEnd() {
            return pos >= tokens.size();
        }

        Token peek() {
            return tokens.get(pos);
        }

        Token advance() {
            return tokens.get(pos++);
        }

        boolean matchOp(String op) {
            if (!atEnd() && peek().kind() == Kind.OP && peek().text().equals(op)) {
                pos++;
                return true;
            }
            return false;
        }

        Expr parseExpression() {
            return parseAdditive();
        }

        private Expr parseAdditive() {
            Expr left = parseMultiplicative();
            while (!atEnd() && peek().kind() == Kind.OP && (peek().text().equals("+") || peek().text().equals("-"))) {
                String op = advance().text();
                Expr right = parseMultiplicative();
                left = new BinaryExpr(op, left, right);
            }
            return left;
        }

        private Expr parseMultiplicative() {
            Expr left = parseUnary();
            while (!atEnd() && peek().kind() == Kind.OP
                    && (peek().text().equals("*") || peek().text().equals("/") || peek().text().equals("%"))) {
                String op = advance().text();
                Expr right = parseUnary();
                left = new BinaryExpr(op, left, right);
            }
            return left;
        }

        private Expr parseUnary() {
            if (matchOp("-")) {
                return new UnaryExpr("-", parseUnary());
            }
            if (matchOp("+")) {
                return parseUnary();
            }
            return parsePower();
        }

        private Expr parsePower() {
            Expr base = parsePrimary();
            if (matchOp("^")) {
                Expr exponent = parseUnary();
                return new CallExpr("Math.pow(" + base.emit(0, false) + ", " + exponent.emit(0, false) + ")", 4);
            }
            return base;
        }

        private Expr parsePrimary() {
            if (atEnd()) {
                throw new IllegalArgumentException("Unexpected end of expression");
            }
            Token token = advance();
            return switch (token.kind()) {
                case NUMBER -> parseNumber(token.text());
                case LPAREN -> {
                    Expr inner = parseExpression();
                    if (atEnd() || advance().kind() != Kind.RPAREN) {
                        throw new IllegalArgumentException("Missing closing parenthesis");
                    }
                    yield inner;
                }
                case IDENT -> parseIdentifierOrCall(token.text());
                default -> throw new IllegalArgumentException("Unexpected token: " + token.text());
            };
        }

        private Expr parseNumber(String raw) {
            boolean integral = raw.indexOf('.') < 0 && raw.indexOf('e') < 0 && raw.indexOf('E') < 0;
            String normalized = raw.startsWith(".") ? "0" + raw : raw;
            if (normalized.endsWith(".")) {
                normalized = normalized + "0";
            }
            return new NumExpr(normalized, integral, false);
        }

        private Expr parseIdentifierOrCall(String name) {
            if (!atEnd() && peek().kind() == Kind.LPAREN) {
                advance(); // '('
                var args = new ArrayList<Expr>();
                if (!atEnd() && peek().kind() != Kind.RPAREN) {
                    args.add(parseExpression());
                    while (!atEnd() && peek().kind() == Kind.COMMA) {
                        advance();
                        args.add(parseExpression());
                    }
                }
                if (atEnd() || advance().kind() != Kind.RPAREN) {
                    throw new IllegalArgumentException("Missing closing parenthesis in call to " + name);
                }
                return translateFunction(name, args);
            }
            Expr resolved = identifierResolver.apply(name);
            if (resolved != null) {
                return resolved;
            }
            return switch (name) {
                case "pi", "π" -> new VarExpr("Math.PI");
                case "e" -> new VarExpr("Math.E");
                case "φ" -> new NumExpr("1.618033988749895", false, false);
                default -> throw new IllegalArgumentException("Unknown alias or constant: " + name);
            };
        }

        private Expr translateFunction(String name, List<Expr> args) {
            if (MATH_UNARY.contains(name)) {
                requireArity(name, args, 1);
                return new CallExpr("Math." + name + "(" + args.getFirst().emit(0, false) + ")", 4);
            }
            if (MATH_BINARY.contains(name)) {
                requireArity(name, args, 2);
                return new CallExpr("Math." + name + "(" + args.get(0).emit(0, false) + ", "
                        + args.get(1).emit(0, false) + ")", 4);
            }
            return switch (name) {
                case "clamp" -> {
                    requireArity(name, args, 3);
                    yield new CallExpr("Math.clamp(" + args.get(0).emit(0, false) + ", "
                            + args.get(1).emit(0, false) + ", " + args.get(2).emit(0, false) + ")", 4);
                }
                case "lerp" -> {
                    requireArity(name, args, 3);
                    usesMth = true;
                    yield new CallExpr("Mth.lerp(" + args.get(0).emit(0, false) + ", "
                            + args.get(1).emit(0, false) + ", " + args.get(2).emit(0, false) + ")", 4);
                }
                case "ln" -> {
                    requireArity(name, args, 1);
                    yield new CallExpr("Math.log(" + args.getFirst().emit(0, false) + ")", 4);
                }
                case "log2" -> {
                    requireArity(name, args, 1);
                    yield new CallExpr("Math.log(" + args.getFirst().emit(0, false) + ") / Math.log(2.0)", 2);
                }
                case "cot" -> {
                    requireArity(name, args, 1);
                    yield new CallExpr("1.0 / Math.tan(" + args.getFirst().emit(0, false) + ")", 2);
                }
                case "csc" -> {
                    requireArity(name, args, 1);
                    yield new CallExpr("1.0 / Math.sin(" + args.getFirst().emit(0, false) + ")", 2);
                }
                case "sec" -> {
                    requireArity(name, args, 1);
                    yield new CallExpr("1.0 / Math.cos(" + args.getFirst().emit(0, false) + ")", 2);
                }
                case "coth" -> {
                    requireArity(name, args, 1);
                    String a = args.getFirst().emit(0, false);
                    yield new CallExpr("Math.cosh(" + a + ") / Math.sinh(" + a + ")", 2);
                }
                case "csch" -> {
                    requireArity(name, args, 1);
                    yield new CallExpr("1.0 / Math.sinh(" + args.getFirst().emit(0, false) + ")", 2);
                }
                case "sech" -> {
                    requireArity(name, args, 1);
                    yield new CallExpr("1.0 / Math.cosh(" + args.getFirst().emit(0, false) + ")", 2);
                }
                default -> throw new IllegalArgumentException("Unsupported function for Java export: " + name);
            };
        }

        private static void requireArity(String name, List<Expr> args, int expected) {
            if (args.size() != expected) {
                throw new IllegalArgumentException("Function " + name + " expects " + expected + " argument(s)");
            }
        }
    }
}

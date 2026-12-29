/*
 * Copyright(c) 2026 Contributors to the Eclipse Foundation
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0, or the Eclipse Distribution License
 * v. 1.0 which is available at
 * http://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
*/

package org.eclipse.cyclonedds.omg;

import java.lang.reflect.*;
import java.math.*;
import java.util.*;
import java.util.function.Function;
import java.util.regex.Pattern;
import org.eclipse.cyclonedds.topic.*;

/**
 * Compiles an SQL condition over the fields of a generated type.
 * Operand types are checked here, once. A value that a sample does not have, such as an absent optional member,
 * is SQL NULL: it is null in Java, and makes the result of an operation on it unknown, which is also null.
 */
final class SqlCondition {
    private enum Kind { NUMBER, STRING, BOOLEAN, ENUM, COLLECTION, OTHER }
    /**
     * {@code name} is an identifier that is not a field: an enumerator, or a mistake.
     * {@code text} is a parameter without quotes. It is a string where a string is expected, whatever it looks like.
     */
    private record Term(Kind kind, Class<?> type, boolean integral, boolean constant, String name, String text, Function<Object,Object> value) {
        Term(Kind kind, boolean integral, Function<Object,Object> value) { this(kind, null, integral, false, null, null, value); }
        static Term constant(Kind kind, boolean integral, Object value) { return new Term(kind, null, integral, true, null, null, x -> value); }
        Term string() { return text == null ? this : constant(Kind.STRING, false, text); }
        Object get(Object sample) { return value.apply(sample); }
    }
    private static final String INTEGER = "(?:0[xX][0-9A-Fa-f]+|[0-9]+)";
    private static final String MEMBER = "[A-Za-z_][A-Za-z_0-9]*(?:\\s*\\[\\s*" + INTEGER + "\\s*\\])*";
    private static final Pattern TOKEN = Pattern.compile("\\s+|%[0-9]+|" + MEMBER + "(?:\\." + MEMBER + ")*"
        + "|0[xX][0-9A-Fa-f]+[lL]?|[0-9]+[lL]|(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)(?:[eE][-+]?[0-9]+)?|<=|>=|<>|!=|[-=<>(),+*/]");
    private static final Pattern INTEGER_VALUE = Pattern.compile("([-+]?)(?:0[xX]([0-9A-Fa-f]+)|([0-9]+))[lL]?");
    private static final Set<String> COMPARISONS = Set.of("=", "!=", "<>", "<", "<=", ">", ">=");

    private final Class<?> type;
    private final List<String> parameters;
    private final List<String> tokens = new ArrayList<>();
    private int index;

    private SqlCondition(Class<?> type, String expression, List<String> parameters) {
        this.type = type; this.parameters = parameters;
        var matcher = TOKEN.matcher(expression);
        for (int start = 0, end; start < expression.length(); start = end) {
            if (expression.charAt(start) == '\'') end = endOfString(expression, start);
            else end = matcher.region(start, expression.length()).lookingAt() ? matcher.end() : -1;
            if (end < 0) throw invalid("Unexpected character");
            String token = expression.substring(start, end);
            if (!token.isBlank()) tokens.add(token);
        }
        if (tokens.isEmpty()) throw invalid("Invalid expression");
    }
    /** After the closing quote, or -1. Not a pattern, which would need stack for every doubled quote. */
    private static int endOfString(String expression, int start) {
        for (int i = start + 1; i < expression.length(); i++) {
            if (expression.charAt(i) != '\'') continue;
            if (i + 1 < expression.length() && expression.charAt(i + 1) == '\'') i++;
            else return i + 1;
        }
        return -1;
    }
    /** The result is TRUE, FALSE or, when unknown, null. */
    static Function<Object,Object> compile(Class<?> type, String expression, List<String> parameters) {
        var parser = new SqlCondition(type, expression, parameters);
        Term result = parser.condition(parser.or());
        if (parser.accept("ORDER")) throw parser.invalid("ORDER BY is not supported");
        if (parser.index != parser.tokens.size()) throw parser.invalid("Unexpected token");
        return result.value();
    }

    private IllegalArgumentException invalid(String message) { return new IllegalArgumentException(message + " near token " + index); }
    private boolean next(String token) { return index < tokens.size() && tokens.get(index).equalsIgnoreCase(token); }
    private boolean accept(String token) { if (next(token)) { index++; return true; } return false; }
    private void require(String token) { if (!accept(token)) throw invalid("Expected " + token); }
    private String take() { if (index == tokens.size()) throw invalid("Missing operand"); return tokens.get(index++); }

    // Conditions, loosest binding first.
    private Term or() {
        Term first = and(); if (!next("OR")) return first;
        List<Term> terms = new ArrayList<>(List.of(first)); while (accept("OR")) terms.add(and());
        return logic(terms, Boolean.TRUE);
    }
    private Term and() {
        Term first = not(); if (!next("AND")) return first;
        List<Term> terms = new ArrayList<>(List.of(first)); while (accept("AND")) terms.add(not());
        return logic(terms, Boolean.FALSE);
    }
    private Term not() { return accept("NOT") ? negate(condition(not())) : predicate(); }
    /** One operand with the deciding value settles the result, even if others are unknown. A loop, because lists can be long. */
    private Term logic(List<Term> terms, Boolean deciding) {
        Term[] operands = terms.stream().map(this::condition).toArray(Term[]::new);
        return new Term(Kind.BOOLEAN, false, x -> {
            boolean unknown = false;
            for (Term operand : operands) {
                Object value = operand.get(x);
                if (deciding.equals(value)) return value;
                unknown |= value == null;
            }
            return unknown ? null : !deciding;
        });
    }
    private static Term negate(Term term) { return new Term(Kind.BOOLEAN, false, x -> { Object v = term.get(x); return v == null ? null : !(Boolean) v; }); }
    private Term condition(Term term) {
        known(term);
        if (term.kind != Kind.BOOLEAN) throw invalid("Expected comparison");
        return term;
    }
    private Term predicate() {
        Term left = sum();
        if (index == tokens.size() || next("AND") || next("OR") || next("ORDER") || next(")") || next(",")) return left;
        if (accept("IS")) {
            known(left); boolean negated = accept("NOT"); require("NULL");
            return new Term(Kind.BOOLEAN, false, x -> (left.get(x) == null) != negated);
        }
        boolean negated = accept("NOT");
        Term result;
        if (accept("BETWEEN")) {
            Term low = sum(); require("AND"); Term high = sum();
            result = between(left, low, high);
        } else if (accept("IN")) {
            require("(");
            result = once(left, value -> {
                List<Term> matches = new ArrayList<>();
                do { matches.add(compare(value, "=", ofSample(sum()))); } while (accept(","));
                return logic(matches, Boolean.TRUE);
            });
            require(")");
        } else if (accept("LIKE")) result = like(left, sum(), accept("ESCAPE") ? sum() : null);
        else {
            if (negated) throw invalid("NOT requires BETWEEN, IN or LIKE");
            String operator = take();
            if (!COMPARISONS.contains(operator)) throw invalid("Expected comparison");
            result = compare(left, operator, sum());
        }
        return negated ? negate(result) : result;
    }

    /**
     * Evaluates the left operand once for all comparisons with it, so that nested conditions do not double the time with
     * every level. The condition gets the sample together with that value, or null to look up a constant.
     */
    private Term once(Term left, Function<Term,Term> condition) {
        Term value = new Term(left.kind, left.type, left.integral, left.constant, left.name, left.text,
            pair -> pair == null ? left.get(null) : ((Object[]) pair)[1]);
        Term result = condition.apply(value);
        return new Term(Kind.BOOLEAN, false, sample -> result.get(new Object[]{sample, left.get(sample)}));
    }
    private Term between(Term left, Term low, Term high) {
        return once(left, value -> logic(List.of(compare(value, ">=", ofSample(low)), compare(value, "<=", ofSample(high))), Boolean.FALSE));
    }
    private static Term ofSample(Term term) {
        return new Term(term.kind, term.type, term.integral, term.constant, term.name, term.text,
            pair -> term.get(pair == null ? null : ((Object[]) pair)[0]));
    }

    // Values, loosest binding first.
    private Term sum() {
        Term left = product();
        for (;;) if (accept("+")) left = arithmetic('+', left, product()); else if (accept("-")) left = arithmetic('-', left, product()); else return left;
    }
    private Term product() {
        Term left = unary();
        for (;;) if (accept("*")) left = arithmetic('*', left, unary()); else if (accept("/")) left = arithmetic('/', left, unary()); else return left;
    }
    private Term unary() {
        if (accept("-")) return arithmetic('-', Term.constant(Kind.NUMBER, true, 0L), unary());
        return accept("+") ? number(unary(), "Arithmetic requires numeric operands") : primary();
    }
    private Term primary() {
        String token = take();
        if (token.equals("(")) { Term inner = or(); require(")"); return inner; }
        if (token.startsWith("%")) {
            int number;
            try { number = Integer.parseInt(token.substring(1)); } catch (NumberFormatException e) { throw invalid("Invalid parameter"); }
            if (number >= parameters.size()) throw invalid("Missing parameter " + token);
            String text = parameters.get(number); Term value = literal(text, true);
            return text.startsWith("'") ? value : new Term(value.kind, null, value.integral, true, null, text, value.value);
        }
        char first = token.charAt(0);
        if (first == '\'' || first == '.' || first >= '0' && first <= '9' || token.equalsIgnoreCase("TRUE") || token.equalsIgnoreCase("FALSE")) return literal(token, false);
        if (!Character.isLetter(first) && first != '_') throw invalid("Unexpected token");
        return next("(") ? call(token.toUpperCase(Locale.ROOT)) : field(token);
    }
    private Term literal(String token, boolean parameter) {
        if (token.startsWith("'")) {
            if (token.length() < 2 || !token.endsWith("'")) throw invalid("Unterminated string literal");
            return Term.constant(Kind.STRING, false, token.substring(1, token.length() - 1).replace("''", "'"));
        }
        if (token.equalsIgnoreCase("TRUE") || token.equalsIgnoreCase("FALSE")) return Term.constant(Kind.BOOLEAN, false, Boolean.valueOf(token));
        var integer = INTEGER_VALUE.matcher(token);
        if (integer.matches()) {
            var value = integer.group(2) != null ? new BigInteger(integer.group(2), 16) : new BigInteger(integer.group(3));
            return Term.constant(Kind.NUMBER, true, integer(integer.group(1).equals("-") ? value.negate() : value));
        }
        BigDecimal value;
        try { value = new BigDecimal(token); } catch (NumberFormatException e) { return Term.constant(Kind.STRING, false, token); }
        if (Math.abs((long) value.scale()) > 100_000) { // Arithmetic would overflow the exponent.
            if (parameter) return Term.constant(Kind.STRING, false, token);
            throw invalid("Number out of range");
        }
        return Term.constant(Kind.NUMBER, false, value);
    }
    private Term call(String function) {
        require("("); List<Term> arguments = new ArrayList<>();
        do { arguments.add(sum()); } while (accept(",")); require(")");
        int count = function.equals("MOD") ? 2 : 1;
        Term first = known(arguments.get(0));
        Term result = switch (function) {
            case "ABS" -> { number(first, "ABS requires a number"); yield new Term(Kind.NUMBER, first.integral, x -> absolute(first.get(x))); }
            case "MOD" -> {
                Term divisor = known(arguments.get(arguments.size() - 1));
                if (!first.integral || !divisor.integral) throw invalid("MOD requires integers");
                yield new Term(Kind.NUMBER, true, x -> remainder(first.get(x), divisor.get(x)));
            }
            case "UPPER" -> text(first, function, s -> s.toUpperCase(Locale.ROOT));
            case "LOWER" -> text(first, function, s -> s.toLowerCase(Locale.ROOT));
            case "CHAR_LENGTH" -> new Term(Kind.NUMBER, true, text(first, function, s -> (long) s.codePointCount(0, s.length())).value);
            case "CARDINALITY" -> {
                if (first.kind != Kind.COLLECTION) throw invalid("CARDINALITY requires an array or a sequence");
                yield new Term(Kind.NUMBER, true, x -> { Object v = first.get(x); return v == null ? null : (Object) (long) size(v); });
            }
            default -> throw invalid("Unknown function " + function);
        };
        if (arguments.size() != count) throw invalid(function + " takes " + count + (count == 1 ? " argument" : " arguments"));
        return result;
    }
    private Term text(Term term, String function, Function<String,Object> operation) {
        Term argument = term.string();
        if (argument.kind != Kind.STRING) throw invalid(function + " requires a string");
        return new Term(Kind.STRING, false, x -> { Object v = argument.get(x); return v == null ? null : operation.apply((String) v); });
    }

    private Term field(String path) {
        List<Function<Object,Object>> steps = new ArrayList<>(); Type current = type; boolean unsigned = false;
        for (String part : path.split("\\.")) {
            String[] pieces = part.split("[\\s\\[\\]]+");
            Method accessor;
            try { accessor = accessor(raw(current), pieces[0]); }
            catch (NoSuchMethodException e) {
                if (path.equalsIgnoreCase("NULL")) throw invalid("Use IS NULL");
                if (path.indexOf('[') >= 0) throw invalid("Unknown field " + path);
                return new Term(Kind.STRING, null, false, true, path, null, x -> path);
            }
            unsigned = accessor.isAnnotationPresent(Unsigned.class); current = accessor.getGenericReturnType();
            steps.add(value -> invoke(accessor, value));
            for (int i = 1; i < pieces.length; i++) {
                current = element(current);
                if (current == null) throw invalid("Not an array or a sequence: " + path);
                BigInteger position = pieces[i].startsWith("0x") || pieces[i].startsWith("0X") ? new BigInteger(pieces[i].substring(2), 16) : new BigInteger(pieces[i]);
                int at = position.bitLength() < 32 ? position.intValue() : Integer.MAX_VALUE;
                steps.add(value -> at >= size(value) ? null : value instanceof List<?> list ? list.get(at) : Array.get(value, at));
            }
        }
        Class<?> result = raw(current); boolean bits = unsigned;
        Kind kind = result == boolean.class || result == Boolean.class ? Kind.BOOLEAN
            : result == char.class || result == Character.class || CharSequence.class.isAssignableFrom(result) ? Kind.STRING
            : result.isEnum() ? Kind.ENUM : result.isPrimitive() || Number.class.isAssignableFrom(result) ? Kind.NUMBER
            : element(current) != null ? Kind.COLLECTION : Kind.OTHER;
        boolean integral = kind == Kind.NUMBER && result != float.class && result != Float.class && result != double.class && result != Double.class;
        return new Term(kind, result, integral, false, null, null, x -> {
            Object value = x;
            for (var step : steps) if ((value = step.apply(value)) == null) return null;
            return convert(value, bits);
        });
    }
    private static Method accessor(Class<?> type, String member) throws NoSuchMethodException {
        for (Method method : type.getMethods()) {
            var name = method.getAnnotation(IdlName.class);
            if (name != null && name.value().equals(member) && method.getParameterCount() == 0) return method;
        }
        return type.getMethod("get_" + member);
    }
    private static Object invoke(Method accessor, Object target) {
        try { return accessor.invoke(target); }
        catch (InvocationTargetException e) {
            if (e.getCause() instanceof IllegalStateException) return null; // A union member that is not selected.
            throw new IllegalArgumentException("Cannot access filter field", e);
        } catch (IllegalAccessException e) { throw new IllegalArgumentException("Cannot access filter field", e); }
    }
    private static Class<?> raw(Type type) {
        return type instanceof Class<?> c ? c : type instanceof ParameterizedType p ? raw(p.getRawType()) : Object[].class;
    }
    /** The element type of an array or a list, including the primitive sequence interfaces, or null. */
    private static Type element(Type type) {
        if (type instanceof GenericArrayType array) return array.getGenericComponentType();
        if (type instanceof ParameterizedType p) return List.class.isAssignableFrom(raw(p)) ? p.getActualTypeArguments()[0] : null;
        Class<?> c = (Class<?>) type;
        if (c.isArray()) return c.getComponentType();
        for (Type parent : c.getGenericInterfaces()) { Type found = element(parent); if (found != null) return found; }
        return null;
    }
    private static int size(Object collection) { return collection instanceof List<?> list ? list.size() : Array.getLength(collection); }

    // Numbers are Long or BigInteger for integers, BigDecimal for other finite values and Double for the rest.
    private static Object convert(Object value, boolean unsigned) {
        if (value instanceof CharSequence || value instanceof Character) return value.toString();
        if (value instanceof Double || value instanceof Float) return real(((Number) value).doubleValue(), value.toString());
        if (value instanceof BigInteger n) return integer(n);
        if (!(value instanceof Number n)) return value;
        if (!unsigned) return n.longValue();
        if (n instanceof Byte b) return Byte.toUnsignedLong(b);
        if (n instanceof Short s) return Short.toUnsignedLong(s);
        if (n instanceof Integer i) return Integer.toUnsignedLong(i);
        return n.longValue() >= 0 ? n.longValue() : (Object) new BigInteger(Long.toUnsignedString(n.longValue()));
    }
    private static Number integer(BigInteger value) { return value.bitLength() < 64 ? (Number) value.longValue() : value; }
    private static Number real(double value, String text) { return Double.isFinite(value) ? new BigDecimal(text) : (Number) value; }
    private static BigInteger big(Object value) { return value instanceof BigInteger n ? n : BigInteger.valueOf((Long) value); }
    private static BigDecimal decimal(Object value) { return value instanceof BigDecimal n ? n : new BigDecimal(big(value)); }
    private static int compareNumbers(Object a, Object b) {
        if (a instanceof Long x && b instanceof Long y) return x.compareTo(y);
        if (a instanceof Double || b instanceof Double) return Double.compare(((Number) a).doubleValue(), ((Number) b).doubleValue());
        return a instanceof BigDecimal || b instanceof BigDecimal ? decimal(a).compareTo(decimal(b)) : big(a).compareTo(big(b));
    }
    private Term number(Term term, String message) { known(term); if (term.kind != Kind.NUMBER) throw invalid(message); return term; }
    private Term arithmetic(char operator, Term left, Term right) {
        Term a = number(left, "Arithmetic requires numeric operands"), b = number(right, "Arithmetic requires numeric operands");
        boolean integral = a.integral && b.integral;
        return new Term(Kind.NUMBER, integral, x -> {
            Object l = a.get(x), r = b.get(x);
            return l == null || r == null ? null : integral ? integers(operator, l, r) : reals(operator, l, r);
        });
    }
    private static Number integers(char operator, Object a, Object b) {
        BigInteger l = big(a), r = big(b);
        return switch (operator) {
            case '+' -> integer(l.add(r)); case '-' -> integer(l.subtract(r)); case '*' -> integer(l.multiply(r));
            default -> r.signum() == 0 ? null : integer(l.divide(r));
        };
    }
    private static Number reals(char operator, Object a, Object b) {
        if (a instanceof Double || b instanceof Double) {
            double l = ((Number) a).doubleValue(), r = ((Number) b).doubleValue();
            if (operator == '/' && r == 0) return null;
            double result = switch (operator) { case '+' -> l + r; case '-' -> l - r; case '*' -> l * r; default -> l / r; };
            return real(result, Double.toString(result));
        }
        BigDecimal l = decimal(a), r = decimal(b); var context = MathContext.DECIMAL128; // Bounds the size for any exponent.
        return switch (operator) {
            case '+' -> l.add(r, context); case '-' -> l.subtract(r, context); case '*' -> l.multiply(r, context);
            default -> r.signum() == 0 ? null : l.divide(r, context);
        };
    }
    private static Object absolute(Object value) {
        return value == null ? null : value instanceof BigDecimal n ? n.abs() : value instanceof Double n ? (Object) Math.abs(n) : integer(big(value).abs());
    }
    private static Object remainder(Object a, Object b) { return a == null || b == null || big(b).signum() == 0 ? null : integer(big(a).remainder(big(b))); }

    private Term known(Term term) { if (term.name != null) throw invalid("Unknown field " + term.name + "; strings need single quotes"); return term; }
    private Term compare(Term left, String operator, Term right) {
        if (left.kind == Kind.STRING) right = right.string(); else if (right.kind == Kind.STRING) left = left.string();
        Term a = known(enumerator(left, right)), b = known(enumerator(right, left)); Comparator<Object> order;
        if (a.kind.compareTo(Kind.COLLECTION) >= 0 || b.kind.compareTo(Kind.COLLECTION) >= 0) throw invalid("A scalar field is required");
        if (a.kind == Kind.ENUM && (b.kind == Kind.NUMBER || a.type == b.type) || b.kind == Kind.ENUM && a.kind == Kind.NUMBER) {
            a = ordinal(a); b = ordinal(b); order = SqlCondition::compareNumbers;
        } else if (a.kind == Kind.NUMBER && b.kind == Kind.NUMBER) order = SqlCondition::compareNumbers;
        else if (a.kind == Kind.BOOLEAN && b.kind == Kind.BOOLEAN) order = (x, y) -> ((Boolean) x).compareTo((Boolean) y);
        else if (named(a) && named(b)) order = (x, y) -> name(x).compareTo(name(y));
        else throw invalid("Incompatible operands in content filter");
        Term l = a, r = b;
        return new Term(Kind.BOOLEAN, false, sample -> {
            Object x = l.get(sample), y = r.get(sample);
            if (x == null || y == null) return null;
            int c = order.compare(x, y);
            return switch (operator) {
                case "=" -> c == 0; case "!=", "<>" -> c != 0; case "<" -> c < 0;
                case "<=" -> c <= 0; case ">" -> c > 0; default -> c >= 0;
            };
        });
    }

    // Enumerations compare by IDL value with each other, their enumerators and numbers, and by name with other strings.
    private static boolean named(Term term) { return term.kind == Kind.STRING || term.kind == Kind.ENUM; }
    private static String name(Object value) {
        if (!(value instanceof Enum<?> e)) return (String) value;
        try {
            var name = e.getDeclaringClass().getField(e.name()).getAnnotation(IdlName.class);
            return name == null ? e.name() : name.value();
        } catch (NoSuchFieldException error) { throw new IllegalArgumentException("Invalid enum", error); }
    }
    private Term enumerator(Term term, Term other) {
        if (term.kind != Kind.STRING || !term.constant || other.kind != Kind.ENUM) return term;
        String text = (String) term.get(null);
        for (Object value : other.type.getEnumConstants()) if (name(value).equals(text)) return new Term(Kind.ENUM, other.type, false, true, null, null, x -> value);
        throw invalid("Unknown enumerator " + text);
    }
    private static Term ordinal(Term term) {
        if (term.kind != Kind.ENUM) return term;
        Object[] constants = term.type.getEnumConstants(); long[] values = new long[constants.length];
        try { Method value = term.type.getMethod("getValue"); for (int i = 0; i < values.length; i++) values[i] = ((Number) value.invoke(constants[i])).longValue(); }
        catch (ReflectiveOperationException e) { throw new IllegalArgumentException("Expected a generated enum: " + term.type.getName(), e); }
        return new Term(Kind.NUMBER, true, x -> { Object v = term.get(x); return v == null ? null : (Object) values[((Enum<?>) v).ordinal()]; });
    }

    // Patterns are code points, with these values for the wildcards.
    private static final int ANY = -1, ONE = -2;
    private Term like(Term value, Term wildcards, Term escape) {
        Term left = known(value).string(), right = known(wildcards).string();
        if (left.kind != Kind.STRING || right.kind != Kind.STRING) throw invalid("LIKE requires string operands");
        int mark = Integer.MIN_VALUE;
        if (escape != null) {
            escape = known(escape).string();
            if (escape.kind != Kind.STRING || !escape.constant || ((String) escape.get(null)).codePointCount(0, ((String) escape.get(null)).length()) != 1) throw invalid("ESCAPE requires one character");
            mark = ((String) escape.get(null)).codePointAt(0);
        }
        int escaped = mark;
        int[] fixed = right.constant ? pattern((String) right.get(null), escaped) : null;
        if (right.constant && fixed == null) throw invalid("Invalid escape in LIKE pattern");
        return new Term(Kind.BOOLEAN, false, x -> {
            Object content = left.get(x), text = right.get(x);
            if (content == null || text == null) return null;
            int[] pattern = fixed != null ? fixed : pattern((String) text, escaped);
            return pattern == null ? null : (Object) matches(((String) content).codePoints().toArray(), pattern);
        });
    }
    /** Null if the text has an invalid escape. A sample can contain such a pattern, so that is not an error of the filter. */
    private static int[] pattern(String text, int escape) {
        int[] source = text.codePoints().toArray(), result = new int[source.length]; int length = 0;
        for (int i = 0; i < source.length; i++) {
            if (source[i] == escape) {
                if (++i == source.length || source[i] != '%' && source[i] != '_' && source[i] != escape) return null;
                result[length++] = source[i];
            } else result[length++] = source[i] == '%' ? ANY : source[i] == '_' ? ONE : source[i];
        }
        return Arrays.copyOf(result, length);
    }
    /** Only the last {@code %} ever needs another attempt, so the time is bounded by the product of the lengths. */
    private static boolean matches(int[] value, int[] pattern) {
        int v = 0, p = 0, any = -1, retry = 0;
        while (v < value.length) {
            if (p < pattern.length && pattern[p] == ANY) { any = p++; retry = v; }
            else if (p < pattern.length && (pattern[p] == ONE || pattern[p] == value[v])) { p++; v++; }
            else if (any >= 0) { p = any + 1; v = ++retry; }
            else return false;
        }
        while (p < pattern.length && pattern[p] == ANY) p++;
        return p == pattern.length;
    }
}

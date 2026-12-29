/*
 * Copyright(c) 2026 Sven Trittler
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

import BindingTest.*;
import BindingTest.Collections;
import Literals.*;
import java.math.BigInteger;
import java.util.*;
import org.eclipse.cyclonedds.core.cdr.CdrWriter;
import org.omg.dds.core.ServiceEnvironment;

/** SQL filter grammar, operand types and rejection, evaluated on serialized samples without DDS traffic. */
public final class ContentFilterTest {
    private ContentFilterTest() {}
    private static ServiceEnvironment env;
    private static ContentFilter compile(Class<?> type, String expression, String... parameters) {
        return new ContentFilter(new CycloneTypeSupport<>(env, type, null), expression, List.of(parameters));
    }
    @SuppressWarnings("unchecked") private static boolean matches(ContentFilter filter, Object value) {
        try (var cdr = CdrWriter.pooled(2)) {
            ((CycloneTypeSupport<Object>) new CycloneTypeSupport<>(env, value.getClass(), null)).binding().codec().write(cdr, value);
            boolean result = filter.matches(cdr.toByteArray());
            filter.checkFailure();
            return result;
        }
    }
    private static void check(boolean expected, Object value, String expression, String... parameters) {
        assert matches(compile(value.getClass(), expression, parameters), value) == expected : expression + " " + Arrays.toString(parameters);
    }
    private static void rejects(Class<?> type, String message, String expression, String... parameters) {
        try { compile(type, expression, parameters); }
        catch (IllegalArgumentException error) { assert error.getMessage().contains(message) : expression + ": " + error; return; }
        throw new AssertionError("Accepted: " + expression);
    }
    private static Telemetry telemetry() {
        var value = new Telemetry();
        value.set_id(20); value.set_active(true); value.set_code('x'); value.set_delta((short) -5);
        value.set_counter(Long.MAX_VALUE); value.set_temperature(0.1f); value.set_measurement(-2.5);
        value.set_color(Color.GREEN); value.set_position(new Position(3, 4)); value.set_label("it's 100% [a-z]\nend");
        return value;
    }
    private static void operators() {
        var value = telemetry();
        for (var row : List.of(List.of("=", "20"), List.of("<=", "20"), List.of(">=", "20"), List.of("<>", "21"), List.of("!=", "21"),
                List.of("<", "21"), List.of(">", "19"), List.of("<=", "21"), List.of(">=", "19"))) check(true, value, "id " + row.get(0) + " " + row.get(1));
        for (var row : List.of(List.of("=", "21"), List.of("<=", "19"), List.of(">=", "21"), List.of("<>", "20"), List.of("!=", "20"),
                List.of("<", "20"), List.of(">", "20"))) check(false, value, "id" + row.get(0) + row.get(1));
        check(true, value, "id BETWEEN 20 AND 20"); check(false, value, "id BETWEEN 21 AND 30"); check(false, value, "id BETWEEN 10 AND 19");
        check(false, value, "id NOT BETWEEN 10 AND 30"); check(true, value, "id not between 21 and 30");
        check(true, value, "id IN (1, %0, 3)", "20"); check(false, value, "id IN (1)"); check(true, value, "id NOT IN (1, 2)");
        // AND binds tighter than OR, NOT tighter than both.
        check(true, value, "id = 20 OR id = 1 AND id = 2"); check(false, value, "(id = 20 OR id = 1) AND id = 2");
        check(false, value, "NOT id = 20 AND id = 1"); check(true, value, "NOT (id = 20 AND id = 1)"); check(true, value, "NOT NOT id = 20");
        check(true, value, "id BETWEEN 1 AND 30 AND position.x = 3");
        // The left operand is evaluated once: evaluating it for each bound doubles the time with every level.
        String between = "id BETWEEN 0 AND 30";
        for (int i = 0; i < 40; i++) between = "(" + between + ") BETWEEN TRUE AND TRUE";
        check(true, value, between);
        String in = "id IN (20)";
        for (int i = 0; i < 40; i++) in = "(" + in + ") IN (FALSE, TRUE)";
        check(true, value, in);
        // A constant string on the left is an enumerator next to an enumeration.
        for (String expression : List.of("'GREEN' BETWEEN color AND color", "GREEN BETWEEN color AND color", "%0 BETWEEN color AND color",
                "'GREEN' IN (color)", "GREEN IN (color, color)", "%0 IN (color)")) check(true, value, expression, "GREEN");
        check(false, value, "'RED' BETWEEN color AND color"); check(false, value, "RED IN (color, color)");
        // A long list of quotes is not nesting.
        check(false, value, "label = '" + "''".repeat(100_000) + "'");
        // Too deep to compile is an error of the filter.
        for (String deep : List.of("NOT ".repeat(100_000) + "active", "(".repeat(100_000) + "active" + ")".repeat(100_000))) rejects(Telemetry.class, "nested too deeply", deep);
    }
    private static void operands() {
        var value = telemetry();
        check(true, value, "active = TRUE"); check(false, value, "active = false"); check(true, value, "active <> %0", "FALSE");
        check(true, value, "code = 'x'"); check(true, value, "code IN ('a', 'x')"); check(true, value, "delta = -5"); check(true, value, "delta < +1");
        check(true, value, "counter = 9223372036854775807"); check(false, value, "counter = 9223372036854775806"); // No double rounding.
        check(true, value, "temperature = 0.1"); check(true, value, "measurement = -25e-1"); check(true, value, "measurement < .5");
        check(true, value, "color = GREEN"); check(true, value, "color = %0", "GREEN"); check(true, value, "color = 'GREEN'"); check(false, value, "color = RED");
        check(true, value, "position.x < position.y"); check(false, value, "position.x = position.y");
        check(true, value, "label = 'it''s 100% [a-z]\nend'"); check(true, value, "label = %0", "'it''s 100% [a-z]\nend'"); check(true, value, "label > 'a'");
        check(true, value, "label LIKE 'it%'"); check(true, value, "label LIKE '%[a-z]_end'"); check(true, value, "label LIKE '%'");
        check(false, value, "label LIKE '[a-z]%'"); check(false, value, "label LIKE 'it'"); check(true, value, "label NOT LIKE '_'");
        for (double special : new double[]{Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY}) {
            value.set_measurement(special); value.set_temperature((float) special);
            check(special != Double.NEGATIVE_INFINITY, value, "measurement > 1e300");
            check(special == Double.NEGATIVE_INFINITY, value, "temperature < -1e30");
        }
        // Escaped Java names keep their IDL spelling in expressions.
        var escaped = new EscapedNames(); escaped.set__class(4);
        check(true, escaped, "class = 4 AND hashCode = 0");
    }
    /** Java stores unsigned IDL integers in signed types; filters see the IDL value. */
    private static void unsigned() {
        String[] fields = {"a", "b", "c", "d", "e", "boxed", "extra"}; int[] bits = {8, 8, 16, 32, 64, 32, 32};
        for (int shift : new int[]{0, 1}) { // The maximum, then the largest value that is also positive when signed.
            var value = new MoreCounters();
            value.set_a((byte) (0xff >> shift)); value.set_b((byte) (0xff >> shift)); value.set_c((short) (0xffff >> shift));
            value.set_d(-1 >>> shift); value.set_e(-1L >>> shift); value.set_boxed(-1 >>> shift); value.set_extra(-1 >>> shift);
            value.set_negative(-1);
            for (int i = 0; i < fields.length; i++) {
                var number = BigInteger.ONE.shiftLeft(bits[i] - shift).subtract(BigInteger.ONE); String f = fields[i], below = number.subtract(BigInteger.ONE).toString();
                check(true, value, f + " = " + number); check(true, value, f + " = %0", number.toString()); check(false, value, f + " = -1");
                check(true, value, f + " > 0"); check(false, value, f + " < 0"); check(false, value, f + " > " + number); check(true, value, f + " > " + below);
                check(true, value, f + " BETWEEN " + below + " AND " + number); check(true, value, f + " IN (0, " + number + ")"); check(false, value, f + " NOT IN (" + number + ")");
                check(true, value, f + " > negative"); check(true, value, "negative < " + f);
            }
            check(true, value, "a = b AND b < c AND c < d AND d < e AND d = boxed"); check(true, value, "negative = -1");
        }
        var zero = new Counters(); check(true, zero, "a = 0 AND b = 0 AND c = 0 AND d = 0 AND e = 0");

        var ranges = new Ranges();
        check(true, ranges, "tiny = 200 AND small = 40000 AND medium = 3000000000 AND big = 18446744073709551610");
        check(true, ranges, "tiny_signed = -5 AND small_signed = -300 AND medium_signed = -7 AND big_signed = -3");
        // Promoted members already hold the IDL value; only the others are converted.
        check(true, new literals_mapped.WideRanges(), "tiny_value = 200 AND small_value = 40000 AND medium_value = 3000000000 AND big_value = 18446744073709551610");
        var mixed = new MemberMapping.Mixed(); mixed.set_promoted(4294967295L); mixed.set_raw(-1);
        check(true, mixed, "promoted = 4294967295 AND raw = 4294967295 AND promoted = raw");

        var choice = new PartlyPromoted(); choice.set_raw((short) -1);
        check(true, choice, "discriminator = 0 AND raw = 65535"); check(false, choice, "raw < 0");
        choice.__default((int) 4000000000L); check(true, choice, "discriminator = 4000000000"); check(false, choice, "discriminator < 0");
        choice.set_number(4294967295L); check(true, choice, "discriminator = 5 AND number = 4294967295");
        var wide = new ByWide(); wide.set_number(-1); check(true, wide, "discriminator = 18446744073709551615");
    }
    private static void arithmetic() {
        var value = telemetry(); // id 20, delta -5, counter 2^63-1, temperature 0.1f, measurement -2.5, position (3, 4)
        for (String expression : List.of("id + 1 = 21", "id - 1 = 19", "id-1=19", "id -1 = 19", "id * 2 = 40", "id / 3 = 6", "delta / 2 = -2", "id / 3.0 > 6.6", "id - 5 - 5 = 10", "id / 2 / 5 = 2",
                "1 + 2 * 3 = 7", "(1 + 2) * 3 = 9", "-id = -20", "- -id = 20", "id = - -20", "+id = 20", "-(id + 1) = -21", "id * delta = -100", "2 * id > id + 19", "21 > id", "id > delta AND delta < id",
                "counter + 1 = 9223372036854775808", "counter * counter = 85070591730234615847396907784232501249", "-counter - 2 < -9223372036854775808",
                "temperature * 10 = 1", "temperature + 0.2 = 0.3", "measurement * 2 = -5", "position.x * position.x + position.y * position.y = 25", "(id + 1) * 2 BETWEEN 42 AND 40 + 2", "id * 2 IN (1, 39 + 1)",
                "id = 0x14", "id = 0X14L", "id = 20l", "delta = -0x5", "id + %0 = 30", "1e99999 + 1 > id", "1e99999 * 1e99999 > 1e99999", "ABS(delta) = 5", "abs(measurement) = 2.5", "MOD(id, 6) = 2", "MOD(delta, 3) = -2", "MOD(id + 1, 4) = 1"))
            check(true, value, expression, "0xA");
        // A division by zero has no value, whatever the comparison.
        for (String expression : List.of("id / (delta + 5) = 1", "id / (delta + 5) <> 1", "id / 0.0 > 1", "MOD(id, 0) = 0", "NOT id / 0 = 1")) check(false, value, expression);
        check(true, value, "id / 0 IS NULL AND id / 1 IS NOT NULL");
        value.set_measurement(Double.POSITIVE_INFINITY);
        check(true, value, "measurement - 1 > 1e308"); check(true, value, "-measurement < -1e308"); check(true, value, "1 / measurement = 0"); check(true, value, "ABS(-measurement) = measurement"); check(true, value, "measurement / 0 IS NULL");
    }
    private static void functions() {
        var value = telemetry(); value.set_label("Gr\u00fc\u00dfe \ud83d\ude00");
        check(true, value, "UPPER(label) LIKE 'GR%'"); check(true, value, "lower(label) LIKE 'gr\u00fc%'"); check(true, value, "CHAR_LENGTH(label) = 7"); check(true, value, "UPPER(code) = 'X'");
        value.set_label("50%_a\\"); check(true, value, "label LIKE '50!%!_a_' ESCAPE '!'"); check(false, value, "label LIKE '50!_%' ESCAPE '!'"); check(true, value, "label LIKE '50\\%\\_a\\\\' ESCAPE '\\'");
        check(true, value, "label NOT LIKE '5!%' ESCAPE '!'");
        for (var row : List.of(List.of("", "", "%", "%%"), List.of("abcabd", "abcabd", "%abd", "a%b%d", "%", "______", "a_%_d", "%a%b%c%a%b%d%"), List.of("aab", "%ab", "a%b", "%%b"))) {
            value.set_label(row.get(0)); for (String pattern : row.subList(1, row.size())) check(true, value, "label LIKE '" + pattern + "'");
            for (String pattern : List.of("x%", "%x", "_______", "%x%", "abca")) check(false, value, "label LIKE '" + pattern + "'");
        }
    }
    private static void collections() {
        var value = new Collections();
        value.set_grid(new int[][]{{1, 2, 3}, {4, 5, 6}}); value.set_points(new Position[]{new Position(1, 2), new Position(3, 4)});
        value.set_colors(new Color[]{Color.RED, Color.BLUE}); value.set_names(new String[]{"first", "second"});
        value.get_path().add(new Position(7, 8)); value.get_labels().add("label"); value.get_palette().add(Color.GREEN);
        for (String expression : List.of("grid[1][2] = 6", "grid[0x1][0] = 4", "grid [ 1 ] [ 1 ] = 5", "points[1].y = 4", "colors[1] = BLUE", "colors[0] < colors[1]", "names[1] LIKE 'sec%'", "path[0].x = 7", "labels[0] = 'label'", "palette[0] = GREEN",
                "CARDINALITY(grid) = 2", "CARDINALITY(grid[1]) = 3", "CARDINALITY(path) = 1", "CARDINALITY(nested) = 0", "grid[0][0] + grid[1][0] = 5"))
            check(true, value, expression);
        // An element that a sample does not have is unknown, not an error.
        for (String expression : List.of("path[1].x = 7", "path[1].x <> 7", "NOT path[1].x = 7", "grid[2][0] = 1", "nested[0][0] = 1", "labels[99999999999] = 'label'")) check(false, value, expression);
        check(true, value, "path[1].x IS NULL AND path[0].x IS NOT NULL AND path[1] IS NULL"); check(true, value, "path[1].x = 7 OR path[0].x = 7");

        var tables = new Tables(); tables.set_bytes(new byte[]{-1, 1}); tables.get_totals().add(-1); tables.set_grid(new int[][]{{-1, 0}, {0, 0}});
        check(true, tables, "bytes[0] = 255 AND bytes[1] = 1 AND totals[0] = 4294967295 AND grid[0][0] = 4294967295 AND totals[0] + bytes[0] = 4294967550");
        rejects(Collections.class, "Not an array", "id[0] = 1"); rejects(Collections.class, "Not an array", "names[0][0] = 'f'"); rejects(Collections.class, "Unknown field", "absent[0] = 1"); rejects(Collections.class, "Unknown field", "points[0].z = 1");
        rejects(Collections.class, "scalar field", "grid[0] = 1"); rejects(Collections.class, "scalar field", "path[0] = 1"); rejects(Collections.class, "CARDINALITY requires", "CARDINALITY(id) = 1");
        rejects(Collections.class, "Unexpected character", "grid[-1][0] = 1"); rejects(Collections.class, "Unexpected character", "grid[] = 1");
    }
    /** Three-valued logic: only a true condition matches. */
    private static void unknown() {
        var value = new Tables(); // Both optional members are absent.
        for (String expression : List.of("maybe IS NULL", "corner IS NULL", "corner.x IS NULL", "maybe + 1 IS NULL", "ABS(maybe) IS NULL", "maybe = 1 OR maybe IS NULL", "NOT (maybe = 1 AND bytes[0] = 1)", "maybe IS NOT NULL OR TRUE",
                "bytes[0] = 0 OR maybe = 1", "bytes[0] IN (maybe, 0)", "NOT (maybe BETWEEN 1 AND 2 AND FALSE)", "bytes[0] NOT BETWEEN 1 AND maybe")) check(true, value, expression);
        for (String expression : List.of("maybe = 1", "maybe <> 1", "NOT maybe = 1", "maybe = maybe", "maybe IS NOT NULL", "maybe = 1 OR bytes[0] = 1", "maybe = 1 AND bytes[0] = 0", "maybe IN (1, 2)", "maybe NOT IN (1, 2)", "bytes[0] NOT IN (1, maybe)",
                "maybe BETWEEN 0 AND 9", "maybe NOT BETWEEN 0 AND 9", "corner.x = 0")) check(false, value, expression);
        value.set_maybe(-1); value.set_corner(new Corner(3, 4));
        check(true, value, "maybe = 4294967295 AND corner.x = 3 AND maybe IS NOT NULL AND corner IS NOT NULL");
        // An external member without a value is not optional, but has no value either.
        assert SqlCondition.compile(ExternalKey.class, "linked.x = 1", List.of()).apply(new ExternalKey()) == null;
        assert SqlCondition.compile(ExternalKey.class, "linked.x IS NULL", List.of()).apply(new ExternalKey()).equals(true);
        // Any union member can be named; those that are not selected have no value.
        var choice = new Choice(); choice.set_count(4);
        check(true, choice, "discriminator = 1 AND count = 4 AND text IS NULL AND point.x IS NULL"); check(false, choice, "text = 'x' OR point.x <> 1");
        choice.set_text("x"); check(true, choice, "count IS NULL AND text = 'x'");
        rejects(Choice.class, "Expected NULL", "count IS 4"); rejects(Choice.class, "Use IS NULL", "count = NULL");
    }
    private static void conditions() {
        var value = telemetry();
        for (String expression : List.of("active", "NOT NOT active", "active AND id = 20", "(id = 20) = TRUE", "TRUE", "((id)) = ((20))", "(id = 1 OR active) AND NOT (id = 1)", "'GREEN' = color", "GREEN = color", "RED < color", "%0 = color",
                "color = 1", "color > 0", "color > RED", "color < BLUE", "color BETWEEN RED AND BLUE", "color IN (RED, GREEN)", "color NOT IN (0, 2)", "color = color")) check(true, value, expression, "GREEN");
        for (String expression : List.of("NOT active", "FALSE", "color = BLUE", "color < 'GREEN'", "color >= 2")) check(false, value, expression);
        rejects(Telemetry.class, "Unknown enumerator", "color = PURPLE"); rejects(Telemetry.class, "Unknown enumerator", "color IN (RED, 'PURPLE')"); rejects(Telemetry.class, "Unknown enumerator", "color = %0", "PURPLE");
        rejects(Telemetry.class, "Expected comparison", "id"); rejects(Telemetry.class, "Expected comparison", "id AND active"); rejects(Telemetry.class, "Expected comparison", "NOT label");
        rejects(Telemetry.class, "Unknown field", "absent"); rejects(Telemetry.class, "Unknown field", "id = absent"); rejects(Telemetry.class, "Unknown field", "id + absent = 1"); rejects(Telemetry.class, "Unknown field", "ABS(absent) = 1");
        // A mistyped field next to a string is an error, not the text of its name.
        for (String expression : List.of("label = absent", "absent = label", "absent = absent", "absent = 'x'", "code = X", "label IN ('a', absent)", "label BETWEEN absent AND 'z'", "label LIKE absent", "absent LIKE 'a'", "label LIKE 'a' ESCAPE a", "absent IS NULL"))
            rejects(Telemetry.class, "strings need single quotes", expression);
        check(true, value, "label <> %0", "absent"); // Parameters are values, with or without quotes.
        rejects(Telemetry.class, "numeric operands", "id + label = 1"); rejects(Telemetry.class, "numeric operands", "-active = 1"); rejects(Telemetry.class, "numeric operands", "color + 1 = 2"); rejects(Telemetry.class, "numeric operands", "+label = 'x'");
        rejects(Telemetry.class, "Unknown function", "SQRT(id) = 1"); rejects(Telemetry.class, "takes 2 arguments", "MOD(id) = 1"); rejects(Telemetry.class, "takes 1 argument", "ABS(id, 2) = 1"); rejects(Telemetry.class, "MOD requires integers", "MOD(id, 1.5) = 1");
        rejects(Telemetry.class, "ABS requires", "ABS(label) = 1"); rejects(Telemetry.class, "UPPER requires", "UPPER(id) = 'X'"); rejects(Telemetry.class, "Unexpected token", "ABS() = 1"); rejects(Telemetry.class, "Expected )", "ABS(id = 1");
        rejects(Telemetry.class, "ESCAPE requires", "label LIKE 'a' ESCAPE 'ab'"); rejects(Telemetry.class, "ESCAPE requires", "label LIKE 'a' ESCAPE label"); rejects(Telemetry.class, "Invalid escape", "label LIKE 'a!b' ESCAPE '!'"); rejects(Telemetry.class, "Invalid escape", "label LIKE 'a!' ESCAPE '!'");
        rejects(Telemetry.class, "Number out of range", "id < 1e999999999"); rejects(Telemetry.class, "Incompatible operands", "id > %0", "1e-999999999");
        // The text of a sample cannot break the filter: a pattern with an invalid escape has no result.
        value.set_label("a!"); var pattern = compile(Telemetry.class, "'a!' LIKE label ESCAPE '!'");
        assert !matches(pattern, value); pattern.checkFailure(); value.set_label("a!!"); assert matches(pattern, value); pattern.checkFailure();
        // A parameter without quotes is text next to a string, and a number, truth value or enumerator elsewhere.
        for (String text : List.of("10L", "0x1F", "42", "1.50", "TRUE", "1e999999999", "plain")) {
            value.set_label(text);
            check(true, value, "label = %0", text); check(true, value, "%0 = label", text); check(true, value, "label IN ('other', %0)", text); check(true, value, "label LIKE %0", text); check(true, value, "UPPER(label) = UPPER(%0)", text);
            check(true, value, "label BETWEEN %0 AND %0", text);
        }
        check(true, value, "id = %0", "0x14"); check(true, value, "id = %0", "20L"); check(true, value, "active = %0", "TRUE"); check(true, value, "color = %0", "1");
        rejects(Telemetry.class, "Incompatible operands", "id = %0", "'20'"); rejects(Telemetry.class, "Incompatible operands", "id = %0", "text");
        rejects(Telemetry.class, "ORDER BY is not supported", "id = 1 ORDER BY id");
    }
    /** Long lists are evaluated without recursion, also on a small stack such as that of a native thread. */
    private static void lengths() throws Exception {
        var value = telemetry(); // id 20
        String numbers = String.join(", ", java.util.stream.IntStream.range(100, 30_100).mapToObj(Integer::toString).toList());
        String comparisons = String.join(" OR ", java.util.stream.IntStream.range(100, 10_100).mapToObj(i -> "id = " + i).toList());
        var error = new Throwable[1];
        var thread = new Thread(null, () -> {
            check(false, value, "id IN (" + numbers + ")"); check(true, value, "id IN (" + numbers + ", 20)"); check(true, value, "id NOT IN (" + numbers + ")");
            check(false, value, comparisons); check(true, value, comparisons + " OR id = 20"); check(true, value, comparisons.replace(" OR ", " AND ").replace(" = ", " <> "));
        }, "small-stack", 256 * 1024);
        thread.setUncaughtExceptionHandler((t, e) -> error[0] = e); thread.start(); thread.join();
        if (error[0] != null) throw new AssertionError(error[0]);
        // Whatever still needs too much stack is reported instead of dropping samples.
        var deep = compile(Telemetry.class, "id" + " + 0".repeat(200_000) + " = 20");
        thread = new Thread(null, () -> matches(deep, value), "small-stack", 256 * 1024);
        thread.setUncaughtExceptionHandler((t, e) -> error[0] = e); thread.start(); thread.join();
        assert error[0] instanceof IllegalArgumentException e && e.getCause().getMessage().contains("nested too deeply") : error[0];
    }
    /** Random token sequences either compile or raise the documented exception. */
    private static void garbage() {
        String[] tokens = {"id", "label", "color", "active", "values[0]", "payload", "position.x", "absent", "1", "0x1F", "1.5e3", "'a%'", "%0", "%9", "TRUE", "GREEN", "NULL", "(", ")", "(", ")", ",", "+", "-", "*", "/", "=", "<", ">=", "<>",
            "AND", "OR", "NOT", "IS", "IN", "BETWEEN", "LIKE", "ESCAPE", "MOD", "ABS", "UPPER", "CARDINALITY"};
        var random = new Random(20261228); var value = telemetry(); int compiled = 0;
        for (int i = 0; i < 200_000; i++) {
            var expression = new StringBuilder();
            for (int n = 1 + random.nextInt(9); n > 0; n--) expression.append(tokens[random.nextInt(tokens.length)]).append(' ');
            ContentFilter filter;
            try { filter = compile(Telemetry.class, expression.toString(), "7"); } catch (IllegalArgumentException expected) { continue; }
            matches(filter, value); compiled++;
        }
        assert compiled > 1000 : compiled;
    }
    private static void rejection() {
        for (String expression : List.of("", "  ", "id = 1;", "id == 1", "id # 1", "id = 'open")) rejects(Telemetry.class, "", expression);
        rejects(Telemetry.class, "Missing operand", "id ="); rejects(Telemetry.class, "Missing operand", "id = 1 AND");
        rejects(Telemetry.class, "Unexpected token", "id = 1 2"); rejects(Telemetry.class, "Unexpected token", "id = 1)");
        rejects(Telemetry.class, "Expected )", "(id = 1"); rejects(Telemetry.class, "Expected )", "id IN (1");
        rejects(Telemetry.class, "Expected (", "id IN 1"); rejects(Telemetry.class, "Expected AND", "id BETWEEN 1 2");
        rejects(Telemetry.class, "Expected comparison", "id , 1"); rejects(Telemetry.class, "NOT requires", "id NOT = 1");
        rejects(Telemetry.class, "Unknown field", "absent = 1"); rejects(Telemetry.class, "Unknown field", "position.z = 1");
        rejects(Telemetry.class, "scalar field", "position = 1"); rejects(Telemetry.class, "scalar field", "payload = 1");
        rejects(Telemetry.class, "Missing parameter", "id = %1", "1"); rejects(Telemetry.class, "Invalid parameter", "id = %99999999999", "1");
        rejects(Telemetry.class, "Unterminated", "label = %0", "'open"); rejects(Telemetry.class, "Unterminated", "label = %0", "'");
        rejects(Telemetry.class, "LIKE requires", "id LIKE '1'"); rejects(Telemetry.class, "LIKE requires", "label LIKE 1");
        for (String expression : List.of("id = 'text'", "id IN (1, 'text')", "id BETWEEN 1 AND 'text'", "id BETWEEN 'text' AND 1", "active = 1", "label = 1", "color = TRUE", "code = 1"))
            rejects(Telemetry.class, "Incompatible operands", expression);
    }
    private static void failure() {
        var filter = compile(Telemetry.class, "id = 20");
        assert !filter.matches(new byte[]{0, 7, 0, 0, 1}) : "A malformed sample must not match";
        try { filter.checkFailure(); } catch (IllegalArgumentException error) { assert error.getCause() != null; return; }
        throw new AssertionError("The evaluation failure was lost");
    }
    public static void main(String[] args) throws Exception {
        env = ServiceEnvironment.createInstance(ContentFilterTest.class.getClassLoader());
        operators(); operands(); unsigned(); arithmetic(); functions(); collections(); unknown(); conditions(); lengths(); garbage(); rejection(); failure();
        System.out.println("Content filters: operators, precedence, operand types, unsigned fields, arithmetic, functions, collections, unknown values, rejection and failure reporting passed");
    }
}

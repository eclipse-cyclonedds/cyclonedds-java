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
    private static void unsigned() throws Exception {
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

        // Only the member that is active by default can be filtered, so check the promoted one by its accessor.
        var choice = new PartlyPromoted(); choice.set_raw((short) -1);
        check(true, choice, "discriminator = 0 AND raw = 65535"); check(false, choice, "raw < 0");
        choice.__default((int) 4000000000L); check(true, choice, "discriminator = 4000000000"); check(false, choice, "discriminator < 0");
        assert !PartlyPromoted.class.getMethod("get_number").isAnnotationPresent(org.eclipse.cyclonedds.topic.Unsigned.class);
        var wide = new ByWide(); wide.set_number(-1); check(true, wide, "discriminator = 18446744073709551615");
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
        for (String expression : List.of("id = 'text'", "id IN (1, 'text')", "id BETWEEN 1 AND 'text'", "id BETWEEN 'text' AND 1", "active = 1", "label = 1", "color = 1"))
            rejects(Telemetry.class, "Incompatible operands", expression);
        // Absent optional members have no SQL value, so they are refused before any sample is filtered.
        rejects(Broader.OptionalFields.class, "Filter field is null: number", "number = 1");
        rejects(XcdrTest.OptionalNew.class, "Filter field is null: payload.id", "payload.id = 1");
        // The same holds for external members without a default, which are not optional.
        rejects(ExternalKey.class, "Filter field is null: linked.x", "linked.x = 1");
    }
    private static void failure() {
        var filter = compile(Telemetry.class, "id = 20");
        assert !filter.matches(new byte[]{0, 7, 0, 0, 1}) : "A malformed sample must not match";
        try { filter.checkFailure(); } catch (IllegalArgumentException error) { assert error.getCause() != null; return; }
        throw new AssertionError("The evaluation failure was lost");
    }
    public static void main(String[] args) throws Exception {
        env = ServiceEnvironment.createInstance(ContentFilterTest.class.getClassLoader());
        operators(); operands(); unsigned(); rejection(); failure();
        System.out.println("Content filters: operators, precedence, operand types, unsigned fields, patterns, rejection and failure reporting passed");
    }
}

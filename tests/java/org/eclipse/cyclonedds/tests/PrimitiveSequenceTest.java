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

package org.eclipse.cyclonedds.tests;

import java.util.*;
import org.eclipse.cyclonedds.type.seq.*;

/** Primitive overloads of every IDL4-Java sequence, which must agree with their boxed List view. */
public final class PrimitiveSequenceTest {
    private PrimitiveSequenceTest() {}
    private static void check(List<?> actual, Object... expected) {
        assert actual.equals(Arrays.asList(expected)) : actual + " != " + Arrays.toString(expected);
    }
    private static void range(Runnable action) { Checks.rejects(IndexOutOfBoundsException.class, action); }

    public static void main(String[] args) {
        // Each block: construct, insert, replace, append a range, overwrite a range, export, reject bad ranges.
        {
            var s = new BooleanSequence(new boolean[]{true, false});
            check(s, true, false);
            s.add(1, true); check(s, true, true, false);
            s.set(0, false); check(s, false, true, false);
            assert s.add(new boolean[]{true, true, true}, 1); check(s, false, true, false, true, true);
            assert s.add(new boolean[]{true, true, true}, 0, 1); check(s, false, true, false, true, true, true);
            s.set(1, new boolean[]{false, true, true}, 1, 2); check(s, false, true, true, true, true, true);
            var exact = new boolean[6];
            assert s.toArray(exact) == exact && Arrays.equals(exact, new boolean[]{false, true, true, true, true, true});
            assert Arrays.equals(s.toArray(new boolean[0]), exact);
            var larger = s.toArray(new boolean[8]);
            assert larger.length == 8 && Arrays.equals(Arrays.copyOf(larger, 6), exact);
            range(() -> s.add(new boolean[2], 3)); range(() -> s.add(new boolean[2], 1, 2)); range(() -> s.add(new boolean[2], -1, 1));
            range(() -> s.set(5, new boolean[2], 0, 2)); range(() -> s.set(0, new boolean[2], 1, 2)); range(() -> s.set(6, true)); range(() -> s.add(7, true));
            assert s.size() == 6 && Arrays.equals(s.toArray(new boolean[0]), exact) : "A rejected range changed the sequence";
            assert new BooleanSequence(16).isEmpty() && new BooleanSequence().isEmpty();
        }
        {
            var s = new ByteSequence(new byte[]{(byte) 1, (byte) -2});
            check(s, (byte) 1, (byte) -2);
            s.add(1, (byte) 3); check(s, (byte) 1, (byte) 3, (byte) -2);
            s.set(0, (byte) 4); check(s, (byte) 4, (byte) 3, (byte) -2);
            assert s.add(new byte[]{(byte) 1, (byte) 5, (byte) 3}, 1); check(s, (byte) 4, (byte) 3, (byte) -2, (byte) 5, (byte) 3);
            assert s.add(new byte[]{(byte) 1, (byte) 5, (byte) 3}, 0, 1); check(s, (byte) 4, (byte) 3, (byte) -2, (byte) 5, (byte) 3, (byte) 1);
            s.set(1, new byte[]{(byte) -2, (byte) 1, (byte) 5}, 1, 2); check(s, (byte) 4, (byte) 1, (byte) 5, (byte) 5, (byte) 3, (byte) 1);
            var exact = new byte[6];
            assert s.toArray(exact) == exact && Arrays.equals(exact, new byte[]{(byte) 4, (byte) 1, (byte) 5, (byte) 5, (byte) 3, (byte) 1});
            assert Arrays.equals(s.toArray(new byte[0]), exact);
            var larger = s.toArray(new byte[8]);
            assert larger.length == 8 && Arrays.equals(Arrays.copyOf(larger, 6), exact);
            range(() -> s.add(new byte[2], 3)); range(() -> s.add(new byte[2], 1, 2)); range(() -> s.add(new byte[2], -1, 1));
            range(() -> s.set(5, new byte[2], 0, 2)); range(() -> s.set(0, new byte[2], 1, 2)); range(() -> s.set(6, (byte) 1)); range(() -> s.add(7, (byte) 1));
            assert s.size() == 6 && Arrays.equals(s.toArray(new byte[0]), exact) : "A rejected range changed the sequence";
            assert new ByteSequence(16).isEmpty() && new ByteSequence().isEmpty();
        }
        {
            var s = new org.eclipse.cyclonedds.type.seq.CharSequence(new char[]{'a', '\u20ac'});
            check(s, 'a', '\u20ac');
            s.add(1, 'c'); check(s, 'a', 'c', '\u20ac');
            s.set(0, 'd'); check(s, 'd', 'c', '\u20ac');
            assert s.add(new char[]{'a', 'e', 'c'}, 1); check(s, 'd', 'c', '\u20ac', 'e', 'c');
            assert s.add(new char[]{'a', 'e', 'c'}, 0, 1); check(s, 'd', 'c', '\u20ac', 'e', 'c', 'a');
            s.set(1, new char[]{'\u20ac', 'a', 'e'}, 1, 2); check(s, 'd', 'a', 'e', 'e', 'c', 'a');
            var exact = new char[6];
            assert s.toArray(exact) == exact && Arrays.equals(exact, new char[]{'d', 'a', 'e', 'e', 'c', 'a'});
            assert Arrays.equals(s.toArray(new char[0]), exact);
            var larger = s.toArray(new char[8]);
            assert larger.length == 8 && Arrays.equals(Arrays.copyOf(larger, 6), exact);
            range(() -> s.add(new char[2], 3)); range(() -> s.add(new char[2], 1, 2)); range(() -> s.add(new char[2], -1, 1));
            range(() -> s.set(5, new char[2], 0, 2)); range(() -> s.set(0, new char[2], 1, 2)); range(() -> s.set(6, 'a')); range(() -> s.add(7, 'a'));
            assert s.size() == 6 && Arrays.equals(s.toArray(new char[0]), exact) : "A rejected range changed the sequence";
            assert new org.eclipse.cyclonedds.type.seq.CharSequence(16).isEmpty() && new org.eclipse.cyclonedds.type.seq.CharSequence().isEmpty();
        }
        {
            var s = new ShortSequence(new short[]{(short) 1, (short) -2});
            check(s, (short) 1, (short) -2);
            s.add(1, (short) 3); check(s, (short) 1, (short) 3, (short) -2);
            s.set(0, (short) 4); check(s, (short) 4, (short) 3, (short) -2);
            assert s.add(new short[]{(short) 1, (short) 5, (short) 3}, 1); check(s, (short) 4, (short) 3, (short) -2, (short) 5, (short) 3);
            assert s.add(new short[]{(short) 1, (short) 5, (short) 3}, 0, 1); check(s, (short) 4, (short) 3, (short) -2, (short) 5, (short) 3, (short) 1);
            s.set(1, new short[]{(short) -2, (short) 1, (short) 5}, 1, 2); check(s, (short) 4, (short) 1, (short) 5, (short) 5, (short) 3, (short) 1);
            var exact = new short[6];
            assert s.toArray(exact) == exact && Arrays.equals(exact, new short[]{(short) 4, (short) 1, (short) 5, (short) 5, (short) 3, (short) 1});
            assert Arrays.equals(s.toArray(new short[0]), exact);
            var larger = s.toArray(new short[8]);
            assert larger.length == 8 && Arrays.equals(Arrays.copyOf(larger, 6), exact);
            range(() -> s.add(new short[2], 3)); range(() -> s.add(new short[2], 1, 2)); range(() -> s.add(new short[2], -1, 1));
            range(() -> s.set(5, new short[2], 0, 2)); range(() -> s.set(0, new short[2], 1, 2)); range(() -> s.set(6, (short) 1)); range(() -> s.add(7, (short) 1));
            assert s.size() == 6 && Arrays.equals(s.toArray(new short[0]), exact) : "A rejected range changed the sequence";
            assert new ShortSequence(16).isEmpty() && new ShortSequence().isEmpty();
        }
        {
            var s = new IntegerSequence(new int[]{1, -2});
            check(s, 1, -2);
            s.add(1, 3); check(s, 1, 3, -2);
            s.set(0, 4); check(s, 4, 3, -2);
            assert s.add(new int[]{1, 5, 3}, 1); check(s, 4, 3, -2, 5, 3);
            assert s.add(new int[]{1, 5, 3}, 0, 1); check(s, 4, 3, -2, 5, 3, 1);
            s.set(1, new int[]{-2, 1, 5}, 1, 2); check(s, 4, 1, 5, 5, 3, 1);
            var exact = new int[6];
            assert s.toArray(exact) == exact && Arrays.equals(exact, new int[]{4, 1, 5, 5, 3, 1});
            assert Arrays.equals(s.toArray(new int[0]), exact);
            var larger = s.toArray(new int[8]);
            assert larger.length == 8 && Arrays.equals(Arrays.copyOf(larger, 6), exact);
            range(() -> s.add(new int[2], 3)); range(() -> s.add(new int[2], 1, 2)); range(() -> s.add(new int[2], -1, 1));
            range(() -> s.set(5, new int[2], 0, 2)); range(() -> s.set(0, new int[2], 1, 2)); range(() -> s.set(6, 1)); range(() -> s.add(7, 1));
            assert s.size() == 6 && Arrays.equals(s.toArray(new int[0]), exact) : "A rejected range changed the sequence";
            assert new IntegerSequence(16).isEmpty() && new IntegerSequence().isEmpty();
        }
        {
            var s = new LongSequence(new long[]{1L, Long.MIN_VALUE});
            check(s, 1L, Long.MIN_VALUE);
            s.add(1, 3L); check(s, 1L, 3L, Long.MIN_VALUE);
            s.set(0, 4L); check(s, 4L, 3L, Long.MIN_VALUE);
            assert s.add(new long[]{1L, 5L, 3L}, 1); check(s, 4L, 3L, Long.MIN_VALUE, 5L, 3L);
            assert s.add(new long[]{1L, 5L, 3L}, 0, 1); check(s, 4L, 3L, Long.MIN_VALUE, 5L, 3L, 1L);
            s.set(1, new long[]{Long.MIN_VALUE, 1L, 5L}, 1, 2); check(s, 4L, 1L, 5L, 5L, 3L, 1L);
            var exact = new long[6];
            assert s.toArray(exact) == exact && Arrays.equals(exact, new long[]{4L, 1L, 5L, 5L, 3L, 1L});
            assert Arrays.equals(s.toArray(new long[0]), exact);
            var larger = s.toArray(new long[8]);
            assert larger.length == 8 && Arrays.equals(Arrays.copyOf(larger, 6), exact);
            range(() -> s.add(new long[2], 3)); range(() -> s.add(new long[2], 1, 2)); range(() -> s.add(new long[2], -1, 1));
            range(() -> s.set(5, new long[2], 0, 2)); range(() -> s.set(0, new long[2], 1, 2)); range(() -> s.set(6, 1L)); range(() -> s.add(7, 1L));
            assert s.size() == 6 && Arrays.equals(s.toArray(new long[0]), exact) : "A rejected range changed the sequence";
            assert new LongSequence(16).isEmpty() && new LongSequence().isEmpty();
        }
        {
            var s = new FloatSequence(new float[]{1f, -0.0f});
            check(s, 1f, -0.0f);
            s.add(1, Float.MAX_VALUE); check(s, 1f, Float.MAX_VALUE, -0.0f);
            s.set(0, 4f); check(s, 4f, Float.MAX_VALUE, -0.0f);
            assert s.add(new float[]{1f, 5f, Float.MAX_VALUE}, 1); check(s, 4f, Float.MAX_VALUE, -0.0f, 5f, Float.MAX_VALUE);
            assert s.add(new float[]{1f, 5f, Float.MAX_VALUE}, 0, 1); check(s, 4f, Float.MAX_VALUE, -0.0f, 5f, Float.MAX_VALUE, 1f);
            s.set(1, new float[]{-0.0f, 1f, 5f}, 1, 2); check(s, 4f, 1f, 5f, 5f, Float.MAX_VALUE, 1f);
            var exact = new float[6];
            assert s.toArray(exact) == exact && Arrays.equals(exact, new float[]{4f, 1f, 5f, 5f, Float.MAX_VALUE, 1f});
            assert Arrays.equals(s.toArray(new float[0]), exact);
            var larger = s.toArray(new float[8]);
            assert larger.length == 8 && Arrays.equals(Arrays.copyOf(larger, 6), exact);
            range(() -> s.add(new float[2], 3)); range(() -> s.add(new float[2], 1, 2)); range(() -> s.add(new float[2], -1, 1));
            range(() -> s.set(5, new float[2], 0, 2)); range(() -> s.set(0, new float[2], 1, 2)); range(() -> s.set(6, 1f)); range(() -> s.add(7, 1f));
            assert s.size() == 6 && Arrays.equals(s.toArray(new float[0]), exact) : "A rejected range changed the sequence";
            assert new FloatSequence(16).isEmpty() && new FloatSequence().isEmpty();
        }
        {
            var s = new DoubleSequence(new double[]{1.0, -0.0});
            check(s, 1.0, -0.0);
            s.add(1, Double.MIN_VALUE); check(s, 1.0, Double.MIN_VALUE, -0.0);
            s.set(0, 4.0); check(s, 4.0, Double.MIN_VALUE, -0.0);
            assert s.add(new double[]{1.0, 5.0, Double.MIN_VALUE}, 1); check(s, 4.0, Double.MIN_VALUE, -0.0, 5.0, Double.MIN_VALUE);
            assert s.add(new double[]{1.0, 5.0, Double.MIN_VALUE}, 0, 1); check(s, 4.0, Double.MIN_VALUE, -0.0, 5.0, Double.MIN_VALUE, 1.0);
            s.set(1, new double[]{-0.0, 1.0, 5.0}, 1, 2); check(s, 4.0, 1.0, 5.0, 5.0, Double.MIN_VALUE, 1.0);
            var exact = new double[6];
            assert s.toArray(exact) == exact && Arrays.equals(exact, new double[]{4.0, 1.0, 5.0, 5.0, Double.MIN_VALUE, 1.0});
            assert Arrays.equals(s.toArray(new double[0]), exact);
            var larger = s.toArray(new double[8]);
            assert larger.length == 8 && Arrays.equals(Arrays.copyOf(larger, 6), exact);
            range(() -> s.add(new double[2], 3)); range(() -> s.add(new double[2], 1, 2)); range(() -> s.add(new double[2], -1, 1));
            range(() -> s.set(5, new double[2], 0, 2)); range(() -> s.set(0, new double[2], 1, 2)); range(() -> s.set(6, 1.0)); range(() -> s.add(7, 1.0));
            assert s.size() == 6 && Arrays.equals(s.toArray(new double[0]), exact) : "A rejected range changed the sequence";
            assert new DoubleSequence(16).isEmpty() && new DoubleSequence().isEmpty();
        }
        // An unbacked List view keeps ordinary List behavior, including removal by index.
        var list = new IntegerSequence(new int[]{4, 5, 6});
        list.remove(1); check(list, 4, 6);
        assert !list.add(new int[0]) && list.add(new int[]{7}) : "add must report whether the list changed";
        System.out.println("Primitive sequences: insertion, replacement, ranges, export and bounds passed");
    }
}

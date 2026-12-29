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

import Literals.*;
import java.math.BigInteger;
import java.util.function.Consumer;
import literals_mapped.*;
import org.eclipse.cyclonedds.core.cdr.*;
import org.eclipse.cyclonedds.topic.TypeSupport;
import org.omg.dds.core.ServiceEnvironment;
import org.omg.dds.domain.DomainParticipantFactory;

/** Values emitted by the IDL compiler: defaults, range bounds, union labels, constants and key copies. */
public final class LiteralTest {
    private LiteralTest() {}
    private static <T> void range(Consumer<T> setter, T minimum, T maximum, T below, T above) {
        setter.accept(minimum); setter.accept(maximum);
        for (T value : java.util.Arrays.asList(below, above)) if (value != null) Checks.rejects(IllegalArgumentException.class, () -> setter.accept(value));
        setter.accept(minimum);
    }
    private static <T> T roundtrip(TypeSupport.Codec<T> codec, T value) {
        for (int version = 1; version <= 2; version++) {
            var writer = new CdrWriter(version); codec.write(writer, value);
            T copy = codec.read(new CdrReader(writer.toByteArray()));
            assert copy.equals(value) : copy + " != " + value;
        }
        return value;
    }
    private static void structure() {
        var value = new Ranges();
        assert value.get_tiny() == (byte) 200 && value.get_tiny_signed() == -5 && value.get_small() == (short) 40000 && value.get_small_signed() == -300;
        assert value.get_medium() == (int) 3000000000L && value.get_medium_signed() == -7 && value.get_big() == -6L && value.get_big_signed() == -3L;
        assert value.get_ratio() == 1.5f && value.get_whole_ratio() == 2f && value.get_precise() == -1.5 && value.get_whole_precise() == -2.0;
        assert value.get_maybe() == null && value.get_boxed() == 2 && value.get_letter() == 'x' && value.get_flag();
        assert value.get_text().equals("tab\tquote\"slash\\") && value.get_level() == Level.MEDIUM;
        roundtrip(Ranges.codec(), value); // Defaults satisfy their own ranges.
        range(value::set_tiny, (byte) 100, (byte) 250, (byte) 99, (byte) 251);
        range(value::set_tiny_signed, (byte) -10, (byte) 10, (byte) -11, (byte) 11);
        range(value::set_small, (short) 33000, (short) 65000, (short) 32999, (short) 65001);
        range(value::set_small_signed, (short) -400, (short) -200, (short) -401, (short) -199);
        range(value::set_medium, (int) 2500000000L, (int) 4000000000L, (int) 2499999999L, (int) 4000000001L);
        range(value::set_medium_signed, -8, -6, -9, -5);
        range(value::set_big, -16L, -2L, -17L, -1L);
        range(value::set_big_signed, -4L, 6000000000L, -5L, 6000000001L);
        range(value::set_ratio, 0.5f, 2.5f, Math.nextDown(0.5f), Math.nextUp(2.5f)); range(value::set_ratio, 1f, 2f, Float.NaN, Float.POSITIVE_INFINITY);
        range(value::set_whole_ratio, 1f, 3f, Math.nextDown(1f), Math.nextUp(3f));
        range(value::set_precise, -2.5, -0.5, Math.nextDown(-2.5), Math.nextUp(-0.5)); range(value::set_precise, -2.0, -1.0, Double.NaN, Double.NEGATIVE_INFINITY);
        range(value::set_whole_precise, -3.0, -1.0, Math.nextDown(-3.0), Math.nextUp(-1.0));
        range(value::set_wide_ratio, -3e38f, 3e38f, Float.NEGATIVE_INFINITY, Float.MAX_VALUE);
        range(value::set_wide_precise, -1e300, 1e300, Math.nextDown(-1e300), Math.nextUp(1e300));
        range(value::set_maybe, 1, 3, 0, 4); range(value::set_boxed, 1, 3, 0, 4);
        value.set_maybe(null);
        roundtrip(Ranges.codec(), value);
    }
    private static void unions() {
        var limited = new Limited();
        range(limited::set_number, -1L, 9L, -2L, 10L); assert limited.get_discriminator() == 'a'; roundtrip(Limited.codec(), limited);
        range(limited::set_ratio, -0.25f, 1f, -0.26f, 1.01f); assert limited.get_discriminator() == 'b'; roundtrip(Limited.codec(), limited);
        limited.set_text("four"); roundtrip(Limited.codec(), limited);
        Checks.rejects(IndexOutOfBoundsException.class, () -> limited.set_text("fives"));
        Checks.rejects(IllegalArgumentException.class, () -> limited.set_text("no", 'a'));
        Checks.rejects(IllegalStateException.class, limited::get_number);
        var level = new ByLevel();
        level.set_low(4); assert level.get_discriminator() == Level.LOW; roundtrip(ByLevel.codec(), level);
        level.set_high("up"); assert level.get_discriminator() == Level.HIGH; roundtrip(ByLevel.codec(), level);
        level.set_other((byte) 1); assert level.get_discriminator() == Level.MEDIUM; roundtrip(ByLevel.codec(), level);
        var unsigned = new ByUnsigned(); unsigned.set_number(1); assert unsigned.get_discriminator() == (short) 65535; roundtrip(ByUnsigned.codec(), unsigned);
        var wide = new ByWide(); wide.set_number(1); assert wide.get_discriminator() == -1L; roundtrip(ByWide.codec(), wide);
    }
    private static void constants() {
        assert Reopened.Constants.FIRST == 1 && Reopened.Constants.SECOND == 2;
        assert Reopened.Inner.Constants.THIRD == 3 && Reopened.Inner.Constants.FOURTH == 4;
        assert Literals.Constants.FAVOURITE == Level.HIGH && Literals.Constants.MASK == (byte) 0xf0 && Literals.Constants.MARK == 'q';
        assert Literals.Constants.HUGE_VALUE == -1L && Literals.Constants.NEGATIVE == -5L && Literals.Constants.HALF == 0.5f && Literals.Constants.WHOLE == 3.0;
        assert Literals.Constants.GREETING.equals("hi \"there\"");
        var permissions = new Permissions(0x83L);
        assert Literals.Constants.EVERYTHING.equals(permissions);
        assert literals_mapped.Constants.HUGE_VALUE.equals(new BigInteger("18446744073709551615"));
    }
    private static void mapped() {
        var value = new WideRanges();
        assert value.getTinyValue() == 200 && value.getSmallValue() == 40000 && value.getMediumValue() == 3000000000L;
        var top = new BigInteger("18446744073709551614"); var bottom = new BigInteger("18446744073709551600");
        assert value.getBigValue().equals(new BigInteger("18446744073709551610"));
        range(value::setTinyValue, (short) 100, (short) 250, (short) 99, (short) 256);
        range(value::setSmallValue, 33000, 65000, 32999, 65536);
        range(value::setMediumValue, 2500000000L, 4000000000L, 2499999999L, 4294967296L);
        range(value::setBigValue, bottom, top, bottom.subtract(BigInteger.ONE), top.add(BigInteger.ONE));
        roundtrip(WideRanges.codec(), value);
        var choice = new NamedChoice();
        range(choice::setFirstNumber, 1L, 4294967295L, 0L, 4294967296L); assert choice.get_discriminator() == 200 && choice.getFirstNumber() == 1; roundtrip(NamedChoice.codec(), choice);
        choice.set_Class("escaped"); assert choice.get_discriminator() == 3 && choice.get_Class().equals("escaped"); roundtrip(NamedChoice.codec(), choice);
        choice.setDiscriminator(12); assert choice.getDiscriminator() == 12 && choice.get_discriminator() == 0; roundtrip(NamedChoice.codec(), choice);
    }
    private static Keys keys(int x, int selector, String text) {
        var value = new Keys();
        value.set_corners(new Corner[]{new Corner(x, 0), new Corner(x + 1, 0)});
        var choice = new Selector(); if (selector == 1) choice.set_number(7); else choice.set_text("chosen", selector);
        value.set_selector(choice); value.set_level(Level.HIGH); value.set_permissions(new Permissions(0x81L)); value.set_text(text);
        return value;
    }
    /** Keys that need nested, element-wise or union-specific copies are rebuilt from a native instance handle. */
    private static void keyCopies() throws Exception {
        var env = ServiceEnvironment.createInstance(LiteralTest.class.getClassLoader());
        try (var participant = DomainParticipantFactory.getInstance(env).createParticipant(114); var publisher = participant.createPublisher();
             var topic = participant.createTopic("LiteralKeys", Keys.class); var writer = publisher.createDataWriter(topic);
             var externalTopic = participant.createTopic("ExternalKeys", ExternalKey.class); var externalWriter = publisher.createDataWriter(externalTopic)) {
            var handle = writer.registerInstance(keys(5, 1, "original"));
            assert !handle.equals(writer.registerInstance(keys(6, 1, "original"))) && handle.equals(writer.lookupInstance(keys(5, 1, "other")));
            var restored = writer.getKeyValue(handle);
            assert restored.get_corners()[0].get_x() == 5 && restored.get_corners()[1].get_x() == 6 && restored.get_selector().get_discriminator() == 1;
            assert restored.get_level() == Level.HIGH && restored.get_permissions().equals(new Permissions(0x81L)) && restored.get_text().isEmpty();
            var holder = keys(0, 2, "kept");
            assert writer.getKeyValue(holder, handle) == holder && holder.get_text().equals("kept") && holder.get_corners()[1].get_x() == 6;

            var external = externalWriter.registerInstance(new ExternalKey(new Corner(9, 1), "original"));
            var target = new ExternalKey(new Corner(0, 3), "kept");
            assert externalWriter.getKeyValue(target, external) == target && target.get_linked().equals(new Corner(9, 3)) && target.get_text().equals("kept");
        }
    }
    public static void main(String[] args) throws Exception {
        structure(); unions(); constants(); mapped(); keyCopies();
        System.out.println("IDL literals: defaults, ranges, union labels, constants and key copies passed");
    }
}

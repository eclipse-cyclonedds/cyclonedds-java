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
import org.omg.dds.core.*;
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
            // A new holder has no value for external members.
            assert externalWriter.getKeyValue(external).get_linked().equals(new Corner(9, 0));
            target = new ExternalKey(null, "kept");
            assert externalWriter.getKeyValue(target, external) == target && target.get_linked().equals(new Corner(9, 0)) && target.get_text().equals("kept");
            Checks.rejects(NullPointerException.class, () -> externalWriter.lookupInstance(new ExternalKey()));
            // Only the key fields of the holder matter: it can hold a value that cannot be written.
            assert externalWriter.getKeyValue(new ExternalKey(null, ""), external).get_text().isEmpty();
        }
    }
    private static InstanceHandle received(org.omg.dds.sub.DataReader<?> reader) throws Exception {
        for (int i = 0; i < 500; i++) {
            try (var samples = reader.read()) { if (samples.hasNext()) return samples.next().getInstanceHandle().immutableCopy(); }
            Thread.sleep(10);
        }
        throw new AssertionError("No sample");
    }
    /** Reads keys back through a live writer and reader. */
    private static void liveKeys() throws Exception {
        var env = ServiceEnvironment.createInstance(LiteralTest.class.getClassLoader());
        try (var participant = DomainParticipantFactory.getInstance(env).createParticipant(115); var publisher = participant.createPublisher(); var subscriber = participant.createSubscriber();
             var topic = participant.createTopic("ExternalParts", ExternalParts.class); var writer = publisher.createDataWriter(topic); var reader = subscriber.createDataReader(topic)) {
            var choice = new ExternalPart(); choice.set_corner(new Corner(1, 2));
            var pair = new Corner[]{new Corner(5, 6), new Corner(7, 8)}; var plain = new ExternalPart(); plain.set_number(4, 9);
            var handle = writer.registerInstance(new ExternalParts(3, choice, new ExternalKey(new Corner(4, 5), "text"), new Corner(6, 7), pair, plain));
            var key = writer.getKeyValue(handle);
            assert key.get_id() == 3 && key.get_choice().get_discriminator() == 1 && key.get_nested().get_linked().get_x() == 4;
            assert key.get_extra() == null && key.get_pair() == null && key.get_plain().equals(new ExternalPart());
            writer.write(new ExternalParts(3, choice, new ExternalKey(new Corner(4, 5), "text"), new Corner(6, 7), pair, plain), handle);
            assert reader.getKeyValue(new ExternalParts(), received(reader)).equals(key);
        }
        try (var participant = DomainParticipantFactory.getInstance(env).createParticipant(115); var publisher = participant.createPublisher(); var subscriber = participant.createSubscriber();
             var topic = participant.createTopic("KeyParts", KeyParts.class); var writer = publisher.createDataWriter(topic); var reader = subscriber.createDataReader(topic)) {
            var handle = writer.registerInstance(filledParts());
            writer.write(filledParts(), handle);
            var received = received(reader);
            for (int i = 0; i < 50; i++) { keyParts(holder -> writer.getKeyValue(holder, handle)); keyParts(holder -> reader.getKeyValue(holder, received)); }
            assert writer.lookupInstance(writer.getKeyValue(handle)).equals(handle);
        }
        // Topics with equal serialized keys share their instances, also if one type is final and the other appendable.
        try (var participant = DomainParticipantFactory.getInstance(env).createParticipant(115); var publisher = participant.createPublisher();
             var base = participant.createTopic("KeyBase", KeyBase.class); var owner = participant.createTopic("KeyOwner", KeyOwner.class);
             var bases = publisher.createDataWriter(base); var owners = publisher.createDataWriter(owner)) {
            var key = new KeyBase(5, "");
            var first = bases.registerInstance(key); var second = owners.registerInstance(new KeyOwner(key));
            assert bases.getKeyValue(first).equals(key) && owners.getKeyValue(second).get_base().equals(key);
        }
    }
    /** Only the key identifies an instance, so a key holder is accepted although its other external members are null. */
    private static void keyOperations() throws Exception {
        var spot = new Spot(1);
        var tagged = new Tagged(); tagged.set_id(2); tagged.set_tag(spot);
        var sensor = new Sensor(); sensor.set_id(3); sensor.set_location(spot); sensor.set_items(new java.util.ArrayList<>(java.util.List.of(tagged)));
        keyOperations(Sensor.class, sensor);
        var device = new Device(); device.set_id(4); device.set_location(spot); device.set_home(spot);
        keyOperations(Device.class, device);
        var corner = new Corner(1, 2); var part = new ExternalPart(); part.set_corner(corner);
        keyOperations(ExternalParts.class, new ExternalParts(3, part, new ExternalKey(corner, "text"), corner, new Corner[]{corner, corner}, part));
    }
    private static <T> void keyOperations(Class<T> type, T value) throws Exception {
        var env = ServiceEnvironment.createInstance(LiteralTest.class.getClassLoader());
        try (var participant = DomainParticipantFactory.getInstance(env).createParticipant(115); var publisher = participant.createPublisher(); var subscriber = participant.createSubscriber();
             var topic = participant.createTopic("KeyOperations" + type.getSimpleName(), type); var writer = publisher.createDataWriter(topic); var reader = subscriber.createDataReader(topic)) {
            var handle = writer.registerInstance(value);
            var key = writer.getKeyValue(handle);
            assert writer.lookupInstance(key).equals(handle) && writer.registerInstance(key).equals(handle) : key;
            writer.write(value, handle);
            var received = received(reader);
            assert reader.lookupInstance(reader.getKeyValue(type.getConstructor().newInstance(), received)).equals(received) : key;
            writer.dispose(InstanceHandle.nilHandle(env), key);
            writer.dispose(handle, key);
            writer.unregisterInstance(handle, key);
        }
    }
    private static KeyChoice text(String value) { var choice = new KeyChoice(); choice.set_text(value); return choice; }
    private static KeyChoice wide(long value) { var choice = new KeyChoice(); choice.set_wide(value); return choice; }
    private static KeyParts filledParts() {
        var numbers = new KeyChoice(); var values = new org.eclipse.cyclonedds.type.seq.IntegerSequence(); values.add(7); numbers.set_numbers(values);
        var other = new MutableChoice(); other.set_text("other");
        var derived = new KeyDerived(); derived.set_id(21); derived.set_note("note");
        return new KeyParts("before", text("text"), other, derived, new Corner[][]{{new Corner(1, 10), new Corner(2, 20)}, {new Corner(3, 30), new Corner(4, 40)}},
            new KeyChoice[]{numbers, text("second")}, new java.util.ArrayList<>(java.util.List.of(new Corner(5, 50))), new KeyPoint(8, 9), "name", 99);
    }
    /** The native library must not interpret the content of a holder: a union member of it can differ from the one in the key. */
    private static void keyParts(java.util.function.UnaryOperator<KeyParts> keys) {
        var value = keys.apply(new KeyParts());
        assert value.get_choice().get_discriminator() == 1 && value.get_choice().get_text().isEmpty() && value.get_other().get_text().isEmpty() : value;
        assert value.get_derived().get_id() == 21 && value.get_derived().get_note().isEmpty() : value;
        assert value.get_corners()[1][1].equals(new Corner(4, 0)) && value.get_corners()[0][1].equals(new Corner(2, 0)) : value;
        assert value.get_choices()[0].get_numbers().isEmpty() && value.get_choices()[1].get_discriminator() == 1 : value;
        assert value.get_list().equals(java.util.List.of(new Corner(5, 0))) && value.get_point().equals(new KeyPoint(8, 9)) : value;
        assert value.get_name().equals("name") && value.get_before().isEmpty() && value.get_after() == 0 : value;
        // Everything outside the key stays, also the value of a union with the same discriminator.
        var holder = filledParts(); holder.set_choice(wide(0x4141414141414141L)); holder.set_choices(new KeyChoice[]{wide(-1), text("kept")});
        holder.get_derived().set_id(0); holder.get_corners()[1][0].set_x(0); holder.set_name("");
        assert keys.apply(holder) == holder && holder.get_choice().get_text().isEmpty() && holder.get_choices()[0].get_numbers().isEmpty() : holder;
        assert holder.get_choices()[1].get_text().equals("kept") && holder.get_other().get_text().equals("other") : holder;
        assert holder.get_derived().get_id() == 21 && holder.get_derived().get_note().equals("note") : holder;
        assert holder.get_corners()[1][0].equals(new Corner(3, 30)) && holder.get_before().equals("before") && holder.get_after() == 99 && holder.get_name().equals("name") : holder;
    }
    /** The bounds of an array apply to every element. */
    private static void arrayBounds() {
        var value = new Bounded();
        value.set_numbers(new int[]{1, 3, 5}); value.set_grid(new int[][]{{0, 1}, {2, (int) 4000000000L}}); value.set_ratios(new float[]{0.5f, 1}); value.set_maybe(null); value.set_maybe(new byte[]{0, (byte) 200});
        roundtrip(Bounded.codec(), value);
        Checks.rejects(IllegalArgumentException.class, () -> value.set_numbers(new int[]{1, 2, 6})); Checks.rejects(IllegalArgumentException.class, () -> value.set_numbers(new int[]{0, 2, 3}));
        Checks.rejects(IllegalArgumentException.class, () -> value.set_grid(new int[][]{{0, 0}, {-1, 0}})); Checks.rejects(IllegalArgumentException.class, () -> value.set_ratios(new float[]{1, Float.NaN}));
        Checks.rejects(IllegalArgumentException.class, () -> value.set_maybe(new byte[]{0, (byte) 201}));
        var choice = new BoundedChoice(); choice.set_numbers(new int[]{5, 5}); Checks.rejects(IllegalArgumentException.class, () -> choice.set_numbers(new int[]{5, 6}));
    }
    private static Plain number(int value) { var plain = new Plain(); plain.set_number(value); return plain; }
    private static PlainKey plain(int value, String text) { return new PlainKey(number(value), new Plain[]{number(value), number(value)}, text); }
    /** getKeyValue keeps the value of a union in the key, also if its discriminator has no @key. */
    private static void unionKeys() throws Exception {
        var env = ServiceEnvironment.createInstance(LiteralTest.class.getClassLoader());
        try (var participant = DomainParticipantFactory.getInstance(env).createParticipant(116); var publisher = participant.createPublisher();
             var topic = participant.createTopic("PlainKeys", PlainKey.class); var writer = publisher.createDataWriter(topic)) {
            var handle = writer.registerInstance(plain(42, "original"));
            assert writer.getKeyValue(plain(42, "kept"), handle).equals(plain(42, "kept"));
        }
    }
    private static void derivedKeylist() throws Exception {
        var env = ServiceEnvironment.createInstance(LiteralTest.class.getClassLoader());
        try (var participant = DomainParticipantFactory.getInstance(env).createParticipant(116); var publisher = participant.createPublisher();
             var topic = participant.createTopic("DerivedKeys", keylist.Derived.class); var writer = publisher.createDataWriter(topic)) {
            var handle = writer.registerInstance(new keylist.Derived(new keylist.Base(1), 5));
            assert writer.lookupInstance(new keylist.Derived(new keylist.Base(2), 5)).equals(handle);
            assert writer.getKeyValue(handle).get_y() == 5;
        }
    }
    /** A structure that is not part of a key can contain a derived structure with every core. */
    private static void derivedOutsideKey() throws Exception {
        var env = ServiceEnvironment.createInstance(LiteralTest.class.getClassLoader());
        try (var participant = DomainParticipantFactory.getInstance(env).createParticipant(116); var publisher = participant.createPublisher();
             var topic = participant.createTopic("DerivedOutsideKey", nested_derived.T.class); var writer = publisher.createDataWriter(topic)) {
            var value = new nested_derived.T();
            var handle = writer.registerInstance(value);
            writer.write(value, handle);
            var other = new nested_derived.T(); other.set_i(new nested_derived.Inner(new nested_derived.Derived(new nested_derived.Base(1), 2)));
            assert writer.lookupInstance(other).equals(handle);
        }
        // A topic of the nested type itself needs a newer core.
        if (LiteralTest.class.getClassLoader().getResource("nested_keylist/T.class") != null) nested_derived.Inner.typeSupport();
        else Checks.rejects(UnsupportedOperationException.class, () -> nested_derived.Inner.typeSupport());
    }
    /** A keylist leaves the members of the base out of the key, also inside another structure. Needs a newer core. */
    private static void nestedKeylist() throws Exception {
        Class<?> type;
        try { type = Class.forName("nested_keylist.T"); }
        catch (ClassNotFoundException e) { return; }
        nestedKeylist(type);
    }
    private static <T> void nestedKeylist(Class<T> type) throws Exception {
        var base = Class.forName("nested_keylist.Base"); var derived = Class.forName("nested_keylist.Derived");
        java.util.function.BiFunction<Integer,Integer,T> make = (x, y) -> {
            try {
                Object d = derived.getConstructor(base, int.class).newInstance(base.getConstructor(int.class).newInstance(x), y);
                return type.getConstructor(derived, int.class).newInstance(d, 0);
            } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
        };
        var env = ServiceEnvironment.createInstance(LiteralTest.class.getClassLoader());
        try (var participant = DomainParticipantFactory.getInstance(env).createParticipant(116); var publisher = participant.createPublisher();
             var subscriber = participant.createSubscriber(); var topic = participant.createTopic("NestedKeylist", type);
             var reader = subscriber.createDataReader(topic); var writer = publisher.createDataWriter(topic)) {
            var five = writer.registerInstance(make.apply(1, 5));
            var one = writer.registerInstance(make.apply(1, 1));
            assert !five.equals(one);
            assert writer.lookupInstance(make.apply(2, 5)).equals(five);
            // Only y is copied into the holder.
            T holder = writer.getKeyValue(make.apply(7, 0), five);
            assert holder.equals(make.apply(7, 5)) : holder;
            writer.write(make.apply(1, 5), five); writer.write(make.apply(1, 1), one);
            writer.dispose(InstanceHandle.nilHandle(env), make.apply(1, 5));
            assert reader.lookupInstance(make.apply(3, 5)).equals(five);
            int disposed = 0;
            try (var samples = reader.take()) {
                while (samples.hasNext()) {
                    var sample = samples.next();
                    if (sample.getInstanceState() != org.omg.dds.sub.InstanceState.NOT_ALIVE_DISPOSED) continue;
                    assert sample.getInstanceHandle().equals(five);
                    disposed++;
                }
            }
            assert disposed > 0;
        }
    }
    /** A type as it was generated before serialized keys existed, around a newly generated one. */
    public static final class Older {
        Extra inner = new Extra(); String text = "";
        public static TypeSupport<Older> typeSupport() {
            var generated = Wrapper.typeSupport();
            return new TypeSupport<>(generated.typeName(), true, generated.typeInformation(), generated.typeMapping(), new TypeSupport.Codec<>() {
                public void write(CdrWriter w, Older value) {
                    int end = w.beginType(0); w.writeString(value.text); Extra.codec().write(w, value.inner); w.endType(end);
                }
                public Older read(CdrReader r) {
                    int end = r.beginType(0); var value = new Older(); value.text = r.readString(); value.inner = Extra.codec().read(r); r.endType(end); return value;
                }
                public void copyKeys(Older target, Older source) { target.inner = source.inner; }
            });
        }
    }
    private static void olderCodecs() throws Exception {
        var env = ServiceEnvironment.createInstance(LiteralTest.class.getClassLoader());
        try (var participant = DomainParticipantFactory.getInstance(env).createParticipant(116); var publisher = participant.createPublisher();
             var topic = participant.createTopic("OlderCodecs", Older.class); var writer = publisher.createDataWriter(topic)) {
            var value = new Older(); value.inner = new Extra(7, 1); value.text = "text";
            var handle = writer.registerInstance(value);
            var other = new Older(); other.inner = new Extra(7, 2);
            assert writer.lookupInstance(other).equals(handle);
            var third = new Older(); third.inner = new Extra(8, 1); third.text = "text";
            assert !writer.registerInstance(third).equals(handle);
            writer.dispose(handle, value);
            // The older codec cannot read a serialized key.
            Checks.rejects(IllegalStateException.class, () -> writer.getKeyValue(handle));
        }
    }
    public static void main(String[] args) throws Exception {
        structure(); unions(); constants(); mapped(); keyCopies(); liveKeys(); keyOperations(); arrayBounds(); unionKeys(); derivedKeylist(); derivedOutsideKey(); nestedKeylist(); olderCodecs();
        System.out.println("IDL literals: defaults, ranges, union labels, constants and key copies passed");
    }
}

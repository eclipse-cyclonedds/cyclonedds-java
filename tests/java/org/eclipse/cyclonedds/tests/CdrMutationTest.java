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

import java.nio.ByteOrder;
import java.nio.file.Path;
import java.util.*;
import java.util.jar.JarFile;
import org.eclipse.cyclonedds.core.cdr.*;
import org.eclipse.cyclonedds.topic.TypeSupport;

/**
 * Seeded mutation of serialized samples for every generated test type, in both encodings and byte orders.
 * Damaged input may only be reported as IllegalArgumentException, and whatever is accepted must survive a round trip.
 */
public final class CdrMutationTest {
    private CdrMutationTest() {}
    private static final int CORPUS = 24;
    private static final byte[] INTERESTING = {0, 1, 2, 3, 4, 7, 8, 16, 0x3f, 0x40, 0x7f, (byte) 0x80, (byte) 0xff};

    private static byte[] encode(TypeSupport<Object> type, Object value, int version, ByteOrder order) {
        var writer = new CdrWriter(version, order);
        type.codec().write(writer, value);
        return writer.toByteArray();
    }
    private static byte[] mutate(Random random, byte[] seed) {
        byte[] bytes = seed.clone();
        int edits = 1 + random.nextInt(3);
        for (int i = 0; i < edits; i++) {
            int size = bytes.length, at = 4 + random.nextInt(Math.max(1, size - 4));
            switch (random.nextInt(6)) {
                case 0 -> bytes = Arrays.copyOf(bytes, Math.max(4, random.nextInt(size + 1))); // Truncate.
                case 1 -> bytes = Arrays.copyOf(bytes, size + 1 + random.nextInt(24)); // Append zeros.
                case 2 -> { // Insert small bytes, turning zero lengths into content.
                    int count = 4 * (1 + random.nextInt(4));
                    var larger = new byte[size + count]; at = Math.min(at, size);
                    System.arraycopy(bytes, 0, larger, 0, at); System.arraycopy(bytes, at, larger, at + count, size - at);
                    for (int j = 0; j < count; j++) larger[at + j] = random.nextInt(3) == 0 ? (byte) (1 + random.nextInt(8)) : 0;
                    bytes = larger;
                }
                case 3 -> { if (at < size) bytes[at] = INTERESTING[random.nextInt(INTERESTING.length)]; }
                case 4 -> { if (at < size) bytes[at] ^= (byte) (1 << random.nextInt(8)); }
                default -> { if (at < size) bytes[at] = (byte) random.nextInt(256); }
            }
        }
        return bytes;
    }
    /** Every generated type in the archive, in a stable order. */
    @SuppressWarnings("unchecked") private static Map<String, TypeSupport<Object>> types() throws Exception {
        Path archive = Path.of(BindingTest.Telemetry.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        var result = new TreeMap<String, TypeSupport<Object>>();
        try (var jar = new JarFile(archive.toFile())) {
            for (var entry : Collections.list(jar.entries())) {
                if (!entry.getName().endsWith(".class") || entry.getName().contains("$")) continue;
                String name = entry.getName().substring(0, entry.getName().length() - 6).replace('/', '.');
                var type = Class.forName(name);
                try { result.put(name, (TypeSupport<Object>) type.getMethod("$typeSupport$" + type.getSimpleName()).invoke(null)); }
                catch (NoSuchMethodException ignored) { /* Enumerations, bit masks and constants have no type support. */ }
                catch (java.lang.reflect.InvocationTargetException e) {
                    // The core cannot create a topic of a few types, which are only tested as members of others.
                    if (!(e.getCause() instanceof UnsupportedOperationException)) throw e;
                }
            }
        }
        return result;
    }
    private static Object initial(String type) throws ReflectiveOperationException {
        Object value = Class.forName(type).getConstructor().newInstance();
        // External structures have no default, so these default values are incomplete.
        if (value instanceof Broader.RecursiveChoice choice) choice.set_number(1);
        if (value instanceof Literals.ExternalKey key) key.set_linked(new Literals.Corner());
        if (value instanceof Literals.Tagged tagged) tagged.set_tag(new Literals.Spot());
        if (value instanceof Literals.Sensor sensor) sensor.set_location(new Literals.Spot());
        if (value instanceof Literals.DeviceBase device) device.set_location(new Literals.Spot());
        if (value instanceof Literals.Device device) device.set_home(new Literals.Spot());
        if (value instanceof Literals.ExternalParts parts) {
            parts.set_choice(new Literals.ExternalPart()); parts.set_nested(new Literals.ExternalKey(new Literals.Corner(), "")); parts.set_extra(new Literals.Corner());
            parts.set_pair(new Literals.Corner[]{new Literals.Corner(), new Literals.Corner()});
        }
        return value;
    }
    public static void main(String[] args) throws Exception {
        long seed = args.length > 0 ? Long.parseLong(args[0]) : 20261228L;
        int iterations = args.length > 1 ? Integer.parseInt(args[1]) : 1500;
        int accepted = 0, rejected = 0;
        var types = types();
        assert types.size() > 50 : types.keySet();
        for (var entry : types.entrySet()) for (int version = 1; version <= 2; version++)
                for (var order : List.of(ByteOrder.LITTLE_ENDIAN, ByteOrder.BIG_ENDIAN)) {
            var type = entry.getValue();
            var random = new Random(seed ^ entry.getKey().hashCode() * 31L ^ version ^ order.toString().hashCode());
            var corpus = new ArrayList<byte[]>();
            corpus.add(encode(type, initial(entry.getKey()), version, order));
            for (int i = 0; i < iterations; i++) {
                byte[] input = mutate(random, corpus.get(random.nextInt(corpus.size())));
                Object value;
                String context = entry.getKey() + " XCDR" + version + " " + order + " " + HexFormat.of().formatHex(input);
                try { value = type.codec().read(new CdrReader(input)); accepted++; }
                catch (IllegalArgumentException expected) { rejected++; continue; }
                catch (RuntimeException | Error error) { throw new AssertionError("Unexpected failure for " + context, error); }
                byte[] copy;
                try {
                    copy = encode(type, value, version, order);
                    Object again = type.codec().read(new CdrReader(copy));
                    assert value.equals(again) && value.hashCode() == again.hashCode() : value + " became " + again + " for " + context;
                } catch (RuntimeException error) { throw new AssertionError("Accepted value cannot be written: " + context, error); }
                // Accepted, richer values seed further mutations.
                if (corpus.size() < CORPUS) corpus.add(copy); else corpus.set(1 + random.nextInt(CORPUS - 1), copy);
            }
        }
        assert accepted > 10_000 && rejected > 10_000 : accepted + " accepted, " + rejected + " rejected";
        System.out.println("CDR mutation: " + types.size() + " types, " + accepted + " accepted and " + rejected + " rejected inputs passed");
    }
}

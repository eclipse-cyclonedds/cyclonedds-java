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

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.function.UnaryOperator;
import java.util.zip.*;
import org.eclipse.cyclonedds.internal.NativeLoader;

/** Checks failure behavior of the distributable JAR in isolated JVMs. */
public final class NativeBundleTest {
    private NativeBundleTest() {}
    public static final class Probe {
        private Probe() {}
        public static void main(String[] args) {
            try { NativeLoader.load(); throw new AssertionError("Expected native loading to fail"); }
            catch (UnsatisfiedLinkError error) {
                assert error.getMessage().contains(args[0]) : error;
            }
        }
    }
    private static String javaExecutable;
    private static void probe(Path bundle, Path temp, String message, boolean foreignArchitecture) throws Exception {
        String tests = Path.of(NativeBundleTest.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
        var command = new ArrayList<>(List.of(javaExecutable, "-ea", "-Djava.io.tmpdir=" + temp));
        if (foreignArchitecture) command.add("-Dos.arch=unsupported-test");
        command.addAll(List.of("-cp", tests + File.pathSeparator + bundle, Probe.class.getName(), message));
        var process = new ProcessBuilder(command).redirectErrorStream(true).start();
        if (!process.waitFor(10, java.util.concurrent.TimeUnit.SECONDS)) {
            process.destroyForcibly(); process.waitFor(); throw new AssertionError("Native loader probe timed out");
        }
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assert process.exitValue() == 0 : output;
        try (var files = Files.list(temp)) { assert files.findAny().isEmpty() : "Extraction directory was not cleaned"; }
    }
    /** Copies a bundle, rewriting its library manifest. */
    private static Path damage(Path original, Path target, UnaryOperator<String> manifest) throws IOException {
        boolean changed = false;
        try (var input = new ZipFile(original.toFile()); var output = new ZipOutputStream(Files.newOutputStream(target))) {
            var entries = input.entries();
            while (entries.hasMoreElements()) {
                var entry = entries.nextElement();
                byte[] bytes;
                try (var stream = input.getInputStream(entry)) { bytes = stream.readAllBytes(); }
                if (entry.getName().endsWith("/libraries.list")) {
                    bytes = manifest.apply(new String(bytes, StandardCharsets.UTF_8)).getBytes(StandardCharsets.UTF_8); changed = true;
                }
                output.putNextEntry(new ZipEntry(entry.getName())); output.write(bytes); output.closeEntry();
            }
        }
        assert changed;
        return target;
    }
    public static void main(String[] args) throws Exception {
        javaExecutable = args.length > 1 ? args[1] : Path.of(System.getProperty("java.home"), "bin", "java").toString();
        Path original = Path.of(args[0]);
        try (var bundle = new ZipFile(original.toFile())) {
            assert bundle.stream().noneMatch(entry -> entry.getName().contains("/patches/") || entry.getName().endsWith(".patch"))
                : "The runtime must use the unmodified core without bundled patches";
        }
        Path directory = Files.createTempDirectory("cyclonedds-bundle-test-");
        Path extraction = Files.createDirectory(directory.resolve("extraction"));
        Path damaged = directory.resolve("damaged.jar");
        try {
            String checksum = "0".repeat(64);
            var cases = new LinkedHashMap<String, UnaryOperator<String>>();
            cases.put("Checksum mismatch", text -> (text.charAt(0) == '0' ? '1' : '0') + text.substring(1));
            cases.put("Empty native library manifest", text -> "\n \n");
            cases.put("Missing bundled library absent.so", text -> text + checksum + " absent.so\n"); // After valid libraries were extracted.
            for (var damage : cases.entrySet()) probe(damage(original, damaged, damage.getValue()), extraction, damage.getKey(), false);
            for (String line : List.of("checksum", checksum, "abc library.so", checksum + " ../library.so", checksum + " .hidden"))
                probe(damage(original, damaged, text -> line + "\n" + text), extraction, "Invalid native library manifest", false);
            probe(original, extraction, "does not contain natives", true);
        } finally {
            try (var paths = Files.walk(directory)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
            }
        }
        System.out.println("Native bundle: corrupted resources, invalid manifests, unsupported platform and extraction cleanup passed");
    }
}

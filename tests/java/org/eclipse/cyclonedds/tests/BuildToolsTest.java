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

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.function.Consumer;
import java.util.jar.JarFile;
import java.util.zip.*;
import org.eclipse.cyclonedds.idlc.*;

/** Checks that the compiler launcher and the JAR assembler refuse damaged archives, with small synthetic ones. */
public final class BuildToolsTest {
    private BuildToolsTest() {}
    private static final String VERSION = "1.2.3";
    private static final String METADATA = "META-INF/cyclonedds/bundle.properties";
    private static final String COMPILER = "META-INF/cyclonedds-idlc/", RUNTIME = "org/eclipse/cyclonedds/native/";
    private static final String LAUNCHER = "org/eclipse/cyclonedds/idlc/Idlc.class", LOADER = "org/eclipse/cyclonedds/internal/NativeLoader.class";
    private static Path root;
    private static int archives;

    private interface Action { void run() throws Exception; }
    private static void rejects(Class<? extends Exception> type, String message, Action action) throws Exception {
        try { action.run(); }
        catch (Exception error) { assert type.isInstance(error) && error.getMessage().contains(message) : error; return; }
        throw new AssertionError("Expected failure: " + message);
    }
    private static String line(String content, String name) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content.getBytes(StandardCharsets.UTF_8))) + " " + name + "\n";
    }
    /** The entries of a valid platform JAR. */
    private static Map<String, String> platform(String kind, String platform) throws Exception {
        var entries = new LinkedHashMap<String, String>();
        entries.put(METADATA, "version=" + VERSION + "\nkind=" + kind + "\nplatform=" + platform + "\n");
        entries.put("META-INF/NOTICE", "notice");
        if (kind.equals("compiler")) {
            String prefix = COMPILER + platform + "/";
            entries.put(LAUNCHER, "class"); entries.put("META-INF/cyclonedds/LICENSE-mcpp", "license");
            entries.put(prefix + "compiler.properties", "platform=" + platform + "\nexecutable=bin/idlc\nbackend=lib/backend\n");
            entries.put(prefix + "bin/idlc", "program"); entries.put(prefix + "lib/backend", "library");
            entries.put(prefix + "files.sha256", line("program", "bin/idlc") + line("library", "lib/backend"));
        } else {
            String prefix = RUNTIME + platform + "/";
            entries.put(LOADER, "class"); entries.put(prefix + "libddsc", "library");
            entries.put(prefix + "libraries.list", line("library", "libddsc"));
        }
        return entries;
    }
    private static Path archive(Map<String, String> entries) throws IOException {
        Path file = root.resolve("archive-" + archives++ + ".jar");
        try (var jar = new ZipOutputStream(Files.newOutputStream(file))) {
            for (var entry : entries.entrySet()) {
                jar.putNextEntry(new ZipEntry(entry.getKey())); jar.write(entry.getValue().getBytes(StandardCharsets.UTF_8)); jar.closeEntry();
            }
        }
        return file;
    }
    private static Path archive(String kind, String platform, Consumer<Map<String, String>> change) throws Exception {
        var entries = platform(kind, platform); change.accept(entries); return archive(entries);
    }

    private static void hosts() throws Exception {
        String name = System.getProperty("os.name"), architecture = System.getProperty("os.arch");
        try {
            for (var host : Map.of("Mac OS X/aarch64", "macos-aarch64", "Darwin/x86_64", "macos-x86_64", "Linux/amd64", "linux-x86_64",
                    "Linux/arm64", "linux-aarch64", "Windows 11/amd64", "windows-x86_64").entrySet()) {
                String[] parts = host.getKey().split("/");
                System.setProperty("os.name", parts[0]); System.setProperty("os.arch", parts[1]);
                assert Idlc.platform().equals(host.getValue()) : host.getKey() + ": " + Idlc.platform();
            }
            for (String host : List.of("SunOS/amd64", "Linux/riscv64")) {
                String[] parts = host.split("/");
                System.setProperty("os.name", parts[0]); System.setProperty("os.arch", parts[1]);
                rejects(IllegalArgumentException.class, "Unsupported IDL compiler host", Idlc::platform);
            }
        } finally { System.setProperty("os.name", name); System.setProperty("os.arch", architecture); }
    }

    private static void refuses(String message, Consumer<Map<String, String>> change) throws Exception {
        Path file = archive("compiler", Idlc.platform(), change), temporary = root.resolve("temporary");
        rejects(IOException.class, message, () -> Idlc.open(file, temporary).close());
        try (var files = Files.list(temporary)) { assert files.findAny().isEmpty() : "Extracted files left behind"; }
    }
    private static void launcher() throws Exception {
        String prefix = COMPILER + Idlc.platform() + "/", settings = prefix + "compiler.properties", files = prefix + "files.sha256";
        String program = line("program", "bin/idlc"), library = line("library", "lib/backend");
        Path temporary = root.resolve("temporary");
        try (var compiler = Idlc.open(archive("compiler", Idlc.platform(), e -> {}), temporary); var extracted = Files.walk(temporary)) {
            assert compiler != null && extracted.filter(Files::isRegularFile).count() == 2;
        }
        try (var left = Files.list(temporary)) { assert left.findAny().isEmpty() : "close() must delete the compiler"; }
        refuses("does not contain an IDL compiler", e -> e.remove(settings));
        refuses("IDL compiler is for null", e -> e.put(settings, ""));
        refuses("IDL compiler is for other", e -> e.put(settings, "platform=other\n"));
        refuses("Missing compiler resource: files.sha256", e -> e.remove(files));
        refuses("Missing compiler resource: lib/backend", e -> e.remove(prefix + "lib/backend"));
        refuses("checksum mismatch: bin/idlc", e -> e.put(prefix + "bin/idlc", "changed"));
        refuses("Duplicate compiler entry: bin/idlc", e -> e.put(files, program + program + library));
        for (String path : List.of("../escape", "bin/../escape", "/bin/idlc", "lib/.hidden", "other/idlc", "bin/sub/idlc"))
            refuses("Invalid compiler manifest", e -> e.put(files, "0".repeat(64) + " " + path + "\n"));
        refuses("Invalid compiler manifest", e -> e.put(files, "A".repeat(64) + " bin/idlc\n"));
        refuses("Invalid compiler manifest", e -> e.put(files, "0".repeat(63) + " bin/idlc\n"));
        String host = "platform=" + Idlc.platform() + "\n";
        for (String incomplete : List.of("", "executable=bin/idlc\n", "backend=lib/backend\n", "executable=lib/backend\nbackend=lib/backend\n",
                "executable=bin/idlc\nbackend=bin/idlc\n", "executable=bin/absent\nbackend=lib/backend\n", "executable=bin/idlc\nbackend=lib/absent\n"))
            refuses("manifest is incomplete", e -> e.put(settings, host + incomplete));
        refuses("manifest is incomplete", e -> e.put(files, ""));
    }
    /** A shell script in place of the compiler shows how it is started. */
    private static void process() throws Exception {
        if (Idlc.platform().startsWith("windows-")) { System.out.println("No shell scripts on Windows; skipped"); return; }
        String script = "#!/bin/sh\necho \"$2|$3|$4|$(pwd)|$LD_LIBRARY_PATH\"\necho problem >&2\nif [ \"$3\" = wait ]; then exec sleep 60; fi\nexit $4\n";
        String prefix = COMPILER + Idlc.platform() + "/", manifest = line(script, "bin/idlc") + line("library", "lib/backend");
        Path file = archive("compiler", Idlc.platform(), e -> { e.put(prefix + "bin/idlc", script); e.put(prefix + "files.sha256", manifest); });
        Path work = Files.createDirectory(root.resolve("work dir")).toRealPath();
        try (var compiler = Idlc.open(file, root.resolve("temporary"))) {
            var output = new ArrayList<String>();
            compiler.generate(List.of("two words", "0"), work, output::add);
            String[] parts = output.get(0).split("\\|");
            assert parts[0].endsWith("lib" + java.io.File.separator + "backend") && parts[1].equals("two words") && parts[3].equals(work.toString()) : output;
            assert Path.of(parts[0]).getParent().equals(Path.of(parts[4])) : output;
            assert output.get(1).equals("problem") : output;
            output.clear();
            rejects(IOException.class, "exited with status 3", () -> compiler.generate(List.of("fail", "3"), work, output::add));
            assert output.contains("problem") : "Diagnostics of a failure were lost";
            // A consumer that throws must not leave the compiler running.
            long start = System.nanoTime();
            rejects(IllegalStateException.class, "stop", () -> compiler.generate(List.of("wait", "0"), work, text -> { throw new IllegalStateException("stop"); }));
            assert System.nanoTime() - start < 30_000_000_000L : "Waited for the compiler";
            assert ProcessHandle.current().children().noneMatch(ProcessHandle::isAlive) : "Compiler still running";
        }
    }

    private static void assemble(Path output, String kind, String required, Path... inputs) throws IOException {
        UniversalJar.assemble(output, VERSION, kind, Set.of(required.split(",")), List.of(inputs));
    }
    private static void refuses(String message, String kind, Consumer<Map<String, String>> change) throws Exception {
        Path input = archive(kind, "linux-x86_64", change), output = root.resolve("refused/output.jar");
        Files.createDirectories(output.getParent()); Files.writeString(output, "previous");
        rejects(IOException.class, message, () -> assemble(output, kind, "linux-x86_64", input));
        assert Files.readString(output).equals("previous") : "A refused input must keep the previous JAR";
    }
    private static void assembler() throws Exception {
        String compiler = COMPILER + "linux-x86_64/", runtime = RUNTIME + "linux-x86_64/";
        for (String kind : List.of("runtime", "compiler")) {
            refuses("Missing platform resource: " + METADATA, kind, e -> e.remove(METADATA));
            refuses("Version mismatch", kind, e -> e.put(METADATA, "kind=" + kind + "\nplatform=linux-x86_64\n"));
            refuses("Invalid platform in", kind, e -> e.put(METADATA, "version=" + VERSION + "\nkind=" + kind + "\n"));
            refuses("Invalid platform in", kind, e -> e.put(METADATA, "version=" + VERSION + "\nkind=" + kind + "\nplatform=plan9-x86_64\n"));
            refuses("Expected a platform compiler/runtime JAR", kind, e -> e.put(METADATA, "version=" + VERSION + "\nkind=universal-" + kind + "\nplatform=linux-x86_64\n"));
            refuses("Invalid JAR resource path", kind, e -> e.put("META-INF/../escape", ""));
            refuses("Invalid JAR resource path", kind, e -> e.put("/absolute", ""));
            refuses("Invalid JAR resource path", kind, e -> e.put("back\\slash", ""));
            for (String prefix : List.of(COMPILER, RUNTIME))
                refuses("Unexpected foreign native resource", kind, e -> e.put(prefix + "macos-aarch64/extra", ""));
        }
        refuses("Missing platform resource: " + runtime + "libraries.list", "runtime", e -> e.remove(runtime + "libraries.list"));
        refuses("Empty platform manifest", "runtime", e -> e.put(runtime + "libraries.list", ""));
        refuses("Invalid platform manifest", "runtime", e -> e.put(runtime + "libraries.list", "0".repeat(64) + " ../libddsc\n"));
        String library = line("library", "libddsc");
        refuses("Duplicate platform manifest entry", "runtime", e -> e.put(runtime + "libraries.list", library + library));
        refuses("Platform checksum mismatch", "runtime", e -> e.put(runtime + "libddsc", "changed"));
        refuses("missing " + LOADER, "runtime", e -> e.remove(LOADER));
        refuses("Unexpected compiler resource", "runtime", e -> e.put(LAUNCHER, ""));
        refuses("Unexpected compiler resource", "runtime", e -> e.put("META-INF/maven/plugin.xml", ""));
        refuses("Invalid platform manifest", "compiler", e -> e.put(compiler + "files.sha256", "0".repeat(64) + " idlc\n"));
        for (String settings : List.of("", "executable=bin/idlc\n", "executable=bin/absent\nbackend=lib/backend\n", "executable=lib/backend\nbackend=lib/backend\n",
                "executable=bin/idlc\nbackend=bin/idlc\n", "executable=bin/idlc\nbackend=lib/absent\n"))
            refuses("Incomplete compiler manifest", "compiler", e -> e.put(compiler + "compiler.properties", settings));
        refuses("Compiler platform mismatch", "compiler", e -> e.put(compiler + "compiler.properties", "platform=linux-aarch64\nexecutable=bin/idlc\nbackend=lib/backend\n"));
        for (String entry : List.of(LAUNCHER, "META-INF/cyclonedds/LICENSE-mcpp")) refuses("missing " + entry, "compiler", e -> e.remove(entry));
        for (String entry : List.of(LOADER, "org/omg/dds/Extra.class")) refuses("Unexpected runtime resource", "compiler", e -> e.put(entry, ""));

        Path linux = archive(platform("runtime", "linux-x86_64")), output = root.resolve("new directory/universal.jar");
        Path different = archive("runtime", "linux-aarch64", e -> e.put("META-INF/NOTICE", "other notice"));
        rejects(IOException.class, "Conflicting platform build resource: META-INF/NOTICE", () -> assemble(output, "runtime", "linux-x86_64", linux, different));
        rejects(IOException.class, "Expected --kind", () -> assemble(output, "both", "linux-x86_64", linux));
        rejects(IOException.class, "Invalid required platform list", () -> assemble(output, "runtime", "plan9-x86_64", linux));
        rejects(IOException.class, "Invalid required platform list", () -> UniversalJar.assemble(output, VERSION, "runtime", Set.of(), List.of(linux)));
        assert !Files.exists(output);
        // The complete JAR cannot replace a directory that is not empty.
        Path occupied = Files.createDirectories(root.resolve("target/occupied"));
        Files.writeString(occupied.resolve("file"), "");
        rejects(IOException.class, "occupied", () -> assemble(occupied, "runtime", "linux-x86_64", linux));
        try (var files = Files.list(occupied.getParent())) { assert files.count() == 1 : "Temporary JAR left behind"; }
    }
    private static void commandLine() throws Exception {
        Path inputs = Files.createDirectories(root.resolve("inputs/nested")).getParent(), output = root.resolve("command/universal.jar");
        Files.move(archive(platform("compiler", "linux-x86_64")), inputs.resolve("linux.jar"));
        Files.move(archive(platform("compiler", "macos-aarch64")), inputs.resolve("nested/macos.jar"));
        Files.writeString(inputs.resolve("ignored.txt"), "not a JAR");
        Path windows = archive(platform("compiler", "windows-x86_64"));
        UniversalJar.main(new String[]{"--kind", "compiler", "--output", output.toString(), "--version", VERSION,
            "--platforms", "linux-x86_64,macos-aarch64", "--platforms", "windows-x86_64", "--input-dir", inputs.toString(), windows.toString()});
        try (var jar = new JarFile(output.toFile()); var index = jar.getInputStream(jar.getEntry(COMPILER + "platforms.list"))) {
            assert new String(index.readAllBytes(), StandardCharsets.UTF_8).equals("linux-x86_64\nmacos-aarch64\nwindows-x86_64\n");
            assert jar.getManifest().getMainAttributes().getValue("Main-Class").equals(Idlc.class.getName());
        }
        var complete = List.of("--kind", "compiler", "--output", output.toString(), "--version", VERSION, "--platforms", "windows-x86_64", windows.toString());
        for (int missing = 0; missing < complete.size(); missing += 2) {
            var arguments = new ArrayList<>(complete);
            arguments.subList(missing, Math.min(missing + 2, arguments.size())).clear();
            rejects(IllegalArgumentException.class, "Usage: UniversalJar", () -> UniversalJar.main(arguments.toArray(String[]::new)));
        }
        // An option at the end has no value.
        for (String option : List.of("--kind", "--output", "--version", "--platforms", "--input-dir")) {
            var arguments = new ArrayList<>(complete); arguments.add(option);
            rejects(IllegalArgumentException.class, "Usage: UniversalJar", () -> UniversalJar.main(arguments.toArray(String[]::new)));
        }
    }
    public static void main(String[] args) throws Exception {
        root = Files.createTempDirectory("cyclonedds build tools test ").toRealPath();
        try { hosts(); launcher(); process(); assembler(); commandLine(); }
        finally {
            try (var paths = Files.walk(root)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
            }
        }
        System.out.println("Build tools: hosts, damaged archives, compiler process and command line passed");
    }
}

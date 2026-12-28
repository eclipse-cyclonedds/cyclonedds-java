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
import java.nio.file.*;
import java.util.*;
import org.eclipse.cyclonedds.idlc.IdlGenerator;

/** Incremental source generation shared by the Maven goal: change tracking, ownership of the output and failures. */
public final class IdlGeneratorTest {
    private IdlGeneratorTest() {}
    private static Path tool, root, sources, include, output, temporary;
    private static final List<String> log = new ArrayList<>();

    private static boolean generate(Path from, List<Path> includes, String... defines) throws Exception {
        log.clear();
        return IdlGenerator.generate(tool, from, output, includes, List.of(defines), temporary, log::add);
    }
    private static boolean generate() throws Exception { return generate(sources, List.of(include)); }
    private static void rejects(String message, Path from, Path to, List<Path> includes) throws Exception {
        log.clear();
        try { IdlGenerator.generate(tool, from, to, includes, List.of(), temporary, log::add); }
        catch (IOException error) { assert error.getMessage().contains(message) : error; return; }
        throw new AssertionError("Expected failure: " + message);
    }
    /** Relative path to content for every generated Java source, less the header lines naming the paths used. */
    private static Map<String, String> generated() throws IOException {
        var result = new TreeMap<String, String>();
        try (var files = Files.walk(output)) {
            for (Path file : files.filter(p -> p.toString().endsWith(".java")).toList())
                result.put(output.relativize(file).toString().replace('\\', '/'), Files.readString(file).replaceAll("(?m)^  (Source|File name): .*$", ""));
        }
        return result;
    }
    /** Neither success nor failure may leave staging, backup or extracted compiler files behind. */
    private static void clean() throws IOException {
        try (var files = Files.list(output.getParent())) {
            assert files.noneMatch(p -> p.getFileName().toString().startsWith(".cyclonedds-")) : "Staging directory left behind";
        }
        if (Files.exists(temporary)) try (var files = Files.list(temporary)) { assert files.findAny().isEmpty() : "Compiler left behind"; }
    }
    private static Path link(String name, Path target) throws IOException {
        try { return Files.createSymbolicLink(root.resolve(name), target); }
        catch (UnsupportedOperationException | FileSystemException error) { return null; } // Windows needs a privilege.
    }
    private static void changes() throws Exception {
        assert generate(sources, List.of()) && generated().isEmpty() : "Missing sources are an empty input";
        assert !generate(sources, List.of());
        Files.createDirectories(sources.resolve("nested"));
        Files.writeString(include.resolve("Common.idl"), "module Common { const long SIZE = 3; };\n");
        Files.writeString(sources.resolve("One.idl"), "#include \"Common.idl\"\nmodule Gen { @final struct One { long values[Common::SIZE]; }; };\n");
        Files.writeString(sources.resolve("nested/Two.idl"), "module Gen { struct Two {\n#ifdef WIDE\nlong long value;\n#else\nlong value;\n#endif\n}; };\n");
        Files.writeString(sources.resolve("ignored.txt"), "not IDL");
        assert generate() : log;
        var first = generated();
        assert first.containsKey("Gen/One.java") && first.containsKey("Gen/Two.java") : first.keySet();
        clean();
        assert !generate() && generated().equals(first) : "Unchanged input must not regenerate";

        // Generated files are owned by the generator: edits, additions and removals are all repaired.
        Path one = output.resolve("Gen/One.java");
        Files.writeString(one, "tampered");
        assert generate() && generated().equals(first);
        Files.writeString(output.resolve("Gen/Stale.java"), "stale");
        assert generate() && generated().equals(first);
        Files.delete(one);
        assert generate() && generated().equals(first);

        assert generate(sources, List.of(include), "WIDE") && !generated().get("Gen/Two.java").equals(first.get("Gen/Two.java"));
        assert !generate(sources, List.of(include), "WIDE");
        assert generate() && generated().equals(first);
        Files.writeString(include.resolve("Common.idl"), "module Common { const long SIZE = 4; };\n");
        assert generate() && !generated().get("Gen/One.java").equals(first.get("Gen/One.java")) : "An include change must regenerate";
        Files.delete(sources.resolve("nested/Two.idl"));
        assert generate() && !Files.exists(output.resolve("Gen/Two.java")) : "Output of a removed IDL file must disappear";
        clean();
    }
    private static void failures() throws Exception {
        var before = generated();
        Path broken = sources.resolve("Broken.idl");
        Files.writeString(broken, "module Gen { struct Broken { missing_type value; }; };\n");
        rejects("exited with status", sources, output, List.of(include));
        assert log.stream().anyMatch(line -> line.contains("missing_type")) : "Compiler diagnostics were lost: " + log;
        assert generated().equals(before) : "A failed compilation must keep the previous output";
        clean();
        Files.delete(broken);
        assert !generate() : "The kept output is still up to date";

        rejects("include directory does not exist", sources, output, List.of(root.resolve("absent")));
        rejects("must be separate", sources, sources, List.of());
        rejects("must be separate", sources, sources.resolve("generated"), List.of());
        rejects("must be separate", output.resolve("idl"), output, List.of());
        rejects("must be separate", sources, include.resolve("generated"), List.of(include));
        rejects("is not a directory", sources.resolve("One.idl"), output, List.of());
        Path unmanaged = Files.createDirectory(root.resolve("unmanaged"));
        Path mine = Files.writeString(unmanaged.resolve("Mine.java"), "mine");
        rejects("Refusing to replace", sources, unmanaged, List.of(include));
        assert Files.readString(mine).equals("mine");
        rejects("is not a directory", sources, mine, List.of(include));
        Files.delete(mine); // An empty directory, as created by some IDEs, may be adopted.
        assert IdlGenerator.generate(tool, sources, unmanaged, List.of(include), List.of(), temporary, log::add);
        assert Files.exists(unmanaged.resolve("Gen/One.java"));
    }
    private static void links() throws Exception {
        Path target = Files.createDirectory(root.resolve("link-target"));
        Path linkedOutput = link("linked-output", target);
        if (linkedOutput == null) { System.out.println("Symbolic links unavailable; skipped"); return; }
        rejects("cannot be a symlink", sources, linkedOutput, List.of(include));
        var expected = generated();
        Path linkedSources = link("linked-sources", sources), linkedInclude = link("linked-include", include);
        assert generate(linkedSources, List.of(linkedInclude));
        assert generated().equals(expected) : "A linked source directory generated " + generated().keySet();
        assert !generate(linkedSources, List.of(linkedInclude));
        Files.writeString(include.resolve("Common.idl"), "module Common { const long SIZE = 5; };\n");
        assert generate(linkedSources, List.of(linkedInclude)) : "A change in a linked include directory was missed";
        assert !generated().equals(expected);
    }
    public static void main(String[] args) throws Exception {
        tool = Path.of(args[0]);
        root = Files.createTempDirectory("cyclonedds-generator-test-").toRealPath();
        sources = root.resolve("idl"); output = root.resolve("target/generated"); temporary = root.resolve("temporary");
        include = Files.createDirectory(root.resolve("include"));
        try { changes(); failures(); links(); clean(); }
        finally {
            try (var paths = Files.walk(root)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
            }
        }
        System.out.println("IDL generation: change tracking, output ownership, failures and linked inputs passed");
    }
}

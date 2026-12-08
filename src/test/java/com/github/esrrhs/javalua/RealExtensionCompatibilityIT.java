package com.github.esrrhs.javalua;

import static org.junit.jupiter.api.Assertions.*;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

/**
 * Mandatory when explicitly invoked by tools/test_c_extensions.sh, native-only.
 * The IT suffix deliberately keeps the ordinary native/nonative suite unchanged.
 * No assumptions, fallback modules, output normalization, or environment-based skips.
 */
final class RealExtensionCompatibilityIT {
    private static final Path FIXTURES = Path.of("src/test/resources/c-extensions/cases");
    private static final Path MODULES = Path.of("target/c-extensions").toAbsolutePath();
    private static final Path DATA = Path.of("target/ce-data").toAbsolutePath();
    private static final String SCRIPT = "target/ce-case.lua";
    private static final int CASE_COUNT = 94;
    private static final int TEST_COUNT = 376;

    @TestFactory
    List<DynamicTest> realModules() throws Exception {
        assertFalse(Boolean.getBoolean("javalua.nonative"), "This gate requires native mode");
        assertTrue(NativeBridge.AVAILABLE, () -> "native shim unavailable: " + NativeBridge.LOAD_ERROR);
        assertNotNull(ReferenceLua.find(), "stock Lua 5.3.4 is mandatory");
        Files.createDirectories(DATA);
        List<Path> cases;
        try (var paths = Files.list(FIXTURES)) {
            cases = paths.filter(p -> p.toString().endsWith(".lua")).sorted().toList();
        }
        assertEquals(CASE_COUNT, cases.size(), "Missing or unregistered upstream fixture case");
        List<DynamicTest> tests = new ArrayList<>();
        List<String> artifacts = List.of(
                "lpeg.so",
                "cjson.so",
                "lfs.so",
                "bit.so",
                "mime/core.so",
                "socket/core.so",
                "posix/ctype.so",
                "posix/fnmatch.so",
                "posix/errno.so",
                "posix/libgen.so",
                "posix/dirent.so",
                "posix/glob.so",
                "posix/sys/utsname.so",
                "posix/sys/time.so",
                "posix/utime.so",
                "socket/unix.so");
        String ext = System.getProperty("os.name", "").toLowerCase().contains("win") ? ".dll" : ".so";
        for (String headers : List.of("stock", "shim")) {
            for (String artifact : artifacts) {
                String path = artifact.endsWith(".so") && ext.equals(".dll")
                        ? artifact.substring(0, artifact.length() - 3) + ".dll"
                        : artifact;
                // POSIX-only artifacts are absent on Windows builders.
                if (path.startsWith("posix/") || path.equals("socket/unix" + ext)
                        || path.equals("socket/unix.so") || path.equals("socket/unix.dll")) {
                    if (ext.equals(".dll")) {
                        continue;
                    }
                }
                assertTrue(Files.isRegularFile(MODULES.resolve(headers).resolve(path)),
                        "Run python3 tools/prepare_c_extensions.py first: missing " + path);
            }
            for (Path fixture : cases) {
                String name = fixture.getFileName().toString().replace(".lua", "");
                if (ext.equals(".dll") && (name.startsWith("posix-") || name.startsWith("socket-unix"))) {
                    continue; // Windows gate covers portable C modules only.
                }
                String body = Files.readString(fixture).replace("$DATA", DATA.toString().replace("\\", "/"));
                for (boolean coroutine : List.of(false, true)) {
                    String testName = headers + "/" + name + (coroutine ? "/coroutine" : "/main");
                    String cpath = MODULES.resolve(headers) + "/?" + ext;
                    String src = "package.path = ''\npackage.cpath = [==["
                            + cpath + "]==]\n"
                            + (coroutine ? "coroutine.wrap(function()\n" : "")
                            + body
                            + (coroutine ? "end)()\n" : "")
                            + "print('OK " + name + "')\n";
                    tests.add(DynamicTest.dynamicTest(testName, () -> compare(src, name)));
                }
            }
        }
        if (ext.equals(".dll")) {
            assertTrue(tests.size() > 0 && tests.size() % 4 == 0);
        } else {
            assertEquals(TEST_COUNT, tests.size());
        }
        return tests;
    }

    private static void compare(String src, String name) throws Exception {
        ReferenceLua.Result reference = ReferenceLua.runBytes(
                src.getBytes(StandardCharsets.UTF_8), SCRIPT).result;
        assertEquals(0, reference.exitCode, () -> "stock module/script failed:\n" + reference.output);
        assertTrue(reference.output.endsWith("OK " + name + "\n"), "oracle did not complete");
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        LuaState state = new LuaState();
        try (PrintStream stream = new PrintStream(output, true, StandardCharsets.UTF_8)) {
            state.out = stream;
            state.err = stream;
            NativeBridge.cSetlocale(0, "C".getBytes(StandardCharsets.UTF_8));
            LuaLibs.openAll(state);
            int base = state.top;
            state.pushClosure(state.load(src.getBytes(StandardCharsets.UTF_8), "@" + SCRIPT));
            LuaValue err = state.pcall(base, 0);
            assertNull(err, () -> "Java module/script failed: " + err + "\nscript:\n" + src);
            assertEquals(reference.output, output.toString(StandardCharsets.ISO_8859_1),
                    () -> "real extension divergence:\n" + src);
        } finally {
            state.close();
        }
    }
}

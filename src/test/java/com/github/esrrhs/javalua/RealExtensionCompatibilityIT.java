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
 * <p>
 * On Windows, stock-lane DLLs must link {@code lua53.dll} so the PUC-Rio oracle can
 * load them, while shim-lane DLLs link {@code luashim.dll} for the JVM. The same DLL
 * cannot satisfy both (no RTLD_GLOBAL). Portable Windows cases therefore run the
 * oracle against {@code stock/} and JavaLua against {@code shim/}.
 */
final class RealExtensionCompatibilityIT {
    private static final Path FIXTURES = Path.of("src/test/resources/c-extensions/cases");
    private static final Path MODULES = Path.of("target/c-extensions").toAbsolutePath();
    private static final Path DATA = Path.of("target/ce-data").toAbsolutePath();
    private static final String SCRIPT = "target/ce-case.lua";
    private static final int CASE_COUNT = 95;
    private static final int TEST_COUNT = 380;
    /** Portable cases × main/coroutine (stock oracle + shim JVM), no dual-header loop. */
    private static final int WINDOWS_TEST_COUNT = 78;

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
                "socket/unix.so",
                "socket/serial.so");
        boolean windows = System.getProperty("os.name", "").toLowerCase().contains("win");
        String ext = windows ? ".dll" : ".so";
        for (String headers : List.of("stock", "shim")) {
            for (String artifact : artifacts) {
                String path = artifact.endsWith(".so") && windows
                        ? artifact.substring(0, artifact.length() - 3) + ".dll"
                        : artifact;
                // POSIX-only artifacts are absent on Windows builders.
                if (windows && (path.startsWith("posix/") || path.equals("socket/unix.dll")
                        || path.equals("socket/serial.dll"))) {
                    continue;
                }
                assertTrue(Files.isRegularFile(MODULES.resolve(headers).resolve(path)),
                        "Run python3 tools/prepare_c_extensions.py first: missing " + path);
            }
        }
        List<String> headerLanes = windows ? List.of("shim") : List.of("stock", "shim");
        for (String headers : headerLanes) {
            for (Path fixture : cases) {
                String name = fixture.getFileName().toString().replace(".lua", "");
                if (windows && (name.startsWith("posix-") || name.startsWith("socket-unix")
                        || name.startsWith("socket-serial"))) {
                    continue; // Windows gate covers portable C modules only.
                }
                String body = Files.readString(fixture).replace("$DATA", DATA.toString().replace("\\", "/"));
                for (boolean coroutine : List.of(false, true)) {
                    String testName = headers + "/" + name + (coroutine ? "/coroutine" : "/main");
                    if (windows) {
                        String stockCpath = MODULES.resolve("stock") + "/?" + ext;
                        String shimCpath = MODULES.resolve("shim") + "/?" + ext;
                        String oracleSrc = script(stockCpath, body, name, coroutine);
                        String javaSrc = script(shimCpath, body, name, coroutine);
                        tests.add(DynamicTest.dynamicTest(testName,
                                () -> compare(oracleSrc, javaSrc, name)));
                    } else {
                        String cpath = MODULES.resolve(headers) + "/?" + ext;
                        String src = script(cpath, body, name, coroutine);
                        tests.add(DynamicTest.dynamicTest(testName, () -> compare(src, src, name)));
                    }
                }
            }
        }
        if (windows) {
            assertEquals(WINDOWS_TEST_COUNT, tests.size());
        } else {
            assertEquals(TEST_COUNT, tests.size());
        }
        return tests;
    }

    private static String script(String cpath, String body, String name, boolean coroutine) {
        return "package.path = ''\npackage.cpath = [==["
                + cpath + "]==]\n"
                + (coroutine ? "coroutine.wrap(function()\n" : "")
                + body
                + (coroutine ? "end)()\n" : "")
                + "print('OK " + name + "')\n";
    }

    private static void compare(String oracleSrc, String javaSrc, String name) throws Exception {
        ReferenceLua.Result reference = ReferenceLua.runBytes(
                oracleSrc.getBytes(StandardCharsets.UTF_8), SCRIPT).result;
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
            state.pushClosure(state.load(javaSrc.getBytes(StandardCharsets.UTF_8), "@" + SCRIPT));
            LuaValue err = state.pcall(base, 0);
            assertNull(err, () -> "Java module/script failed: " + err + "\nscript:\n" + javaSrc);
            assertEquals(reference.output, output.toString(StandardCharsets.ISO_8859_1),
                    () -> "real extension divergence:\n" + javaSrc);
        } finally {
            state.close();
        }
    }
}

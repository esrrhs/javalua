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
 * 5.1 {@code luaL_register} / {@code luaL_openlib} / {@code luaL_pushmodule}.
 * Invoked by tools/test_legacy_module.sh against a LUA_COMPAT_MODULE oracle.
 * Not part of the ordinary suite: the default oracle does not export these symbols.
 */
final class LegacyModuleCompatibilityIT {
    private static final Path ROOT = Path.of("target/legacy-module").toAbsolutePath();
    private static final String SCRIPT = "target/legacy-case.lua";

    @TestFactory
    List<DynamicTest> legacyModule() throws Exception {
        assertFalse(Boolean.getBoolean("javalua.nonative"), "legacy module requires the shim");
        assertTrue(NativeBridge.AVAILABLE, () -> "native shim unavailable: " + NativeBridge.LOAD_ERROR);
        assertNotNull(ReferenceLua.find(), "LUA_COMPAT_MODULE oracle is mandatory");
        String body = Files.readString(Path.of("src/test/resources/legacy-module/legacy.lua"));
        List<DynamicTest> tests = new ArrayList<>();
        for (String headers : List.of("stock", "shim")) {
            Path module = ROOT.resolve(headers).resolve("legacy.so");
            assertTrue(Files.isRegularFile(module), "run sh tools/prepare_legacy_module.sh first");
            for (boolean coroutine : List.of(false, true)) {
                String name = headers + (coroutine ? "/coroutine" : "/main");
                String src = "package.path = ''\npackage.cpath = [==["
                        + ROOT.resolve(headers) + "/?.so]==]\n"
                        + (coroutine ? "coroutine.wrap(function()\n" : "")
                        + body
                        + (coroutine ? "\nend)()\n" : "");
                tests.add(DynamicTest.dynamicTest(name, () -> compare(src)));
            }
        }
        assertEquals(4, tests.size());
        return tests;
    }

    private static void compare(String src) throws Exception {
        ReferenceLua.Result reference = ReferenceLua.runBytes(
                src.getBytes(StandardCharsets.UTF_8), SCRIPT).result;
        assertEquals(0, reference.exitCode, () -> "compat oracle failed:\n" + reference.output);
        assertTrue(reference.output.contains("42\t15\t9\t0\n"), () -> reference.output);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        LuaState state = new LuaState();
        try (PrintStream stream = new PrintStream(output, true, StandardCharsets.UTF_8)) {
            state.out = stream;
            state.err = stream;
            LuaLibs.openAll(state);
            int base = state.top;
            state.pushClosure(state.load(src.getBytes(StandardCharsets.UTF_8), "@" + SCRIPT));
            LuaValue err = state.pcall(base, 0);
            assertNull(err, () -> "legacy module failed: " + err + "\n" + src);
            assertEquals(reference.output, output.toString(StandardCharsets.ISO_8859_1),
                    () -> "legacy module divergence:\n" + src);
        } finally {
            state.close();
        }
    }
}

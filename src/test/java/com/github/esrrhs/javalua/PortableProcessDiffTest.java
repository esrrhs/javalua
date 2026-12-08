package com.github.esrrhs.javalua;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/**
 * Differential process/IO cases that stay portable across sh and cmd.exe.
 * Full IoLibTest/OsLibTest remain Unix-oriented (chmod, kill -TERM $$, /dev
 * redirects) and are not on the Windows portable allowlist.
 */
class PortableProcessDiffTest {
    private static String runBoth(String src) throws Exception {
        assumeTrue(ReferenceLua.available(), "stock Lua 5.3.4 required");
        ReferenceLua.Result reference = ReferenceLua.runBytes(
                src.getBytes(StandardCharsets.UTF_8), "target/portable-process.lua").result;
        assertEquals(0, reference.exitCode, () -> reference.output);
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        LuaState state = new LuaState();
        try (java.io.PrintStream ps = new java.io.PrintStream(out, true, StandardCharsets.UTF_8)) {
            state.out = ps;
            state.err = ps;
            LuaLibs.openAll(state);
            int base = state.top;
            state.pushClosure(state.load(src.getBytes(StandardCharsets.UTF_8), "@target/portable-process.lua"));
            assertNull(state.pcall(base, 0));
        } finally {
            state.close();
        }
        assertEquals(reference.output, out.toString(StandardCharsets.ISO_8859_1));
        return reference.output;
    }

    @Test void executeEchoAndExitCode() throws Exception {
        String cmd = LuaAux.isWindows() ? "echo portable-ok" : "echo portable-ok";
        String exitCmd = LuaAux.isWindows() ? "exit /b 7" : "exit 7";
        runBoth("""
                local ok, kind, code = os.execute(%s)
                assert(ok == true or ok == nil)
                print(type(ok), kind, type(code))
                local a, b, c = os.execute(%s)
                assert(a == nil and b == 'exit' and c == 7)
                print(a == nil, b, c)
                """.formatted('"' + cmd + '"', '"' + exitCmd + '"'));
    }

    @Test void popenReadEcho() throws Exception {
        String cmd = LuaAux.isWindows() ? "echo popen-line" : "echo popen-line";
        runBoth("""
                local f = assert(io.popen(%s, 'r'))
                local line = f:read('*l')
                f:close()
                assert(type(line) == 'string' and #line > 0)
                print(line:gsub('\\r',''))
                """.formatted('"' + cmd + '"'));
    }
}

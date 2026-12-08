# javalua

[![License](https://img.shields.io/github/license/esrrhs/javalua)](https://github.com/esrrhs/javalua)
[![Language](https://img.shields.io/github/languages/top/esrrhs/javalua)](https://github.com/esrrhs/javalua)
[![Maven Central](https://img.shields.io/maven-central/v/com.github.esrrhs/javalua)](https://central.sonatype.com/artifact/com.github.esrrhs/javalua)
[![Build Status](https://github.com/esrrhs/javalua/actions/workflows/maven.yml/badge.svg?branch=master)](https://github.com/esrrhs/javalua/actions)

**Lua 5.3.4 in pure Java. The JVM handles the garbage collection.**

[简体中文](./README_CN.md)

javalua is a module-by-module port of the Lua 5.3.4 reference implementation to
Java. Existing Lua 5.3 programs run unchanged: the full language, the complete
standard library, binary chunks, debug hooks, and native C modules.

## Features

- **Full Lua 5.3.4 semantics** — hand-written lexer, parser and code generator,
  plus a register VM ported from `lvm.c`. `goto`, varargs, multiple returns,
  integer/float subtypes, and every metamethod including `__gc` and
  `__mode`.
- **Complete standard library** — `base`, `coroutine`, `package`, `string`
  (including `pack`/`unpack`), `table`, `math`, `io`, `os`, `utf8`, `bit32`
  (`LUA_COMPAT_5_2`), and `debug` with hooks.
- **Memory by the JVM** — `lgc.c` is not ported. Weak tables use
  `WeakReference`/`ReferenceQueue`, `__gc` uses a resurrection sentinel, and
  string interning uses a weak pool. `collectgarbage` keeps Lua's observable
  bookkeeping but delegates collection to the JVM.
- **No threads for coroutines** — a coroutine is a separate Lua stack, and
  `coroutine.yield` unwinds through a `LuaYield` exception, the analogue of
  C's `longjmp`. Yielding through `pcall`, metamethods and iterators works;
  yielding across a C-call boundary raises the same error as the reference.
- **Binary chunks** — `load`, `loadfile`, `dofile`, `require` and
  `string.dump` read and write Lua 5.3.4 bytecode.
- **C API** — `luashim`, a small JNI library, exports the `lua_*` / `luaL_*`
  surface, so real C modules built for Lua 5.3 (lpeg, cjson, lfs, luabitop,
  mime, luaposix, …) load through `package.loadlib` and `require`. It also
  gives the runtime the few libc calls Java has no equivalent for: `setlocale`
  (and with it the locale radix character that `tonumber`, `tostring`,
  `string.format` and `io.read("n")` all go through), `waitpid`, `FILE*`.
- **Java 21**, a single jar, no runtime dependencies.

## Quick start

```xml
<dependency>
  <groupId>com.github.esrrhs</groupId>
  <artifactId>javalua</artifactId>
  <version>1.0.0</version>
</dependency>
```

```java
import com.github.esrrhs.javalua.LuaLibs;
import com.github.esrrhs.javalua.LuaState;
import com.github.esrrhs.javalua.LuaValue;
import java.nio.file.Files;
import java.nio.file.Path;

LuaState L = new LuaState();
LuaLibs.openAll(L);

L.run("print('hello from Lua')");

LuaValue err = L.runProtected(
        Files.readAllBytes(Path.of("script.lua")), "@script.lua");
if (err != null) {
    System.err.println(err);
}
L.close();
```

`run` throws `LuaError` on failure; `runProtected` returns the error value
instead. Each `LuaState` owns its globals, registry and coroutines, so
independent states can be used side by side.

## C modules

`native/build.sh` compiles `native/luashim.c` into
`src/main/resources/native/<os>-<arch>/`, where `NativeBridge` finds and loads
it automatically. Building needs a C compiler and the JDK headers:

```bash
sh native/build.sh
```

A custom build can be selected at startup with
`-Djavalua.luashim=/path/to/libluashim.so`. With the shim loaded,
`require("lpeg")` and `package.loadlib(path, "luaopen_x")` behave as in C Lua.
Without it, `package.loadlib` reports
`dynamic libraries not enabled; check your Lua installation`.

The published jar does not bundle a shim (`src/main/resources/native/` is
git-ignored and built per machine), so running it out of the box gives you the
pure-Java paths: `io` reads and writes through `RandomAccessFile`, and only C
module loading is missing. Force either path for testing with
`-Djavalua.nonative=true`, which pretends the shim failed to load.

`luaL_openlib` and `luaL_pushmodule` are exported for extensions rebuilt with
`-DLUA_COMPAT_MODULE` (`luaL_register` is the 5.1 macro for `luaL_openlib`).
The default 5.3.4 library does not export them, and `module` / `seeall` are not
added to the base library. `sh tools/test_legacy_module.sh` compares a small
5.1-style module with a separate compat-enabled oracle.

## Platforms

| Platform | Pure Java | Native C modules | What CI runs |
|---|---|---|---|
| Linux x86-64 | yes | yes | full native/Java matrix, coverage, extension gate, legacy module |
| macOS x86-64 / arm64 | yes | yes | full native/Java matrix, extension gate, legacy module (coverage still merged from Linux only) |
| Windows x86-64 | portable language/VM/stdlib + portable process cases | `luashim.dll` in native Windows job | MinGW oracle; pure-Java portable tests; separate native C-module subset (no luaposix/unix) |

## Verification

Correctness means agreeing with a real Lua 5.3.4 binary, not looking similar.
Four gates run against a reference build:

1. **Upstream suite** — Lua's own `lua-5.3.4-tests` run unmodified.
2. **Differential tests** — the same script runs under both implementations
   and stdout must match byte for byte. This covers language semantics, the
   standard library, error messages, tracebacks and bytecode disassembly.
3. **Differential fuzzing** — deterministic generated programs (including
   coroutine and precompiled-chunk modes) are compared against the reference.
   Seed counts are configurable with `-Dfuzz.seeds` and `-Dfuzz.coSeeds`.
4. **Coverage** — JaCoCo line coverage, measured over both `io` paths
   together, must stay at or above 90%.

CI is defined in `.github/workflows/maven.yml`. A packaging job runs on
Linux, macOS and Windows. The Linux conformance job builds Lua 5.3.4, the
`fkdump` bytecode dumper and `luashim` from source, generates a comma-decimal
locale (`pt_BR`, otherwise the locale tests would pass while proving nothing),
then runs the full test suite twice — once with the shim, once with
`-Djavalua.nonative=true` so the pure-Java `io` path is diffed against the
reference too. Each run is followed by `tools/check_ci_gates.py`, which fails
when a gate class executed zero tests. The separate coverage job merges the
two Linux `jacoco.exec` files and enforces the 90% line. A matching native +
pure-Java conformance matrix, including the C-extension and legacy-module
gates in the native lane, runs on `macos-latest`. It requires a `pt_BR`
locale already present on the runner (macOS has no `locale-gen`). Coverage
is not merged from macOS artifacts.

Windows CI builds a MinGW PUC-Rio 5.3.4 oracle and runs the portable classes
listed in `tools/windows_portable_tests.txt` under `-Djavalua.nonative=true`.
On Windows, `os.execute` / `io.popen` spawn `cmd.exe /c` (matching stock Windows
Lua); elsewhere they still use `sh -c`. Full `IoLibTest`/`OsLibTest`/
`RuntimeTest`/`PackageLibTest` stay off the portable list because their corpora
are Unix-shell oriented; `PortableProcessDiffTest` covers portable echo/exit/
popen cases. A separate native Windows job builds `luashim.dll` (LoadLibrary /
CreateProcess) and runs the portable C-module gate (no luaposix / `socket.unix`).
LuaSec stays an optional, checksum-pinned CI probe. Static analysis and the
performance-harness job remain Linux-only.

### Known divergences

Intentional / unfixable platform notes (everything else is expected to match
Lua 5.3.4):


- **`math.random` / `randomseed`** (**accepted platform note**): API matches 5.3.4 (one seed argument, no dual-seed return, `random(0)` is an empty interval). Sequences use `java.util.Random`, not libc `rand`/`srand`, so numeric streams differ from the reference binary by design and are not treated as alignment gaps.
- **Table hash visit order (non-integer keys)**: Open-addressed hash placement for pointer/object keys can still differ from PUC-Rio when insertion histories diverge; `#t` / `sizearray` / `hashint` follow Lua 5.3.4 (`unbound_search`, `hashpow2` for integers). Visit-order-only diffs for non-integer keys are accepted when contents match.
- **`string.dump` / undump**: Boolean constants use the 5.3.4 `LUA_TBOOLEAN`+value layout. Self `dump`→`load` works for common shapes (see `BinaryChunkTest` / `DumpTest`). Stripped `string.dump` matches stock `lua` 5.3.4 for the codegen shapes exercised in Diff; unstripped dumps still differ when chunk source names differ (`@path` vs bare path).

- **GC**: memory is owned by the JVM (`lgc.c` is not ported). Weak tables,
  `__gc`, and `collectgarbage` keep Lua-observable shapes where possible, but
  `collectgarbage("count")` reports JVM heap usage (absolute values differ;
  relative changes are still meaningful), and `collectgarbage("step")` may
  report cycle completion differently because there is no incremental Lua
  collector to step. Upstream `gc.lua` / collector-param tests are not
  differential gates.
- Transcendental `math` functions can differ from the platform libc by a few
  ulp (Java `Math` / fdlibm vs the reference's libc).
- `%p` and the default `tostring` of userdata/threads print Java identities,
  not C addresses.
- **NaN sign in text**: C99 leaves the sign of a NaN unspecified. This port
  follows the IEEE sign bit like glibc (`-nan` when the sign bit is set;
  `+nan` / ` nan` under `%+` / `% ` for a positive NaN). Apple libc may still
  print unsigned `nan` for a negative NaN; differential tests normalize both
  sides so macOS hosts stay comparable. Math-library NaN *payloads* can still
  differ from libm for some domain errors; `asin`/`acos` are canonicalized to
  a positive quiet NaN to match glibc.
- With the shim, `os.setlocale` really switches libc's locale, which is
  **per-process**: every `LuaState` in the same JVM shares it, while C Lua has
  one state per process. The radix character that `tonumber`, `tostring`,
  `string.format`, `io.write` and `io.read("n")` use follows it
  (`lua_getlocaledecpoint()`), and `os.date` locale names (`%A`, `%B`, `%c`,
  …) follow it too via libc `strftime`.
- Without the shim, `os.execute` / `io.popen:close` can only report
  `("exit", 128+n)` for a signal-killed process (e.g. undrained close →
  `("exit", 141)` instead of `("signal", 13)`), `os.setlocale` only accepts
  `nil`/`"C"`/`"POSIX"`, the radix character is always `.`, and `os.date`
  name conversions stay on the English tables.
- With the shim, `io.popen` undrained-close while the child is still writing
  (`sleep; echo`, large `printf`) agrees with C on `signal 13`. A tiny
  `echo` that already finished can still yield `exit 0` on **both** sides —
  a shared timing window. Absolute `os.clock` values still differ from a
  fresh `lua` process because of JVM startup CPU; the function measures
  process CPU time like C's `clock()`.

## Build and test

```bash
./mvnw test       # differential tests skip when no Lua 5.3.4 binary is found
./mvnw package
```

Point the tests at a reference binary to enable all gates:

```bash
LUA53_BIN=/path/to/lua5.3 ./mvnw test
```

Discovery order is `LUA53_BIN`, then `target/lua53/src/lua`, then `lua5.3` or
`lua` on `PATH` (the version is checked to be 5.3.4). The differential harness
writes its scratch files under `target/rt/<pid>/` — one directory per JVM — so
two `./mvnw test` runs at the same time cannot read each other's case file.
Optional variables:

| Variable | Purpose |
|---|---|
| `LUA53_BIN` | reference interpreter |
| `LUAC53_BIN` | reference `luac` |
| `FKDUMP_BIN` | bytecode dumper built against the reference |
| `LUA53_TESTS` | unpacked upstream test suite |
| `LUA53_LIB` | reference `liblua.a` for the C API symbol sweep; otherwise tries `target/lua53/src/liblua.a`, then `/tmp/lua-5.3.4/src/liblua.a` |

Building a reference locally:

```bash
curl -LO https://www.lua.org/ftp/lua-5.3.4.tar.gz
tar xzf lua-5.3.4.tar.gz
make -C lua-5.3.4 posix MYCFLAGS=-DLUA_USE_DLOPEN MYLIBS="-Wl,-E -ldl"
LUA53_BIN=$PWD/lua-5.3.4/src/lua ./mvnw test
```

## Project layout

| Path | Contents |
|---|---|
| `src/main/java/com/github/esrrhs/javalua/` | lexer, parser, code generator, VM, state, metamethods, standard library |
| `native/` | `luashim.c`, generated C API stubs, build script |
| `src/test/java/...` | unit, differential, fuzz, and native-extension tests |
| `benchmark/` | local ballpark timing; not a CI gate (see its README) |
| `tools/` | `check_ci_gates.py` — fails when a gate class silently ran zero tests; `local_conformance.sh` — mirrors the CI conformance job locally (both `io` paths, bounded runs, the same gate counts and coverage thresholds for the single pass and the merged data) |

The Java classes mirror the C sources: `Lexer` ↔ `llex.c`, `Parser` ↔
`lparser.c`, `Codegen` ↔ `lcode.c`, `Vm` ↔ `lvm.c`, `LuaState` ↔
`lstate.c`/`ldo.c`, `Api` ↔ `lapi.c`, `LuaAux` ↔ `lauxlib.c`, and one class per
library file.

## License

MIT

### Reproducible differential testing / 可复现差分测试

See [the differential testing guide](tools/DIFFERENTIAL_TESTING.md) for the exact Lua 5.3.4 oracle, full native/pure-Java CI matrix, retained seeds and longer local campaigns.

## Embedding and verification tools

- [Real C extension compatibility gate](tools/C_EXTENSION_TESTING.md): pinned LPeg, lua-cjson, LuaFileSystem, LuaBitOp, LuaSocket (`mime.core`/`socket.core`) and luaposix (`posix.ctype`/`fnmatch`/`errno`) fixtures; not arbitrary-module certification.
- [Performance diagnostics](benchmark/performance/README.md): correctness-gated benchmark harness and profiling guide.
- [Opt-in embedding controls](tools/EMBEDDING_CONTROLS.md): shared coroutine budgets, deadline/cancellation and fresh restricted libraries; not a secure sandbox.

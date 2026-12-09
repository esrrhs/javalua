# Real Lua 5.3 C extension gate (native only)

This is a separate, mandatory-when-invoked integration gate, not another set of
hand-written C API probes. It compiles **unmodified real upstream source**, loads
it through `require`/`package.loadlib`, and runs the same scripts on PUC-Rio 5.3.4
and JavaLua. Nothing here asserts arbitrary extension compatibility.

## Run

Prerequisites: JDK 21+, a C compiler (`CC`, default `cc`), make, Python with
`tarfile`'s `data` extraction filter (Python >=3.11.8 / >=3.12), Linux or macOS.
Linux x86-64 remains the coverage-merge platform. macOS (the GitHub
`macos-latest` runner) now also runs the full native/pure-Java suite, then this
extension gate and the legacy-module gate in the native lane. Windows CI builds `luashim.dll` and runs the portable subset of this gate
(no luaposix / `socket.unix` / `socket.serial`): 39 scripts × main/coroutine = **78** tests. On Windows the
oracle loads `stock/` DLLs (linked to `lua53.dll`) while JavaLua loads `shim/` DLLs
(linked to `luashim.dll`); a single DLL cannot satisfy both without Linux-style
`RTLD_GLOBAL`. Linux/macOS run the full 380-case matrix.
No additional system Lua, luarocks, installed extensions, locale pack or external
C library is needed.

```sh
# Existing oracle setup, needed once in a fresh checkout (network, SHA256 checked):
sh tools/prepare_reference.sh
# Rebuild shim and both header variants, then run the strict gate:
sh tools/test_c_extensions.sh
```

The extension gate itself has **no network downloads**. Six original archives
(714,729 bytes) are checked in under `src/test/resources/c-extensions/upstream`.
Every invocation verifies *all* SHA256 hashes before extraction/compilation. No
fallback, system-installed module, toy implementation, assume/skip or conditional
module omission is allowed. Missing archive, bad checksum, wrong/missing oracle,
compile/link error, unavailable native bridge, native-disabled mode, incomplete
factory, script error, output difference or timeout makes the gate fail.

`tools/prepare_reference.sh` already fails on download errors/hash mismatches;
a network failure cannot turn the mandatory gate into skipped tests. The normal
Maven wrapper/dependency cache is still required, as with the existing CI.

## Pinned fixtures and limits

The lock file `src/test/resources/c-extensions/manifest.json` records URLs,
release/tag, resolved Git revisions where available, archive checksums, source
file lists and license locations. Archives are untouched and contain their full
original notices; readable MIT notices are also in `licenses/`. The cjson archive
additionally retains David Gay/Lucent notices in `dtoa.c`/`g_fmt.c`; this build uses
upstream `fpconv.c`, not those optional files. The bundled RFC 4627 text retains
its Internet Society/IETF copyright notice; it is not compiled. The original
archives total exactly 714,729 bytes (3,391,551 bytes of expanded files across
439 regular files), contain only regular files/directories, and live under test
resources, not the production artifact. These versions are compatibility
fixtures, **not application runtime dependencies**.

| Module | Pin | Coverage exercised (6 cases each) |
| --- | --- | --- |
| LPeg | 1.1.0 official release | loader/cache/explicit `luaopen` and missing-symbol error; grammar, folds, substitutions/table captures; C-to-Lua match-time/capture callbacks with multiple results and 600 captures; repeated callback table-error propagation/recovery; non-yieldable C callback boundary; optional patterns and capture position |
| lua-cjson | mpx 2.1.0, `4bc5e917c8cd5fc2f6b217512ef530007529322f` | loader/cache, nested decoding/array encoding/null lightuserdata, binary bytes and 80-KiB string buffers, UTF-16 surrogate decoding, decoder errors/depth limits/recovery, independent C closure/config userdata, empty object/array decode and dense array encode |
| LuaFileSystem | v1_8_0 / 1.8.0, `7c6e1b013caec0602ca4796df3b1d7253a2dd258` | loader/cache, real mkdir/files/attributes/touch, C directory iterator and userdata, errno/argument errors, 200 explicit close/use-after-close cycles, hard link and link count |
| LuaBitOp | 1.0.4 official release | loader/cache/explicit `luaopen`; 32-bit band/bor/bxor/bnot and rotates; arithmetic/logical shifts including shift counts masked to 5 bits; `tohex` width/case, float argument conversion, `bswap`/`tobit`; argument-error recovery |
| LuaSocket `mime.core` | lunarmodules 3.1.0, `95b7efa9da506ef968c1347edf3fc56370f0deed` | loader/cache/explicit `luaopen_mime_core`; incremental Base64 including leftover input; Base64 decode; quoted-printable; `luaL_Buffer` filters (`qpwrp`, `eol`, `dot`, `wrp`) and dual return values; argument-error recovery |
| LuaSocket `socket.core` | lunarmodules 3.1.0, same archive | loader/cache/explicit `luaopen_socket_core`; TCP/UDP userdata and `gettime`; bind/getsockname on `127.0.0.1:0`; `select` with a zero timeout; loopback listen/connect/accept/send/receive; argument and failed-connect errors (no external network) |
| luaposix `posix.ctype` | v39, `71638fb00c93a38d64daeccdeecedf2a44498006` | loader/cache/explicit `luaopen_posix_ctype`; `isgraph`/`isprint` classification; first-character-only string handling; argument and arity errors; repeated error recovery |
| luaposix `posix.fnmatch` | v39, same archive | loader/cache and FNM_* constants; basic and flag-controlled matching; argument errors; recovery |
| luaposix `posix.errno` | v39, same archive | loader/cache and well-known errno constants; `set_errno`/`errno` strerror lookup with `LC_ALL=C`; lookup-by-number; argument errors; recovery |
| luaposix `posix.libgen` | v39, same archive | basename/dirname; arity/errors/recovery |
| luaposix `posix.dirent` | v39, same archive | dir/files iterators; arity/errors/recovery |
| luaposix `posix.glob` | v39, same archive | glob + GLOB_* constants; flags/nomatch/errors/recovery |
| luaposix `posix.sys.utsname` | v39, same archive | uname fields; arity/errors/recovery |
| luaposix `posix.sys.time` | v39, same archive | gettimeofday; arity/errors/recovery |
| luaposix `posix.utime` | v39, same archive | utime touch/times; errors/recovery |
| LuaSocket loopback framing | lunarmodules 3.1.0 | HTTP/SMTP/FTP control dialogs on 127.0.0.1 only |
| LuaSocket `socket.unix` | lunarmodules 3.1.0 | Unix stream bind/connect/send/receive (POSIX only) |
| LuaSocket `socket.serial` | lunarmodules 3.1.0 | Open a local named FIFO created by the script (`mkfifo`), non-blocking send/receive loopback, `timeout` when empty, missing-device error (POSIX only) |

For each listed artifact we build a `.so` against **stock 5.3.4 headers** and another
against **our shim headers** (34 builds). Dotted module names are written as
`mime/core.so`, `socket/core.so` and `posix/*.so` so `require` with `package.cpath`
`?.so` finds them. Both binaries run on **both engines** to catch header/ABI drift.
Each of 95 scripts runs in main-thread and coroutine contexts: **380 differential
JUnit cases / 760 engine script executions**.

The stock execution must exit zero and reach a per-case completion sentinel. The
Java execution must return no uncaught error. stdout/error messages are compared
byte-for-byte (Latin-1 byte mapping), with **no traceback/address normalization**.
Assertions also check meaningful behavior, return arity/types and recovery, so
"both engines failed the same way" cannot pass. String-key traversal order and
random addresses are not printed. `LC_ALL=C` is set for reproducible error text.

This does **not** establish support for LuaSec (see optional CI job), hardware/PTY
serial ports, remote-host network
I/O, the rest of luaposix (`fork`, signals, `unistd` process control, and other
submodules),
modules that access Lua's private structs, other Lua ABIs, arbitrary module
releases, Windows, allocator replacement, finalizer/GC timing, cross-C-frame
continuations, thread safety, or all functions of even these pinned artifacts.
`socket.serial` is covered through a named FIFO rather than a pseudo-terminal: a PTY
needs a master process kept open for the lifetime of both engine runs and returns EIO
once the slave side closes, which is a flaky fixture. A FIFO is created and removed by
the case itself, so the comparison is deterministic. It exercises the serial object's
open/send/receive/timeout/error paths, not tty line discipline, baud rates or real
hardware.

LuaSec remains outside this mandatory gate because it needs a host OpenSSL/LibreSSL at compile and run
time, and those versions differ across Linux and macOS runners; a mandatory
no-skip gate cannot depend on that. Those gaps are untested or outside this
gate's scope, not silently classified as compatible. Socket cases use only
loopback or fail locally; they do not perform DNS or external I/O. Resources in
LFS and socket cases are explicitly closed; GC conformance is intentionally not
tested.

## CI wiring

The workflow runs this gate in the native lane of the Linux and macOS
conformance jobs, after the existing full-suite execution/skip checks. The POM
is unchanged. Windows portable CI does not invoke it.
`RealExtensionCompatibilityIT` deliberately does
not match Surefire's normal `*Test` discovery, so normal native/nonative full-suite
counts and the five-GC-skip allowlist are not changed.

The step in `.github/workflows/maven.yml` is **after** the existing executed-test
check in the **native** Linux and macOS conformance lanes, before diagnostics upload:

```yaml
- name: Real upstream C extension compatibility
  if: matrix.mode == 'native'
  timeout-minutes: 15
  run: sh tools/test_c_extensions.sh
```

The existing full-suite invocation, native/java matrix, gate counts and coverage
merge are unchanged. The lane artifact upload uses `if: always()` and includes
`reports/c-extension/latest/`, preserving build/test diagnostics even on failure.
The script moves its XML from Surefire to that directory, so the suite is present
only once in artifacts and is not added to ordinary full-suite XML totals. The script disables
JaCoCo for its dedicated invocation, leaving the existing native/java execution
data untouched. It runs 11 Python tooling/negative-control checks as well as the
216-case integration suite and enforces exactly 380 executed, zero skips/errors.

For an isolated local developer invocation after preparation:

```sh
python3 tools/prepare_c_extensions.py
LUA53_BIN=target/lua53/src/lua ./mvnw -B \
  -Dtest=RealExtensionCompatibilityIT -Djacoco.skip=true test
python3 tools/check_c_extension_gate.py \
  target/surefire-reports/TEST-com.github.esrrhs.javalua.RealExtensionCompatibilityIT.xml
python3 -m unittest discover -s tools -p test_c_extension_tools.py -v
```

The older `NativeRealExtTest` remains an ad-hoc environment-variable-driven probe
for a broader set of modules; its optional skips are **not** evidence this gate
ran. This gate never consults `LPEG_SRC`/`CJSON_SRC`/`LFS_SRC`.

## Outputs and maintenance

Generated `.so`/source trees are disposable in `target/c-extensions`; fixtures,
lock file and tests are durable source. Logs plus relocated Surefire XML live in
`reports/c-extension/latest` (outside `target`, so `mvn clean` does not remove the
last diagnostic report). Only a fresh report is accepted; the prior gate XML is
removed before startup. Overall Maven execution is process-tree bounded to 720
seconds (`C_EXTENSION_SECONDS` override), individual fixture compiles to 120s.

`sh tools/test_legacy_module.sh` is a separate native gate, not one of these 54
scripts. It builds `target/lua53-compat` with `-DLUA_COMPAT_MODULE` (so the
default oracle does not gain `module`/`seeall`) and compares `luaL_register`,
dotted `luaL_pushmodule`, upvalues and a name conflict. Four cases, no skips.

To update a fixture deliberately: obtain the original release archive, review its
license and source changes, replace its archive and update the recorded checksum
and revision, then rerun both header variants and review differential results.
Changing the 95-case corpus also requires intentionally updating the exact count
in the Java factory and report checker. Do not weaken counts or skip a failing
module just to make the build green.

# javalua

[![License](https://img.shields.io/github/license/esrrhs/javalua)](https://github.com/esrrhs/javalua)
[![Language](https://img.shields.io/github/languages/top/esrrhs/javalua)](https://github.com/esrrhs/javalua)
[![Maven Central](https://img.shields.io/maven-central/v/com.github.esrrhs/javalua)](https://central.sonatype.com/artifact/com.github.esrrhs/javalua)
[![Build Status](https://github.com/esrrhs/javalua/actions/workflows/maven.yml/badge.svg?branch=master)](https://github.com/esrrhs/javalua/actions)

**纯 Java 实现的 Lua 5.3.4，垃圾回收交给 JVM。**

[English](./README.md)

javalua 是对 Lua 5.3.4 参考实现的逐模块移植。现有 Lua 5.3 程序可以原样运行：
完整语言语义、完整标准库、二进制 chunk、调试钩子，以及原生 C 模块。

## 特性

- **完整的 Lua 5.3.4 语义** —— 手写词法分析器、语法分析器和代码生成器，以及
  从 `lvm.c` 移植的寄存器虚拟机。支持 `goto`、变长参数、多返回值、整数/浮点
  子类型，以及包括 `__gc`、`__mode` 在内的全部元方法。
- **完整的标准库** —— `base`、`coroutine`、`package`、`string`（含
  `pack`/`unpack`）、`table`、`math`、`io`、`os`、`utf8`，以及带钩子的
  `debug`。
- **内存交给 JVM** —— 不移植 `lgc.c`。弱表基于
  `WeakReference`/`ReferenceQueue`，`__gc` 用可复活的哨兵对象实现，字符串
  驻留使用弱引用池。`collectgarbage` 保留 Lua 的可观测行为，但实际回收交给
  JVM。
- **协程不是线程** —— 每个协程是一条独立的 Lua 栈，`coroutine.yield` 通过
  `LuaYield` 异常展开调用栈，等价于 C 的 `longjmp`。可以穿过 `pcall`、元方法和
  迭代器 yield；跨 C 调用边界 yield 会像参考实现一样报错。
- **二进制 chunk** —— `load`、`loadfile`、`dofile`、`require` 和
  `string.dump` 读写 Lua 5.3.4 字节码。
- **C API** —— `luashim` 是一个小型 JNI 库，导出 `lua_*` / `luaL_*` 接口，
  因此按 Lua 5.3 编译的真实 C 模块（lpeg、cjson、lfs、luabitop、mime、
  luaposix 等）可以通过 `package.loadlib` 和 `require` 加载。它还补上 Java
  没有对应物的那几个 libc 调用：`setlocale`（连带 `tonumber`、`tostring`、
  `string.format`、`io.read("n")` 都要走的那个 locale 小数点）、`waitpid`、
  `FILE*`。
- **需要 Java 21**，单个 jar，无运行时依赖。

## 快速开始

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

失败时 `run` 抛出 `LuaError`，`runProtected` 则返回错误值。每个 `LuaState`
拥有自己的全局表、注册表和协程，多个实例可以并行使用。

## C 模块

`native/build.sh` 把 `native/luashim.c` 编译到
`src/main/resources/native/<os>-<arch>/`，`NativeBridge` 会自动找到并加载。
编译需要 C 编译器和 JDK 头文件：

```bash
sh native/build.sh
```

也可以在启动时用 `-Djavalua.luashim=/path/to/libluashim.so` 指定自定义
构建。加载 shim 后，`require("lpeg")` 和
`package.loadlib(path, "luaopen_x")` 的行为与 C Lua 一致。没有 shim 时，
`package.loadlib` 会返回
`dynamic libraries not enabled; check your Lua installation`。

发布到 Maven Central 的 jar 不带 shim（`src/main/resources/native/` 被
gitignore，按机器现编），开箱用到的是纯 Java 那条路：`io` 走
`RandomAccessFile` 读写，缺的只是 C 模块加载。测试时可以两条路各自强制：
`-Djavalua.nonative=true` 假装 shim 装不起来。

`luaL_openlib` 和 `luaL_pushmodule` 会导出，给用 `-DLUA_COMPAT_MODULE` 重编的扩展用
（`luaL_register` 是 5.1 里指向 `luaL_openlib` 的宏）。默认的 5.3.4 库不导出它们，
基础库也不因此多出 `module` / `seeall`。`sh tools/test_legacy_module.sh` 用一份
单独编出来的兼容参考实现，比对一个小型 5.1 风格模块。

## 平台

| 平台 | 纯 Java | 原生 C 模块 | CI 跑什么 |
|---|---|---|---|
| Linux x86-64 | 支持 | 支持 | 完整 native/Java 矩阵、覆盖率、扩展闸门、旧模块 |
| macOS x86-64 / arm64 | 支持 | 支持 | 完整 native/Java 矩阵、扩展闸门、旧模块（覆盖率仍只合并 Linux 产物） |
| Windows x86-64 | 可移植语言/VM/stdlib + 可移植进程用例 | native Windows job 编 `luashim.dll` | MinGW 参考；纯 Java 可移植用例；另有可移植 C 模块子集（不含 luaposix/unix） |

## 正确性验证

正确性的标准是与真实的 Lua 5.3.4 二进制一致，而不是「看起来像」。针对参考
实现有四道闸门：

1. **上游测试套件** —— Lua 官方的 `lua-5.3.4-tests` 原样运行。
2. **差分测试** —— 同一份脚本在两边执行，stdout 必须逐字节相同。覆盖语言
   语义、标准库、错误消息、traceback 和字节码反汇编。
3. **差分 fuzz** —— 用确定性种子生成程序（包括协程模式和预编译 chunk
   模式），与参考实现对比。种子数量可通过 `-Dfuzz.seeds` 和
   `-Dfuzz.coSeeds` 调整。
4. **覆盖率** —— JaCoCo 行覆盖率，按<b>两条 `io` 路径合并</b>后的数据统计，
   不得低于 90%。

CI 定义在 `.github/workflows/maven.yml`。打包 job 会在 Linux、macOS 和
Windows 上各跑一次。Linux 的 conformance job 会从源码构建 Lua 5.3.4、
`fkdump` 字节码转储器和 `luashim`，再生成一个逗号小数点的 locale（`pt_BR`
——没有它那批 locale 用例全绿却什么都没测），然后<b>把全量测试跑两遍</b>：
一遍带 shim，一遍加 `-Djavalua.nonative=true` 走纯 Java 的 `io` 路径，两条
都要与参考实现逐字节一致。每一遍之后紧跟一次 `tools/check_ci_gates.py`，
某个闸门类<b>一条用例都没建</b>时直接判失败。覆盖率 job 只合并这两份
Linux 的 `jacoco.exec`，并卡住 90% 那条线。`macos-latest` 上跑同样的
native + 纯 Java 全量矩阵，native 车道还包含 C 扩展闸门和旧模块闸门；它
要求 runner 上已经有 `pt_BR` locale（macOS 没有 `locale-gen`）。覆盖率
不从 macOS 产物合并。

Windows CI 用 MinGW 编一份 PUC-Rio 5.3.4 参考实现，并按
`tools/windows_portable_tests.txt` 在 `-Djavalua.nonative=true` 下跑可移植
用例。Windows 上 `os.execute` / `io.popen` 走 `cmd.exe /c`（与官方 Windows
Lua 对齐），其它平台仍是 `sh -c`。完整的 `IoLibTest`/`OsLibTest`/
`RuntimeTest`/`PackageLibTest` 因用例本身偏 Unix shell 仍不进 portable 列表；
`PortableProcessDiffTest` 覆盖可移植的 echo/exit/popen。另有 native Windows
job 编译 `luashim.dll` 并跑可移植 C 模块闸门（不含 luaposix / `socket.unix`）。
LuaSec 只作为带校验和的可选 CI 探测。静态分析和性能 harness job 仍只在
Linux 上跑。

### 已知差异

下面只保留**有意**或**平台无法对齐**的偏离（其余应对齐 Lua 5.3.4）：


- **字节码 ISA / `string.dump`**：布尔常量已按 5.3.4 的 `LUA_TBOOLEAN`+value 布局 dump/undump。剥 debug 的 `string.dump` 在 Diff 覆盖的 codegen 形态上与官方 5.3.4 一致；未剥 debug 时若 chunk 源名带 `@` 前缀仍可能差一字节。
- **表哈希遍历序（非整数键）**：指针/对象键的开址落桶在插入史不同时仍可能与 PUC-Rio 不同；`#t` / `sizearray` / `hashint` 已按 5.3.4（`unbound_search`、整数 `hashpow2`）。内容一致时仅遍历序差异可接受。
- **`math.random` / `randomseed`**：API 对齐 5.3.4（单种子、无双返回、`random(0)` 为空区间）。序列用 `java.util.Random` 而非 libc `rand`，故不对参考二进制做 Diff。

- **GC**：内存交给 JVM（不移植 `lgc.c`）。弱表、`__gc`、`collectgarbage`
  尽量保留可观测形态，但 `collectgarbage("count")` 报的是 JVM 堆用量
  （绝对值不同，相对变化仍有意义），且 `collectgarbage("step")` 的「本轮是否
  结束」可能与 C 不同——没有可步进的增量 Lua 收集器。上游 `gc.lua` /
  收集器参数类用例不做差分闸门。
- 超越函数（`math.sin` 等）与平台 libc 可能相差几个 ulp（Java `Math`/fdlibm
  vs 参考实现链接的 libc）。
- `%p` 和 userdata/thread 的默认 `tostring` 输出 Java 身份标识，而不是 C
  地址。
- **NaN 文本符号**：C99 不规定 NaN 的符号。本实现按 IEEE 符号位对齐 glibc
  （符号位置位打 `-nan`；正 NaN 在 `%+` / `% ` 下打 `+nan` / ` nan`）。
  Apple libc 仍可能对负 NaN 打无符号 `nan`，差分测试两侧都会归一化。
  部分数学库定义域错误的 NaN 载荷仍可能与 libm 不同；`asin`/`acos` 已
  收到与 glibc 相同的正 quiet NaN。
- 带 shim 时 `os.setlocale` 会真的切换 libc 的 locale，而那是<b>进程级</b>
  状态：同一个 JVM 里所有 `LuaState` 共享它，C 那边是一个进程一个状态。
  `tonumber`、`tostring`、`string.format`、`io.write`、`io.read("n")` 用的
  小数点（`lua_getlocaledecpoint()`）以及 `os.date` 的 locale 名字（`%A`、
  `%B`、`%c` 等，走 libc `strftime`）都会跟着变。
- 没有 shim 时，`os.execute` / `io.popen:close` 对被信号杀死的进程只能给
  `("exit", 128+n)`（例如不排空就 close → `("exit", 141)` 而不是
  `("signal", 13)`），`os.setlocale` 只认 `nil`/`"C"`/`"POSIX"`，小数点恒为
  `.`，`os.date` 名字类转换仍走英文表。
- 带 shim 时，`io.popen` 在子进程仍在写（`sleep; echo`、大块 `printf`）就
  `close` 与 C 一样稳定给 `signal 13`。子进程**已经写完**再 close（极短的
  `echo`）时两边都会偶发 `exit 0`——共有的时序窗口。`os.clock` 已按进程 CPU
  时间对齐 C 的 `clock()`；绝对值仍会因 JVM 启动开销与刚拉起的 `lua` 进程不同。

## 构建与测试

```bash
./mvnw test       # 找不到 Lua 5.3.4 二进制时，差分测试会自动跳过
./mvnw package
```

指定参考实现二进制即可启用全部闸门：

```bash
LUA53_BIN=/path/to/lua5.3 ./mvnw test
```

查找顺序为 `LUA53_BIN`、`target/lua53/src/lua`，然后是 `PATH` 上的
`lua5.3` 或 `lua`（会校验版本确实是 5.3.4）。差分驱动把临时文件写在
`target/rt/<pid>/` 下 —— 每个 JVM 一份，所以同时开两个 `./mvnw test`
也不会读到对方的用例文件。可选环境变量：

| 变量 | 用途 |
|---|---|
| `LUA53_BIN` | 参考解释器 |
| `LUAC53_BIN` | 参考 `luac` |
| `FKDUMP_BIN` | 针对参考实现编译的字节码转储器 |
| `LUA53_TESTS` | 解压后的上游测试套件 |
| `LUA53_LIB` | 参考实现的 `liblua.a`（C API 符号集对撞用；不设则依次试 `target/lua53/src/liblua.a`、`/tmp/lua-5.3.4/src/liblua.a`） |

本地构建参考实现：

```bash
curl -LO https://www.lua.org/ftp/lua-5.3.4.tar.gz
tar xzf lua-5.3.4.tar.gz
make -C lua-5.3.4 posix MYCFLAGS=-DLUA_USE_DLOPEN MYLIBS="-Wl,-E -ldl"
LUA53_BIN=$PWD/lua-5.3.4/src/lua ./mvnw test
```

## 项目结构

| 路径 | 内容 |
|---|---|
| `src/main/java/com/github/esrrhs/javalua/` | 词法、语法、代码生成、虚拟机、状态、元方法、标准库 |
| `native/` | `luashim.c`、生成的 C API stub、构建脚本 |
| `src/test/java/...` | 单元、差分、fuzz 和原生扩展测试 |
| `benchmark/` | 本机的量级计时，不是 CI 闸门（理由见该目录 README） |
| `tools/` | `check_ci_gates.py`：闸门类一条用例都没跑时直接判失败；`local_conformance.sh`：本地镜像 CI 的 conformance job（两条 `io` 路径各有界地各跑一遍，再用与 CI 相同的用例数下限和覆盖率门槛卡单遍与合并两个口径） |

Java 类与 C 源码一一对应：`Lexer` ↔ `llex.c`、`Parser` ↔ `lparser.c`、
`Codegen` ↔ `lcode.c`、`Vm` ↔ `lvm.c`、`LuaState` ↔ `lstate.c`/`ldo.c`、
`Api` ↔ `lapi.c`、`LuaAux` ↔ `lauxlib.c`，每个库文件对应一个类。

## 许可证

MIT

### Reproducible differential testing / 可复现差分测试

See [the differential testing guide](tools/DIFFERENTIAL_TESTING.md) for the exact Lua 5.3.4 oracle, full native/pure-Java CI matrix, retained seeds and longer local campaigns.

## 嵌入与持续验证工具

- [真实 C 扩展兼容闸门](tools/C_EXTENSION_TESTING.md)：固定 LPeg、lua-cjson、LuaFileSystem、LuaBitOp、LuaSocket（`mime.core`/`socket.core`）和 luaposix（`posix.ctype`/`fnmatch`/`errno`）样本，不代表任意扩展均兼容。
- [性能诊断工具](benchmark/performance/README.md)：带结果校验的微基准驱动与 JFR 采样说明。
- [可选嵌入资源限制](tools/EMBEDDING_CONTROLS.md)：协程共享预算、超时/取消、全新受限库环境；不是安全沙箱。

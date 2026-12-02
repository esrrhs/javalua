package com.github.esrrhs.javalua;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

/**
 * 参考实现的驱动：调用一个真实的 {@code lua5.3} 二进制跑脚本。
 * <p>
 * 为什么需要它：这是本项目的<b>主闸门</b>。「看起来像 Lua」没有价值，
 * 唯一能证明「真的是 Lua」的办法是同一份脚本在两边跑出<b>逐字节相同</b>的
 * stdout。上游自带的测试套件（{@code lua-5.3.x/tests}）再刁钻，也覆盖不到
 * 我们自己实现里的那些「碰巧对了」的地方。
 * <p>
 * 二进制的查找顺序：
 * <ol>
 *   <li>环境变量 {@code LUA53_BIN}（CI 与本地开发都用它指向确切的路径）</li>
 *   <li>仓库内 {@code target/lua53/src/lua}（CI 构建脚本的默认落点）</li>
 *   <li>PATH 上的 {@code lua5.3} / {@code lua}</li>
 * </ol>
 * 找到之后还会跑一次 {@code -v} 校验版本确实是 5.3.4：本机上那个 {@code lua}
 * 很可能是 5.5 或其他版本，拿错版本当参考会得出错误的「不一致」结论，
 * 那比没有参考更糟。
 */
final class ReferenceLua {

    private static final String ENV_BIN = "LUA53_BIN";

    private static String cached;
    private static boolean lookedUp;

    private ReferenceLua() {
    }

    /** 找到可用的 lua5.3 二进制；找不到返回 null */
    static synchronized String find() {
        if (lookedUp) {
            return cached;
        }
        lookedUp = true;

        List<String> candidates = new ArrayList<>();
        String env = System.getenv(ENV_BIN);
        if (env != null && !env.isEmpty()) {
            String resolved = resolve(env);
            if (resolved == null || !isLua53(resolved)) {
                throw new IllegalStateException("LUA53_BIN is not executable Lua 5.3.4: " + env);
            }
            cached = resolved;
            return cached;
        }
        candidates.add("target/lua53/src/lua");
        candidates.add("/usr/local/bin/lua5.3");
        candidates.add("/opt/homebrew/bin/lua5.3");
        candidates.add("lua5.3");
        candidates.add("lua");

        for (String c : candidates) {
            String resolved = resolve(c);
            if (resolved != null && isLua53(resolved)) {
                cached = resolved;
                return cached;
            }
        }
        return null;
    }

    private static String resolve(String bin) {
        if (bin == null || bin.isEmpty()) {
            return null;
        }
        File f = new File(bin);
        if (f.isAbsolute() || bin.contains(File.separator) || bin.startsWith("target/")) {
            return f.canExecute() ? f.getAbsolutePath() : null;
        }
        String pathEnv = System.getenv("PATH");
        if (pathEnv != null) {
            for (String dir : pathEnv.split(File.pathSeparator)) {
                File candidate = new File(dir, bin);
                if (candidate.canExecute()) {
                    return candidate.getAbsolutePath();
                }
            }
        }
        return null;
    }

    /** 校验二进制存在且版本是 5.3.4 */
    private static boolean isLua53(String bin) {
        try {
            File f = new File(bin);
            if (!f.canExecute()) {
                return false;
            }
            ProcessBuilder pb = new ProcessBuilder(f.getAbsolutePath(), "-v");
            /*
             * 与其余 spawn 一样先合并 stderr 再一次性读干：分开读（先 stdout
             * 再 stderr）就是这里曾经唯一一处「读序不对称」——{@code lua -v}
             * 走的是 stderr，真要把它撑满管道的只有病态的二进制，但这套驱动
             * 没有理由为它留一条例外。
             */
            pb.redirectErrorStream(true);
            Process p = pb.start();
            String out = readAll(p.getInputStream());
            waitForKeepingInterrupt(p);
            return p.exitValue() == 0 && out.matches("(?s)^Lua 5\\.3\\.4(?:\\s.*)?$");
        } catch (Exception e) {
            restoreInterrupt(e);
            return false;
        }
    }

    /**
     * 找到可用的 {@code luac5.3}；找不到返回 {@code null}。
     * <p>
     * 它是「二进制 chunk 双向兼容」那个用例的编译器：本实现要跑<b>参考实现
     * 编出来的</b> chunk，而不是自己编出来的——后者等于用自己的编译器给自己
     * 判卷。{@code make} 默认会把 {@code luac} 和 {@code lua} 一起编出来，
     * 所以 CI 上 {@code target/lua53/src/luac} 一定在。
     */
    static String findLuac() {
        return findSibling("luac", "LUAC53_BIN", "luac5.3", "luac");
    }

    /**
     * 按同一套规则找「参考实现旁边的另一个工具」。
     *
     * @param sibling 与 {@code lua} 同目录时它的文件名
     * @param env     指定它的环境变量
     * @param names   PATH 上可能的名字
     */
    private static String findSibling(String sibling, String env, String... names) {
        String e = System.getenv(env);
        if (e != null && !e.isEmpty()) {
            if (!canRun(e)) {
                throw new IllegalStateException(env + " is not executable Lua 5.3.4: " + e);
            }
            return new File(e).getAbsolutePath();
        }
        String lua = find();
        if (lua != null) {
            java.io.File f = new java.io.File(new java.io.File(lua).getParentFile(), sibling);
            if (f.canExecute() && canRun(f.getAbsolutePath())) {
                return f.getAbsolutePath();
            }
        }
        for (String n : names) {
            if (canRun(n)) {
                return n;
            }
        }
        return null;
    }

    private static boolean canRun(String bin) {
        try {
            java.io.File f = new java.io.File(bin);
            ProcessBuilder pb = new ProcessBuilder(
                    f.isAbsolute() ? bin : (f.getPath().contains(java.io.File.separator)
                            ? f.getAbsolutePath() : bin),
                    "-v");
            pb.redirectErrorStream(true);
            // stdin 一律 /dev/null：理由见 run(String) 那段注释
            pb.redirectInput(ProcessBuilder.Redirect.from(LuaAux.nullDevice()));
            Process p = pb.start();
            String out = readAll(p.getInputStream());
            waitForKeepingInterrupt(p);
            return p.exitValue() == 0 && out.matches("(?s)^Lua 5\\.3\\.4(?:\\s.*)?$");
        } catch (Exception ex) {
            restoreInterrupt(ex);
            return false;
        }
    }

    /**
     * 等一次探针进程结束，<b>等完再把中断标志放回去</b>。
     * <p>
     * 不能直接 {@code p.waitFor()}：中断标志已置时它立刻抛
     * {@code InterruptedException}，并顺手把标志清掉。本类的探路式调用
     * （{@link #find()} → {@link #isLua53}/{@link #canRun}/…）全都用
     * {@code catch (Exception)} 兜底，于是 JUnit 超时（或测试自己）打进来的那次
     * 中断就被静默吞掉：探针被判成「跑不起来」，标志也从此消失，后面真正该被打断的
     * 阻塞点再也等不到它。这里把这次短探针的等待做完、在 {@code finally} 里把标志
     * 放回去 —— 查找结果不受中断影响（{@link #find()} 一旦把 {@code null} 缓存下来，
     * 整个 fork 的参考实现查找就废了），中断也不会丢。
     */
    private static int waitForKeepingInterrupt(Process p) {
        boolean interrupted = false;
        try {
            for (;;) {
                try {
                    return p.waitFor();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /**
     * 兜底 catch 不得吞掉中断：是 {@code InterruptedException} 就把标志还给当前线程。
     * <p>
     * 与 {@link #waitForKeepingInterrupt(Process)} 配套：那条路把等待做完了，
     * 标志不会丢；这里挡住的是别的阻塞步骤（以及将来新加进来的）漏出去的中断。
     */
    private static void restoreInterrupt(Throwable e) {
        if (e instanceof InterruptedException) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * 用参考实现自己的编译器把源码编成二进制 chunk。
     *
     * @return 产物路径；编译失败返回 {@code null}
     */
    static java.io.File compile(byte[] source, String outPath) {
        String luac = findLuac();
        if (luac == null) {
            return null;
        }
        try {
            java.nio.file.Path out = Paths.get(outPath);
            java.nio.file.Path parent = out.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            java.nio.file.Path src = Paths.get(outPath + ".lua");
            Files.write(src, source);
            ProcessBuilder pb = new ProcessBuilder(luac, "-o", outPath, src.toString());
            pb.redirectErrorStream(true);
            // stdin 一律 /dev/null：理由见 run(String) 那段注释
            pb.redirectInput(ProcessBuilder.Redirect.from(LuaAux.nullDevice()));
            Process p = pb.start();
            readAll(p.getInputStream());
            int code = waitForKeepingInterrupt(p);
            Files.deleteIfExists(src);
            return (code == 0) ? out.toFile() : null;
        } catch (Exception e) {
            restoreInterrupt(e);
            return null;
        }
    }

    /** 跑一段脚本，返回退出码与合并后的输出 */
    static Result run(String script) {
        String bin = find();
        if (bin == null) {
            throw new IllegalStateException("no lua5.3 reference binary; set " + ENV_BIN);
        }
        try {
            File tmp = File.createTempFile("fkconf", ".lua");
            Files.write(tmp.toPath(), script.getBytes(StandardCharsets.UTF_8));
            ProcessBuilder pb = new ProcessBuilder(new File(bin).getAbsolutePath(),
                    tmp.getAbsolutePath());
            pb.redirectErrorStream(true);
            /*
             * stdin 与 {@link #runFile} 一样定向 {@code /dev/null}：参考实现那边
             * 只要有一条读 stdin 的路径（{@code io.read}、{@code debug.debug}）
             * 就会挂在本进程继承来的 stdin 上。本实现的 {@code LuaState#in}
             * 默认是空流，两边必须一致 —— 顺带也不再依赖 CI 运行器的 stdin
             * 是什么形状。
             */
            pb.redirectInput(ProcessBuilder.Redirect.from(LuaAux.nullDevice()));
            Process p = pb.start();
            String out = readAll(p.getInputStream());
            int code = waitForKeepingInterrupt(p);
            tmp.delete();
            return new Result(code, out);
        } catch (Exception e) {
            restoreInterrupt(e);
            throw new IllegalStateException("failed to run reference lua: " + e, e);
        }
    }

    /**
     * 跑一段脚本，stdin 由调用方给。
     * <p>
     * 只有 {@code debug.debug}（{@code ldblib.c: db_debug}）会读 stdin，而它
     * 是<b>一路读到 EOF 或 {@code cont}</b> 的循环——不喂 stdin 就只能验到「打完
     * 提示符就退出」这一种形状，循环体、出错分支、{@code cont} 三条路全验不到。
     *
     * @param stdin 喂给脚本的字节；{@code null} 表示 {@code /dev/null}
     */
    static Result runWithStdin(byte[] script, byte[] stdin) {
        String bin = find();
        if (bin == null) {
            throw new IllegalStateException("no lua5.3 reference binary; set " + ENV_BIN);
        }
        try {
            File tmp = File.createTempFile("fkstdin", ".lua");
            Files.write(tmp.toPath(), script);
            ProcessBuilder pb = new ProcessBuilder(bin, tmp.getAbsolutePath());
            pb.redirectErrorStream(true);
            File in = null;
            if (stdin == null) {
                pb.redirectInput(ProcessBuilder.Redirect.from(LuaAux.nullDevice()));
            } else {
                in = File.createTempFile("fkstdin", ".in");
                Files.write(in.toPath(), stdin);
                pb.redirectInput(in);
            }
            Process p = pb.start();
            String out = readAll(p.getInputStream());
            int code = waitForKeepingInterrupt(p);
            Files.deleteIfExists(tmp.toPath());
            if (in != null) {
                Files.deleteIfExists(in.toPath());
            }
            return new Result(code, out);
        } catch (Exception e) {
            restoreInterrupt(e);
            throw new IllegalStateException("failed to run reference lua: " + e, e);
        }
    }

    /** 跑一个已存在的脚本文件 */
    static Result runFile(String path) {
        return runFile(path, null, null);
    }

    /** 跑一个已存在的脚本文件，工作目录由调用方给 */
    static Result runFile(String path, File cwd) {
        return runFile(path, cwd, null);
    }

    /**
     * 跑一个已存在的脚本文件，并在它之前先跑一段 {@code LUA_INIT} 预置脚本。
     * <p>
     * {@code lua.c: handle_luainit} 在 {@code handle_script} 之前执行：
     * 库已打开、{@code arg} 已建好，此时把 {@code LUA_INIT} 环境变量的值当一个
     * chunk 跑掉（值不以 {@code @} 开头，所以是<b>字符串</b>而不是文件名）。
     * 上游 {@code constructs.lua} 的 {@code _ENV.GLOB1 = math.random(0, 1)}
     * 直接吃初始种子，靠这一手把它钉死。
     *
     * @param init {@code LUA_INIT} 的取值（一段 chunk 源码）；{@code null} 表示不设
     */
    static Result runFile(String path, File cwd, String init) {
        String bin = find();
        if (bin == null) {
            throw new IllegalStateException("no lua5.3 reference binary; set " + ENV_BIN);
        }
        try {
            ProcessBuilder pb = new ProcessBuilder(new File(bin).getAbsolutePath(), path);
            if (cwd != null) {
                pb.directory(cwd);
            }
            if (init != null) {
                pb.environment().put("LUA_INIT", init);
            }
            pb.redirectErrorStream(true);
            /*
             * stdin 定向到 /dev/null：本实现的 LuaState#in 默认是空流，
             * 两边必须一致，否则 io.read() 一边给 nil 另一边却阻塞在
             * 继承来的终端上。
             */
            pb.redirectInput(ProcessBuilder.Redirect.from(LuaAux.nullDevice()));
            Process p = pb.start();
            String out = readAll(p.getInputStream());
            int code = waitForKeepingInterrupt(p);
            return new Result(code, out);
        } catch (Exception e) {
            restoreInterrupt(e);
            throw new IllegalStateException("failed to run reference lua: " + e, e);
        }
    }

    /**
     * 把<b>原始字节</b>写成脚本文件并跑它。
     * <p>
     * 不走 {@link #run(String)} 是因为后者按 UTF-8 编码写文件：词法用例里会有
     * 非法 UTF-8 字节（{@code \x80} 之类），而参考实现读的是字节流，
     * 用 Java String 中转会把用例改写成另一份输入。
     * <p>
     * 路径要短：参考实现的 {@code luaO_chunkid} 会把超过 {@code LUA_IDSIZE}
     * 的源名截成 {@code ...xxx}，{@code java.io.tmpdir} 下那串随机临时文件名
     * 必然超长，比对就没法做了。
     */
    static FileResult runBytes(byte[] content, String path) {
        String bin = find();
        if (bin == null) {
            throw new IllegalStateException("no lua5.3 reference binary; set " + ENV_BIN);
        }
        try {
            java.nio.file.Path p = Paths.get(path);
            java.nio.file.Path parent = p.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.write(p, content);
            Result r = runFile(path);
            return new FileResult(r, path);
        } catch (Exception e) {
            restoreInterrupt(e);
            throw new IllegalStateException("failed to run reference lua: " + e, e);
        }
    }

    /**
     * 用参考实现的编译器把脚本编成字节码，再交给 {@code fkdump} 转储。
     * <p>
     * 二进制的来源（优先级从高到低）：环境变量 {@code FKDUMP_BIN}、与
     * {@code lua5.3} 二进制同目录下的 {@code fkdump}、PATH 上的 {@code fkdump}。
     * 找不到就返回 {@code null}，测试跳过——CI 的 conformance job 会把它编出来。
     */
    static String dumpProto(byte[] content, String path) {
        String bin = findFkdump();
        if (bin == null) {
            return null;
        }
        return runHelper(bin, content, path);
    }

    /**
     * 用参考实现的 {@code tblstruct} 跑脚本，把脚本交出的那几张表的内部结构
     * （数组真实尺寸、{@code alimit}、提示位、哈希节点分配尺寸）转储出来。
     * <p>
     * 二进制的来源与 {@code fkdump} 同一套规则，只是环境变量叫
     * {@code TBLSTRUCT_BIN}。找不到返回 {@code null}，测试跳过——CI 的
     * conformance job 会把它和 {@code fkdump} 一起编出来。
     */
    static String dumpTableStructs(byte[] content, String path) {
        String bin = findTblstruct();
        if (bin == null) {
            return null;
        }
        return runHelper(bin, content, path);
    }

    /** 把 {@code content} 落到 {@code path}，交给 {@code bin} 跑，收它合并捕获的 stdout */
    private static String runHelper(String bin, byte[] content, String path) {
        try {
            java.nio.file.Path p = Paths.get(path);
            java.nio.file.Path parent = p.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.write(p, content);
            ProcessBuilder pb = new ProcessBuilder(bin, path);
            pb.redirectErrorStream(true);
            // stdin 一律 /dev/null：理由见 run(String) 那段注释
            pb.redirectInput(ProcessBuilder.Redirect.from(LuaAux.nullDevice()));
            Process pr = pb.start();
            String out = readAll(pr.getInputStream());
            waitForKeepingInterrupt(pr);
            return out;
        } catch (Exception e) {
            restoreInterrupt(e);
            throw new IllegalStateException("failed to run " + bin + ": " + e, e);
        }
    }

    private static String fkdumpCached;
    private static boolean fkdumpLookedUp;

    static synchronized String findFkdump() {
        if (fkdumpLookedUp) {
            return fkdumpCached;
        }
        fkdumpLookedUp = true;
        List<String> candidates = new ArrayList<>();
        String env = System.getenv("FKDUMP_BIN");
        if (env != null && !env.isEmpty()) {
            candidates.add(env);
        }
        String lua = find();
        if (lua != null && lua.contains(File.separator)) {
            candidates.add(new File(lua).getParent() + File.separator + "fkdump");
        }
        candidates.add("fkdump");
        for (String c : candidates) {
            File f = new File(c.contains(File.separator) ? c : c);
            if (f.canExecute()) {
                fkdumpCached = f.getAbsolutePath();
                return fkdumpCached;
            }
        }
        return null;
    }

    private static String tblstructCached;
    private static boolean tblstructLookedUp;

    /**
     * 找 {@code tblstruct} 转储器 —— 与 {@link #findFkdump()} 完全同一套查找规则，
     * 只把环境变量换成 {@code TBLSTRUCT_BIN}、文件名换成 {@code tblstruct}。
     */
    static synchronized String findTblstruct() {
        if (tblstructLookedUp) {
            return tblstructCached;
        }
        tblstructLookedUp = true;
        List<String> candidates = new ArrayList<>();
        String env = System.getenv("TBLSTRUCT_BIN");
        if (env != null && !env.isEmpty()) {
            candidates.add(env);
        }
        String lua = find();
        if (lua != null && lua.contains(File.separator)) {
            candidates.add(new File(lua).getParent() + File.separator + "tblstruct");
        }
        candidates.add("tblstruct");
        for (String c : candidates) {
            File f = new File(c.contains(File.separator) ? c : c);
            if (f.canExecute()) {
                tblstructCached = f.getAbsolutePath();
                return tblstructCached;
            }
        }
        return null;
    }

    static final class FileResult {
        final Result result;
        final String path;

        FileResult(Result result, String path) {
            this.result = result;
            this.path = path;
        }
    }

    private static String readAll(InputStream in) {
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                bos.write(buf, 0, n);
            }
            /*
             * 用 Latin-1 而不是 UTF-8 解码：Latin-1 是字节↔字符的<b>一一映射</b>，
             * 比对因此是逐字节的。按 UTF-8 解码的话，任何非法字节都会变成
             * U+FFFD —— 两边同时变成 U+FFFD，于是「一边输出 0x80、另一边输出
             * 0xFF」这种真分歧被判成一致。差分闸门对整片非 UTF-8 输出是瞎的，
             * 这件事本身就是一类假绿。
             */
            return decodeCapturedOutput(bos.toByteArray());
        } catch (Exception e) {
            restoreInterrupt(e);
            return "";
        }
    }

    /**
     * Windows CRT writes stdout in text mode, so each {@code \n} becomes
     * {@code \r\n} on the pipe. Invert that here (and only here) so the
     * oracle's captured bytes line up with JavaLua's binary {@code \n}.
     * LUAC_DATA's own {@code \r\n} is preserved because the CRT emits
     * {@code \r\r\n} for it, and only the added CR is stripped.
     */
    static String decodeCapturedOutput(byte[] data) {
        if (LuaAux.isWindows()) {
            data = undoWindowsTextNewlines(data);
        }
        return new String(data, StandardCharsets.ISO_8859_1);
    }

    static byte[] undoWindowsTextNewlines(byte[] data) {
        int n = 0;
        for (int i = 0; i < data.length; i++) {
            if (data[i] == '\r' && i + 1 < data.length && data[i + 1] == '\n') {
                continue;
            }
            data[n++] = data[i];
        }
        if (n == data.length) {
            return data;
        }
        return java.util.Arrays.copyOf(data, n);
    }

    static final class Result {
        final int exitCode;
        final String output;

        Result(int exitCode, String output) {
            this.exitCode = exitCode;
            this.output = output;
        }

        @Override
        public String toString() {
            return "exit=" + exitCode + "\n" + output;
        }
    }

    /** 让测试能跳过而不是失败（找不到参考二进制时） */
    static boolean available() {
        return find() != null;
    }

    /** 供诊断：把查找路径打出来 */
    static String describe() {
        String bin = find();
        return bin == null ? ("<not found; set " + ENV_BIN + ">") : bin;
    }

    /** 未使用，仅为让 Files/Paths 的 import 保持有效（实际用于 run 的临时文件） */
    static boolean exists(String p) {
        return Files.exists(Paths.get(p));
    }

    /** 未使用，占位以保持与 OutputStream 相关的签名清晰 */
    @SuppressWarnings("unused")
    private static void unused(OutputStream os) {
    }
}

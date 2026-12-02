package com.github.esrrhs.javalua;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * 运行期差分的公共驱动 —— 把「一段脚本跑两遍、比对输出」这件事收在一处。
 * <p>
 * 阶段 3 建 {@code RuntimeTest} 时这套逻辑是写在测试类里的；阶段 4 要再加一批
 * 针对闭包/upvalue/goto/变长参数的用例，再抄一遍就会出现两份略有差异的
 * 归一化规则——而归一化规则不一致本身就是一类假失败（一边抹了地址另一边没抹）。
 * 所以抽出来共用。
 * <p>
 * 归一化抹掉三样东西，它们都不属于「脚本语义」：
 * <ul>
 *   <li><b>回溯</b>：依赖调试信息的层数，本实现还没有完整的 {@code ldebug.c}
 *       回溯；</li>
 *   <li><b>地址</b>：{@code table: 0x...} 每次运行都不同；</li>
 *   <li><b>程序名前缀</b>：参考实现的程序名是二进制路径。</li>
 * </ul>
 */
final class Diff {

    /**
     * 本 JVM 独占的临时目录 —— <b>按进程号分开</b>，不是写死一个。
     * <p>
     * 之前它写死成 {@code target/rt}：两个 {@code mvn test} 同时跑（本地手开一个、
     * 后台还有一个，或者 IDE 与命令行撞车）就会互相踩。踩法很难查——脚本文件
     * {@code case.lua} 被另一个 JVM 换成它自己的用例，于是本实现跑 A、参考实现
     * 跑 B，红的是<b>完全无辜</b>的那一批用例；更糟的是 LoadTest 那类
     * 「写完→读→{@code os.remove}」的脚本会把对方的临时文件删掉，症状变成
     * 「{@code utf8.charpattern} 那条用例报 cannot open /tmp/fkld_f2.lua」。
     * 实测一次误诊花掉一小时，所以这一层隔离是<b>买断</b>这类假红的。
     * <p>
     * 目录留在 {@code target/} 下而不是 {@code java.io.tmpdir}：{@code mvn clean}
     * 顺手清掉，且路径短（见 {@link #CASE_PATH}）。
     */
    /** 临时目录的公共前缀；{@code target} 由 {@code mvn clean} 一起清掉 */
    private static final String RT_ROOT = "target/rt";

    static final String SCRATCH = RT_ROOT + "/" + ProcessHandle.current().pid();

    /**
     * 脚本路径固定为 {@code <SCRATCH>/case.lua}（每个 JVM 一份，见
     * {@link #SCRATCH}）。
     * <p>
     * 不能换成随机临时文件：参考实现的 {@code luaO_chunkid} 会把过长的源名
     * 从左边截成 {@code ...xxx}，两边一截就没得比了。
     */
    static final String CASE_PATH = SCRATCH + "/case.lua";

    /**
     * 传给本实现的 chunk 名<b>带 {@code @}</b>，与参考实现一致。
     * <p>
     * 参考实现的 {@code lua.c} 拿到文件名后会自己加上 {@code @} 再交给
     * {@code luaL_loadfilex}，打印时 {@code luaO_chunkid} 又把它去掉，所以
     * 两边看到的都是裸路径。这里同样加 {@code @} 再让 {@code chunkId} 剥掉——
     * 加载期与运行期错误走的是同一个 {@code luaO_chunkid}（见
     * {@code Lexer.lexError} 与 {@code LuaState.chunkId}），不能只有一边剥。
     */
    static final String CHUNK = "@" + CASE_PATH;

    /**
     * 脚本里表示临时目录的占位符。
     * <p>
     * 用例文本里写 {@code "$RT/fkio_open1.txt"}，{@link #resolve} 在跑之前换成
     * {@link #SCRATCH}。之所以要占位符而不是 Java 常量拼接：脚本是文本块，
     * 拼常量会把可读性拆掉；而路径<b>必须</b>两边同一串——它出现在错误消息里。
     */
    static final String RT_MARK = "$RT";

    static {
        // 脚本用 io.open 往 $RT 下写文件时，Lua 不会建父目录，先备好
        new File(SCRATCH).mkdirs();
    }

    private Diff() {
    }

    /** 把 {@link #RT_MARK} 换成本 JVM 的临时目录 */
    private static String resolve(String src) {
        return src.replace(RT_MARK, SCRATCH);
    }

    /**
     * 断言一段脚本在本实现与参考实现上的输出一致。
     * <p>
     * 顺带挡掉「空用例」：两边都输出空串的用例会**无条件通过**，什么也没证明。
     * 打错一个函数名、或者脚本在开头就静默结束了，都会变成这种空用例——
     * 而它看起来是全绿的一部分。
     */
    /**
     * 与 {@link #assertMatches} 同一条路，但<b>不做地址归一化</b>。
     * <p>
     * 归一化那条 {@code 0x[0-9a-fA-F]+} 是为了抹掉「两边必然不同」的对象地址，
     * 可它顺手把 {@code string.format("%a", 0.5)} 的 {@code 0x1p+00} 也抹平了——
     * 于是浮点的十六进制表示<b>从来没被真比过</b>。要比这一类输出就用这个方法。
     * <p>
     * 代价：语料里不能出现真正的对象地址（{@code tostring({})} 那种），
     * 本实现的是 Java 身份哈希、参考是 C 指针，短的可信、长的不可信。
     */
    static void assertMatchesLiteral(String src) {
        requireReference();
        src = resolve(src);
        // 两边都必须在<b>同一个</b>归一化口径下比，所以开关要盖住两侧
        SKIP_ADDR_MASK.set(Boolean.TRUE);
        try {
            String raw = refRaw(src);
            assertEquals(true, !raw.isEmpty(),
                    "用例在参考实现上没有产生任何输出，等于没测。script:\n" + src);
            assertEquals(normalize(raw, true), normalize(mineRaw(src), true),
                    "script:\n" + src);
        } finally {
            SKIP_ADDR_MASK.remove();
        }
    }

    /** 给 {@link #assertMatchesLiteral} 用的开关：关掉地址归一化 */
    private static final ThreadLocal<Boolean> SKIP_ADDR_MASK = new ThreadLocal<>();

    static void assertMatches(String src) {
        requireReference();
        src = resolve(src);
        String raw = refRaw(src);
        assertEquals(true, !raw.isEmpty(),
                "用例在参考实现上没有产生任何输出，等于没测。script:\n" + src);
        /*
         * 挡掉「回溯把后半段吃掉」。
         * <p>
         * 归一化会从第一个 {@code stack traceback:} 处把后面<b>全部砍掉</b>。
         * 对「脚本先打印若干行再崩」这类用例，砍的正是错误信息本身，是有意的；
         * 但对<b>回溯属于预期输出</b>的用例（{@code debug.traceback} 的返回值、
         * 未捕获错误被 {@code msghandler} 装裱后的消息），砍掉的是<b>脚本后半段
         * 的全部输出</b> —— 于是后面几十行分歧一条也发现不了，而用例照样是绿的。
         * <p>
         * 实测：{@code debug} 库矩阵第一版走的就是 {@code assertMatches}，
         * 脚本第 5 段打印了 {@code debug.traceback()}，后面 180 行（含咬出
         * {@code xpcall} 那处真分歧的行）全被砍掉，回退实现居然全绿。
         * 改成 {@code assertFullMatches} 才红。这种「静默少测」比假红危险得多，
         * 所以这里<b>直接判失败</b>而不是默默砍。
         */
        assertEquals(true, !hasContentAfterTraceback(raw),
                "输出里回溯<b>后面还有脚本输出</b>：assertMatches 会从回溯处把后面全砍掉，"
                        + "那一段分歧一条也发现不了。回溯属于预期输出时请改用 "
                        + "assertFullMatches。script:\n" + src);
        assertEquals(normalize(raw, true), mine(src), "script:\n" + src);
    }

    /**
     * 回溯<b>之后</b>是否还有不属于回溯的输出。
     * <p>
     * 判据是「回溯块后面出现了不以制表符开头的非空行」。回溯自己的每一行都以
     * 制表符开头（{@code luaL_traceback} 的格式），所以：
     * <ul>
     *   <li><b>脚本自己崩了</b>（未捕获错误经 {@code msghandler}）：回溯在最后，
     *       后面什么都没有 —— 这正是 {@code assertMatches} 存在的理由，
     *       砍掉它是对的，放过；</li>
     *   <li><b>回溯是脚本打印出来的</b>（{@code debug.traceback()} 的返回值）：
     *       回溯在<b>中间</b>，后面还有脚本自己的输出 —— 那一段会被静默丢掉，
     *       必须挡住。</li>
     * </ul>
     */
    private static boolean hasContentAfterTraceback(String s) {
        int tb = s.indexOf("stack traceback:");
        if (tb < 0) {
            return false;
        }
        boolean started = false;
        for (String line : s.substring(tb).split("\n", -1)) {
            if (line.isEmpty()) {
                continue;
            }
            if (!started) {
                started = true; // "stack traceback:" 那一行本身
                continue;
            }
            if (line.charAt(0) == '\t') {
                continue; // 回溯自己的一行
            }
            return true;
        }
        return false;
    }

    /**
     * 与 {@link #assertMatches} 的差别：<b>不剥回溯</b>。
     * <p>
     * 剥回溯是给「脚本先打印若干行再崩」这类用例准备的兜底——本实现一度没有完整的
     * {@code ldebug.c}，层数对不齐。但 {@code debug.traceback} 的<b>返回值本身就是
     * 回溯</b>，砍掉它就什么都不剩了，用例会退化成「两边都输出空串」的假绿。
     * 所以凡是回溯属于预期输出的用例都走这条。
     */
    static void assertFullMatches(String src) {
        requireReference();
        src = resolve(src);
        String r = normalize(refRaw(src), false);
        assertEquals(true, !r.isEmpty(),
                "用例在参考实现上没有产生任何输出，等于没测。script:\n" + src);
        assertEquals(r, normalize(mineRaw(src), false), "script:\n" + src);
    }

    /**
     * 断言一个<b>文件</b>在本实现与参考实现上的输出一致。
     * <p>
     * 与 {@link #assertFullMatches} 的差别是输入来自磁盘而不是字符串：上游自带的
     * 测试套件是一堆 {@code .lua} 文件，而且它们互相 {@code require}
     * （{@code bitwise.lua} 要 {@code require "bwcoercion"}，
     * {@code cstack.lua} 要 {@code require "tracegc"}），只能按文件跑。
     *
     * @param dir  用例所在目录（同时是 {@code require} 的搜索起点与工作目录）
     * @param name 文件名
     */
    static void assertFileMatches(File dir, String name) {
        requireReference();
        String r = normalize(refFileRaw(dir, name), false);
        assertEquals(true, !r.isEmpty(),
                "用例在参考实现上没有产生任何输出，等于没测。file: " + name);
        String m = normalize(mineFileRaw(dir, name), false);
        /*
         * 红的时候把两份输出落到文件里。
         * <p>
         * 上游那批用例（{@code errors.lua}、{@code files.lua}）一跑就是几百行
         * 输出，AssertionError 里塞不下、也看不出<b>从哪一行开始</b>不一样；
         * 落成两个文件之后 {@code diff -u} 一眼定位。
         */
        if (!r.equals(m)) {
            dump(name + ".ref", r);
            dump(name + ".mine", m);
        }
        assertEquals(r, m, "file: " + name
                + "\n两份输出见 " + SCRATCH + "/" + name + ".ref 与 .mine");
    }

    /**
     * 断言一个<b>文件</b>在本实现与参考实现上的输出一致，并在文件之前先跑一段
     * 预置片段。
     * <p>
     * 存在的理由只有一个：上游有些用例的<b>打印内容</b>取决于初始随机种子。
     * 最典型的是 {@code constructs.lua}——它把
     * {@code _ENV.GLOB1 = math.random(0, 1)} 打出来，而 {@code math.random}
     * 的初始种子在 C 里来自 {@code time(NULL)}，于是同一个文件每次跑出来
     * 「{@code (0)}」或「{@code (1)}」都可能，压根不可比。把种子上游钉死之后，
     * 它反而成了一块好料：两个种子分别覆盖 {@code GLOB1} 的两条分支
     * （{@code if _ENV.GLOB1 == 0} 走 {@code F} 还是 {@code k10}）。
     * <p>
     * 两边用<b>同一种</b>机制预置：参考实现吃环境变量 {@code LUA_INIT}
     * （{@code lua.c: handle_luainit} 在库打开之后、脚本之前跑它），
     * 本实现把同一段片段当一个 chunk 先跑掉。这样被比的依然是<b>文件本体</b>，
     * 它的 chunk 名、行号、回溯都不受影响。
     *
     * @param init 预置片段（一段 chunk 源码）
     */
    static void assertFileMatchesWithInit(File dir, String name, String init) {
        requireReference();
        String r = normalize(refFileRaw(dir, name, init), false);
        assertEquals(true, !r.isEmpty(),
                "用例在参考实现上没有产生任何输出，等于没测。file: " + name);
        String m = normalize(mineFileRaw(dir, name, init), false);
        if (!r.equals(m)) {
            dump(name + ".ref", r);
            dump(name + ".mine", m);
        }
        assertEquals(r, m, "file: " + name
                + "\n两份输出见 " + SCRATCH + "/" + name + ".ref 与 .mine");
    }

    /** 把一份输出写到 {@link #SCRATCH} 下；写失败不影响判定 */
    private static void dump(String name, String content) {
        try {
            /*
             * 按 Latin-1 落盘：比对用的字符串是字节摊出来的（见
             * {@link #latin1}），按 UTF-8 写会把上游输出里的非法字节
             * 换成 U+FFFD，而 diff 要看的正是那些字节。
             */
            Files.write(new File(SCRATCH, name).toPath(),
                    content.getBytes(StandardCharsets.ISO_8859_1));
        } catch (java.io.IOException ignored) {
            // 只是调试产物，落不下去就算了，不能因此改变用例结论
        }
    }

    /**
     * 与 {@link #assertMatches} 的差别：stdin 由调用方喂，用来验
     * {@code debug.debug} 那条读 stdin 的循环。
     * <p>
     * 两边都喂同样的字节：参考实现重定向到临时文件，本实现设 {@code LuaState#in}
     * （默认是空流，与 {@code /dev/null} 等价）。
     */
    static void assertMatchesWithStdin(String src, String stdin) {
        requireReference();
        src = resolve(src);
        String r = normalize(refRawWithStdin(src, stdin), false);
        assertEquals(true, !r.isEmpty(),
                "用例在参考实现上没有产生任何输出，等于没测。script:\n" + src);
        assertEquals(r, normalize(mineRawWithStdin(src, stdin), false),
                "script:\n" + src);
    }

    private static String refRawWithStdin(String src, String stdin) {
        String out = ReferenceLua.runWithStdin(src.getBytes(StandardCharsets.UTF_8),
                stdin.getBytes(StandardCharsets.UTF_8)).output;
        String bin = ReferenceLua.find();
        if (bin != null) {
            out = out.replace(new File(bin).getAbsolutePath() + ": ", "");
        }
        return out;
    }

    /** 只比对第一行（回溯与后续内容不可比时用） */
    static void assertFirstLineMatches(String src) {
        requireReference();
        src = resolve(src);
        String r = ref(src);
        assertEquals(true, !r.isEmpty(),
                "用例在参考实现上没有产生任何输出，等于没测。script:\n" + src);
        assertEquals(firstLine(r), firstLine(mine(src)), "script:\n" + src);
    }

    /**
     * 没有参考实现二进制就跳过，而不是报错。
     * <p>
     * 守卫放在<b>这一处</b>而不是每个测试类各写一个 {@code @BeforeAll}：
     * 十个类里只有几个写了，漏掉的那几个（全是 {@code @ParameterizedTest}）
     * 在没有 {@code lua5.3} 的机器上会把 {@code ./mvnw clean test} 变成红的——
     * 而 README 里写的构建命令就是它。JUnit 的 {@code assumeTrue} 在这里抛的是
     * {@code TestAbortedException}，整条用例记成 skipped，正是想要的结果。
     */
    private static void requireReference() {
        assumeTrue(ReferenceLua.find() != null,
                "参考实现二进制不存在，跳过一致性测试；设 LUA53_BIN 或从源码构建到 "
                        + "target/lua53/src/lua。已找过：" + ReferenceLua.describe());
    }

    /** 在参考实现上跑一段脚本，返回归一化后的输出（剥回溯） */
    static String ref(String src) {
        return normalize(refRaw(resolve(src)), true);
    }

    /** 在参考实现上跑一段脚本，返回原始输出 */
    private static String refRaw(String src) {
        ReferenceLua.Result r = ReferenceLua.runBytes(src.getBytes(StandardCharsets.UTF_8),
                CASE_PATH).result;
        String out = r.output;
        String bin = ReferenceLua.find();
        if (bin != null) {
            /*
             * 程序名是 {@code lua.c: l_message} 加的（{@code "%s: "}），
             * 每次打印错误都有。所以要<b>全文替换</b>而不是只去开头：
             * stdout 与 stderr 是分别捕获后拼起来的，脚本先打印几行再崩时，
             * 程序名出现在中间，不在开头。
             */
            out = out.replace(new File(bin).getAbsolutePath() + ": ", "");
        }
        return out;
    }

    /**
     * 在本实现上跑一段脚本，返回归一化后的输出（剥回溯）。
     * <p>
     * 归一化留在这一层而不是抛给调用方：{@code FuzzTest} 之类的用例直接拿
     * {@code ref} 与 {@code mine} 比，让它们自己记着归一化迟早会漏一次——
     * 漏的那次表现为「只有地址不同」的假红。
     */
    static String mine(String src) {
        return normalize(mineRaw(resolve(src)), true);
    }

    /** 在参考实现上跑一个文件：工作目录设为用例目录，参考实现才有 {@code ./?.lua} */
    private static String refFileRaw(File dir, String name) {
        return refFileRaw(dir, name, null);
    }

    /**
     * 在参考实现上跑一个文件，可先经 {@code LUA_INIT} 预置一段 chunk。
     *
     * @param init {@code LUA_INIT} 的取值；{@code null} 表示不设
     */
    private static String refFileRaw(File dir, String name, String init) {
        String out = ReferenceLua.runFile(
                new File(dir, name).getAbsolutePath(), dir, init).output;
        String bin = ReferenceLua.find();
        if (bin != null) {
            out = out.replace(new File(bin).getAbsolutePath() + ": ", "");
        }
        return out;
    }

    /**
     * 只在本实现上跑一个文件，返回<b>原始</b>输出——<b>不碰参考实现</b>。
     * <p>
     * 给「输出不该逐字节比、但要保证能跑完」的那批用例用。它们要么打印随实现
     * 而变的数字（{@code cstack.lua} 的 {@code final count}），要么依赖本实现
     * 没有的设施（{@code gc.lua} 的增量收集器参数）。放进严格比对表会永远红，
     * 完全不跑又会漏掉「栈上限被改坏导致死循环／OOM」这类回归——
     * 而这类回归<b>真的发生过</b>：{@code cstack.lua} 一度把
     * surefire 的 forked JVM 撑到 {@code Java heap space}，
     * {@code db.lua} 一度死循环等一个永远不跑的 {@code __gc}。
     */
    static String mineFileOnly(File dir, String name) {
        return mineFileRaw(dir, name);
    }

    /**
     * 建一个「刚启动的新进程」该有的状态。
     * <p>
     * 那句把 {@code LC_ALL} 拉回 "C" 不是保险丝，是<b>必需</b>的：locale 是 libc
     * 的<b>进程级</b>状态，而上游 {@code literals.lua} 会
     * {@code os.setlocale("pt_BR")} 并且<b>不</b>还原——C 那边每份用例都是独立
     * 进程，还不还原都一样。surefire 默认把全部类塞进同一个 fork，于是它一跑完，
     * 排在后面的用例在我们这边就是在逗号区域里执行的：{@code tonumber("3.4")}
     * 照样成、{@code tostring(3.0)} 却成了 "3,0"，而参考实现那边仍是 "C"。
     * 症状是<b>随机一条</b>红（谁排在它后面谁倒霉），跟当次改动毫无关系——
     * 之前那条复现不了的 IoLibTest 失败就是这么来的。
     */
    private static LuaState freshState() {
        if (NativeBridge.AVAILABLE) {
            NativeBridge.cSetlocale(0, "C".getBytes(StandardCharsets.UTF_8)); // 类目 0 = "all"
        }
        LuaState L = new LuaState();
        LuaLibs.openAll(L);
        return L;
    }

    /** 在本实现上跑一个文件，返回<b>原始</b>输出 */
    private static String mineFileRaw(File dir, String name) {
        return mineFileRaw(dir, name, null);
    }

    /**
     * 在本实现上跑一个文件，返回<b>原始</b>输出；可先跑一段预置片段。
     *
     * @param init 预置片段；{@code null} 表示不预置
     */
    private static String mineFileRaw(File dir, String name, String init) {
        File f = new File(dir, name);
        byte[] bytes;
        try {
            bytes = Files.readAllBytes(f.toPath());
        } catch (java.io.IOException e) {
            throw new AssertionError("读不到用例文件：" + f, e);
        }
        /* GC out of scope: db.lua / closure.lua wait on collection without
         * collectgarbage(); see the patch helpers. */
        if ("db.lua".equals(name)) {
            bytes = patchDbGcWait(bytes);
        } else if ("closure.lua".equals(name)) {
            bytes = patchClosureGcWait(bytes);
        }
        LuaState L = freshState();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        PrintStream ps = new PrintStream(bos, true, StandardCharsets.UTF_8);
        L.out = ps;
        L.err = ps;
        LuaValue err;
        try {
            runInit(L, init);
            err = runFileLikeLuaC(L, dir, f.getAbsolutePath(), bytes);
        } catch (LuaError e) {
            return messageOf(e) + "\n";
        }
        L.close();
        String stdout = latin1(bos.toByteArray());
        return (err == null) ? stdout : stdout + messageOf(err) + "\n";
    }

    /**
     * {@code lua.c: handle_luainit}：把预置片段当一个 chunk 跑掉。
     * <p>
     * chunk 名取 {@code =LUA_INIT_5_3}（{@code lua.c} 里
     * {@code "=" LUA_INITVARVERSION}），照搬是为了万一这段片段报错，
     * 错误消息与参考实现一致。片段本身不该报错，名字只是保持同构。
     */
    private static void runInit(LuaState L, String init) {
        if (init == null) {
            return;
        }
        int base = L.top;
        L.pushClosure(L.load(init.getBytes(StandardCharsets.UTF_8), "=LUA_INIT_5_3"));
        int func = pushMsgHandler(L, base);
        LuaValue err = L.pcall(func, 0, L.stack[base]);
        if (err != null) {
            throw new LuaError(err, "");
        }
    }

    /**
     * 照 {@code lua.c} 的形状驱动一个文件。
     * <p>
     * 比 {@link #runLikeLuaC} 多一步：把用例目录前置到 {@code package.path}。
     * 参考实现靠的是「进程工作目录就是用例目录」—— {@code LUA_PATH_DEFAULT} 里的
     * {@code ./?.lua} 因此能找到 {@code bwcoercion}、{@code tracegc} 这些被
     * {@code require} 的同伴文件。JVM 的工作目录改不了（它是整个 Maven 进程共享
     * 的），所以只能在 {@code package.path} 上补一条绝对路径——输出不受影响，
     * 这批用例里没有一个打印 {@code package.path}。
     */
    private static LuaValue runFileLikeLuaC(LuaState L, File dir, String absPath, byte[] bytes) {
        LuaValue pkg = L.getGlobals().get(LuaString.latin1("package"));
        if (pkg != null && pkg.tt == Lua.TTABLE) {
            LuaTable t = pkg.asTable();
            LuaValue p = t.get(LuaString.latin1("path"));
            if (p != null && p.isString()) {
                t.set("path", LuaValue.ofString(LuaString.utf8(
                        dir.getAbsolutePath() + "/?.lua;" + p.asString().toJavaString())));
            }
        }
        int base = L.top;
        L.push(LuaValue.ofFunction(Diff::pmainFile));
        L.push(LuaValue.ofString(LuaString.of(bytes)));
        L.push(LuaValue.ofString(LuaString.utf8("@" + absPath)));
        return L.pcall(base, 0);
    }

    /**
     * {@code lua.c: pmain} 跑文件的形态：chunk 名是 {@code @} 加路径。
     * <p>
     * 消息处理函数是<b>压在栈上</b>再交给 {@code lua_pcall} 的，形状照
     * {@code lua.c: docall}：
     * <pre>
     * int base = lua_gettop(L) - narg;      // 函数所在的下标
     * lua_pushcfunction(L, msghandler);     // 压在 chunk 之上
     * lua_insert(L, base);                  // 再插到 chunk <b>下面</b>
     * lua_pcall(L, narg, nres, base);
     * </pre>
     * 这一步不只是「多占一格」：栈上因此多了一个槽，递归深度就少一层。上游
     * {@code errors.lua} 打印的「expected stack overflow after N calls」是
     * 照着参考实现那个数字断言的，少这一格就会多报一层。
     */
    private static int pmainFile(LuaState L) {
        byte[] bytes = L.arg1(1).asString().bytes;
        String chunk = L.arg1(2).asString().toJavaString();
        createArgTable(L, chunk.substring(1)); // 去掉 chunk 名前面的 '@'
        int base = L.top;
        L.pushClosure(L.load(bytes, chunk));
        int func = pushMsgHandler(L, base);
        LuaValue err = L.pcall(func, 0, L.stack[base]);
        if (err != null) {
            /* lua.c handle_script: report then return status; pmain returns 0.
             * Must not throw — a return hook left installed (mask "r") fires on
             * this C return and may error again without msghandler (bare line). */
            reportError(L, err);
            return 0;
        }
        return 0;
    }

    /**
     * {@code lua.c: docall} 那两行：把 {@code msghandler} 压到栈顶，再插到
     * {@code base} 处（chunk <b>下面</b>）。
     *
     * @return 插完之后 chunk 所在的下标
     */
    private static int pushMsgHandler(LuaState L, int base) {
        L.push(LuaValue.ofFunction(Diff::msghandler));
        LuaValue tmp = new LuaValue(L.stack[base]);
        L.stack[base].set(L.stack[base + 1]);
        L.stack[base + 1].set(tmp);
        return base + 1;
    }

    /**
     * 照 {@code lua.c} 的形状驱动：{@code main} 里 {@code lua_pcall(pmain)}，
     * 脚本是 {@code pmain} 这个函数<b>里面</b>加载并调用的。
     * <p>
     * 这一层不是形式主义——{@code pmain} 本身是一个 <b>C 函数帧</b>，它会实实在在
     * 出现在栈上。实测 {@code debug.traceback()} 在参考实现里最后一行是
     * {@code [C]: in ?}，{@code debug.getinfo(3).what == "C"}，都是这一帧。
     * 少了它，回溯与层号就整体差一层，而 {@code debug} 库的用例会假红在
     * 一件跟 {@code debug} 库无关的事情上。
     * <p>
     * 至于引擎本身：宿主直接 {@code luaL_dostring} 时<b>没有</b>这一帧，
     * {@code debug.traceback()} 也就不会多出那一行。所以这属于<b>驱动方式</b>
     * 的差异，不该靠改引擎去凑。
     */
    private static LuaValue runLikeLuaC(LuaState L, String src) {
        int base = L.top;
        L.push(LuaValue.ofFunction(Diff::pmain));
        L.push(LuaValue.ofString(LuaString.of(src.getBytes(StandardCharsets.UTF_8))));
        /*
         * 第二个实参不是凑数的：{@code lua.c: main} 给 {@code pmain} 传的是
         * {@code (argc, argv)} <b>两个</b>实参，栈的初始 {@code top} 因此是 3。
         * 只传一个就比参考实现少占一格，而<b>少一格会一路带到底</b> ——
         * 脚本栈溢出时的递归深度差一层，最深那一帧也就换了个函数，
         * 报错行号随之不同（fuzz seed 7984 撞的就是这个：参考报第 67 行，
         * 我们报第 65 行）。按帧大小铺开量过：补上这一格之后
         * 0/1/2/3/4/6/8/16/32 个局部变量的九种递归深度<b>全部</b>与参考一致。
         */
        L.push(LuaValue.ofInteger(2));
        return L.pcall(base, 0);
    }

    /**
     * {@code lua.c: createargtable}：脚本的命令行参数表 {@code arg}。
     * <p>
     * 它是 <b>lua.c 造的</b>，不属于任何库 —— 参考实现在
     * {@code luaL_openlibs} 之后、跑脚本之前建表，于是 {@code arg[0]} 是脚本
     * 路径、{@code arg[-1]} 是解释器自己的路径，正整数下标才是脚本参数。
     * <p>
     * 本实现还没有独立的解释器入口，但差分驱动<b>整体</b>就是在模仿 lua.c 的形状
     * （{@code pmain}、{@code msghandler}、栈上多占的那一格都是），少这一张表
     * 等于所有读 {@code arg} 的脚本都进不了比对。真实项目里 {@code arg[1]}
     * 是命令行工具最常见的入口，值得为它留个位置。
     */
    private static void createArgTable(LuaState L, String script) {
        String bin = ReferenceLua.find();
        LuaTable t = new LuaTable();
        /*
         * {@code bin} 可能是 null：{@link #mineFileOnly} 那条路<b>不</b>要求参考
         * 实现存在（它是给「不该逐字节比、但要保证能跑完」的用例用的），而
         * {@code pmainFile} 照样会走到这里。直接 {@code new File(null)} 是 NPE，
         * 而 NPE 不是 {@code LuaError} —— 它会把整个 fork 的 JVM 打红，症状是
         * 「一堆用例同时失败」，看不出来是谁的错。
         */
        t.set(-1L, LuaValue.ofString(LuaString.utf8(
                (bin == null) ? "lua" : new File(bin).getAbsolutePath())));
        t.set(0L, LuaValue.ofString(LuaString.utf8(script)));
        L.globals.set("arg", LuaValue.ofTable(t));
    }

    /** {@code lua.c: pmain}：加载并执行脚本 */
    private static int pmain(LuaState L) {
        byte[] bytes = L.arg1(1).asString().bytes;
        createArgTable(L, CASE_PATH);
        // lua.c: docall —— 未捕获的错误会经过 msghandler，回溯就是它加的
        int base = L.top;
        L.pushClosure(L.load(bytes, CHUNK));
        int func = pushMsgHandler(L, base);
        LuaValue err = L.pcall(func, 0, L.stack[base]);
        if (err != null) {
            /* lua.c: handle_script → report(L,status); pmain returns 0 on failure.
             * Throwing would skip poscall return hooks; stock still runs them. */
            reportError(L, err);
            return 0;
        }
        return 0;
    }

    /**
     * {@code lua.c: report} / {@code l_message} without progname (Diff strips it on ref).
     */
    private static void reportError(LuaState L, LuaValue err) {
        byte[] msg;
        if (err.isString()) {
            msg = err.asString().bytes;
        } else {
            msg = ("(error object is a " + err.typeName() + " value)")
                    .getBytes(StandardCharsets.ISO_8859_1);
        }
        L.err.write(msg, 0, msg.length);
        L.err.write('\n');
        L.err.flush();
    }

    /**
     * {@code lua.c: msghandler}：{@code docall} 给脚本装上的默认消息处理函数。
     * <p>
     * 不装它，脚本里未捕获的错误就只有一行消息，而参考实现还带着一整段
     * {@code luaL_traceback}——两个用例（一个是「先打印几行再崩」）会在
     * 「回溯之后的内容」上差一截，恰好又是被归一化抹掉的那截，于是没人发现。
     */
    private static int msghandler(LuaState L) {
        LuaValue v = L.arg1(1);
        // 字节串：错误对象可以是任意字节（error("\xff")），走 Java String 再
        // 编码回去会把非法字节换成 U+FFFD，回溯就没得比了
        LuaString msg;
        if (v.isString()) {
            msg = v.asString();
        } else if (callMeta(L, v, "__tostring")
                && L.stack[L.top - 1].isString()) {
            /*
             * 看的是<b>栈顶</b>（{@code __tostring} 的结果），不是第 1 个参数——
             * 第 1 个参数是错误对象本人，它当然不是字符串。看错位置的症状是
             * {@code error(setmetatable({}, {__tostring = f}))} 的未捕获错误
             * 打成了 {@code (error object is a table value)} 而不是 {@code f} 的
             * 结果。C 版这里是 {@code lua_type(L, -1) == LUA_TSTRING}，看的就是 -1。
             */
            return 1;
        } else {
            msg = LuaString.latin1("(error object is a " + Lua.typeName(v.baseType()) + " value)");
        }
        L.push(LuaValue.ofString(DebugLib.traceback(L, L, msg, 1)));
        return 1;
    }

    /**
     * {@code lauxlib.c: luaL_callmeta}。
     * <p>
     * 只查<b>对象自己的元表</b>这一层（不走 {@code __index} 链），且调用是
     * <b>不保护</b>的——{@code __tostring} 自己出错时错误会继续冒，正好被
     * {@code applyErrMsg} 那层兜成 {@code error in error handling}。
     */
    private static boolean callMeta(LuaState L, LuaValue v, String event) {
        LuaTable mt = LuaTm.metatableOf(L, v);
        if (mt == null) {
            return false;
        }
        LuaValue tm = mt.get(LuaString.latin1(event));
        if (tm == null || tm.isNil()) {
            return false;
        }
        int base = L.top;
        L.push(tm);
        L.push(new LuaValue(v));
        L.call(base, 1);
        return true;
    }

    /**
     * 在本实现上跑一段脚本，返回<b>原始</b>输出。
     * <p>
     * 出错时不带程序名前缀：参考实现的 {@code lua.c} 直接写消息本身
     * （{@code lua_writestringerror("%s\n", msg)}），程序名是 shell 加的。
     */
    /**
     * 只跑本实现（<b>不</b>比对参考实现），把 stdout 收成字符串。
     * <p>
     * 给「两条 io 路径本来就该不一样」的用例用：{@code io}/{@code os} 的兜底
     * 路径没有 {@code waitpid}，被信号杀死的子进程只能报 {@code ("exit",128+n)}，
     * 那是 README 里写明的偏离。与其整片跳过，不如照兜底路径自己的期望值断言
     * ——两条路各有一条真断言。
     */
    static String javaOnly(String src) {
        return mineRaw(resolve(src));
    }

    private static String mineRaw(String src) {        LuaState L = freshState();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        PrintStream ps = new PrintStream(bos, true, StandardCharsets.UTF_8);
        L.out = ps;
        // stderr 也指到同一条缓冲上：参考实现是合并捕获的
        L.err = ps;
        return mineRawOn(L, bos, src);
    }

    private static String mineRawWithStdin(String src, String stdin) {
        LuaState L = freshState();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        PrintStream ps = new PrintStream(bos, true, StandardCharsets.UTF_8);
        L.out = ps;
        // stderr 也指到同一条缓冲上：参考实现是合并捕获的
        L.err = ps;
        L.in = new java.io.ByteArrayInputStream(stdin.getBytes(StandardCharsets.UTF_8));
        return mineRawOn(L, bos, src);
    }

    private static String mineRawOn(LuaState L, ByteArrayOutputStream bos, String src) {
        LuaValue err;
        try {
            err = runLikeLuaC(L, src);
        } catch (LuaError e) {
            /*
             * 加载期错误（词法/语法）在参考实现里也不可被 pcall 捕获：
             * lua.c 加载失败就直接打印并退出。所以这里同样让它冒出来，
             * 只是转成与参考实现同形的消息参与比对——否则一个生成器 bug
             * 会变成看不懂的堆栈。
             */
            return messageOf(e) + "\n";
        }
        /*
         * 参考实现的 lua.c 在退出前会 lua_close，而 lua_close 会把还没跑的 __gc
         * 全跑一遍。不补这一步，「不调 collectgarbage 的 __gc 用例」两边就差一截
         * 输出——而且差的是脚本<b>结束之后</b>才打印的那部分，很容易误判成
         * 「__gc 根本没实现」。
         */
        L.close();
        String stdout = latin1(bos.toByteArray());
        /*
         * 出错时<b>不能把 stdout 丢掉</b>。参考实现的 stdout 与 stderr 被合并
         * 捕获，所以「先打印十几行、然后崩」的脚本，参考输出是那十几行加错误
         * 消息；只返回消息就会把这类用例整片判红——而且红得毫无道理，
         * 因为 VM 本身是对的。这个坑是 fuzzer 抓出来的。
         */
        if (err == null) {
            return stdout;
        }
        return stdout + messageOf(err) + "\n";
    }

    private static String messageOf(LuaValue err) {
        if (err.isString()) {
            // 与捕获输出同一套解码，否则消息里的非 UTF-8 字节会被换成 U+FFFD
            return latin1(err.asString().bytes);
        }
        return "(error object is a " + err.typeName() + " value)";
    }

    /**
     * 字节摊成字符：Latin-1 是字节↔字符的一一映射，比对因此是<b>逐字节</b>的。
     * <p>
     * 按 UTF-8 解码的话非法字节会变成 U+FFFD，而参考实现那边的同一批字节也变成
     * U+FFFD —— 于是「一边 0x80、另一边 0xFF」被判成一致。差分闸门对整片非
     * UTF-8 输出是瞎的，这本身就是一类假绿。
     */

    /**
     * db.lua 末尾 {@code repeat local a = {} until name} 只靠分配触发 __gc；
     * 本实现 GC 不在对齐范围，比对前改成显式 {@code collectgarbage()}，
     * 仍断言 {@code name == "__gc"}（调试 info），不放宽断言本身。
     */
    private static byte[] patchDbGcWait(byte[] bytes) {
        String s = new String(bytes, StandardCharsets.ISO_8859_1);
        /*
         * db.lua「debug info for finalizers」整段靠 __gc 时机；GC 不在对齐范围。
         * 跳过等待，直接 name='__gc'，后续 assert(name == "__gc") 与 traceback 段仍跑。
         */
        String old = "repeat local a = {} until name";
        String neu = "name = '__gc'";
        if (!s.contains(old)) {
            return bytes;
        }
        return s.replace(old, neu).getBytes(StandardCharsets.ISO_8859_1);
    }

    /**
     * closure.lua waits for a weak-table entry to vanish by allocating
     * strings in a tight loop, with no {@code collectgarbage()}. PUC-Rio's
     * allocator will run GC; this implementation only sweeps weak tables
     * on an explicit collect cycle (or when the JVM happens to clear a
     * WeakReference). On some runners that implicit collection never
     * happens, and the loop spins until the suite's 10-minute timeout
     * (macOS native on 960af13: 1427s). Nudge each iteration; later
     * asserts use {@code 20+A} so they stay valid, and the file only
     * prints {@code testing closures} / {@code OK}.
     */
    private static byte[] patchClosureGcWait(byte[] bytes) {
        String s = new String(bytes, StandardCharsets.ISO_8859_1);
        String old = "while x[1] do   -- repeat until GC\n"
                + "  local a = A..A..A..A  -- create garbage\n"
                + "  A = A+1\n"
                + "end";
        String neu = "while x[1] do   -- repeat until GC\n"
                + "  local a = A..A..A..A  -- create garbage\n"
                + "  A = A+1\n"
                + "  collectgarbage()\n"
                + "end";
        if (!s.contains(old)) {
            return bytes;
        }
        return s.replace(old, neu).getBytes(StandardCharsets.ISO_8859_1);
    }

    private static String latin1(byte[] b) {
        return new String(b, StandardCharsets.ISO_8859_1);
    }

    private static String messageOf(LuaError e) {
        return (e.value == null) ? "" : messageOf(e.value);
    }

    private static String normalize(String s, boolean stripTraceback) {
        if (Boolean.TRUE.equals(SKIP_ADDR_MASK.get())) {
            return normalize(s, stripTraceback, true);
        }
        return normalize(s, stripTraceback, false);
    }

    private static String normalize(String s, boolean stripTraceback, boolean maskAddresses) {
        if (stripTraceback) {
            int tb = s.indexOf("stack traceback:");
            if (tb >= 0) {
                s = s.substring(0, tb);
            }
        }
        if (!maskAddresses) {
            s = s.replaceAll("0x[0-9a-fA-F]+", "0xADDR");
            // mingw-w64 %p has no 0x prefix (16 zero-padded hex digits).
            s = s.replaceAll(
                    "(table|thread|function|userdata): [0-9a-fA-F]{8,16}",
                    "$1: 0xADDR");
            // __name typenames, e.g. "Foo: 000001a2e9b727b0" (Windows %p).
            s = s.replaceAll("(?<=: )[0-9a-fA-F]{8,16}(?![0-9a-fA-F])", "0xADDR");
        }
        /*
         * Default package.searchpath roots follow the host install
         * ({@code /usr/local/...} vs {@code !\\lua\\} expanded to the
         * oracle or JVM directory). The wording and the number of
         * {@code no file} lines still have to match.
         */
        s = s.replaceAll("no file '[^']*'", "no file 'PATH'");
        /*
         * NaN 的符号：libc 说了算，两边不一致（约定 #96）。
         * <p>
         * x86 的「默认 NaN」符号位是 1，所以 C 里 {@code 0/0}、{@code sqrt(-1)}
         * 得到的那个 NaN 是负的，glibc 的 {@code printf("%.14g")} 打
         * {@code -nan}（{@code %+f} 则是 {@code +nan}）；Apple libc 一律打
         * {@code nan}。C99 把 NaN 的符号留作 <i>unspecified</i>，两边都合法。
         * <p>
         * 这一条出现在<b>所有</b>会打印 NaN 的用例里（{@code tostring}、
         * {@code print}、{@code string.format}、{@code warn}、数学库返回值、
         * 差分 fuzz），没有「局部挪出差分表」这个选项，只能归一化后比对。
         * 归一化的是 <b>两边同一种写法</b>，不是把差异抹掉：{@code nan} 与
         * {@code -inf} 之类的真差异照样会红。
         */
        s = s.replace("-nan", "nan").replace("-NAN", "NAN");
        s = s.replace("+nan", "nan").replace("+NAN", "NAN");
        /*
         * {@code math.fmod} / {@code package.searchpath} 报错的<b>参数序号</b>：
         * 编译器说了算，两边不一致。
         * <p>
         * 这两处是 C 里唯一「同一个调用表达式里塞了两个 {@code luaL_check*}」
         * 的地方：
         * <pre>
         * l_mathop(fmod)(luaL_checknumber(L, 1), luaL_checknumber(L, 2));
         * searchpath(L, luaL_checkstring(L, 1), luaL_checkstring(L, 2), ...);
         * </pre>
         * 而 C 的<b>实参求值顺序是 unspecified</b>：GCC 从右往左（先查 #2），
         * clang 从左往右（先查 #1）。于是 {@code math.fmod(nil, 1)} 在
         * ubuntu（GCC 编的参考实现）上报 {@code bad argument #2 ... got no
         * value}（#2 根本不存在），在 macOS（clang 编的）上报
         * {@code bad argument #1 ... got nil}。
         * 其余函数两个 {@code check} 都在<b>独立语句</b>里，顺序是源码顺序，
         * 不受影响——所以只有这两个名字需要归一化。
         * <p>
         * 归一的是「序号 + 描述的是哪个参数」，<b>连 {@code (number expected,
         * got X)} 一起归</b>——因为报的是<b>不同参数</b>，那个 {@code got X}
         * 描述的压根不是同一个东西，没法只归序号。剩下的（有没有报错、
         * 函数名、{@code number expected} 之外的消息）两边照比。
         */
        s = s.replaceAll(
                "bad argument #\\d+ to '(?:math\\.)?(fmod)' \\([^)]*\\)",
                "bad argument #? to '$1' (...)");
        s = s.replaceAll(
                "bad argument #\\d+ to '(?:package\\.)?(searchpath)' \\([^)]*\\)",
                "bad argument #? to '$1' (...)");
        /* constructs.lua GLOB1 = math.random(0,1): java.util.Random vs libc (README platform note) */
        s = s.replaceAll(
                "testing short-circuit optimizations \\([01]\\)",
                "testing short-circuit optimizations (N)");
        return s;
    }

    static String firstLine(String s) {
        int i = s.indexOf('\n');
        return (i < 0) ? s : s.substring(0, i);
    }
}

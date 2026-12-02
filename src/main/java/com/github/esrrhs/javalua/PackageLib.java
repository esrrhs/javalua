package com.github.esrrhs.javalua;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

/**
 * package 库与 {@code require} —— 对应 {@code loadlib.c}。
 * <p>
 * C 模块这条路由 {@code io} 那套 shim 决定成败：shim 装得上时
 * {@link #lookForFunc} 真的调 {@code dlopen} / {@code dlsym}，符号地址包成
 * {@link LuaNativeFunction} 交给 Lua，与参考实现同一条路径；shim 装不上
 * （{@code -Djavalua.nonative=true}，或机器上没有 {@code luashim}）时，C 搜索器
 * 退回 {@code loadlib.c} 里「未启用动态库」的兜底分支——那不是偷懒，那就是
 * C 版在没有 {@code dlopen} 的平台上的真实行为。
 * <p>
 * 兜底分支与参考实现（用 {@code dlopen} 编出来的二进制）<b>不一致</b>的地方：
 * <ul>
 *   <li>{@code package.loadlib} 的第二个返回值是
 *       {@code "dynamic libraries not enabled; check your Lua installation"}
 *       而不是 {@code dlerror()} 的文本（第三个返回值 {@code "open"} 是
 *       一致的，实测过）；</li>
 *   <li>{@code require} 一个真能找到 {@code .so} 的模块时，兜底分支停在
 *       「动态库未启用」，参考实现会真的去 {@code dlopen}。</li>
 * </ul>
 * 两者都只影响 C 模块；纯 Lua 的 {@code require} 逐字节一致，与 shim 在不在无关。
 */
public final class PackageLib {

    private PackageLib() {
    }

    /* ==================== 常量 ==================== */

    /** {@code LUA_LOADED_TABLE} */
    private static final String LOADED = "_LOADED";

    /** {@code LUA_PRELOAD_TABLE} */
    private static final String PRELOAD = "_PRELOAD";

    /** {@code LUA_DIRSEP}: backslash on Windows, slash elsewhere. */
    private static final String DIRSEP = LuaAux.isWindows() ? "\\" : "/";

    /** {@code LUA_PATH_SEP} */
    private static final String PATH_SEP = ";";

    /** {@code LUA_PATH_MARK} */
    private static final String PATH_MARK = "?";

    /** {@code LUA_EXEC_DIR} */
    private static final String EXEC_DIR = "!";

    /** {@code LUA_IGMARK} */
    private static final String IGMARK = "-";

    /** {@code LUA_VERSUFFIX} */
    private static final String VER_SUFFIX = "_5_3";

    private static final String LUA_PATH_VAR = "LUA_PATH";
    private static final String LUA_CPATH_VAR = "LUA_CPATH";

    /** {@code LUA_PATH_DEFAULT}（POSIX 在 {@code LUA_ROOT=/usr/local/} 下展开；Windows 见 luaconf.h） */
    private static final String PATH_DEFAULT = LuaAux.isWindows()
            ? "!\\lua\\?.lua;!\\lua\\?\\init.lua;!\\?.lua;!\\?\\init.lua;"
                    + "!\\..\\share\\lua\\5.3\\?.lua;!\\..\\share\\lua\\5.3\\?\\init.lua;"
                    + ".\\?.lua;.\\?\\init.lua"
            : ("/usr/local/share/lua/5.3/?.lua;"
                    + "/usr/local/share/lua/5.3/?/init.lua;"
                    + "/usr/local/lib/lua/5.3/?.lua;"
                    + "/usr/local/lib/lua/5.3/?/init.lua;"
                    + "./?.lua;./?/init.lua");

    /** {@code LUA_CPATH_DEFAULT} */
    private static final String CPATH_DEFAULT = LuaAux.isWindows()
            ? "!\\?.dll;!\\..\\lib\\lua\\5.3\\?.dll;!\\loadall.dll;.\\?.dll"
            : ("/usr/local/lib/lua/5.3/?.so;"
                    + "/usr/local/lib/lua/5.3/loadall.so;./?.so");

    /** shim 装不上时才用这条消息（{@code loadlib.c} 兜底分支的 {@code DLMSG}） */
    private static final String DLMSG =
            "dynamic libraries not enabled; check your Lua installation";

    /**
     * {@code LIB_FAIL}：{@code lookforfunc} 返回 {@code ERRLIB}（库打不开）时的
     * 第三个返回值。启用 dlopen 的构建里是 {@code "open"}；兜底分支把它定义成
     * {@code "absent"}，但那只改这一个常量，{@code ERRFUNC} 那支的
     * {@code "init"} 没动。本实现照 {@code "open"} 写：走 dlopen 时本来就该是
     * {@code "open"}，走兜底时参考实现在同一台机器上也给 {@code "open"}。
     */
    /*
     * Reference binary is built with {@code make posix} (LUA_USE_POSIX only,
     * no LUA_USE_DLOPEN), so loadlib.c's fallback defines LIB_FAIL as "absent".
     * Linux/macos "make linux/macosx" would use "open"; we match the Diff reference.
     */
    private static final String LIB_FAIL = "open";

    private static final int ERRLIB = 1;
    private static final int ERRFUNC = 2;

    /* ==================== 注册 ==================== */

    public static void open(LuaState L) {
        LuaTable pkg = new LuaTable();
        LuaAux.setFn(pkg, "loadlib", PackageLib::loadlib);
        LuaAux.setFn(pkg, "searchpath", PackageLib::searchpath);

        /*
         * searchers 的四个搜索器都把 package 绑成 upvalue 1。C 是
         * lua_pushvalue(-2) + lua_pushcclosure；这里直接填 CClosure，
         * 排布一样。
         */
        LuaTable searchers = new LuaTable();
        LuaFunction[] sf = {
                PackageLib::searcherPreload,
                PackageLib::searcherLua,
                PackageLib::searcherC,
                PackageLib::searcherCroot,
        };
        for (int i = 0; i < sf.length; i++) {
            CClosure cl = new CClosure(sf[i], 1);
            cl.upvalue[0].set(LuaValue.ofTable(pkg));
            searchers.set(i + 1, LuaValue.ofCClosure(cl));
        }
        pkg.set("searchers", LuaValue.ofTable(searchers));

        pkg.set("path", LuaValue.ofString(LuaString.latin1(
                applyExecDir(setPath(L, LUA_PATH_VAR, PATH_DEFAULT)))));
        pkg.set("cpath", LuaValue.ofString(LuaString.latin1(
                applyExecDir(setPath(L, LUA_CPATH_VAR, CPATH_DEFAULT)))));

        pkg.set("config", LuaValue.ofString(LuaString.latin1(DIRSEP + "\n" + PATH_SEP + "\n"
                + PATH_MARK + "\n" + EXEC_DIR + "\n" + IGMARK + "\n")));

        pkg.set("loaded", LuaValue.ofTable(L.loadedTable()));
        pkg.set("preload", LuaValue.ofTable(preloadTable(L)));
        LuaAux.registerLib(L, "package", pkg);

        // require 进 _G，带 package 作 upvalue（不是进 package 表）
        CClosure req = new CClosure(PackageLib::requireFn, 1);
        req.upvalue[0].set(LuaValue.ofTable(pkg));
        L.globals.set("require", LuaValue.ofCClosure(req));
    }

    private static LuaTable preloadTable(LuaState L) {
        LuaValue v = L.registry.get(PRELOAD);
        if (v != null && v.isTable()) {
            return v.asTable();
        }
        LuaTable t = new LuaTable();
        L.registry.set(PRELOAD, LuaValue.ofTable(t));
        return t;
    }

    /** {@code noenv}：注册表里的 {@code LUA_NOENV} 为真就不读环境变量 */
    private static boolean noEnv(LuaState L) {
        LuaValue v = L.registry.get("LUA_NOENV");
        return v != null && v.toBoolean();
    }

    /**
     * {@code setpath}：先看 {@code LUA_PATH_5_3}，再看 {@code LUA_PATH}，都没有
     * 才用默认值。
     * <p>
     * 变量值里出现 {@code ";;"} 时把默认路径插在那个位置——这是 Lua 让用户
     * 「在默认路径前面/后面追加」的机制。
     */
    private static String setPath(LuaState L, String envname, String dft) {
        String path = System.getenv(envname + VER_SUFFIX);
        if (path == null) {
            path = System.getenv(envname);
        }
        if (path == null || noEnv(L)) {
            return dft;
        }
        int mark = path.indexOf(";;");
        if (mark < 0) {
            return path;
        }
        StringBuilder b = new StringBuilder();
        if (mark > 0) { // ';;' 之前还有一段
            b.append(path, 0, mark).append(PATH_SEP);
        }
        b.append(dft);
        if (mark < path.length() - 2) { // ';;' 之后还有一段
            b.append(PATH_SEP).append(path, mark + 2, path.length());
        }
        return b.toString();
    }

    /**
     * {@code setprogdir}: replace {@code !} with the running executable's
     * directory. On Windows the reference interpreter uses
     * {@code GetModuleFileName}; here that is the JVM.
     */
    private static String applyExecDir(String path) {
        if (path.indexOf('!') < 0) {
            return path;
        }
        String dir = execDir();
        if (dir.endsWith("\\") || dir.endsWith("/")) {
            dir = dir.substring(0, dir.length() - 1);
        }
        return path.replace("!", dir);
    }

    private static String execDir() {
        String home = System.getProperty("java.home", "");
        java.io.File bin = new java.io.File(home, "bin");
        if (bin.isDirectory()) {
            return bin.getAbsolutePath();
        }
        return new java.io.File(".").getAbsolutePath();
    }

    /* ==================== 路径搜索 ==================== */

    /**
     * {@code getnextfilename} 的等价物：按 {@code ';'} 切出下一个模板。
     * <p>
     * 没有直接用 {@code String.split}：两者的边界行为不同——
     * {@code String.split(";", -1)} 在 {@code ";;"} 上给三个空串里的两个，
     * 而 C 给整整三个。
     * <p>
     * 末尾分号也<b>会</b>产生一项空模板（{@code "a;"} 切出 {@code ["a", ""]}）：
     * C 的 {@code getnextfilename} 先还原分隔符、再往后挪一格，此时 {@code name}
     * 可能已经等于 {@code end}，但它<b>仍然返回</b>这个空串，下一轮才认出结束。
     * 这一项<b>观察不到</b>——空文件名 {@code readable("")} 必为假，而错误消息
     * 又是拿未切分的整条 {@code path} 拼的（{@code #errorNotFound}），不是拿
     * 这张表拼的。这里照样照 C 写，省得哪天有人拿这张表干别的事时对不上。
     */
    /**
     * {@code readable}：能打开读就算数。
     * <p>
     * C 用的是 {@code fopen(filename, "r")}，而它在<b>目录</b>上是成功的 ——
     * 于是 {@code searchpath} 会把目录当成找到的文件返回，后面的
     * {@code luaL_loadfilex} 才在读的时候报 {@code cannot read ...: Is a directory}。
     * Java 的 {@code RandomAccessFile} 开不了目录，所以这里得先认下目录。
     */
    private static boolean readable(String filename) {
        if (new java.io.File(filename).isDirectory()) {
            return true;
        }
        try (java.io.RandomAccessFile f = new java.io.RandomAccessFile(filename, "r")) {
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    /**
     * {@code searchpath} (5.3.4 loadlib.c).
     * <p>
     * {@code pushnexttemplate} skips consecutive {@code ;} so empty templates
     * never produce {@code no file ''}. Each miss appends
     * {@code \n\tno file 'filename'} (leading newline on the first entry).
     *
     * @return 找到的文件名；找不到返回 {@code null} 且<b>错误消息已压栈</b>
     */
    private static String searchPath(LuaState L, String name, String path, String sep,
                                     String dirsep) {
        // C 只判 sep 的第一个字符在不在 name 里，替换时却替换整个 sep
        if (!sep.isEmpty() && name.indexOf(sep.charAt(0)) >= 0) {
            name = name.replace(sep, dirsep);
        }
        StringBuilder msg = new StringBuilder();
        int p = 0;
        final int end = path.length();
        char sepCh = PATH_SEP.charAt(0);
        while (p < end) {
            while (p < end && path.charAt(p) == sepCh) {
                p++; // skip separators (empty templates)
            }
            if (p >= end) {
                break;
            }
            int sepAt = path.indexOf(sepCh, p);
            if (sepAt < 0) {
                sepAt = end;
            }
            String tmpl = path.substring(p, sepAt);
            String filename = tmpl.replace(PATH_MARK, name);
            if (readable(filename)) {
                return filename;
            }
            msg.append("\n\tno file '").append(filename).append("'");
            p = sepAt;
        }
        L.push(LuaValue.ofString(LuaString.latin1(msg.toString())));
        return null;
    }

    /** {@code ll_searchpath} */
    private static int searchpath(LuaState L) {
        // 四个参数全都是 const char*（ll_searchpath 的签名 + luaL_gsub 的替换串），
        // 在第一个 \0 处砍断：searchpath("a\0b", "./?.lua") 找的是 "./a.lua"。
        String name = LuaAux.checkString(L, 1).toCString().toLatin1String();
        String path = LuaAux.checkString(L, 2).toCString().toLatin1String();
        String sep = LuaAux.optString(L, 3, LuaString.latin1(".")).toCString().toLatin1String();
        String dirsep = LuaAux.optString(L, 4, LuaString.latin1(DIRSEP)).toCString().toLatin1String();
        String f = searchPath(L, name, path, sep, dirsep);
        if (f != null) {
            L.push(LuaValue.ofString(LuaString.latin1(f)));
            return 1;
        }
        // 错误消息已在栈顶：把它挪到 nil 之后，返回 nil + 消息
        LuaValue msg = new LuaValue(L.stack[--L.top]);
        LuaAux.pushFail(L);
        L.push(msg);
        return 2;
    }

    /** {@code findfile}：从 {@code package.<pname>} 里找模块文件 */
    private static String findFile(LuaState L, String name, String pname, String dirsep) {
        LuaTable pkg = (LuaTable) L.upvalue(0).o;
        LuaValue p = pkg.get(pname);
        // C 用的是 lua_tostring：<b>数字也算</b>，会被就地转成字符串
        if (p == null || !(p.isString() || p.isNumber())) {
            throw L.libError("'package." + pname + "' must be a string");
        }
        return searchPath(L, name, LuaAux.asString(p).toLatin1String(), ".", dirsep);
    }

    /* ==================== 动态库 ==================== */

    /**
     * {@code lookforfunc}：{@code dlopen} + {@code dlsym}，找到就把那个
     * {@code lua_CFunction} 压栈。
     * <p>
     * 找不到的两种失败要分开报：{@code ERRLIB} 是库打不开（第三个返回值给
     * {@code "open"}），{@code ERRFUNC} 是库里没这个符号（给 {@code "init"}）。
     * <p>
     * native 层不可用（{@link NativeBridge#AVAILABLE} 为 false）时退回原来的
     * 兜底分支——不能因为装不上动态库就让整个引擎起不来。
     */
    private static int lookForFunc(LuaState L, String path, String sym) {
        if (!NativeBridge.AVAILABLE) {
            L.push(LuaValue.ofString(LuaString.latin1(DLMSG)));
            return ERRLIB;
        }
        boolean global = !sym.isEmpty() && sym.charAt(0) == '*';
        long h = NativeBridge.dlopen(path, global);
        if (h == 0) {
            String e = NativeBridge.dlerror();
            L.push(LuaValue.ofString(LuaString.latin1(
                    e == null ? DLMSG : e)));
            return ERRLIB;
        }
        if (global) {
            L.push(LuaValue.ofBoolean(true));
            return 0;
        }
        long fn = NativeBridge.dlsym(h, sym);
        if (fn == 0) {
            String e = NativeBridge.dlerror();
            L.push(LuaValue.ofString(LuaString.latin1(
                    e == null ? "symbol not found: " + sym : e)));
            return ERRFUNC;
        }
        L.push(LuaValue.ofFunction(new LuaNativeFunction(fn)));
        return 0;
    }

    /** {@code loadfunc}：{@code a.b-c} 先试 {@code luaopen_a_b}，失败再试 {@code luaopen_c} */
    private static int loadFunc(LuaState L, String filename, String modname) {
        String m = modname.replace('.', '_');
        int mark = m.indexOf(IGMARK);
        if (mark >= 0) {
            int stat = lookForFunc(L, filename, "luaopen_" + m.substring(0, mark));
            if (stat != ERRFUNC) {
                return stat;
            }
            m = m.substring(mark + 1);
        }
        return lookForFunc(L, filename, "luaopen_" + m);
    }

    /** {@code ll_loadlib} */
    private static int loadlib(LuaState L) {
        String path = LuaAux.checkString(L, 1).toCString().toJavaString();
        String init = LuaAux.checkString(L, 2).toCString().toJavaString();
        int stat = lookForFunc(L, path, init);
        if (stat == 0) {
            return 1;
        }
        LuaValue msg = new LuaValue(L.stack[--L.top]);
        LuaAux.pushFail(L);
        L.push(msg);
        /*
         * 第三个返回值的判据是 <b>失败发生在哪一步</b>：{@code ERRLIB} 是
         * 「库打不开」（{@code lsys_load} 失败），给 {@code LIB_FAIL}
         * （启用 dlopen 的构建里是 {@code "open"}）；{@code ERRFUNC} 是
         * 「库里没这个符号」，C 写死 {@code "init"}——<b>与 {@code LIB_FAIL}
         * 是两个不同的常量</b>，兜底分支把 {@code LIB_FAIL} 重新定义成
         * {@code "absent"} 时并没有动它。
         * <p>
         * 之前这里写死 {@code "absent"}，是因为照兜底分支的 {@code LIB_FAIL}
         * 记的；实测（参考二进制，macOS + dlopen）：库打不开给 {@code "open"}，
         * 而库能打开、符号找不到给 {@code "init"}。{@code lookForFunc} 走
         * dlopen 时两支都到得了，只有 shim 装不上时才恒停在 {@code ERRLIB}，
         * 所以按 C 的写法两支都得保住——{@code PackageLibTest} 里
         * {@code ll_empty} 那条专门踩 {@code "init"}（glibc 的
         * {@code dlopen("")} 打开主程序、成功，于是往下在 {@code dlsym} 上失败）。
         */
        L.push(LuaValue.ofString(LuaString.latin1(stat == ERRLIB ? LIB_FAIL : "init")));
        return 3;
    }

    /* ==================== 搜索器 ==================== */

    /** {@code checkload}：成功返回 {@code (loader, filename)}，失败报错 */
    private static int checkLoad(LuaState L, boolean stat, String filename) {
        if (stat) {
            L.push(LuaValue.ofString(LuaString.latin1(filename)));
            return 2;
        }
        LuaValue msg = L.stack[L.top - 1];
        throw L.libError("error loading module '" + L.arg1(1).asString().toLatin1String()
                + "' from file '" + filename + "':\n\t"
                + LuaAux.asString(msg).toLatin1String());
    }

    /** {@code searcher_preload} */
    private static int searcherPreload(LuaState L) {
        // 模块名在 C 里是 const char*，第一个 \0 之后的内容连错误消息里都不出现
        String name = LuaAux.checkString(L, 1).toCString().toLatin1String();
        LuaValue v = preloadTable(L).get(name);
        if (v == null || v.isNil()) {
            L.push(LuaValue.ofString(LuaString.latin1(
                    "\n\tno field package.preload['" + name + "']")));
            return 1;
        }
        L.push(v);
        L.push(LuaValue.ofString(LuaString.latin1(":preload:")));
        return 2;
    }

    /** {@code searcher_Lua} */
    private static int searcherLua(LuaState L) {
        String name = LuaAux.checkString(L, 1).toCString().toLatin1String();
        String filename = findFile(L, name, "path", DIRSEP);
        if (filename == null) {
            return 1; // 消息已压栈
        }
        try {
            /*
             * 与 {@code BaseLib.loadfile} 的目录分支是同一件事的两处：
             * 模块文件是目录时，C 的 fopen 成功、读才失败，
             * {@code luaL_loadfilex} 报的是
             * {@code cannot read <filename>: Is a directory}。
             * 实测（参考二进制）：
             * {@code require("adir")} -> "error loading module 'adir' from file
             * '<p>':\n\tcannot read <p>: Is a directory"。
             */
            if (new java.io.File(filename).isDirectory()) {
                throw new java.io.IOException("cannot read " + filename + ": "
                        + LuaAux.strError(21));
            }
            byte[] src = Files.readAllBytes(Paths.get(filename));
            /*
             * luaL_loadfilex 的 chunk 名是 "@" + 文件名。不带这个前缀，
             * 模块里的运行期错误报出来的位置就对不上。
             */
            LClosure cl = L.loadFile(src, "@" + filename);
            L.push(LuaValue.ofClosure(cl));
        } catch (Exception e) {
            // 与 BaseLib 的 loadZio 同理：这一层也是 luaD_protectedparser，
            // 非直跳的错要在「抛出点」过一遍 L->errfunc
            String m = (e instanceof LuaError)
                    ? LuaAux.asString(((((LuaError) e).directThrow) ? ((LuaError) e).value
                            : L.applyErrFunc(((LuaError) e).value))).toLatin1String()
                    : String.valueOf(e.getMessage());
            L.push(LuaValue.ofString(LuaString.latin1(m)));
            return checkLoad(L, false, filename);
        }
        return checkLoad(L, true, filename);
    }

    /** {@code searcher_C} */
    private static int searcherC(LuaState L) {
        // 与 searcher_preload / searcher_Lua 同理：name 是 const char*
        String name = LuaAux.checkString(L, 1).toCString().toLatin1String();
        String filename = findFile(L, name, "cpath", DIRSEP);
        if (filename == null) {
            return 1;
        }
        return checkLoad(L, loadFunc(L, filename, name) == 0, filename);
    }

    /** {@code searcher_Croot} */
    private static int searcherCroot(LuaState L) {
        String name = LuaAux.checkString(L, 1).toCString().toLatin1String();
        int p = name.indexOf('.');
        if (p < 0) {
            return 0; // 就是根，交给别的搜索器
        }
        String filename = findFile(L, name.substring(0, p), "cpath", DIRSEP);
        if (filename == null) {
            return 1;
        }
        int stat = loadFunc(L, filename, name);
        if (stat != 0) {
            if (stat != ERRFUNC) {
                return checkLoad(L, false, filename);
            }
            L.push(LuaValue.ofString(LuaString.latin1(
                    "\n\tno module '" + name + "' in file '" + filename + "'")));
            return 1;
        }
        L.push(LuaValue.ofString(LuaString.latin1(filename)));
        return 2;
    }

    /* ==================== require ==================== */

    /** 调一个 Lua 可调用值，取 {@code nres} 个结果（不足补 nil） */
    private static LuaValue[] callGet(LuaState L, LuaValue f, LuaValue a1, int nres) {
        int idx = L.top;
        L.ensureSlots(idx + 2 + nres);
        L.stack[idx].set(f);
        L.stack[idx + 1].set(a1);
        L.top = idx + 2;
        L.callNoYield(idx, nres); /* loadlib.c: lua_call */
        LuaValue[] r = new LuaValue[nres];
        for (int i = 0; i < nres; i++) {
            r[i] = new LuaValue(L.stack[idx + i]);
        }
        L.top = idx;
        return r;
    }

    /**
     * {@code findloader}：挨个试搜索器，攒错误消息。
     *
     * @return {@code [loader, loaderData]}
     */
    private static LuaValue[] findLoader(LuaState L, String name) {
        LuaTable pkg = (LuaTable) L.upvalue(0).o;
        LuaValue sv = pkg.get("searchers");
        if (sv == null || !sv.isTable()) {
            throw L.libError("'package.searchers' must be a table");
        }
        LuaTable searchers = sv.asTable();
        /* 5.3.4 findloader: searchers already include "\n\t..." in messages */
        StringBuilder msg = new StringBuilder();
        for (int i = 1;; i++) {
            LuaValue s = searchers.get(LuaValue.ofInteger(i));
            if (s == null || s.isNil()) {
                throw L.libError("module '" + name + "' not found:" + msg);
            }
            LuaValue[] r = callGet(L, s, LuaValue.ofString(LuaString.latin1(name)), 2);
            if (r[0].baseType() == Lua.TFUNCTION) {
                return r;
            }
            /*
             * 判据是 lua_isstring，<b>数字也算</b>——搜索器返回 42 时消息里
             * 会出现 "42"。写成 isString 会把它当成「没给消息」整条丢掉。
             */
            if (r[0].isString() || r[0].isNumber()) {
                msg.append(LuaAux.asString(r[0]).toLatin1String());
            }
            /* else: searcher returned neither loader nor message — skip */
        }
    }

    /** {@code ll_require} */
    private static int requireFn(LuaState L) {
        // 模块名是 const char*，第一个 \0 之后的内容连 package.loaded 的键都进不去
        String name = LuaAux.checkString(L, 1).toCString().toLatin1String();
        L.setTop(1);
        LuaTable loaded = L.loadedTable();
        LuaValue cached = loaded.get(name);
        if (cached != null && cached.toBoolean()) {
            L.push(cached);
            return 1; // 已经加载过
        }
        LuaValue[] found = findLoader(L, name);
        LuaValue loader = found[0];
        LuaValue loaderData = found[1];

        int idx = L.top;
        L.ensureSlots(idx + 3);
        L.stack[idx].set(loader);
        L.stack[idx + 1].set(LuaValue.ofString(LuaString.latin1(name)));
        L.stack[idx + 2].set(loaderData);
        L.top = idx + 3;
        L.callNoYield(idx, 1); /* loadlib.c: lua_call */
        LuaValue res = new LuaValue(L.stack[idx]);
        L.top = idx;

        if (!res.isNil()) {
            loaded.set(name, res);
        }
        LuaValue mod = loaded.get(name);
        if (mod == null || mod.isNil()) {
            // 模块没设值：用 true 顶上，require 返回 true
            loaded.set(name, LuaValue.ofBoolean(true));
            mod = LuaValue.ofBoolean(true);
        }
        L.push(mod);
        /* 5.3.4 ll_require returns only the module (5.4 also returns loaderdata) */
        return 1;
    }
}

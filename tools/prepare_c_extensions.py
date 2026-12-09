#!/usr/bin/env python3
"""Offline, fail-closed build of pinned upstream modules for the native-only gate."""
import hashlib
import json
import os
from pathlib import Path
import shlex
import shutil
import subprocess
import sys
import tarfile

ROOT = Path(__file__).resolve().parent.parent
FIXTURES = ROOT / "src/test/resources/c-extensions"
DEST = ROOT / "target/c-extensions"


def host_platform():
    if sys.platform.startswith("linux"):
        return "linux"
    if sys.platform == "darwin":
        return "darwin"
    if sys.platform in ("win32", "cygwin") or sys.platform.startswith("msys"):
        return "windows"
    return sys.platform


def module_allowed(module, plat):
    platforms = module.get("platforms")
    if not platforms:
        # Default: skip inherent POSIX-only modules on Windows.
        name = module["module"]
        if plat == "windows" and (name.startswith("posix.") or name in ("socket.unix", "socket.serial")):
            return False
        return True
    return plat in platforms


def shared_ext(plat):
    return ".dll" if plat == "windows" else ".so"


def main():
    plat = host_platform()
    if plat not in ("linux", "darwin", "windows"):
        raise SystemExit(f"C extension gate unsupported platform: {plat}")
    manifest = json.loads((FIXTURES / "manifest.json").read_text())
    seen = set()
    for module in manifest["modules"]:
        archive = FIXTURES / "upstream" / module["archive"]
        actual = hashlib.sha256(archive.read_bytes()).hexdigest()
        if actual != module["sha256"]:
            raise SystemExit(f"SHA256 mismatch: {archive}: {actual}")
        key = (module["archive"], module["sha256"])
        if key not in seen:
            print(f"verified {module['archive']}: {actual}", flush=True)
            seen.add(key)
    stock = ROOT / "target/lua53/src"
    lua_bin = stock / ("lua.exe" if plat == "windows" else "lua")
    if not (stock / "lua.h").is_file() or not lua_bin.is_file():
        raise SystemExit("Missing stock Lua 5.3.4: run sh tools/prepare_reference.sh first")
    version = subprocess.check_output([str(lua_bin), "-v"], stderr=subprocess.STDOUT, timeout=10)
    if not version.startswith(b"Lua 5.3.4 "):
        raise SystemExit(f"Wrong oracle: {version!r}")
    compiler = shlex.split(os.environ.get("CC", "cc"))
    extracted = set()
    built = []
    for module in manifest["modules"]:
        if not module_allowed(module, plat):
            print(f"skip {module['module']} on {plat}", flush=True)
            continue
        archive_name = module["archive"]
        if archive_name not in extracted:
            with tarfile.open(FIXTURES / "upstream" / archive_name) as archive:
                archive.extractall(DEST / "sources", filter="data")
            extracted.add(archive_name)
        source = DEST / "sources" / module["directory"]
        relative = module.get("output", module["module"] + shared_ext(plat))
        if plat == "windows" and relative.endswith(".so"):
            relative = relative[:-3] + ".dll"
        sources = list(module["sources"])
        if plat == "windows" and module["module"] == "socket.core":
            sources = [("src/wsocket.c" if s == "src/usocket.c" else s) for s in sources]
        for lane, headers in (("stock", stock), ("shim", ROOT / "native/lua")):
            output = DEST / lane / relative
            output.parent.mkdir(parents=True, exist_ok=True)
            if plat == "windows":
                cmd = compiler + ["-shared", "-O2", "-I", str(headers), "-o", str(output)]
            else:
                cmd = compiler + ["-shared", "-fPIC", "-O2", "-I", str(headers),
                                  "-o", str(output)]
            if plat == "darwin":
                cmd += ["-undefined", "dynamic_lookup"]
            # Windows link libs must follow objects: GNU ld does not rescan
            # earlier archives for symbols introduced by later .c inputs.
            win_libs = []
            if plat == "windows":
                # Link against stock lua53.dll or shim import library.
                if lane == "stock":
                    win_libs += ["-L", str(stock), "-llua53"]
                else:
                    implib = ROOT / "src/main/resources/native/windows-x86_64/libluashim.dll.a"
                    if not implib.is_file():
                        raise SystemExit(f"Missing Windows shim import lib: {implib}")
                    win_libs.append(str(implib))
                if module["module"] in ("socket.core", "mime.core"):
                    win_libs.append("-lws2_32")
            for include in module.get("includes", []):
                cmd += ["-I", str(source / include)]
            cmd += ["-D" + d for d in module.get("defines", [])]
            if plat == "darwin":
                cmd += ["-D" + d for d in module.get("darwin_defines", [])]
            if plat == "windows":
                cmd += ["-D" + d for d in module.get("windows_defines", [])]
            cmd += [str(source / s) for s in sources]
            cmd += list(module.get("libs", []))
            if plat != "windows":
                cmd += ["-lm"]
            else:
                cmd += win_libs
            print(shlex.join(cmd), flush=True)
            subprocess.run(cmd, check=True, timeout=120)
            built.append(module["module"])
    # Install LuaSocket pure-Lua files for high-level framing helpers / docs.
    lua_dest = DEST / "lua"
    if "luasocket-3.1.0.tar.gz" in extracted or (DEST / "sources/luasocket-3.1.0").is_dir():
        src_lua = DEST / "sources/luasocket-3.1.0/src"
        if src_lua.is_dir():
            lua_dest.mkdir(parents=True, exist_ok=True)
            for name in ("socket.lua", "mime.lua", "ltn12.lua", "url.lua", "tp.lua",
                         "headers.lua", "http.lua", "smtp.lua", "ftp.lua", "mbox.lua"):
                src = src_lua / name
                if src.is_file():
                    if name in ("socket.lua", "mime.lua", "ltn12.lua"):
                        shutil.copy2(src, lua_dest / name)
                    else:
                        sock = lua_dest / "socket"
                        sock.mkdir(exist_ok=True)
                        shutil.copy2(src, sock / name)
    (DEST / "manifest.json").write_text(json.dumps(manifest, indent=2) + "\n")
    (DEST / "built-modules.json").write_text(json.dumps(sorted(set(built)), indent=2) + "\n")


if __name__ == "__main__":
    main()

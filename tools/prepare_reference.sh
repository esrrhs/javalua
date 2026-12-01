#!/bin/sh
# Exact PUC-Rio 5.3.4 oracle + helpers + upstream corpus. Safe to rerun.
set -eu
cd "$(dirname "$0")/.."
mkdir -p target/reference-downloads target/lua53 target/lua53-tests
check_sha256() {
  if command -v sha256sum >/dev/null 2>&1; then
    printf '%s  %s\n' "$1" "$2" | sha256sum -c -
  elif command -v shasum >/dev/null 2>&1; then
    printf '%s  %s\n' "$1" "$2" | shasum -a 256 -c -
  else
    py=python3
    command -v python3 >/dev/null 2>&1 || py=python
    "$py" -c 'import hashlib,sys
expect, path = sys.argv[1], sys.argv[2]
actual = hashlib.sha256(open(path,"rb").read()).hexdigest()
if actual != expect:
    raise SystemExit("%s: SHA256 mismatch" % path)
print("%s: OK" % path)' "$1" "$2"
  fi
}
fetch() {
  file="target/reference-downloads/$1"
  if ! check_sha256 "$2" "$file" >/dev/null 2>&1; then
    retry_extra=""
    if curl --help all 2>&1 | grep -q -- '--retry-all-errors'; then
      retry_extra="--retry-all-errors"
    fi
    # shellcheck disable=SC2086
    curl -fsSL --retry 5 $retry_extra --retry-delay 5 --connect-timeout 20 --max-time 120 -o "$file" "$3"
  fi
  check_sha256 "$2" "$file"
}
fetch lua-5.3.4.tar.gz f681aa518233bc407e23acf0f5887c884f17436f000d453b2491a9f11a52400c https://www.lua.org/ftp/lua-5.3.4.tar.gz
fetch lua-5.3.4-tests.tar.gz b80771238271c72565e5a1183292ef31bd7166414cd0d43a8eb79845fa7f599f https://www.lua.org/tests/lua-5.3.4-tests.tar.gz
# Re-extract even on a reused workstation: never trust an edited reference tree.
tar xzf target/reference-downloads/lua-5.3.4.tar.gz -C target/lua53 --strip-components=1
os=$(uname -s)
exe=""
case "$os" in MINGW*|MSYS*|CYGWIN*) exe=".exe" ;; esac
compiler=${CC:-}
if [ -z "$compiler" ]; then
  if command -v cc >/dev/null 2>&1; then
    compiler=cc
  elif command -v gcc >/dev/null 2>&1; then
    compiler=gcc
  else
    echo "no C compiler (cc or gcc)" >&2
    exit 1
  fi
fi
make -C target/lua53 clean
case "$os" in
  Darwin)
    # macosx enables readline. Homebrew's keg-only prefix is not on the default path.
    readlineinc=""
    readlinelib=""
    if command -v brew >/dev/null 2>&1; then
      prefix=$(brew --prefix readline 2>/dev/null || true)
      if [ -n "$prefix" ] && [ -d "$prefix/include" ]; then
        readlineinc="-I$prefix/include"
        readlinelib="-L$prefix/lib"
      fi
    fi
    # shellcheck disable=SC2086
    make -C target/lua53 -j2 macosx MYCFLAGS="-DLUA_USE_DLOPEN $readlineinc" MYLDFLAGS="$readlinelib"
    ;;
  MINGW*|MSYS*|CYGWIN*)
    # Official src/Makefile mingw target: lua.exe + luac.exe + lua53.dll.
    make -C target/lua53 -j2 mingw
    ;;
  *)
    make -C target/lua53 -j2 posix MYCFLAGS=-DLUA_USE_DLOPEN MYLIBS="-Wl,-E -ldl"
    ;;
esac
helper_lib=target/lua53/src/liblua.a
helper_libs="-lm"
case "$os" in
  Linux) helper_libs="-lm -ldl" ;;
  MINGW*|MSYS*|CYGWIN*)
    helper_lib=target/lua53/src/lua53.dll
    helper_libs=""
    ;;
esac
for helper in fkdump tblstruct; do
  # shellcheck disable=SC2086
  "$compiler" -O2 -I target/lua53/src -o "target/lua53/src/${helper}${exe}" \
    "src/test/resources/$helper.c" "$helper_lib" $helper_libs
done
tar xzf target/reference-downloads/lua-5.3.4-tests.tar.gz -C target/lua53-tests --strip-components=1
# Fail closed; shell and JVM checks both require the exact patch version.
for binary in lua luac; do
  version=$("target/lua53/src/${binary}${exe}" -v 2>&1)
  case "$version" in 'Lua 5.3.4 '*) printf '%s\n' "$version";; *) echo "wrong oracle: $version" >&2; exit 1;; esac
done
"target/lua53/src/lua${exe}" -e 'assert(package.loadlib); assert(_VERSION=="Lua 5.3")'

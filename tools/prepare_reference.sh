#!/bin/sh
# Exact PUC-Rio 5.3.4 oracle + helpers + upstream corpus. Safe to rerun.
set -eu
cd "$(dirname "$0")/.."
mkdir -p target/reference-downloads target/lua53 target/lua53-tests
check_sha256() {
  if command -v sha256sum >/dev/null 2>&1; then
    printf '%s  %s\n' "$1" "$2" | sha256sum -c -
  else
    printf '%s  %s\n' "$1" "$2" | shasum -a 256 -c -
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
make -C target/lua53 clean
case "$(uname -s)" in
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
  *)
    make -C target/lua53 -j2 posix MYCFLAGS=-DLUA_USE_DLOPEN MYLIBS="-Wl,-E -ldl"
    ;;
esac
dl=""
case "$(uname -s)" in Linux) dl="-ldl" ;; esac
for helper in fkdump tblstruct; do
  # shellcheck disable=SC2086
  "${CC:-cc}" -O2 -I target/lua53/src -o "target/lua53/src/$helper" "src/test/resources/$helper.c" target/lua53/src/liblua.a -lm $dl
done
tar xzf target/reference-downloads/lua-5.3.4-tests.tar.gz -C target/lua53-tests --strip-components=1
# Fail closed; shell and JVM checks both require the exact patch version.
for binary in lua luac; do
  version=$("target/lua53/src/$binary" -v 2>&1)
  case "$version" in 'Lua 5.3.4 '*) printf '%s\n' "$version";; *) echo "wrong oracle: $version" >&2; exit 1;; esac
done
target/lua53/src/lua -e 'assert(package.loadlib); assert(_VERSION=="Lua 5.3")'

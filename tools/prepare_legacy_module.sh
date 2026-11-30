#!/bin/sh
# Build a LUA_COMPAT_MODULE oracle and the 5.1-style legacy_mod fixture.
# The default target/lua53 oracle stays without module()/seeall().
set -eu
cd "$(dirname "$0")/.."
export LC_ALL=C
if [ ! -f target/reference-downloads/lua-5.3.4.tar.gz ] || [ ! -f target/lua53/src/lua.h ]; then
  echo "missing stock headers; run sh tools/prepare_reference.sh first" >&2
  exit 1
fi
os=$(uname -s)
build_compat() {
  rm -rf target/lua53-compat
  mkdir -p target/lua53-compat
  tar xzf target/reference-downloads/lua-5.3.4.tar.gz -C target/lua53-compat --strip-components=1
  if [ "$os" = Darwin ]; then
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
    make -C target/lua53-compat -j2 macosx \
      MYCFLAGS="-DLUA_USE_DLOPEN -DLUA_COMPAT_MODULE $readlineinc" MYLDFLAGS="$readlinelib"
  else
    make -C target/lua53-compat -j2 posix \
      MYCFLAGS="-DLUA_USE_DLOPEN -DLUA_COMPAT_MODULE" MYLIBS="-Wl,-E -ldl"
  fi
}
if ! target/lua53-compat/src/lua -v 2>&1 | grep -q '^Lua 5.3.4 '; then
  build_compat
fi
if ! nm -g --defined-only target/lua53-compat/src/lua 2>/dev/null | grep -q 'luaL_openlib'; then
  # Mach-O nm has no --defined-only. Either form must show the compat export.
  if ! nm -gU target/lua53-compat/src/lua | grep -q 'luaL_openlib'; then
    echo "compat oracle does not export luaL_openlib" >&2
    exit 1
  fi
fi
src=src/test/resources/legacy-module/legacy_mod.c
compiler=${CC:-cc}
for lane in stock shim; do
  case "$lane" in
    stock) headers=target/lua53/src ;;
    shim) headers=native/lua ;;
  esac
  out=target/legacy-module/$lane/legacy.so
  mkdir -p "target/legacy-module/$lane"
  cmd="$compiler -shared -fPIC -O2 -DLUA_COMPAT_MODULE -I $headers -o $out $src"
  if [ "$os" = Darwin ]; then
    cmd="$cmd -undefined dynamic_lookup"
  fi
  echo "$cmd"
  # shellcheck disable=SC2086
  $cmd
done

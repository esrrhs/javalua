#!/bin/sh
# Optional LuaSec probe. Not a mandatory gate. Requires OpenSSL headers/libs.
set -eu
ROOT=$(CDPATH= cd -- "$(dirname "$0")/.." && pwd)
cd "$ROOT"
MANIFEST=src/test/resources/c-extensions-optional/luasec.manifest.json
URL=$(python3 -c "import json;print(json.load(open('$MANIFEST'))['url'])")
SHA=$(python3 -c "import json;print(json.load(open('$MANIFEST'))['sha256'])")
DIR=$(python3 -c "import json;print(json.load(open('$MANIFEST'))['directory'])")
ARCHIVE=$(python3 -c "import json;print(json.load(open('$MANIFEST'))['archive'])")
DEST=target/luasec-optional
mkdir -p "$DEST"
if ! pkg-config --exists openssl 2>/dev/null && ! ls /usr/include/openssl/ssl.h >/dev/null 2>&1; then
  echo "LuaSec optional: OpenSSL headers not found; install libssl-dev to enable" >&2
  exit 0
fi
if [ ! -f "$DEST/$ARCHIVE" ]; then
  echo "Downloading $ARCHIVE"
  curl -fsSL "$URL" -o "$DEST/$ARCHIVE"
fi
ACTUAL=$(python3 -c "import hashlib,pathlib;print(hashlib.sha256(pathlib.Path('$DEST/$ARCHIVE').read_bytes()).hexdigest())")
if [ "$ACTUAL" != "$SHA" ]; then
  echo "SHA256 mismatch for LuaSec archive: $ACTUAL" >&2
  exit 1
fi
rm -rf "$DEST/src"
mkdir -p "$DEST/src"
tar -xzf "$DEST/$ARCHIVE" -C "$DEST/src"
if [ ! -f target/lua53/src/lua.h ]; then
  echo "LuaSec optional: stock Lua headers missing; run prepare_reference.sh first" >&2
  exit 0
fi
SRC="$ROOT/$DEST/src/$DIR"
LUA_INC="$ROOT/target/lua53/src"
OPENSSL_CFLAGS=$(pkg-config --cflags openssl 2>/dev/null || true)
OPENSSL_LIBS=$(pkg-config --libs openssl 2>/dev/null || echo "-lssl -lcrypto")
make -C "$SRC/src/luasocket" MYCFLAGS="-I$LUA_INC -fPIC"
# Avoid `make clean` here: upstream clean also wipes libluasocket.a.
rm -f "$SRC/src"/*.o "$SRC/src/ssl.so"
# shellcheck disable=SC2086
make -C "$SRC/src" \
  INCDIR="-I$LUA_INC -I$SRC/src $OPENSSL_CFLAGS" \
  LIBDIR="" \
  LIBS="$OPENSSL_LIBS $SRC/src/luasocket/libluasocket.a" \
  linux
OUT="$SRC/src/ssl.so"
test -f "$OUT"
cat > "$DEST/smoke.lua" <<'LUA'
local f, err = package.loadlib(arg[1], "luaopen_ssl")
if not f then
  f, err = package.loadlib(arg[1], "luaopen_ssl_core")
end
assert(f, err)
local t = assert(f())
assert(type(t) == "table")
print("luasec-optional-ok")
LUA
"$LUA_INC/lua" "$DEST/smoke.lua" "$OUT"
echo "LuaSec optional probe passed"

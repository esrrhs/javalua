/* 5.1-style registration. Compile with -DLUA_COMPAT_MODULE so luaL_register exists. */
#include "lua.h"
#include "lauxlib.h"

static int l_add(lua_State *L) {
    lua_Integer a = luaL_checkinteger(L, 1);
    lua_Integer b = luaL_checkinteger(L, 2);
    lua_pushinteger(L, a + b);
    return 1;
}

static int l_up(lua_State *L) {
    lua_Integer a = luaL_checkinteger(L, 1);
    lua_Integer u = lua_tointeger(L, lua_upvalueindex(1));
    lua_pushinteger(L, a + u);
    return 1;
}

static int l_push(lua_State *L) {
    const char *name = luaL_checkstring(L, 1);
    int hint = (int)luaL_checkinteger(L, 2);
    luaL_pushmodule(L, name, hint);
    return 1;
}

static const luaL_Reg uplib[] = {
    {"up", l_up},
    {NULL, NULL}
};

static int l_openup(lua_State *L) {
    const char *name = luaL_checkstring(L, 1);
    lua_Integer up = luaL_checkinteger(L, 2);
    lua_pushinteger(L, up);
    luaL_openlib(L, name, uplib, 1);
    return 1;
}

static int l_attach(lua_State *L) {
    luaL_checktype(L, 1, LUA_TTABLE);
    lua_settop(L, 2);
    luaL_openlib(L, NULL, uplib, 1);
    return 1;
}

static const luaL_Reg base[] = {
    {"add", l_add},
    {"push", l_push},
    {"openup", l_openup},
    {"attach", l_attach},
    {NULL, NULL}
};

#ifdef _WIN32
__declspec(dllexport)
#endif
int luaopen_legacy(lua_State *L) {
    luaL_register(L, "legacy", base);
    return 1;
}

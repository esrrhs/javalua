local n = require('posix.ctype')
for i = 1, 50 do
  assert(not pcall(n.isgraph))
  assert(n.isgraph('Z') ~= 0)
end
local ok, err = pcall(n.isgraph)
assert(not ok and type(err) == 'string')
print(ok, err)
ok, err = pcall(n.isgraph, true)
print(ok, err)
ok, err = pcall(n.isgraph, 'a', 'b')
print(ok, err)
-- numbers coerce through luaL_checkstring
ok, err = pcall(n.isgraph, 1)
print(ok, err)

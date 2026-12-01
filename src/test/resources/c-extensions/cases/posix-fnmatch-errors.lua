local n = require('posix.fnmatch')
for i = 1, 50 do
  assert(not pcall(n.fnmatch))
  assert(n.fnmatch('z', 'z') == 0)
end
local ok, err = pcall(n.fnmatch)
assert(not ok and type(err) == 'string')
print(ok, err)
ok, err = pcall(n.fnmatch, 'a')
print(ok, err)
ok, err = pcall(n.fnmatch, 'a', 'a', 'x')
print(ok, err)
-- numbers coerce through luaL_checkstring
ok, err = pcall(n.fnmatch, 'a', 1)
print(ok, err)

local n = require('lfs')
local missing = '$DATA/definitely-absent'
os.remove(missing); n.rmdir(missing)
local a, msg, errno = n.attributes(missing)
assert(a == nil and type(msg) == 'string' and type(errno) == 'number')
print(a, msg:match('No such file or directory'), errno)
local ok, err = pcall(n.attributes, {})
assert(not ok and type(err) == 'string')
print(ok, err)
-- POSIX LFS luaL_error's inside dir(); Windows may return an empty iterator.
local callOk, a1, a2 = pcall(n.dir, missing)
if not callOk then
  assert(type(a1) == 'string')
elseif a1 == nil then
  assert(type(a2) == 'string')
else
  assert(a1(a2) == nil)
end
assert(type(n.currentdir()) == 'string')

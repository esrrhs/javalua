local n = require('posix.errno')
for i = 1, 50 do
  assert(not pcall(n.set_errno))
  n.set_errno(0)
end
local ok, err = pcall(n.set_errno, 'x')
assert(not ok and type(err) == 'string')
print(ok, err)
ok, err = pcall(n.set_errno)
print(ok, err)
ok, err = pcall(n.errno, 'x')
print(ok, err)

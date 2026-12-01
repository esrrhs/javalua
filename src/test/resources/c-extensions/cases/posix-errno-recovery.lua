local n = require('posix.errno')
for i = 1, 100 do
  assert(not pcall(n.set_errno, 'nope'))
  n.set_errno(n.ENOENT)
  local _, code = n.errno()
  assert(code == n.ENOENT)
end
n.set_errno(0)
print(n.errno())

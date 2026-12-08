local n = require('posix.sys.utsname')
for i = 1, 20 do
  pcall(n.uname, 1)
  assert(n.uname().sysname)
end
print('ok')

local n = require('posix.sys.utsname')
assert(pcall(n.uname))
print('ok')

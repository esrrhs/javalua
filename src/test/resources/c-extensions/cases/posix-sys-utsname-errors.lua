local n = require('posix.sys.utsname')
local ok = pcall(n.uname, 'extra')
assert(not ok)
print('ok')

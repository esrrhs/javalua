local n = require('posix.utime')
local ok = pcall(n.utime)
assert(not ok)
print('ok')

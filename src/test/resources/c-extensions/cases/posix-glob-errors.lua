local n = require('posix.glob')
local ok = pcall(n.glob, '*', 0, 'extra')
assert(not ok)
print('ok')

local n = require('posix.sys.time')
local ok = pcall(n.gettimeofday, 'x')
assert(not ok)
print('ok')

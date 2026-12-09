local n = require('posix.utime')
local f = assert(io.open('$DATA/utime2.txt', 'w')); f:write('y'); f:close()
assert(n.utime('$DATA/utime2.txt', 100, 200))
print('ok')

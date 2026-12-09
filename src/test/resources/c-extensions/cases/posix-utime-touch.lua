local n = require('posix.utime')
local f = assert(io.open('$DATA/utime.txt', 'w')); f:write('x'); f:close()
assert(n.utime('$DATA/utime.txt'))
print('ok')

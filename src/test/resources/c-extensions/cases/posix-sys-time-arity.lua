local n = require('posix.sys.time')
assert(pcall(n.gettimeofday))
print('ok')

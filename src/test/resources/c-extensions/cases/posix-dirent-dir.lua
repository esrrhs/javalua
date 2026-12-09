local n = require('posix.dirent')
local t = assert(n.dir('.'))
assert(type(t) == 'table')
print(type(t[1]), #t > 0)

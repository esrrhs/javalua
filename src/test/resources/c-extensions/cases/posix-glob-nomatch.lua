local n = require('posix.glob')
local t, err = n.glob('no_such_pattern_zzzyyy_QQQ')
assert(t == nil and err == n.GLOB_NOMATCH)
print(err)

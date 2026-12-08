local n = require('posix.dirent')
local ok = pcall(n.files, '.', 'extra')
assert(not ok)
print('ok')

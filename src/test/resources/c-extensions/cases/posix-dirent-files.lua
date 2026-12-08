local n = require('posix.dirent')
local seen = {}
for f in n.files('.') do seen[f] = true end
assert(seen['.'] or seen['..'] or next(seen))
print(type(next(seen)))

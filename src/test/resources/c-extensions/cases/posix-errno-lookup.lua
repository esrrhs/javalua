local n = require('posix.errno')
local msg, code = n.errno(n.EINVAL)
assert(type(msg) == 'string' and code == n.EINVAL)
-- lookup does not require set_errno
print(msg, code, n.errno(0))

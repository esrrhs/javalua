local n = require('posix.utime')
local r, err, en = n.utime('/no/such/utime/javalua')
assert(r == nil and type(err) == 'string' and type(en) == 'number')
print(type(err), type(en))

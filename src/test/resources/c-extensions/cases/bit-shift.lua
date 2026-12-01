local n = require('bit')
assert(n.lshift(1, 31) == -2147483648)
assert(n.rshift(0x80000000, 31) == 1)
assert(n.arshift(-8, 2) == -2)
assert(n.lshift(1, 100) == 16) -- 100 & 31 == 4
assert(n.rshift(-1, 100) == 268435455)
print(n.lshift(1, 31), n.rshift(0x80000000, 31), n.arshift(-8, 2))
print(n.lshift(1, 100), n.rshift(-1, 100))

local m = require('legacy')
assert(m.add(2, 3) == 5)
assert(legacy.add(20, 22) == 42)
assert(rawequal(package.loaded.legacy, m))
assert(rawequal(m, legacy))

local sub = m.push('legacy.sub.mod', 2)
assert(type(legacy.sub) == 'table' and rawequal(legacy.sub.mod, sub))
assert(rawequal(m.push('legacy.sub.mod', 1), sub))
assert(rawequal(package.loaded['legacy.sub.mod'], sub))

local upmod = m.openup('legacy.upmod', 10)
assert(upmod.up(4) == 14)
assert(package.loaded['legacy.upmod'].up(1) == 11)

local box = {}
local attached = m.attach(box, 8)
assert(rawequal(attached, box) and box.up(2) == 10)

legacy_block = 3
local ok, err = pcall(function() m.push('legacy_block.child', 1) end)
assert(not ok and type(err) == 'string' and string.find(err, "name conflict for module 'legacy_block.child'", 1, true))
print(m.add(20, 22), upmod.up(5), box.up(1), ok and 1 or 0)
print(err)

local n = require('posix.ctype')
assert(n.isgraph('a') ~= 0 and n.isgraph(' ') == 0)
assert(n.isprint('a') ~= 0 and n.isprint('\1') == 0)
assert(n.isgraph('') == 0)
assert(n.isgraph('ab') ~= 0) -- first character only
print(n.isgraph('a'), n.isgraph(' '), n.isprint('a'), n.isprint('\1'), n.isgraph(''), n.isgraph('ab'))

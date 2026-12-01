local n = require('posix.ctype')
assert(select('#', n.isgraph('A')) == 1)
assert(math.type(n.isgraph('A')) == 'integer')
print(select('#', n.isprint('A')), math.type(n.isprint('A')), n.isgraph('A') ~= 0)

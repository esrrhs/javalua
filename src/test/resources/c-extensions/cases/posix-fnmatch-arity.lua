local n = require('posix.fnmatch')
assert(select('#', n.fnmatch('*', 'z')) == 1)
assert(math.type(n.fnmatch('*', 'z')) == 'integer')
print(select('#', n.fnmatch('?', 'q')), math.type(n.fnmatch('?', 'q')))

local n = require('posix.libgen')
assert(n.basename('/tmp/a/b.txt') == 'b.txt')
assert(n.basename('plain') == 'plain')
print(n.basename('/tmp/a/b.txt'), n.basename('plain'))

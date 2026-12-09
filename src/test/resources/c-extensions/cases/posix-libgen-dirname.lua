local n = require('posix.libgen')
assert(n.dirname('/tmp/a/b.txt') == '/tmp/a')
assert(type(n.dirname('plain')) == 'string')
print(n.dirname('/tmp/a/b.txt'), n.dirname('plain'))

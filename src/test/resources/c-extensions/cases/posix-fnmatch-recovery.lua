local n = require('posix.fnmatch')
for i = 1, 100 do
  assert(not pcall(n.fnmatch, {}, 'a'))
  assert(n.fnmatch('foo*', 'foobar') == 0)
end
print(n.fnmatch('foo*', 'foobar'), n.fnmatch('foo*', 'bar'))

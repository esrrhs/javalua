local n = require('posix.ctype')
for i = 1, 100 do
  assert(not pcall(n.isprint, true))
  assert(n.isprint(' ') ~= 0)
end
print(n.isprint(' '), n.isprint('~'), n.isgraph('~'))

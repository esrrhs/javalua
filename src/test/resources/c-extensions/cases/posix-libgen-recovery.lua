local n = require('posix.libgen')
for i = 1, 20 do
  pcall(n.basename)
  assert(n.basename('/x/y') == 'y')
end
print('ok')

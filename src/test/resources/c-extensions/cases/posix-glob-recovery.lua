local n = require('posix.glob')
for i = 1, 10 do
  pcall(n.glob)
  local t = n.glob('*')
  assert(t == nil or type(t) == 'table')
end
print('ok')

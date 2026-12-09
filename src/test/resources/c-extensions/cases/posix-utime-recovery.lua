local n = require('posix.utime')
local f = assert(io.open('$DATA/utime3.txt', 'w')); f:write('z'); f:close()
for i = 1, 10 do
  pcall(n.utime)
  assert(n.utime('$DATA/utime3.txt'))
end
print('ok')

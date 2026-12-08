local n = require('posix.sys.time')
for i = 1, 20 do
  pcall(n.gettimeofday, 1)
  assert(n.gettimeofday().tv_sec)
end
print('ok')

local n = require('posix.dirent')
for i = 1, 10 do
  pcall(n.files, '/no/such/dir/javalua')
  local seen = false
  for f in n.files('.') do seen = true; break end
  assert(seen)
end
print('ok')

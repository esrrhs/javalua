local n = require('posix.ctype')
local letters, spaces = 0, 0
for c in ('Hello World'):gmatch('.') do
  if n.isgraph(c) ~= 0 then letters = letters + 1 end
  if n.isprint(c) ~= 0 then spaces = spaces + 1 end
end
assert(letters == 10 and spaces == 11)
print(letters, spaces)

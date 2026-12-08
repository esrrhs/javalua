local n = require('lfs')
local dir = '$DATA/links'
os.remove(dir .. '/a'); os.remove(dir .. '/b'); n.rmdir(dir)
assert(n.mkdir(dir))
local f = assert(io.open(dir .. '/a', 'wb')); f:write('xy'); f:close()
assert(n.link(dir .. '/a', dir .. '/b'))
local linked = assert(io.open(dir .. '/b', 'rb'))
assert(linked:read('*a') == 'xy'); linked:close()
local links = n.attributes(dir .. '/a', 'nlink')
if type(links) == 'number' and links >= 2 then
  print(links)
else
  -- Windows luafilesystem may not surface nlink>=2; the second name still works.
  assert(n.attributes(dir .. '/b', 'size') == 2)
  print(links or 1)
end
assert(os.remove(dir .. '/a')); assert(os.remove(dir .. '/b')); assert(n.rmdir(dir))

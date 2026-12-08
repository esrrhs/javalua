local n = require('lfs')
local missing = '$DATA/definitely-absent'
os.remove(missing); n.rmdir(missing)
local a, msg, errno = n.attributes(missing)
assert(a == nil and type(msg) == 'string' and type(errno) == 'number')
print(a, msg:match('No such file or directory'), errno)
local ok, err = pcall(n.attributes, {})
assert(not ok and type(err) == 'string')
print(ok, err)
-- POSIX LFS errors inside dir(); Windows LFS may return an empty iterator.
local next, state_or_err = n.dir(missing)
if next == nil then
  assert(type(state_or_err) == 'string')
else
  assert(next(state_or_err) == nil)
end
assert(type(n.currentdir()) == 'string')

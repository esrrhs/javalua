local n = require('mime.core')
for i = 1, 50 do
  assert(not pcall(n.eol, 'x'))
  assert(n.b64('ok') == 'b2s=')
end
local ok, err = pcall(n.eol, 'x')
assert(not ok and type(err) == 'string')
print(ok, err)
ok, err = pcall(n.qpwrp, 'x')
print(ok, err)
print(select('#', n.b64('hello')), select('#', n.wrp(0, 'ab', 10)))

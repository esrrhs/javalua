
package.path = package.path
local core = require('socket.core')
-- Minimal HTTP server on loopback using socket.core only for peer side,
-- and luasocket http client if available through package.path.
local srv = assert(core.tcp())
assert(srv:settimeout(3))
assert(srv:bind('127.0.0.1', 0))
assert(srv:listen(1))
local ip, port = srv:getsockname()
local done = false
local function serve()
  local peer = assert(srv:accept())
  peer:settimeout(3)
  local req = peer:receive('*l')
  while true do
    local line = peer:receive('*l')
    if not line or line == '' then break end
  end
  local body = 'hello-http'
  peer:send('HTTP/1.1 200 OK\r\nContent-Length: '..#body..'\r\nConnection: close\r\n\r\n'..body)
  peer:close()
  done = true
end
-- client via raw socket.core (http.lua needs full socket.lua stack; exercise loopback HTTP framing)
local cli = assert(core.tcp())
cli:settimeout(3)
-- accept in same thread after connect would deadlock; use nonblocking listen pattern:
srv:settimeout(0.05)
assert(cli:connect(ip, tonumber(port)))
local peer = srv:accept()
assert(peer)
peer:settimeout(3)
cli:send('GET / HTTP/1.1\r\nHost: 127.0.0.1\r\nConnection: close\r\n\r\n')
local req = peer:receive('*l')
assert(req:find('GET /', 1, true))
while true do
  local line = peer:receive('*l')
  if not line or line == '' then break end
end
local body = 'hello-http'
peer:send('HTTP/1.0 200 OK\r\nContent-Length: '..#body..'\r\n\r\n'..body)
peer:close()
local status = cli:receive('*l')
assert(status:find('200', 1, true))
while true do
  local line = cli:receive('*l')
  if not line or line == '' then break end
end
local got = cli:receive('*a')
cli:close(); srv:close()
assert(got:find('hello-http', 1, true))
print(got)

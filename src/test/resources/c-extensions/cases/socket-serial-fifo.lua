-- LuaSocket serial over a local named FIFO: a stable in-process "device" that
-- needs no PTY master process and no hardware serial port (POSIX only).
local serial = require('socket.serial')
local fifo = '$DATA/serial.fifo'
os.remove(fifo)
assert(os.execute('mkfifo ' .. fifo))
local d, e = serial(fifo)
io.write('open ', type(d), ' ', tostring(e), '\n')
d:settimeout(0)
io.write('send ', tostring(d:send('abc')), '\n')
io.write('recv ', tostring(d:receive(3)), '\n')
local x, er = d:receive(1)
io.write('nodata ', tostring(x), ' ', tostring(er), '\n')
local bad, be, bn = serial('$DATA/no-such-tty')
io.write('missing ', tostring(bad), ' ', tostring(be), ' ', tostring(bn), '\n')
d:close()
os.remove(fifo)

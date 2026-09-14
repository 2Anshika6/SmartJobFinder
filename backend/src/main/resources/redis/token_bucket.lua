-- Token bucket, evaluated atomically inside Redis so every app instance shares one budget.
-- KEYS[1]  bucket key, e.g. rl:domain:boards.greenhouse.io
-- ARGV[1]  capacity (max burst)
-- ARGV[2]  refill rate, tokens per second
-- ARGV[3]  tokens requested
-- Returns 0 if the tokens were taken, otherwise the milliseconds to wait before enough tokens exist.
local capacity  = tonumber(ARGV[1])
local rate      = tonumber(ARGV[2])
local requested = tonumber(ARGV[3])

-- Redis server clock, not the caller's: instances with skewed clocks still agree.
local time = redis.call('TIME')
local now  = tonumber(time[1]) * 1000 + math.floor(tonumber(time[2]) / 1000)

local state  = redis.call('HMGET', KEYS[1], 'tokens', 'ts')
local tokens = tonumber(state[1]) or capacity
local ts     = tonumber(state[2]) or now

tokens = math.min(capacity, tokens + math.max(0, now - ts) * rate / 1000)

local wait = 0
if tokens >= requested then
    tokens = tokens - requested
else
    wait = math.ceil((requested - tokens) * 1000 / rate)
end

redis.call('HSET', KEYS[1], 'tokens', tostring(tokens), 'ts', tostring(now))
-- An idle bucket refills completely in capacity/rate seconds; after that the key carries no information.
redis.call('PEXPIRE', KEYS[1], math.ceil(capacity * 1000 / rate) + 1000)
return wait

local window = tonumber(ARGV[1])
local limit = tonumber(ARGV[2])
local attemptId = ARGV[3]

local time = redis.call('TIME')
local now = tonumber(time[1]) * 1000 + math.floor(tonumber(time[2]) / 1000)

redis.call('ZREMRANGEBYSCORE', KEYS[1], '-inf', now - window)
if redis.call('ZCARD', KEYS[1]) >= limit then
    return 0
end

redis.call('ZADD', KEYS[1], now, attemptId)
redis.call('PEXPIRE', KEYS[1], window)
return 1

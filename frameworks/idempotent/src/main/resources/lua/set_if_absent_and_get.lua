-- 原子性获取给定key，若key存在返回其值，若key不存在则设置key并返回nil
-- 兼容 Redis 6.x（Redis 7.0+ 可直接用 SET key value NX GET PX ttl）
local key = KEYS[1]
local value = ARGV[1]
local expire_time_ms = ARGV[2]

local setResult = redis.call('SET', key, value, 'PX', expire_time_ms, 'NX')
if setResult then
    return nil
else
    return redis.call('GET', key)
end
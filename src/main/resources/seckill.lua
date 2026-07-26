local voucherId = ARGV[1]
local userId = ARGV[2]
local orderId = ARGV[3]

local orderKey = 'seckill:order:' .. voucherId
local stockKey = 'seckill:stock:' .. voucherId
-- 判断用户是否重复下单
if (redis.call('sismember', orderKey, userId) == 1) then
    -- 用户已经下过单
    return 2
end
-- 判断库存是否充足
-- redis.call('get') 返回字符串或 false(key 不存在), 必须用 tonumber 转换, 否则会报 "attempt to compare string with number"
local stock = tonumber(redis.call('get', stockKey))
if (stock == nil or stock <= 0) then
    -- 库存不足
    return 1
end
-- 扣减库存: incr 命令不接受第二个参数, 必须用 incrby 才能减 1
redis.call('incrby', stockKey, -1)
redis.call('sadd', orderKey, userId)
redis.call('xadd','stream.order', '*', 'userId', userId, 'voucherId', voucherId, 'id', orderId)
return 0

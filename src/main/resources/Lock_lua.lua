
-- 获取到当前的key
-- 和当前的threadId
-- 判断获取到的标识和原有的标识比较
if (redis.call('get',KEYS[1]) ==ARGV[1]) then
    -- 一致,删除
    return redis.call('del',KEYS[1])
end
return 0
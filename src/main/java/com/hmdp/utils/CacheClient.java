package com.hmdp.utils;

import cn.hutool.core.util.BooleanUtil;
import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.hmdp.entity.Shop;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

@Component
@Slf4j
public class CacheClient {

    @Autowired
    private StringRedisTemplate stringRedisTemplate;
    public void set(String key, Object value, Long time, TimeUnit unit){
        stringRedisTemplate.opsForValue().set(key, JSONUtil.toJsonStr(value),time,unit);
    }

    public void setLogicalExpire(String key, Object value, Long time, TimeUnit unit){
        //定义redisData对象
        RedisData redisData = new RedisData();
        redisData.setData(value);
        redisData.setExpireTime(LocalDateTime.now().plusSeconds(unit.toSeconds(time)));
        //写入redis
        stringRedisTemplate.opsForValue().set(key, JSONUtil.toJsonStr(redisData));
    }

    public <R,ID> R queryWithPassThrough(String preFix, ID id, Class<R> type, Function<ID,R> dbFallBack,
                                         Long time, TimeUnit unit){
        //定义key
        String key = preFix+id;
        //1. 从redis里面读取商铺缓存
        String json = stringRedisTemplate.opsForValue().get(key);
        //2. 存在,返回商铺信息
        if (StrUtil.isNotBlank(json)) {
            R r = JSONUtil.toBean(json, type);
            return r;
        }
        if (json != null) {
            //命中但是本身是空字符串
            return null;
        }
        //3. 不存在,就从数据库访问数据
        R r = dbFallBack.apply(id);
        if (r == null) {
            //将空的值写入redis里面
            this.set(key,"",time,unit);
            //4. 数据库不存在,就返回错误信息
            return null;
        }
        //5. 存在,就写入redis里面再返回商铺信息
        this.set(key,r,time,unit);
        return r;
    }

    private static final ExecutorService CACHE_REBUILD_EXECUTOR = Executors.newFixedThreadPool(10);
    public <R,ID>R queryWithLogicalExpireTime(String prefix,ID id,Class<R> type,
                                              Function<ID,R> dbFallBack, Long time, TimeUnit unit){
        //定义key
        String key = prefix+id;
        //1. 从redis里面读取商铺缓存
        String json = stringRedisTemplate.opsForValue().get(key);

        //2. 存在,返回商铺信息
        if (StrUtil.isBlank(json)) {
            return null;
        }
        //3.命中,现将json反序列化为对象
        RedisData redisData = JSONUtil.toBean(json, RedisData.class);
        JSONObject data = (JSONObject) redisData.getData();
        R r = JSONUtil.toBean(data, type);
        LocalDateTime expireTime = redisData.getExpireTime();
        //4.判断是否过期
        if (expireTime.isAfter(LocalDateTime.now())) {
            //4.1未过期,直接返回商铺信息
            return r;
        }
        //4.2已过期,需要缓存重建
        //5.缓存重建
        //5.1获取互斥锁
        String lockKey = RedisConstants.LOCK_SHOP_KEY+id;
        boolean isLock = getLock(lockKey);
        //5.2返回过期的商铺信息
        if (isLock) {
            // TODO 开启独立线程,实现缓存重建
            CACHE_REBUILD_EXECUTOR.submit(()->{
                try {
                   //查询数据库
                    R r1 = dbFallBack.apply(id);
                    //写入redis
                    this.setLogicalExpire(key,r1,time,unit);

                } catch (Exception e) {
                    throw new RuntimeException(e);
                } finally {
                    //释放锁
                    releaseLock(lockKey);
                }
            });
        }
        //返回过期的商铺信息
        return r;
    }

    private boolean getLock(String key){
        Boolean flag = stringRedisTemplate.opsForValue().setIfAbsent(key, "1", 1, TimeUnit.SECONDS);
        return BooleanUtil.isTrue(flag);
    }
    private void releaseLock(String key){
        stringRedisTemplate.delete(key);
    }
}

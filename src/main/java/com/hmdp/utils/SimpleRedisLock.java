package com.hmdp.utils;

import cn.hutool.core.lang.UUID;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;

import java.util.Collections;
import java.util.concurrent.TimeUnit;

public class SimpleRedisLock implements ILock {
    private String name;
    private StringRedisTemplate stringRedisTemplate;

    public static final String prefix_LOCK ="lock:";
    public static final String prefix_ID = UUID.randomUUID().toString(true)+"-";

    private static final DefaultRedisScript<Long> REDIS_SCRIPT;
    static {
        REDIS_SCRIPT =new DefaultRedisScript<>();
        REDIS_SCRIPT.setLocation(new ClassPathResource("Lock_lua.lua"));
        REDIS_SCRIPT.setResultType(Long.class);
    }

    public SimpleRedisLock(String name, StringRedisTemplate stringRedisTemplate) {
        this.name = name;
        this.stringRedisTemplate = stringRedisTemplate;
    }


    @Override
    public boolean tryLock(long timeoutSec) {
        //获取锁的标识,通过UUID,标识锁的名称
        String threadId = prefix_ID+Thread.currentThread().getId();
        Boolean flag = stringRedisTemplate.opsForValue().setIfAbsent(prefix_LOCK+name, threadId,
                timeoutSec, TimeUnit.SECONDS);
        //防止包装类的拆箱导致空指针的问题
        return Boolean.TRUE.equals(flag);
    }
    @Override
    public void unlock() {
    // 调用lua脚本
        stringRedisTemplate.execute(REDIS_SCRIPT,
                Collections.singletonList(prefix_LOCK+name),
                prefix_ID+Thread.currentThread().getId()
                );

    }

//    @Override
//    public void unlock() {
//        //获取锁的标识
//        String threadId = prefix_ID+Thread.currentThread().getId();
//        //获取redis里面锁存储的标识
//        String id = stringRedisTemplate.opsForValue().get(prefix_LOCK + name);
//        //判断是否相同,相同才释放锁
//        if (id.equals(threadId)) {
//            stringRedisTemplate.delete(prefix_LOCK+name);
//        }
//
//    }
}

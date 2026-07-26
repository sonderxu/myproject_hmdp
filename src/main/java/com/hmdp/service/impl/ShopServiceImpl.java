package com.hmdp.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.util.BooleanUtil;
import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.dto.Result;
import com.hmdp.entity.Shop;
import com.hmdp.mapper.ShopMapper;
import com.hmdp.service.IShopService;
import com.hmdp.utils.RedisConstants;
import com.hmdp.utils.RedisData;
import com.hmdp.utils.SystemConstants;
import net.sf.jsqlparser.expression.JsonAggregateFunction;
import org.springframework.data.geo.Distance;
import org.springframework.data.geo.GeoResult;
import org.springframework.data.geo.GeoResults;
import org.springframework.data.redis.connection.RedisGeoCommands;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.domain.geo.GeoReference;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.annotation.Resource;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static com.hmdp.utils.RedisConstants.SHOP_GEO_KEY;

/**
 * <p>
 *  服务实现类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */


@Service
public class ShopServiceImpl extends ServiceImpl<ShopMapper, Shop> implements IShopService {
    @Resource
    private StringRedisTemplate stringRedisTemplate;
    @Override
    public Result queryShopById(Long id) {
        //缓存穿透问题
        //queryWithPassThrough(id);
        //互斥锁解决缓存击穿问题
        //Shop shop = queryWithMutex(id);
        //if (shop == null) {
        //return Result.fail("查询的商铺不存在");
        //}
        //逻辑过期解决缓存击穿问题
        Shop shop = queryWithLogicalExpireTime(id);
        return Result.ok(shop);
    }
    private static final ExecutorService CACHE_REBUILD_EXECUTOR = Executors.newFixedThreadPool(10);
    public Shop queryWithLogicalExpireTime(Long id){
        //定义key
        String key = RedisConstants.CACHE_SHOP_KEY+id;
        //1. 从redis里面读取商铺缓存
        String shopJson = stringRedisTemplate.opsForValue().get(key);

        //2. 存在,返回商铺信息
        if (StrUtil.isBlank(shopJson)) {

            return null;
        }
        //3.命中,现将json反序列化为对象
        RedisData redisData = JSONUtil.toBean(shopJson, RedisData.class);
        JSONObject data = (JSONObject) redisData.getData();
        Shop shop = JSONUtil.toBean(data, Shop.class);
        LocalDateTime expireTime = redisData.getExpireTime();
        //4.判断是否过期
        if (expireTime.isAfter(LocalDateTime.now())) {
            //4.1未过期,直接返回商铺信息
            return shop;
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
                    this.saveShop2Redis(id,20L);

                } catch (Exception e) {
                    throw new RuntimeException(e);
                } finally {
                    //释放锁
                    releaseLock(lockKey);
                }
            });
        }
        //返回过期的商铺信息
        return shop;
    }

    public void saveShop2Redis(Long id,Long expireTime){
        //查询商铺信息
        Shop shop = getById(id);
        //封装逻辑过期时间
        RedisData redisData = new RedisData();
        redisData.setData(shop);
        redisData.setExpireTime(LocalDateTime.now().plusSeconds(expireTime));
        //写入redis
        stringRedisTemplate.opsForValue().set(RedisConstants.CACHE_SHOP_KEY+id,JSONUtil.toJsonStr(redisData));


    }
    public Shop queryWithMutex(Long id){
        //定义key
        String key = RedisConstants.CACHE_SHOP_KEY+id;
        //1. 从redis里面读取商铺缓存
        String shopJson = stringRedisTemplate.opsForValue().get(key);
        //2. 存在,返回商铺信息
        if (StrUtil.isNotBlank(shopJson)) {
            Shop shop = JSONUtil.toBean(shopJson, Shop.class);
            return shop;
        }
        if (shopJson != null) {
            //命中但是本身是空字符串
            return null;
        }
        //获取互斥锁
        String keyLock =RedisConstants.LOCK_SHOP_KEY+id;
        Shop shop = null;
        try {
            boolean isLock = getLock(keyLock);
            //判断互斥锁状态
            if (isLock) {
                //失败,就休眠
                Thread.sleep(50);
                return queryWithMutex(id);
            }
            //成功,就访问数据库
            shop = getById(id);
            //模拟重建的延迟
            Thread.sleep(200);
            if (shop == null) {
                //将空的值写入redis里面
                stringRedisTemplate.opsForValue().set(key,"",RedisConstants.CACHE_NULL_TTL, TimeUnit.MINUTES);
                //4. 数据库不存在,就返回错误信息
                return null;
            }
            //5. 存在,就写入redis里面再返回商铺信息
            String jsonStr = JSONUtil.toJsonStr(shop);
            stringRedisTemplate.opsForValue().set(key,jsonStr,RedisConstants.CACHE_SHOP_TTL, TimeUnit.MINUTES);
        } catch (InterruptedException e) {
            throw new RuntimeException(e);
        } finally {
            //释放互斥锁
            releaseLock(keyLock);
        }
        return shop;
    }
    public Shop queryWithPassThrough(Long id){
        //定义key
        String key = RedisConstants.CACHE_SHOP_KEY+id;
        //1. 从redis里面读取商铺缓存
        String shopJson = stringRedisTemplate.opsForValue().get(key);
        //2. 存在,返回商铺信息
        if (StrUtil.isNotBlank(shopJson)) {
            Shop shop = JSONUtil.toBean(shopJson, Shop.class);
            return shop;
        }
        if (shopJson != null) {
            //命中但是本身是空字符串
            return null;
        }
        //3. 不存在,就从数据库访问数据
        Shop shop = getById(id);
        if (shop == null) {
            //将空的值写入redis里面
            stringRedisTemplate.opsForValue().set(key,"",RedisConstants.CACHE_NULL_TTL, TimeUnit.MINUTES);
            //4. 数据库不存在,就返回错误信息
            return null;
        }
        //5. 存在,就写入redis里面再返回商铺信息
        String jsonStr = JSONUtil.toJsonStr(shop);
        stringRedisTemplate.opsForValue().set(key,jsonStr,RedisConstants.CACHE_SHOP_TTL, TimeUnit.MINUTES);
        return shop;
    }


    @Override
    @Transactional
    public Result update(Shop shop) {
        //更新数据库
        Long id = shop.getId();
        String key = RedisConstants.CACHE_SHOP_KEY+id;
        if (id == null) {
            return Result.fail("商铺不存在");
        }
        updateById(shop);
        //删除缓存
        stringRedisTemplate.delete(key);
        return Result.ok();
    }

    @Override
    public Result queryShopByType(Integer typeId, Integer current, Double x, Double y) {
        //判断是否存在位置参数
        //不存在,就按照以前的执行
        if (x==null || y==null){
            // 根据类型分页查询
            Page<Shop> page =query()
                    .eq("type_id", typeId)
                    .page(new Page<>(current, SystemConstants.DEFAULT_PAGE_SIZE));
            // 返回数据
            return Result.ok(page.getRecords());
        }
        String key =SHOP_GEO_KEY+typeId;
        //计算分页参数
        int from =(current - 1) * SystemConstants.DEFAULT_PAGE_SIZE;
        int end = current * SystemConstants.DEFAULT_PAGE_SIZE;
        //查询Redis返回结果 店铺Id,distance参数
        GeoResults<RedisGeoCommands.GeoLocation<String>> results = stringRedisTemplate.opsForGeo().search(
                key,
                GeoReference.fromCoordinate(x, y),
                new Distance(5000),
                RedisGeoCommands.GeoSearchCommandArgs.newGeoSearchArgs().includeDistance()
                        .limit(end)
        );
        //解析出Id
        if (results == null) {
            return Result.ok(Collections.emptyList());
        }
        List<GeoResult<RedisGeoCommands.GeoLocation<String>>> list = results.getContent();
        if (list.size()<from)
        {
            //没数据了就返回空
            return Result.ok(Collections.emptyList());
        }
        //保存Id
        ArrayList<Long> ids = new ArrayList<>(list.size());
        //要将店铺和距离一一对应
        Map<String,Distance> map =new HashMap<>(list.size());
        list.stream().skip(from).forEach(result->{
            //店铺Id
            String shopIdStr = result.getContent().getName();
            ids.add(Long.valueOf(shopIdStr));
            //距离distance
            Distance distance = result.getDistance();
            map.put(shopIdStr,distance);
        });
        //返回店铺信息,通过Id获取店铺
        String idStr =StrUtil.join(",",ids);
        List<Shop> shops = query().in("id", ids).last("order by field(id," + idStr + ")").list();
        for (Shop shop : shops) {
            shop.setDistance(map.get(shop.getId().toString()).getValue());
        }

        return Result.ok(shops);
    }

    private boolean getLock(String key){
        Boolean flag = stringRedisTemplate.opsForValue().setIfAbsent(key, "1", 1, TimeUnit.SECONDS);
        return BooleanUtil.isTrue(flag);
    }
    private void releaseLock(String key){
        stringRedisTemplate.delete(key);
    }
}

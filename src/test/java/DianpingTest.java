import com.hmdp.HmDianPingApplication;
import com.hmdp.entity.Shop;
import com.hmdp.service.IShopService;
import com.hmdp.utils.RedisIdWorks;
import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.redisson.Redisson;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.data.geo.Point;
import org.springframework.data.redis.connection.RedisGeoCommands;
import org.springframework.data.redis.core.StringRedisTemplate;

import javax.annotation.Resource;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;

@Slf4j
@SpringBootTest(classes = HmDianPingApplication.class)
public class DianpingTest {

    @Resource
    private RedisIdWorks redisIdWorks;
    @Resource
    private RedissonClient redissonClient;
    @Resource
    private RedissonClient redissonClient2;
    @Resource
    private RedissonClient redissonClient3  ;
    private RLock lock1;
    private RLock lock2;
    private RLock lock3;
    private RLock lock;
    @Resource
    private IShopService shopService;
    @Resource
    private StringRedisTemplate stringRedisTemplate;

    private ExecutorService es = Executors.newFixedThreadPool(50);

    @BeforeEach
    void setUp(){
        lock1 =redissonClient.getLock("order");
        lock2 =redissonClient2.getLock("order");
        lock3 =redissonClient3.getLock("order");
        lock = redissonClient.getMultiLock(lock1, lock2, lock3);
    }
    @Test
    void testId() throws InterruptedException {
        CountDownLatch latch = new CountDownLatch(30);
        Runnable task = ()->{
            for (int i = 0; i < 10; i++) {
                long id =redisIdWorks.nextId("order");
                System.out.println("id ="+id);
            }
            latch.countDown();
        };
        long begin =System.currentTimeMillis();
        for (int i = 0; i < 30; i++) {
            es.submit(task);
        }
        latch.await();
        long end =System.currentTimeMillis();
        System.out.println("time ="+(end - begin));
    }
    @Test
    void method1() {
        //尝试获取锁
        boolean isLock = lock.tryLock();
        if (!isLock) {
            log.error("获取锁失败.....1");
            return;
        }
        try {
            log.info("获取锁成功......1");
            method2();
            log.info("开始执行业务......1");

        } finally {
            log.warn("准备释放锁");
            lock.unlock();
        }
    }

    void method2(){
        //尝试获取锁
        boolean isLock = lock.tryLock();
        if (!isLock) {
            log.error("获取锁失败.....2");
            return;
        }
        try {
            log.info("获取锁成功......2");
            log.info("开始执行业务......2");

        } finally {
            log.warn("准备释放锁");
            lock.unlock();
        }
    }
    @Test
    void loadShopData() {
        //查询店铺信息
        List<Shop> list = shopService.list();
        //将店铺分组,按照typeId分组,Id一致的放到一个集合里面
        Map<Long, List<Shop>> map = list.stream().collect(Collectors.groupingBy(shop -> shop.getTypeId()));
        //分批完成写入Redis
        for (Map.Entry<Long, List<Shop>> entry : map.entrySet()) {
            //获取类型Id
            Long typeId = entry.getKey();
            String key ="shop:geo:"+typeId;
            //获取同类型的店铺的集合
            List<Shop> value = entry.getValue();
            //写入Redis 需要获取到x y 以及店铺信息
            List<RedisGeoCommands.GeoLocation<String>> locations =new ArrayList<>(value.size());
            for (Shop shop : value) {
                //stringRedisTemplate.opsForGeo().add(key,new Point(shop.getX(),shop.getY()),shop.getId().toString());
                locations.add(new RedisGeoCommands.GeoLocation<>(
                        shop.getId().toString(),
                        new Point(shop.getX(),shop.getY())
                ));
            }
            stringRedisTemplate.opsForGeo().add(key,locations);

        }
    }
    @Test
    void HyperLogLog(){
    String []values =new String[1000];
    int j =0;
        for (int i = 0; i < 1000000; i++) {
            j =i % 1000;
            values[j] ="user_"+i;
            if (j==999)
            {
                stringRedisTemplate.opsForHyperLogLog().add("hl1", values);
            }
        }
        Long count = stringRedisTemplate.opsForHyperLogLog().size("hl1");
        System.out.println("count ="+count);

    }
}

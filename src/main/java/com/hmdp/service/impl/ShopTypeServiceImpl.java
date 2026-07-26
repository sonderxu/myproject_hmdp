package com.hmdp.service.impl;

import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONUtil;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.entity.ShopType;
import com.hmdp.mapper.ShopTypeMapper;
import com.hmdp.service.IShopTypeService;
import com.sun.xml.internal.ws.policy.privateutil.PolicyUtils;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import javax.annotation.Resource;
import java.util.Collection;
import java.util.Collections;
import java.util.List;

/**
 * <p>
 *  服务实现类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
@Service
public class ShopTypeServiceImpl extends ServiceImpl<ShopTypeMapper, ShopType> implements IShopTypeService {

    @Resource
    private StringRedisTemplate stringRedisTemplate;
    @Override
    public List<ShopType> queryList() {
        //查询redis里面有没有数据
        String key = "CACHE:SHOP:LIST";
        String listJson = stringRedisTemplate.opsForValue().get(key);
        if (StrUtil.isNotBlank(listJson)) {
            return JSONUtil.toList(listJson,ShopType.class);
        }
        //查询数据库中是否存在
        List<ShopType> list = list();
        if (list == null) {
            return Collections.emptyList();
        }
        //存在就往redis里面存
        stringRedisTemplate.opsForValue().set(key,JSONUtil.toJsonStr(list));
        return list;
    }
}

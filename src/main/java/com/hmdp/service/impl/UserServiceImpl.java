package com.hmdp.service.impl;

import cn.hutool.captcha.generator.RandomGenerator;
import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.bean.copier.CopyOptions;
import cn.hutool.core.lang.UUID;
import cn.hutool.core.util.RandomUtil;
import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.dto.LoginFormDTO;
import com.hmdp.dto.Result;
import com.hmdp.dto.UserDTO;
import com.hmdp.entity.ShopType;
import com.hmdp.entity.User;
import com.hmdp.mapper.UserMapper;
import com.hmdp.service.IUserService;
import com.hmdp.utils.RegexUtils;
import com.hmdp.utils.UserHolder;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.connection.BitFieldSubCommands;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.stereotype.Service;

import javax.annotation.Resource;
import javax.servlet.http.HttpSession;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static com.hmdp.utils.RedisConstants.*;
import static com.hmdp.utils.SystemConstants.USER_NICK_NAME_PREFIX;

/**
 * <p>
 * 服务实现类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
@Slf4j
@Service
public class UserServiceImpl extends ServiceImpl<UserMapper, User> implements IUserService {

    @Resource
    private StringRedisTemplate stringRedisTemplate;
    @Override
    public Result sendCode(String phone, HttpSession session) {
        //校验手机号码的格式
        if (RegexUtils.isPhoneInvalid(phone)) {
            //错误就提示
            return Result.fail("手机号码格式错误!");

        }
        //正确就生成验证码
        String code = RandomUtil.randomNumbers(6);

        //保存手机验证码,使用redis保存
//        session.setAttribute("code",code);
        stringRedisTemplate.opsForValue().set(LOGIN_CODE_KEY+phone,code,LOGIN_CODE_TTL, TimeUnit.MINUTES);

        //发送手机验证码
        log.info("发送验证码咯{}",code);
        return Result.ok();
    }

    @Override
    public Result login(LoginFormDTO loginForm, HttpSession session) {
        //校验手机号码的格式
        String phone = loginForm.getPhone();
        if (RegexUtils.isPhoneInvalid(loginForm.getPhone())) {
            //错误就提示
            return Result.fail("手机号码格式错误!");

        }
        //校验验证码
//        Object code = session.getAttribute("code");
        String code = stringRedisTemplate.opsForValue().get(LOGIN_CODE_KEY+phone);
        if (StrUtil.isBlank(code)) {
            //不通过,提示错误
            return Result.fail("验证码错误");
        }
        String loginCode = loginForm.getCode();
        if (loginCode == null || !loginCode.equals(code)) {
            //不通过,提示错误
            return Result.fail("验证码错误");
        }

        //通过,查迅用户是否存在select * from tb_user where phone =?
        User user = query().eq("phone", phone).one();
        if (user ==null) {
            //不存在,创建新用户
            user = createUser(phone);
        }
        UserDTO userDTO=  BeanUtil.copyProperties(user, UserDTO.class);
        //TODO 生成token
        String token = UUID.randomUUID().toString();
        //TODO 将用户转成map类型存到hash类型的redis里面,将userDto里面所有类型转为String
        Map<String, Object> userMap = BeanUtil.beanToMap(userDTO,new HashMap<>(), CopyOptions.create()
                .setIgnoreNullValue(true).setFieldValueEditor((filedName,fieldValue) ->fieldValue.toString()));
        //存在,保存到redis里面
//        session.setAttribute("user", BeanUtil.copyProperties(user, UserDTO.class));
        stringRedisTemplate.opsForHash().putAll(LOGIN_USER_KEY+token,userMap);
        stringRedisTemplate.expire(LOGIN_USER_KEY+token,LOGIN_USER_TTL,TimeUnit.MINUTES);
        return Result.ok(token);
    }

    @Override
    public Result sign() {
        //获取当前用户
        Long userId = UserHolder.getUser().getId();
        //获取当前年月
        LocalDateTime dateTime = LocalDateTime.now();
        String suffixKey = dateTime.format(DateTimeFormatter.ofPattern(":yyyyMM"));
        //拼接key
        String key = USER_SIGN_KEY+userId+suffixKey;
        //获取当前是是第几天
        int day = dateTime.getDayOfMonth();
        //存入Redis,偏移量为day-1
        stringRedisTemplate.opsForValue().setBit(key,day-1,true);
        return Result.ok();
    }

    @Override
    public Result signCount() {
        //获取当前用户
        Long userId = UserHolder.getUser().getId();
        //获取当前年月
        LocalDateTime dateTime = LocalDateTime.now();
        String suffixKey = dateTime.format(DateTimeFormatter.ofPattern(":yyyyMM"));
        //拼接key
        String key = USER_SIGN_KEY+userId+suffixKey;
        //获取当前是是第几天
        int day = dateTime.getDayOfMonth();
        //获取本月的所有签到数据
        List<Long> list = stringRedisTemplate.opsForValue().bitField(
                key,
                BitFieldSubCommands.create().get(BitFieldSubCommands.BitFieldType.unsigned(day)).valueAt(0)
        );
        if (list == null || list.isEmpty()) {
            return Result.ok(0);
        }
        Long num = list.get(0);
        if (num == null || num ==0) {
            return Result.ok(0);
        }
        int count =0;
        //遍历数据
        while(true) {
            //判断今天的值是否为0
            if ((num & 1) ==0) {
                //是,就终止
                break;
            }else {
                //不是的话,就继续循环,计数器加一
                count++;
                //数据移位
                num >>>= 1;
            }
        }
        return Result.ok(count);
    }

    private User createUser(String phone) {
        User user = new User();
        user.setNickName(USER_NICK_NAME_PREFIX+RandomUtil.randomString(7));
        user.setPhone(phone);
        // 将数据保存到数据库
        save(user);
        return user;
    }
}

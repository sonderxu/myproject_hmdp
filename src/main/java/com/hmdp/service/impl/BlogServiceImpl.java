package com.hmdp.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.util.BooleanUtil;
import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.dto.Result;
import com.hmdp.dto.ScrollResult;
import com.hmdp.dto.UserDTO;
import com.hmdp.entity.Blog;
import com.hmdp.entity.Follow;
import com.hmdp.entity.User;
import com.hmdp.mapper.BlogMapper;
import com.hmdp.service.IBlogService;
import com.hmdp.service.IFollowService;
import com.hmdp.service.IUserService;
import com.hmdp.utils.SystemConstants;
import com.hmdp.utils.UserHolder;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.stereotype.Service;

import javax.annotation.Resource;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static com.hmdp.utils.RedisConstants.FEED_KEY;

/**
 * <p>
 *  服务实现类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
@Service
public class BlogServiceImpl extends ServiceImpl<BlogMapper, Blog> implements IBlogService {
    @Resource
    private IUserService userService;
    @Resource
    private StringRedisTemplate stringRedisTemplate;
    @Resource
    private IFollowService followService;

    @Override
    public Result queryBlogById(Long id) {
        // 根据Id查询blog
        Blog blog = getById(id);
        if (blog == null) {
            return Result.fail("数据不存在");
        }
        getUserinfo(blog);
        // 判断是否点赞
        judgeIsLiked(blog);
        getUserinfo(blog);
        return Result.ok(blog);
    }

    private void getUserinfo(Blog blog) {
        // 根据blog查询用户数据并返回
        Long userId = blog.getUserId();
        User user = userService.getById(userId);
        String icon = user.getIcon();
        String name = user.getNickName();
        blog.setIcon(icon);
        blog.setName(name);
    }

    @Override
    public Result queryHotBlog(Integer current) {
        // 根据用户查询
        Page<Blog> page = query()
                .orderByDesc("liked")
                .page(new Page<>(current, SystemConstants.MAX_PAGE_SIZE));
        // 获取当前页数据
        List<Blog> records = page.getRecords();
        // 查询用户
        records.forEach(blog -> {
            //判断是否点赞
            judgeIsLiked(blog);
            getUserinfo(blog);
        });

        return Result.ok(records);
    }

    private void judgeIsLiked(Blog blog) {
        // 判断用户是否登录
        if (UserHolder.getUser() == null) {
            return;
        }
        // 判断是否点赞
        Long userId = UserHolder.getUser().getId();
        String key = "blog:liked:" + blog.getId();
        Double score = stringRedisTemplate.opsForZSet().score(key, userId.toString());
        blog.setIsLike(score != null);
    }

    @Override
    public Result likeBlog(Long id) {
        //1.获取当前登录用户
        Long userId = UserHolder.getUser().getId();
        String key = "blog:liked:" + id;
        Double score = stringRedisTemplate.opsForZSet().score(key, userId.toString());
        //2.判断当前用户是否已经点赞
        if (score == null) {
            //2.1如果没点赞, 就点赞, 修改数据库,添加到redis里面,set add||使用sorted set
            boolean isSuccess = update().setSql("liked = liked + 1").eq("id", id).update();
            if (isSuccess) {
                stringRedisTemplate.opsForZSet().add(key, userId.toString(), System.currentTimeMillis());
            }
        }else {
            //2.2如果点赞了，就取消点赞, 修改数据库,从redis里面删除,set move
            boolean isSuccess = update().setSql("liked = liked - 1").eq("id", id).update();
            if (isSuccess) {
                stringRedisTemplate.opsForZSet().remove(key, userId.toString());
            }
        }
        return Result.ok();
    }

    @Override
    public Result queryBlogLikesTop(Long id) {
        // 判断用户是否登录
        if (UserHolder.getUser() == null) {
            return Result.fail("请先登录");
        }
        // 获取登录用户
        Long UserId = UserHolder.getUser().getId();
        String key = "blog:liked:" + id;
        // 查询top5
        Set<String> top5 = stringRedisTemplate.opsForZSet().range(key, 0, 4);
        if (top5 == null || top5.isEmpty()) {
            return Result.fail("列表为空");
        }
        // 解析用户ID
        List<Long> ids = top5.stream().map(Long::valueOf).collect(Collectors.toList());
        String idStr = StrUtil.join(",", ids);
        List<UserDTO> userDTOS = userService.query().in("id", ids).last("ORDER BY FIELD(id," + idStr + ")").list()
                .stream().map(user -> BeanUtil.copyProperties(user, UserDTO.class))
                .collect(Collectors.toList());

        // 返回用户信息
        return Result.ok(userDTOS);
    }

    @Override
    public Result saveBlog(Blog blog) {
        // 获取登录用户
        UserDTO user = UserHolder.getUser();
        blog.setUserId(user.getId());
        // 保存探店博文
        boolean isSuccess = save(blog);
        if (!isSuccess) {
           return Result.fail("新增blog失败");
        }
        // 获取当前用户的粉丝
        List<Follow> follows = followService.query().eq("follow_user_id", user.getId()).list();
        for (Follow follow : follows) {
            //获取粉丝Id
            Long userId = follow.getUserId();
            //推送给粉丝
            String key =FEED_KEY+userId;
            stringRedisTemplate.opsForZSet().add(key,blog.getId().toString(),System.currentTimeMillis());
        }
        // 返回id
        return Result.ok(blog.getId());
    }

    @Override
    public Result queryBlogOfFollow(Long max, Integer offset) {
        //获取当前的用户
        Long userId = UserHolder.getUser().getId();
        String key =FEED_KEY+userId;
        //获取到收件箱 ZREVRANGEBYSCORE key max min [WITHSCORES] [LIMIT offset count]
        Set<ZSetOperations.TypedTuple<String>> typedTuples = stringRedisTemplate.opsForZSet()
                .reverseRangeByScoreWithScores(key,0,max,offset,2);
        if (typedTuples == null || typedTuples.isEmpty() ) {
            return Result.ok();
        }
        //解析数据,blogId,minTime,offset
        ArrayList<Long> ids = new ArrayList<>(typedTuples.size());
        long miniTime =0;
        int os =1;
        for (ZSetOperations.TypedTuple<String> tuple : typedTuples) {
            //获取博客Id
            ids.add(Long.valueOf(tuple.getValue()));
            //获取时间
           long time = tuple.getScore().longValue();
           if(time == miniTime){
               os++;
           }else {
               miniTime =time;
               os=1;
           }
        }
        //根据Id获取到当前的博客信息
        String idStr = StrUtil.join(",", ids);
        List<Blog> blogs = query().in("id", ids).last("ORDER BY FIELD(id," + idStr + ")").list();
        for (Blog blog : blogs) {
            // 判断是否点赞
            judgeIsLiked(blog);
            getUserinfo(blog);
        }
        //从Redis里面获取到时间戳time,偏移量offset
        ScrollResult result = new ScrollResult();
        result.setList(blogs);
        result.setMinTime(miniTime);
        result.setOffset(os);

        //返回
        return Result.ok(result);
    }
}

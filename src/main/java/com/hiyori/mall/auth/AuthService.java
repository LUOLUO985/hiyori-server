package com.hiyori.mall.auth;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.hiyori.mall.auth.entity.AppUser;
import com.hiyori.mall.auth.mapper.AppUserMapper;
import com.hiyori.mall.common.BizException;
import com.hiyori.mall.common.ErrorCode;
import com.hiyori.mall.config.AppProperties;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

@Service
public class AuthService {

    private final WxClient wxClient;
    private final JwtService jwtService;
    private final AppUserMapper userMapper;
    private final Set<String> adminOpenids;
    private final OwnerPinService ownerPinService;

    public AuthService(WxClient wxClient, JwtService jwtService, AppUserMapper userMapper, AppProperties props,
                       OwnerPinService ownerPinService) {
        this.ownerPinService = ownerPinService;
        this.wxClient = wxClient;
        this.jwtService = jwtService;
        this.userMapper = userMapper;
        List<String> admins = props.adminOpenids() == null ? List.of() : props.adminOpenids();
        this.adminOpenids = admins.stream().map(String::trim).filter(s -> !s.isEmpty()).collect(Collectors.toSet());
    }

    public record LoginResult(String token, long expiresIn, UserVO user) {}

    /** 网页版管理后台用的固定账号（没有微信 openid，用这个占位）；只能靠店主密码拿到临时店主权限 */
    static final String WEB_OWNER_OPENID = "web:owner";

    /** adminUntil：用店主密码拿到的临时店主权限到期时间（毫秒）；正式店主 / 普通顾客为 null */
    public record UserVO(long id, String nickname, String avatar, String role, Long adminUntil) {
        static UserVO of(AppUser u) {
            return new UserVO(u.getId(), u.getNickname(), u.getAvatar(), u.getRole(), null);
        }

        static UserVO of(AppUser u, JwtService.TokenInfo token) {
            if (u.isAdmin() || token == null || !token.ownerSession()) return of(u);
            return new UserVO(u.getId(), u.getNickname(), u.getAvatar(), AppUser.ROLE_ADMIN, token.ownerUntil().toEpochMilli());
        }
    }

    /** 首次登录自动注册；openid 在管理员名单里的自动升级为 ADMIN */
    public LoginResult login(String code) {
        String openid = wxClient.code2Openid(code);
        AppUser user = findOrCreate(openid);

        String role = adminOpenids.contains(openid) ? AppUser.ROLE_ADMIN : user.getRole();
        user.setRole(role);
        user.setLastLoginAt(LocalDateTime.now());
        userMapper.updateById(user);

        return new LoginResult(jwtService.issue(user.getId()), jwtService.expiresInSeconds(), UserVO.of(user));
    }

    public AppUser requireUser(long userId) {
        AppUser user = userMapper.selectById(userId);
        if (user == null) {
            throw new BizException(ErrorCode.UNAUTHORIZED);
        }
        return user;
    }

    public UserVO profile(long userId) {
        return UserVO.of(requireUser(userId));
    }

    public UserVO profile(long userId, JwtService.TokenInfo token) {
        return UserVO.of(requireUser(userId), token);
    }

    /** 已登录用户输入店主密码 → 换一个临时店主 token */
    public LoginResult ownerPin(AppUser user, String pin) {
        ownerPinService.verify(user.getId(), pin);
        Duration ttl = ownerPinService.sessionTtl();
        String token = jwtService.issueOwner(user.getId(), ttl, ownerPinService.version());
        return new LoginResult(token, ttl.toSeconds(), UserVO.of(user, jwtService.parse(token)));
    }

    /**
     * 网页版管理后台：不用微信登录，直接输店主密码 → 临时店主 token（和小程序里的店主密码是同一个）。
     * 所有网页登录共用一个占位账号，所以「连错 5 次锁 15 分钟」对网页是整体生效的，再加上全局锁，猜不动。
     */
    public LoginResult webOwnerPin(String pin) {
        AppUser user = findOrCreate(WEB_OWNER_OPENID);
        if (!"网页管理".equals(user.getNickname())) {
            user.setNickname("网页管理");
            userMapper.updateById(user);
        }
        return ownerPin(user, pin);
    }

    private AppUser findOrCreate(String openid) {
        AppUser user = selectByOpenid(openid);
        if (user != null) {
            return user;
        }
        AppUser created = new AppUser();
        created.setOpenid(openid);
        created.setNickname("Hiyori 的老朋友");
        created.setAvatar("");
        created.setRole(AppUser.ROLE_USER);
        try {
            userMapper.insert(created);
            return created;
        } catch (DuplicateKeyException e) {
            // 同一个人连点两次登录：并发插入撞了唯一索引，直接读回已有那条
            return selectByOpenid(openid);
        }
    }

    private AppUser selectByOpenid(String openid) {
        return userMapper.selectOne(new LambdaQueryWrapper<AppUser>().eq(AppUser::getOpenid, openid));
    }
}

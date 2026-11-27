package com.hiyori.mall.auth;

import com.hiyori.mall.common.BizException;
import com.hiyori.mall.common.ErrorCode;
import com.hiyori.mall.config.AppProperties;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Base64;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 店主密码：已登录的微信用户输入正确密码后，拿到一段时间（默认 12 小时）的临时店主权限。
 *
 * - 服务器只存密码的 PBKDF2 摘要（APP_OWNER_PIN_HASH），格式 pbkdf2_sha256:迭代次数:盐:摘要（盐和摘要是 Base64）。
 *   分隔符用冒号：$ 会被 shell 和 docker compose 当成变量吃掉。也兼容 $ 分隔的旧写法。
 *   为空 = 不开启这个功能。生成方法见 README「店主密码」。
 * - 防猜：同一个人连错 5 次锁 15 分钟；所有人加起来 1 小时内错 10 次，整体锁到最早那次错误满 1 小时。
 *   锁定期间就算输对也不放行，否则攻击者可以一直猜。计数在内存里，重启后清零（重启很少）。
 * - 每次成功 / 失败都写日志，方便事后查是谁。
 */
@Service
public class OwnerPinService {

    private static final Logger log = LoggerFactory.getLogger(OwnerPinService.class);

    static final int USER_MAX_FAILS = 5;
    static final Duration USER_LOCK = Duration.ofMinutes(15);
    static final int GLOBAL_MAX_FAILS = 10;
    static final Duration GLOBAL_WINDOW = Duration.ofHours(1);

    private final int iterations;
    private final byte[] salt;
    private final byte[] hash;
    private final Duration sessionTtl;
    private Clock clock = Clock.systemUTC();

    private final Map<Long, Attempts> perUser = new HashMap<>();
    private final Deque<Instant> globalFails = new ArrayDeque<>();

    private static final class Attempts {
        int fails;
        Instant lockedUntil = Instant.EPOCH;
    }

    public OwnerPinService(AppProperties props) {
        AppProperties.Owner owner = props.owner();
        String spec = owner == null || owner.pinHash() == null ? "" : owner.pinHash().trim();
        this.sessionTtl = Duration.ofHours(owner == null || owner.pinTtlHours() <= 0 ? 12 : owner.pinTtlHours());
        if (spec.isEmpty()) {
            this.iterations = 0;
            this.salt = null;
            this.hash = null;
            return;
        }
        String[] parts = spec.split("[:$]");
        if (parts.length != 4 || !"pbkdf2_sha256".equals(parts[0])) {
            throw new IllegalStateException("APP_OWNER_PIN_HASH 格式不对，应为 pbkdf2_sha256:迭代次数:盐:摘要");
        }
        this.iterations = Integer.parseInt(parts[1]);
        this.salt = Base64.getDecoder().decode(parts[2]);
        this.hash = Base64.getDecoder().decode(parts[3]);
    }

    public boolean enabled() {
        return hash != null;
    }

    public Duration sessionTtl() {
        return sessionTtl;
    }

    /** 当前密码的版本号（摘要前几位）：写进临时店主 token，改密码后旧 token 就对不上了 */
    public String version() {
        return enabled() ? Base64.getUrlEncoder().withoutPadding().encodeToString(java.util.Arrays.copyOf(hash, 6)) : "";
    }

    /** 临时店主 token 是否仍然有效：功能开着、密码没改过 */
    public boolean accepts(JwtService.TokenInfo token) {
        return token.ownerSession() && enabled() && version().equals(token.pinVersion());
    }

    /** 密码对就正常返回，不对 / 锁定中抛 BizException（消息直接给小程序显示） */
    public synchronized void verify(long userId, String pin) {
        if (!enabled()) {
            throw new BizException(ErrorCode.FORBIDDEN, "店主密码功能没有开启");
        }
        Instant now = clock.instant();

        while (!globalFails.isEmpty() && globalFails.peekFirst().isBefore(now.minus(GLOBAL_WINDOW))) {
            globalFails.pollFirst();
        }
        if (globalFails.size() >= GLOBAL_MAX_FAILS) {
            long minutes = Math.max(1, Duration.between(now, globalFails.peekFirst().plus(GLOBAL_WINDOW)).toMinutes());
            log.warn("店主密码：全局锁定中，用户 {} 的尝试被拒绝", userId);
            throw new BizException(ErrorCode.TOO_MANY_ATTEMPTS, "店主密码暂时锁定，请 " + minutes + " 分钟后再试");
        }
        Attempts a = perUser.computeIfAbsent(userId, k -> new Attempts());
        if (now.isBefore(a.lockedUntil)) {
            long minutes = Math.max(1, Duration.between(now, a.lockedUntil).toMinutes());
            throw new BizException(ErrorCode.TOO_MANY_ATTEMPTS, "输错太多次了，请 " + minutes + " 分钟后再试");
        }

        if (matches(pin)) {
            perUser.remove(userId);
            log.warn("店主密码：用户 {} 验证成功，获得 {} 小时店主权限", userId, sessionTtl.toHours());
            return;
        }

        globalFails.addLast(now);
        a.fails++;
        log.warn("店主密码：用户 {} 输错（第 {} 次），全局 1 小时内已错 {} 次", userId, a.fails, globalFails.size());
        if (a.fails >= USER_MAX_FAILS) {
            a.fails = 0;
            a.lockedUntil = now.plus(USER_LOCK);
            throw new BizException(ErrorCode.TOO_MANY_ATTEMPTS, "输错太多次了，请 " + USER_LOCK.toMinutes() + " 分钟后再试");
        }
        throw new BizException(ErrorCode.PIN_WRONG, "密码不对，还可以再试 " + (USER_MAX_FAILS - a.fails) + " 次");
    }

    private boolean matches(String pin) {
        if (pin == null || pin.isEmpty() || pin.length() > 64) return false;
        try {
            PBEKeySpec spec = new PBEKeySpec(pin.toCharArray(), salt, iterations, hash.length * 8);
            byte[] got = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
            spec.clearPassword();
            return MessageDigest.isEqual(got, hash); // 定长比较，不泄露比对进度
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /* ---------- 测试用 ---------- */
    synchronized void resetForTests() {
        perUser.clear();
        globalFails.clear();
    }

    void setClockForTests(Clock clock) {
        this.clock = clock;
    }
}

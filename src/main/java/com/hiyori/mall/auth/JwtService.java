package com.hiyori.mall.auth;

import com.hiyori.mall.common.BizException;
import com.hiyori.mall.common.ErrorCode;
import com.hiyori.mall.config.AppProperties;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import javax.crypto.SecretKey;
import org.springframework.stereotype.Service;

/**
 * 无状态登录：token 里只放用户 id，角色每次从库里读，撤销管理员立即生效。
 * 输对店主密码时另发一个带 own=true 的短期 token（默认 12 小时），过期后要重新登录。
 */
@Service
public class JwtService {

    private static final String ISSUER = "hiyori-mall";
    private static final String CLAIM_OWNER = "own";

    /**
     * ownerUntil != null：这是店主密码换来的临时店主 token，到这个时间失效；
     * pinVersion：签发时店主密码的版本，改了密码旧的临时 token 立即作废。
     */
    public record TokenInfo(long userId, Instant ownerUntil, String pinVersion) {
        public boolean ownerSession() {
            return ownerUntil != null;
        }

        public TokenInfo withoutOwner() {
            return new TokenInfo(userId, null, null);
        }
    }

    private final SecretKey key;
    private final Duration ttl;

    public JwtService(AppProperties props) {
        byte[] secret = props.jwt().secret().getBytes(StandardCharsets.UTF_8);
        if (secret.length < 32) {
            throw new IllegalStateException("app.jwt.secret 至少需要 32 个字节");
        }
        this.key = Keys.hmacShaKeyFor(secret);
        this.ttl = Duration.ofHours(props.jwt().ttlHours());
    }

    public String issue(long userId) {
        Instant now = Instant.now();
        return Jwts.builder()
                .issuer(ISSUER)
                .subject(String.valueOf(userId))
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(ttl)))
                .signWith(key)
                .compact();
    }

    /** 店主密码验证通过后的临时店主 token */
    public String issueOwner(long userId, Duration ownerTtl, String pinVersion) {
        Instant now = Instant.now();
        return Jwts.builder()
                .issuer(ISSUER)
                .subject(String.valueOf(userId))
                .claim(CLAIM_OWNER, pinVersion)
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(ownerTtl)))
                .signWith(key)
                .compact();
    }

    public long expiresInSeconds() {
        return ttl.toSeconds();
    }

    /** 校验签名 + 过期时间，返回用户 id */
    public long parseUserId(String token) {
        return parse(token).userId();
    }

    /** 校验签名 + 过期时间，返回用户 id 和是否临时店主 */
    public TokenInfo parse(String token) {
        try {
            Claims claims = Jwts.parser()
                    .verifyWith(key)
                    .requireIssuer(ISSUER)
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();
            String pinVersion = claims.get(CLAIM_OWNER, String.class);
            return new TokenInfo(Long.parseLong(claims.getSubject()),
                    pinVersion != null ? claims.getExpiration().toInstant() : null, pinVersion);
        } catch (JwtException | IllegalArgumentException e) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "登录已过期，请重新登录");
        }
    }
}

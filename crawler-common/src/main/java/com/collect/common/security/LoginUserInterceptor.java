package com.collect.common.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import io.jsonwebtoken.Claims;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.lang.NonNull;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import java.util.concurrent.TimeUnit;

/**
 * 从请求头解析 JWT 并填充 {@link LoginUtils} 中的登录用户。
 * 每次访问刷新 token 过期时间（滑动过期）。
 */
@Slf4j
@Component
@ConditionalOnClass(HandlerInterceptor.class)
@RequiredArgsConstructor
public class LoginUserInterceptor implements HandlerInterceptor {

    private final JwtUtils jwtUtils;

    @Autowired(required = false)
    private StringRedisTemplate redisTemplate;

    @org.springframework.beans.factory.annotation.Value("${jwt.expire:7200}")
    private long expireSeconds;

    /** 当前 token 剩余有效期低于该阈值（秒）时才换发新 token，避免每个请求都产生一个新的会话 key */
    @org.springframework.beans.factory.annotation.Value("${jwt.reissue-threshold:600}")
    private long reissueThresholdSeconds;

    /** 重新签发 token 的响应头：前端据此更新本地 token，实现滑动过期 */
    public static final String NEW_TOKEN_HEADER = "New-Access-Token";

    @Override
    public boolean preHandle(@NonNull HttpServletRequest request, @NonNull HttpServletResponse response, @NonNull Object handler) {
        String auth = request.getHeader("Authorization");
        if (auth != null && auth.startsWith("Bearer ")) {
            String token = auth.substring(7);
            try {
                LoginUser user = jwtUtils.parseToken(token);
                LoginUtils.setLoginUser(user);
                Claims claims = jwtUtils.parseClaims(token);
                // 滑动过期第一步：只延长当前 token 会话 key 的 TTL。
                // 不能删除它：同一 token 会被并发/在途请求反复携带（页面加载时多个请求并行，
                // 且 fetch 发起的 SSE 流不会回写新 token），提前删除会让网关对其它请求判为“Token 已过期”。
                refreshSessionTtl(claims);
                // 滑动过期第二步：剩余有效期不足阈值时换发新 token，过期时间刷新为 now + jwt.expire，
                // 经响应头下发给前端替换。旧 token 不立即失效，其 key 由自身 TTL 自然过期。
                if (claims != null && claims.getExpiration() != null
                        && remainingSeconds(claims) < reissueThresholdSeconds) {
                    String newToken = jwtUtils.generateToken(user);
                    response.setHeader(NEW_TOKEN_HEADER, newToken);
                    registerSessionToken(newToken);
                }
            } catch (Exception e) {
                log.warn("解析登录用户失败: {}", e.getMessage());
            }
        }
        return true;
    }

    /** 延长当前 token 会话 key 的 TTL（key 已不存在则不重建，避免复活已失效的会话） */
    private void refreshSessionTtl(Claims claims) {
        if (redisTemplate == null) return;
        try {
            String jti = claims == null ? null : claims.getId();
            if (jti != null) {
                redisTemplate.expire("token:" + jti, expireSeconds, TimeUnit.SECONDS);
            }
        } catch (Exception e) {
            log.debug("刷新 token 过期时间失败: {}", e.getMessage());
        }
    }

    /** 为新换发的 token 写入会话 key（TTL = jwt.expire），与旧 key 并存，互不影响在途请求 */
    private void registerSessionToken(String newToken) {
        if (redisTemplate == null) return;
        try {
            String jti = jwtUtils.getTokenId(newToken);
            if (jti != null) {
                redisTemplate.opsForValue().set("token:" + jti, "1", expireSeconds, TimeUnit.SECONDS);
            }
        } catch (Exception e) {
            log.debug("写入新 token 会话失败: {}", e.getMessage());
        }
    }

    /** token 剩余有效秒数 */
    private long remainingSeconds(Claims claims) {
        return (claims.getExpiration().getTime() - System.currentTimeMillis()) / 1000L;
    }

    @Override
    public void afterCompletion(@NonNull HttpServletRequest request, @NonNull HttpServletResponse response, @NonNull Object handler, @Nullable Exception ex) {
        LoginUtils.remove();
    }
}

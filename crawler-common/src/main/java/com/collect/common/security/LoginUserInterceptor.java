package com.collect.common.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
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
                // 每次访问重新签发 token（过期时间刷新为 now + jwt.expire，滑动过期），
                // 旧 token 自身到期前仍有效，活跃用户不会因固定过期被踢出登录
                String newToken = jwtUtils.generateToken(user);
                response.setHeader(NEW_TOKEN_HEADER, newToken);
                refreshSessionToken(token, newToken);
            } catch (Exception e) {
                log.warn("解析登录用户失败: {}", e.getMessage());
            }
        }
        return true;
    }

    /** 会话 key 换新：写入新 token 的 jti（TTL 重置为 jwt.expire），删除旧 token 的 jti，避免 key 累积 */
    private void refreshSessionToken(String oldToken, String newToken) {
        if (redisTemplate == null) return;
        try {
            String newJti = jwtUtils.getTokenId(newToken);
            String oldJti = jwtUtils.getTokenId(oldToken);
            if (newJti != null) {
                redisTemplate.opsForValue().set("token:" + newJti, "1", expireSeconds, TimeUnit.SECONDS);
            }
            if (oldJti != null && !oldJti.equals(newJti)) {
                redisTemplate.delete("token:" + oldJti);
            }
        } catch (Exception e) {
            log.debug("刷新 token 过期时间失败: {}", e.getMessage());
        }
    }

    @Override
    public void afterCompletion(@NonNull HttpServletRequest request, @NonNull HttpServletResponse response, @NonNull Object handler, @Nullable Exception ex) {
        LoginUtils.remove();
    }
}

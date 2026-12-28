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
        String token = resolveToken(request);
        if (token != null && !token.isBlank()) {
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
                    // 先写会话 key，写成功才下发响应头：写不进去（该服务未配 Redis 或连接失败）就不换发，
                    // 否则前端换上网关侧查不到会话 key 的 token，下一个请求会被网关判为“Token 已过期”
                    if (registerSessionToken(newToken)) {
                        response.setHeader(NEW_TOKEN_HEADER, newToken);
                    }
                }
            } catch (Exception e) {
                log.warn("解析登录用户失败: {}", e.getMessage());
            }
        }
        return true;
    }

    /**
     * 解析请求令牌：优先 Authorization 头；媒体流等无法自定义请求头的场景（如 <audio src>）
     * 回退到 ?token= 查询参数。查询参数方式能否真正放行由网关侧按路径白名单控制。
     * 仅 GET 请求回退查询参数：getParameter 会触发容器对 form/multipart 请求体的解析，
     * 避免影响上传等 POST 接口。
     */
    private static String resolveToken(HttpServletRequest request) {
        String auth = request.getHeader("Authorization");
        if (auth != null && auth.startsWith("Bearer ")) {
            return auth.substring(7);
        }
        if ("GET".equalsIgnoreCase(request.getMethod())) {
            return request.getParameter("token");
        }
        return null;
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

    /**
     * 为新换发的 token 写入会话 key（TTL = jwt.expire），与旧 key 并存，互不影响在途请求。
     * @return 是否写入成功，失败时调用方不得下发新 token
     */
    private boolean registerSessionToken(String newToken) {
        if (redisTemplate == null) return false;
        try {
            String jti = jwtUtils.getTokenId(newToken);
            if (jti == null) return false;
            redisTemplate.opsForValue().set("token:" + jti, "1", expireSeconds, TimeUnit.SECONDS);
            // set 返回 void，这里回读确认 key 确实落在网关读取的同一个 Redis，连不上或写错实例都算失败
            return Boolean.TRUE.equals(redisTemplate.hasKey("token:" + jti));
        } catch (Exception e) {
            log.debug("写入新 token 会话失败: {}", e.getMessage());
            return false;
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

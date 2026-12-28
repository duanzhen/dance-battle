package com.dance.street.game.interceptor;

import cn.dev33.satoken.annotation.SaIgnore;
import cn.dev33.satoken.stp.StpUtil;
import cn.dev33.satoken.strategy.SaAnnotationStrategy;
import com.dance.street.game.auth.ApiAuth;
import com.dance.street.game.auth.AuthMode;
import com.dance.street.game.domain.vo.TRefereeVo;
import com.dance.street.game.domain.vo.TTournamentVo;
import com.dance.street.game.service.ITRefereeService;
import com.dance.street.game.service.ITTournamentService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import java.io.IOException;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.Set;

/**
 * 统一注解驱动鉴权拦截器。
 *
 * <p>根据 Controller 方法或类上的 {@link ApiAuth} / {@link SaIgnore} 注解决定鉴权策略：
 * <ul>
 *     <li>方法级覆盖类级；均未标注时默认 {@link AuthMode#JWT}；</li>
 *     <li>纯 {@link AuthMode#PUBLIC}（或 {@code @SaIgnore}）直接以公开身份放行；</li>
 *     <li>组合含 {@link AuthMode#PUBLIC}（如 {@code {JWT, DIRECTOR_KEY, PUBLIC}}）时：
 *         有携带凭证则按顺序升级为对应认证身份（失败返回 401，避免过期会话被静默当成公开访客遮罩），
 *         未携带任何凭证则降级为 {@link AuthMode#PUBLIC} 放行，并由全局响应切面自动脱敏/遮罩。</li>
 * </ul>
 */
@Component
@RequiredArgsConstructor
public class UnifiedAuthInterceptor implements HandlerInterceptor {

    /** 本次请求实际通过的鉴权模式（{@link AuthMode}） */
    public static final String AUTH_MODE_ATTR = "authenticatedMode";
    private static final String BEARER_PREFIX = "Bearer ";

    private final ITTournamentService tournamentService;
    private final ITRefereeService refereeService;

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        if (!(handler instanceof HandlerMethod handlerMethod)) {
            return true;
        }
        // Spring 框架内置端点（如 /error）不走业务鉴权
        if (handlerMethod.getBeanType().getPackageName().startsWith("org.springframework.")) {
            return true;
        }

        Set<AuthMode> modes = resolveModes(handlerMethod);

        // 1. 纯公开端点（@ApiAuth(PUBLIC) 或 @SaIgnore）：无条件以 PUBLIC 身份放行
        if (modes.size() == 1 && modes.contains(AuthMode.PUBLIC)) {
            request.setAttribute(AUTH_MODE_ATTR, AuthMode.PUBLIC);
            return true;
        }

        // 2. 纯 JWT 端点（默认）：沿用 Sa-Token 标准异常流程，由 SaTokenExceptionHandler 统一返回
        if (modes.size() == 1 && modes.contains(AuthMode.JWT)) {
            StpUtil.checkLogin();
            SaAnnotationStrategy.instance.checkMethodAnnotation.accept(handlerMethod.getMethod());
            request.setAttribute(AUTH_MODE_ATTR, AuthMode.JWT);
            return true;
        }

        String authKey = resolveAuthKey(request);
        String rawAuthHeader = request.getHeader("Authorization");
        boolean hasCredential = (authKey != null && !authKey.isEmpty())
            || (rawAuthHeader != null && !rawAuthHeader.isBlank());

        // 3. 混合模式包含 PUBLIC 且未携带任何凭证：降级为公开访客身份（后续由响应切面自动遮罩脱敏）
        if (!hasCredential && modes.contains(AuthMode.PUBLIC)) {
            request.setAttribute(AUTH_MODE_ATTR, AuthMode.PUBLIC);
            return true;
        }

        // 4. 携带了凭证（或端点不允许 PUBLIC）：按 JWT -> DIRECTOR_KEY -> REFEREE_KEY 顺序匹配
        if (hasCredential && modes.contains(AuthMode.JWT) && tryJwtAuth(handlerMethod.getMethod())) {
            request.setAttribute(AUTH_MODE_ATTR, AuthMode.JWT);
            return true;
        }

        if (modes.contains(AuthMode.DIRECTOR_KEY) && authKey != null && !authKey.isEmpty()) {
            TTournamentVo tournament = tournamentService.findByAuthKey(authKey);
            if (tournament != null) {
                request.setAttribute(DirectorAuthInterceptor.DIRECTOR_ATTR, tournament);
                request.setAttribute(AUTH_MODE_ATTR, AuthMode.DIRECTOR_KEY);
                return true;
            }
        }

        if (modes.contains(AuthMode.REFEREE_KEY) && authKey != null && !authKey.isEmpty()) {
            TRefereeVo referee = refereeService.findByAuthKey(authKey);
            if (referee != null) {
                request.setAttribute(RefereeAuthInterceptor.REFEREE_ATTR, referee);
                request.setAttribute(AUTH_MODE_ATTR, AuthMode.REFEREE_KEY);
                return true;
            }
        }

        // 若接口支持 JWT 且传入的是三段式过期/失效 JWT，走 Sa-Token 标准异常以触发管理端重新登录弹窗
        if (modes.contains(AuthMode.JWT) && looksLikeJwt(authKey)) {
            StpUtil.checkLogin();
        }

        writeUnauthorized(response, modes, authKey);
        return false;
    }

    private Set<AuthMode> resolveModes(HandlerMethod handlerMethod) {
        Method method = handlerMethod.getMethod();
        Class<?> beanType = handlerMethod.getBeanType();

        // 1. 方法级优先
        ApiAuth methodAuth = AnnotatedElementUtils.findMergedAnnotation(method, ApiAuth.class);
        if (methodAuth != null && methodAuth.value().length > 0) {
            return EnumSet.copyOf(Arrays.asList(methodAuth.value()));
        }
        if (AnnotatedElementUtils.hasAnnotation(method, SaIgnore.class)) {
            return EnumSet.of(AuthMode.PUBLIC);
        }

        // 2. 类级次之
        ApiAuth classAuth = AnnotatedElementUtils.findMergedAnnotation(beanType, ApiAuth.class);
        if (classAuth != null && classAuth.value().length > 0) {
            return EnumSet.copyOf(Arrays.asList(classAuth.value()));
        }
        if (AnnotatedElementUtils.hasAnnotation(beanType, SaIgnore.class)) {
            return EnumSet.of(AuthMode.PUBLIC);
        }

        // 3. 无注解默认 JWT
        return EnumSet.of(AuthMode.JWT);
    }

    private boolean tryJwtAuth(Method method) {
        try {
            if (!StpUtil.isLogin()) {
                return false;
            }
        } catch (Exception e) {
            return false;
        }
        SaAnnotationStrategy.instance.checkMethodAnnotation.accept(method);
        return true;
    }

    private static boolean looksLikeJwt(String token) {
        if (token == null || token.isEmpty()) {
            return false;
        }
        int firstDot = token.indexOf('.');
        if (firstDot <= 0) {
            return false;
        }
        int secondDot = token.indexOf('.', firstDot + 1);
        return secondDot > firstDot + 1 && token.indexOf('.', secondDot + 1) < 0;
    }

    /** 普通接口仅接受 Authorization: Bearer 头；SSE 连接(EventSource 无法自定义请求头)额外允许 query 参数。 */
    private String resolveAuthKey(HttpServletRequest request) {
        String authHeader = request.getHeader("Authorization");
        if (authHeader != null && authHeader.startsWith(BEARER_PREFIX)) {
            return authHeader.substring(BEARER_PREFIX.length()).trim();
        }
        String uri = request.getRequestURI();
        if (uri.endsWith("/sse") || uri.endsWith("/tournament/screen/control")) {
            return request.getParameter("authKey");
        }
        return null;
    }

    private void writeUnauthorized(HttpServletResponse response, Set<AuthMode> modes, String authKey) throws IOException {
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setContentType("application/json;charset=UTF-8");
        String msg;
        if (authKey != null && !authKey.isEmpty()) {
            msg = "认证凭证无效";
        } else if (modes.size() == 1 && modes.contains(AuthMode.REFEREE_KEY)) {
            msg = "请通过 Authorization: Bearer <authKey> 提供裁判认证凭证";
        } else if (modes.size() == 1 && modes.contains(AuthMode.DIRECTOR_KEY)) {
            msg = "请通过 Authorization: Bearer <authKey> 提供赛事认证凭证";
        } else {
            msg = "未提供有效的认证凭证";
        }
        response.getWriter().write("{\"code\":401,\"msg\":\"" + msg + "\"}");
    }
}

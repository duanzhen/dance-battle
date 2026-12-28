package com.dance.street.game.config;

import cn.dev33.satoken.jwt.StpLogicJwtForStateless;
import cn.dev33.satoken.stp.StpUtil;
import com.dance.street.game.interceptor.UnifiedAuthInterceptor;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * 统一鉴权配置：初始化无状态 JWT，并注册注解驱动的 {@link UnifiedAuthInterceptor}。
 *
 * @author duane
 */
@Configuration
@RequiredArgsConstructor
public class SaTokenConfig implements WebMvcConfigurer {

    private final UnifiedAuthInterceptor unifiedAuthInterceptor;

    /**
     * 切换为无状态 JWT(Stateless 模式):
     * 登录态、有效期全部编码在 token 中,服务端不存储会话,应用重启不会导致登录失效。
     */
    @PostConstruct
    public void initJwtStpLogic() {
        StpUtil.setStpLogic(new StpLogicJwtForStateless());
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(unifiedAuthInterceptor)
            .addPathPatterns("/**")
            .order(0);
    }
}

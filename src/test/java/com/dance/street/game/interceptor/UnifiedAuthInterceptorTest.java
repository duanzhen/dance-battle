package com.dance.street.game.interceptor;

import cn.dev33.satoken.annotation.SaIgnore;
import cn.dev33.satoken.stp.SaLoginModel;
import cn.dev33.satoken.stp.StpUtil;
import com.dance.street.game.auth.ApiAuth;
import com.dance.street.game.auth.AuthMode;
import com.dance.street.game.domain.TReferee;
import com.dance.street.game.domain.TTournament;
import com.dance.street.game.mapper.TRefereeMapper;
import com.dance.street.game.mapper.TTournamentMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.WebApplicationContext;

import java.util.concurrent.atomic.AtomicInteger;

import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 验证 {@link UnifiedAuthInterceptor} + {@link ApiAuth} 的注解驱动鉴权：
 * 默认 JWT、单模式 Key、双模式任意通过、方法级覆盖类级、PUBLIC/@SaIgnore 放行。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@Import(UnifiedAuthInterceptorTest.ProbeConfig.class)
class UnifiedAuthInterceptorTest {

    private static final AtomicInteger SEQ = new AtomicInteger(0);

    @Autowired private WebApplicationContext wac;
    @Autowired private TTournamentMapper tournamentMapper;
    @Autowired private TRefereeMapper refereeMapper;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(wac)
            .addFilters(new cn.dev33.satoken.filter.SaTokenContextFilterForJakartaServlet())
            .build();
    }

    @Test
    void defaultNoAnnotation_requiresJwt() throws Exception {
        // 无凭证 -> SaTokenExceptionHandler 返回 code=401
        mockMvc.perform(get("/test-auth/default-jwt"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code", is(401)));

        // 有效导播 key 也不能通过纯 JWT 接口
        String dirKey = createTournamentKey();
        mockMvc.perform(get("/test-auth/default-jwt")
                .header("Authorization", "Bearer " + dirKey))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code", is(401)));

        // 有效 JWT -> 放行
        String jwt = issueAdminJwt();
        mockMvc.perform(get("/test-auth/default-jwt")
                .header("Authorization", "Bearer " + jwt))
            .andExpect(status().isOk())
            .andExpect(content().string("JWT"));
    }

    @Test
    void directorKeyOnly_acceptsDirectorKeyAndRejectsJwt() throws Exception {
        String dirKey = createTournamentKey();
        String jwt = issueAdminJwt();

        mockMvc.perform(get("/test-auth/director-only"))
            .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/test-auth/director-only")
                .header("Authorization", "Bearer " + jwt))
            .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/test-auth/director-only")
                .header("Authorization", "Bearer " + dirKey))
            .andExpect(status().isOk())
            .andExpect(content().string("DIRECTOR_KEY"));
    }

    @Test
    void refereeKeyOnly_acceptsRefereeKey() throws Exception {
        String refKey = createRefereeKey();

        mockMvc.perform(get("/test-auth/referee-only"))
            .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/test-auth/referee-only")
                .header("Authorization", "Bearer " + refKey))
            .andExpect(status().isOk())
            .andExpect(content().string("REFEREE_KEY"));
    }

    @Test
    void dualAuth_acceptsEitherJwtOrDirectorKey() throws Exception {
        String dirKey = createTournamentKey();
        String jwt = issueAdminJwt();

        // 无凭证 / 裁判 key -> 401
        mockMvc.perform(get("/test-auth/jwt-or-director"))
            .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/test-auth/jwt-or-director")
                .header("Authorization", "Bearer " + createRefereeKey()))
            .andExpect(status().isUnauthorized());

        // JWT 通过
        mockMvc.perform(get("/test-auth/jwt-or-director")
                .header("Authorization", "Bearer " + jwt))
            .andExpect(status().isOk())
            .andExpect(content().string("JWT"));

        // 导播 key 也通过
        mockMvc.perform(get("/test-auth/jwt-or-director")
                .header("Authorization", "Bearer " + dirKey))
            .andExpect(status().isOk())
            .andExpect(content().string("DIRECTOR_KEY"));
    }

    @Test
    void publicAndMethodOverride_workAsExpected() throws Exception {
        mockMvc.perform(get("/test-auth/public"))
            .andExpect(status().isOk())
            .andExpect(content().string("PUBLIC"));

        mockMvc.perform(get("/test-auth/sa-ignore"))
            .andExpect(status().isOk())
            .andExpect(content().string("PUBLIC"));

        // 类级 DIRECTOR_KEY，方法级覆盖为 PUBLIC
        mockMvc.perform(get("/test-auth-class-dir/override-public"))
            .andExpect(status().isOk())
            .andExpect(content().string("PUBLIC"));

        // 类级 DIRECTOR_KEY，未覆盖的方法走 DIRECTOR_KEY
        mockMvc.perform(get("/test-auth-class-dir/inherit-dir"))
            .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/test-auth-class-dir/inherit-dir")
                .header("Authorization", "Bearer " + createTournamentKey()))
            .andExpect(status().isOk())
            .andExpect(content().string("DIRECTOR_KEY"));
    }

    private String issueAdminJwt() {
        return StpUtil.getStpLogic().createTokenValue(1L, "PC", 3600,
            new SaLoginModel().setExtra("userId", 1L).getExtraData());
    }

    private String createTournamentKey() {
        String key = "unified-dir-key-" + java.util.UUID.randomUUID();
        TTournament t = new TTournament();
        t.setName("统一鉴权测试赛事-" + SEQ.incrementAndGet());
        t.setAuthKey(key);
        tournamentMapper.insert(t);
        return key;
    }

    private String createRefereeKey() {
        String dirKey = createTournamentKey();
        TTournament t = tournamentMapper.selectList(null).stream()
            .filter(item -> dirKey.equals(item.getAuthKey())).findFirst().orElseThrow();
        String key = "unified-ref-key-" + java.util.UUID.randomUUID();
        TReferee r = new TReferee();
        r.setTournamentId(t.getId());
        r.setName("测试裁判-" + SEQ.incrementAndGet());
        r.setAuthKey(key);
        refereeMapper.insert(r);
        return key;
    }

    @TestConfiguration
    static class ProbeConfig {
        @Bean
        ProbeController probeController() {
            return new ProbeController();
        }

        @Bean
        ClassDirectorProbeController classDirectorProbeController() {
            return new ClassDirectorProbeController();
        }
    }

    @RestController
    @RequestMapping("/test-auth")
    static class ProbeController {
        @GetMapping("/default-jwt")
        public String defaultJwt(HttpServletRequest req) {
            return String.valueOf(req.getAttribute(UnifiedAuthInterceptor.AUTH_MODE_ATTR));
        }

        @ApiAuth(AuthMode.DIRECTOR_KEY)
        @GetMapping("/director-only")
        public String directorOnly(HttpServletRequest req) {
            return String.valueOf(req.getAttribute(UnifiedAuthInterceptor.AUTH_MODE_ATTR));
        }

        @ApiAuth(AuthMode.REFEREE_KEY)
        @GetMapping("/referee-only")
        public String refereeOnly(HttpServletRequest req) {
            return String.valueOf(req.getAttribute(UnifiedAuthInterceptor.AUTH_MODE_ATTR));
        }

        @ApiAuth({AuthMode.JWT, AuthMode.DIRECTOR_KEY})
        @GetMapping("/jwt-or-director")
        public String jwtOrDirector(HttpServletRequest req) {
            return String.valueOf(req.getAttribute(UnifiedAuthInterceptor.AUTH_MODE_ATTR));
        }

        @ApiAuth(AuthMode.PUBLIC)
        @GetMapping("/public")
        public String publicEndpoint(HttpServletRequest req) {
            return String.valueOf(req.getAttribute(UnifiedAuthInterceptor.AUTH_MODE_ATTR));
        }

        @SaIgnore
        @GetMapping("/sa-ignore")
        public String saIgnoreEndpoint(HttpServletRequest req) {
            return String.valueOf(req.getAttribute(UnifiedAuthInterceptor.AUTH_MODE_ATTR));
        }
    }

    @ApiAuth(AuthMode.DIRECTOR_KEY)
    @RestController
    @RequestMapping("/test-auth-class-dir")
    static class ClassDirectorProbeController {
        @GetMapping("/inherit-dir")
        public String inheritDir(HttpServletRequest req) {
            return String.valueOf(req.getAttribute(UnifiedAuthInterceptor.AUTH_MODE_ATTR));
        }

        @ApiAuth(AuthMode.PUBLIC)
        @GetMapping("/override-public")
        public String overridePublic(HttpServletRequest req) {
            return String.valueOf(req.getAttribute(UnifiedAuthInterceptor.AUTH_MODE_ATTR));
        }
    }
}

package com.dance.street.game.auth;

import com.dance.street.game.domain.vo.StageFlowVo;
import com.dance.street.game.domain.vo.TMatchParticipantVo;
import com.dance.street.game.domain.vo.TMatchVo;
import com.dance.street.game.domain.vo.TRefereeVo;
import com.dance.street.game.interceptor.UnifiedAuthInterceptor;
import com.dance.street.game.service.impl.ScreenResultMasker;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.mybatis.core.page.TableDataInfo;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * 全局响应自动脱敏与成绩遮罩切面。
 *
 * <p>在序列化响应体之前，按本次请求在 {@link UnifiedAuthInterceptor} 中命中的 {@link AuthMode} 自动处理：
 * <ul>
 *     <li>非 {@link AuthMode#JWT}（包括 {@code PUBLIC} / {@code DIRECTOR_KEY} / {@code REFEREE_KEY}）：
 *         自动剥离 {@link TRefereeVo#getAuthKey()}，杜绝任何公开或非管理接口泄露裁判凭证；</li>
 *     <li>{@link AuthMode#PUBLIC}（未携带凭证的大屏公开访问）：
 *         自动对 {@link TMatchVo}、{@link StageFlowVo}、{@link TMatchParticipantVo} 执行
 *         {@link ScreenResultMasker} 未公布成绩与胜负遮罩。</li>
 * </ul>
 * 由此管理端、导播端、大屏端可安全共享同一套查询接口，无需镜像 Controller 或人工调用遮罩。</p>
 */
@RestControllerAdvice
@RequiredArgsConstructor
public class PublicResponseMaskAdvice implements ResponseBodyAdvice<Object> {

    private final ScreenResultMasker screenResultMasker;

    @Override
    public boolean supports(MethodParameter returnType, Class<? extends HttpMessageConverter<?>> converterType) {
        return true;
    }

    @Override
    public Object beforeBodyWrite(Object body,
                                  MethodParameter returnType,
                                  MediaType selectedContentType,
                                  Class<? extends HttpMessageConverter<?>> selectedConverterType,
                                  ServerHttpRequest request,
                                  ServerHttpResponse response) {
        if (body == null || !(request instanceof ServletServerHttpRequest servletRequest)) {
            return body;
        }
        Object attr = servletRequest.getServletRequest().getAttribute(UnifiedAuthInterceptor.AUTH_MODE_ATTR);
        if (!(attr instanceof AuthMode mode) || mode == AuthMode.JWT) {
            return body;
        }

        boolean maskScores = (mode == AuthMode.PUBLIC);
        if (body instanceof R<?> r) {
            sanitizePayload(r.getData(), maskScores);
        } else if (body instanceof TableDataInfo<?> table) {
            sanitizeCollection(table.getData(), maskScores);
        } else {
            sanitizePayload(body, maskScores);
        }
        return body;
    }

    private void sanitizePayload(Object payload, boolean maskScores) {
        if (payload == null) {
            return;
        }
        if (payload instanceof TRefereeVo referee) {
            referee.setAuthKey(null);
            return;
        }
        if (maskScores) {
            if (payload instanceof TMatchVo match) {
                screenResultMasker.maskMatch(match);
                return;
            }
            if (payload instanceof StageFlowVo flow) {
                screenResultMasker.maskFlow(flow);
                return;
            }
        }
        if (payload instanceof Collection<?> collection) {
            sanitizeCollection(collection, maskScores);
        }
    }

    private void sanitizeCollection(Collection<?> collection, boolean maskScores) {
        if (collection == null || collection.isEmpty()) {
            return;
        }
        List<TMatchVo> matches = null;
        List<TMatchParticipantVo> participants = null;
        for (Object item : collection) {
            if (item instanceof TRefereeVo referee) {
                referee.setAuthKey(null);
            } else if (maskScores && item instanceof TMatchVo match) {
                if (matches == null) {
                    matches = new ArrayList<>(collection.size());
                }
                matches.add(match);
            } else if (maskScores && item instanceof TMatchParticipantVo participant) {
                if (participants == null) {
                    participants = new ArrayList<>(collection.size());
                }
                participants.add(participant);
            }
        }
        if (matches != null) {
            screenResultMasker.maskMatches(matches);
        }
        if (participants != null) {
            screenResultMasker.maskParticipants(participants);
        }
    }
}

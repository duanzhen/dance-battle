package com.dance.street.game.auth;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 声明 Controller 类或接口方法允许的鉴权方式。
 *
 * <ul>
 *     <li>可标注在类或方法上，<b>方法级优先于类级</b>；</li>
 *     <li>支持传入多个模式（满足其一即放行），例如 {@code @ApiAuth({AuthMode.JWT, AuthMode.DIRECTOR_KEY})}；</li>
 *     <li>类与方法均未标注 {@code @ApiAuth} 且未标注 {@code @SaIgnore} 时，默认仅允许 {@link AuthMode#JWT}。</li>
 * </ul>
 */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
public @interface ApiAuth {

    AuthMode[] value() default {AuthMode.JWT};
}

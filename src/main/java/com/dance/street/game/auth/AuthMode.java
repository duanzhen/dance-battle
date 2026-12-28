package com.dance.street.game.auth;

/**
 * 接口鉴权模式，供 {@link ApiAuth} 注解声明。
 */
public enum AuthMode {

    /** 管理员 Sa-Token JWT 鉴权（无注解时的默认模式） */
    JWT,

    /** 手机导播台 / 大屏控制 赛事 auth_key 鉴权 */
    DIRECTOR_KEY,

    /** 裁判端 裁判 auth_key 鉴权 */
    REFEREE_KEY,

    /** 公开免鉴权（等价于 @SaIgnore） */
    PUBLIC
}

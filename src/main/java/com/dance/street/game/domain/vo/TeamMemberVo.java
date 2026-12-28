package com.dance.street.game.domain.vo;

import java.io.Serializable;

/** 大屏和导播共用的精简选手信息。 */
public record TeamMemberVo(String playerId, String name, String avatar, boolean captured) implements Serializable {
    public static String avatarOf(java.util.List<TeamMemberVo> team) {
        return team == null ? null : team.stream().map(TeamMemberVo::avatar)
            .filter(a -> a != null && !a.isBlank()).findFirst().orElse(null);
    }

    public static String displayName(java.util.List<TeamMemberVo> team, String fallback) {
        if (team == null || team.size() < 2) return fallback;
        return team.stream().map(TeamMemberVo::name).collect(java.util.stream.Collectors.joining(" · "));
    }
}

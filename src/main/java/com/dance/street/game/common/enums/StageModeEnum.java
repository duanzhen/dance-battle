package com.dance.street.game.common.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;
import org.dromara.common.core.exception.ServiceException;

/**
 * 赛段模式(赛制类型)。
 * <p>与前端 frontend/src/views/game/tournament/stages/types.ts 的 StageMode 枚举对齐。
 * 各赛制在生命周期各阶段的行为差异统一收口于 {@link com.dance.street.game.stage.AbstractStage} 子类。</p>
 *
 * @author duane
 */
@Getter
@AllArgsConstructor
public enum StageModeEnum {

    AUDITION("AUDITION", "海选赛"),
    CAPTURE("CAPTURE", "俘虏赛"),
    KNOCKOUT("KNOCKOUT", "淘汰赛"),
    ARENA("ARENA", "擂台赛"),
    RANK("RANK", "排名赛"),
    /** 自由对抗:线下抽签/指认确定对手,由手机导播台手动添加场次与晋级者,系统只记录对战与结果 */
    FREE_MATCH("FREE_MATCH", "自由对抗");

    /** 擂台赛拒绝生成对阵时的提示文案。 */
    public static final String ARENA_NO_BRACKET = "擂台赛不生成对阵,开始赛段后由导播台逐场创建对决";

    private final String code;
    private final String desc;

    public static StageModeEnum fromCode(String code) {
        if (code == null) {
            return null;
        }
        for (StageModeEnum e : values()) {
            if (e.code.equals(code)) {
                return e;
            }
        }
        throw new ServiceException("未知的赛段模式: {}", code);
    }

    /** 未知或空赛制直接报错。 */
    public static StageModeEnum require(String code) {
        StageModeEnum mode = fromCode(code);
        if (mode == null) {
            throw new ServiceException("未知的赛段模式: {}", code);
        }
        return mode;
    }

    public boolean audition() {
        return this == AUDITION;
    }

    public boolean rank() {
        return this == RANK;
    }

    public boolean knockout() {
        return this == KNOCKOUT || this == CAPTURE;
    }

    public boolean arena() {
        return this == ARENA;
    }

    /** 海选与排名:逐选手累计打分赛制(支持现场签到追加/调整与按选手累计打分)。 */
    public boolean perCompetitor() {
        return this == AUDITION || this == RANK;
    }
}

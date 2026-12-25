package com.dance.street.game.stage;

import com.dance.street.game.common.ScoringConfig;
import com.dance.street.game.stage.knockout.KnockoutConfig;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;

/**
 * 赛段规则配置(对应 TStage.rule_config JSON)。
 * <p>顶层承载赛制类型与轮次,子配置承载各赛制特有参数与打分规则。</p>
 *
 * <pre>
 * {
 *   "mode": "KNOCKOUT", "format": "BO1",
 *   "knockout": { "template":"QUARTER_FINAL", "teamsCount":8, "advanceCount":4 },
 *   "scoring":  { "type":"MULTI_DIM", "matchMode":"RANKING", ... }
 * }
 * </pre>
 *
 * @author duane
 */
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class RuleConfigHolder implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 赛制类型,见 {@link com.dance.street.game.common.enums.StageModeEnum} */
    private String mode;

    /** 比赛格式 BO1/BO3/BO5(轮次维度,与打分正交) */
    private String format;

    /** 淘汰赛配置(mode=KNOCKOUT 时使用) */
    private KnockoutConfig knockout;

    /** 海选分圈数(mode=AUDITION 时使用,1=不分圈,全场一场) */
    private Integer circles;

    /** 海选满分(mode=AUDITION 时使用,默认 10 分制,支持两位小数) */
    private BigDecimal maxScore;

    /**
     * 每圈晋级人数(mode=AUDITION 分圈时可选):按圈顺序(ZONE-1..n)逐圈配置晋级名额,
     * 各圈可不相同;未配置时按 advanceCount 均分并校验可整除。长度不足的圈回退均分值。
     */
    private java.util.List<Integer> circleAdvanceCounts;

    /** 海选分圈时每圈绑定的裁判ID列表(按圈顺序 ZONE-1..n,每圈可多个;未配置时生成对阵自动按 圈数=裁判数 1:1 或全部绑每圈) */
    private java.util.List<java.util.List<Long>> circleRefereeIds;

    /** 分圈方式:true=随机抽取分场,false=按号码顺序均分;生成对阵时持久化,补签到按号落圈时读取 */
    private Boolean randomSplit;

    /** 结果公布模式(排名赛等使用):AUTO=实时公布 / MANUAL=导播台手动公布 / BATCH=全部完成后一次性公布 */
    private String publishMode;

    /**
     * 海选加赛晋级方式(mode=AUDITION 时使用):SCORE=加赛打分晋级(默认) / MANUAL=导播台手动指定晋级人员。
     * 现场常有"海选加赛不打分、由裁判商量指定谁晋级"的做法,MANUAL 时加赛场次不需要打分,由导播指定。
     */
    private String tiebreakMode;

    /** 公布范围(BATCH 模式使用):ALL=公布全部排名 / TOP_N=只公布前 N 名晋级名单 */
    private String publishScope;

    /** 排名展示是否显示分数(赛段级配置,由排名展示组件读取) */
    private Boolean showScore;

    /** 擂台赛平局积分:平局后双方下场时,开启则双方各记 1 分(默认关闭,只有胜场记 1 分) */
    private Boolean drawBothScore;

    /** 排名展示分数显示方式:TOTAL=只显示总分 / DETAIL=总分+各维度分(赛段级配置) */
    private String scoreDisplay;

    /** 打分配置(决定每局如何判定胜负) */
    private ScoringConfig scoring;

    /**
     * 判罚/公布方式解析:淘汰赛写在 {@code knockout.publishMode},擂台赛等没有 knockout 段的赛制
     * 写在顶层 {@code publishMode};都没配置时 AUTO。
     *
     * <p>裁判端"显示判罚界面 / 由导播台判定"、结算时是否走手动公布都按这个口径判断,
     * 统一到一处避免各调用方读的位置不一致(此前擂台赛只读 knockout 段,永远拿到 AUTO)。</p>
     */
    public String resolvePublishMode() {
        String nested = knockout == null ? null : knockout.getPublishMode();
        if (nested != null && !nested.isBlank()) {
            return nested;
        }
        return publishMode != null && !publishMode.isBlank() ? publishMode : "AUTO";
    }

    /** 海选加赛晋级方式:MANUAL=手动指定 / SCORE=加赛打分(默认)。 */
    public String resolveTiebreakMode() {
        return "MANUAL".equalsIgnoreCase(tiebreakMode) ? "MANUAL" : "SCORE";
    }
}

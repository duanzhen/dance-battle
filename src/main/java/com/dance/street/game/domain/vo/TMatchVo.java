package com.dance.street.game.domain.vo;

import com.dance.street.game.domain.TMatch;
import com.dance.street.game.excel.ExcelIgnoreUnannotated;
import com.dance.street.game.excel.ExcelProperty;
import com.dance.street.game.excel.ExcelDictFormat;
import io.github.linpeilie.annotations.AutoMapper;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.Date;
import java.util.List;



/**
 * 比赛场次视图对象 t_match
 *
 * @author duane
 * @date 2026-01-11
 */
@Data
@ExcelIgnoreUnannotated
@AutoMapper(target = TMatch.class)
public class TMatchVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 
     */
    @ExcelProperty(value = "")
    private Long id;

    /**
     * 
     */
    @ExcelProperty(value = "")
    private Long tournamentId;

    /**
     * 
     */
    @ExcelProperty(value = "")
    private Long stageId;

    /**
     * 
     */
    @ExcelProperty(value = "")
    private String name;

    /**
     * 显示分区:LEFT/RIGHT(淘汰赛上下半区)、CENTER(季军赛/排名赛)、
     * ZONE-n(海选第 n 圈)
     */
    @ExcelProperty(value = "显示分区")
    private String displayZone;

    /**
     * Y轴排序
     */
    @ExcelProperty(value = "Y轴排序")
    private Long displayRow;

    /**
     * 
     */
    @ExcelProperty(value = "")
    private Long displayCol;

    /**
     * 
     */
    @ExcelProperty(value = "")
    private String status;

    /**
     * STANDARD, VOTING, RANKING
     */
    @ExcelProperty(value = "STANDARD, VOTING, RANKING")
    private String matchMode;

    /** 场次类型:NORMAL=普通场 / TIEBREAKER=同分加赛(二海/三海…),供前端识别加赛场次 */
    private String matchType;

    /**
     * 槽位0(左侧)参赛方名称,列表展示用
     */
    private String leftName;

    /**
     * 槽位0(左侧)参赛方ID
     */
    private Long leftCompetitorId;

    /** 槽位0(左侧)座位类型:PLAYER/BYE(轮空)/PENDING(待定),列表文案用 */
    private String leftSlotKind;

    /**
     * 槽位1(右侧)参赛方名称,列表展示用;无参赛方(轮空)时为 null
     */
    private String rightName;

    /**
     * 槽位1(右侧)参赛方ID
     */
    private Long rightCompetitorId;

    /** 槽位1(右侧)座位类型:PLAYER/BYE(轮空)/PENDING(待定),列表文案用 */
    private String rightSlotKind;

    /**
     * 槽位0(左侧)参赛方是否本场胜者
     */
    private Boolean leftWin;

    /**
     * 槽位1(右侧)参赛方是否本场胜者
     */
    private Boolean rightWin;

    /**
     * 本场胜者名称;未结算/平局加赛中为 null
     */
    private String winnerName;
    private List<TeamMemberVo> leftMembers;
    private List<TeamMemberVo> rightMembers;
    private TeamMemberVo capturedPlayer;

    /**
     * 结果公布模式:AUTO/MANUAL/DIRECTOR
     */
    private String publishMode;

    /**
     * 手动公布模式:裁判已判完、结果待导播台公布
     */
    private Boolean pendingPublish;

    /**
     * 海选:本场(本圈/加赛)晋级人数
     */
    private Integer advanceCount;

    /**
     * 海选:本赛段共晋级人数
     */
    private Integer stageAdvanceCount;

    /**
     * 海选加赛轮次名(二海/三海…);非加赛场次为 null
     */
    private String tiebreakerRound;

    /** 海选加赛晋级方式:SCORE=加赛打分晋级 / MANUAL=导播手动指定(仅加赛场次有值) */
    private String tiebreakMode;

    /** 手动指定模式下当前已指定晋级的人员(按 seedRank 升序;未指定为空列表) */
    private List<Long> designatedAdvanceIds;

    /**
     * 手动公布模式暂存结果(competitorId -> WIN/LOSS/DRAW),公布后清空
     */
    private String resultJson;

    /**
     * 实时判罚:已投票裁判数
     */
    private Integer votedReferees;

    /**
     * 实时判罚:应投票裁判数
     */
    private Integer totalReferees;

    /**
     * 实时判罚:左方胜票数
     */
    private Integer leftVotes;

    /**
     * 实时判罚:右方胜票数
     */
    private Integer rightVotes;

    /**
     * 实时判罚:平局票数(裁判数)
     */
    private Integer drawVotes;

    /**
     * 实时判罚:各裁判判罚明细(一行一个裁判的结果,未判 vote 为 null)
     */
    private List<RefereeVoteInfo> refereeVotes;

    /**
     * 海选赛段:本场轮次评分明细(每轮对应一名选手);非海选赛段为 null
     */
    private List<MatchRoundScoreVo> roundScores;

    /**
     * 淘汰赛:本场各轮判罚明细(每轮两名参赛者 + 各裁判 LEFT/RIGHT/DRAW,未判为 null)
     */
    private List<RoundVoteInfo> roundVotes;

    /**
     * 本场实际局数:BO1/BO3/BO5。空表示尚未开赛,此时 bestOf 走赛段默认。
     */
    private String format;

    /**
     * BO 局数(BO1=1/BO3=3/BO5=5);非淘汰赛为 null。
     * 本场 format 已写入时用本场;为空时(待开始尚未开赛)用赛段默认。
     */
    private Integer bestOf;

    /** 先赢几局获胜(BO3=2/BO5=3);非淘汰赛为 null */
    private Integer requiredWins;

    /** 已进行的局数(第几局) */
    private Integer currentGame;

    /** BO 局分:本场左/右方(按场次槽位 0/1)已赢局数(从每局判罚明细现算,不加字段) */
    private Integer seriesLeftWins;
    private Integer seriesRightWins;

    /** 整场胜负是否已定:已有一方赢满需赢局数时为其槽位 LEFT/RIGHT,否则 null */
    private String seriesWinnerSide;

    /** 当前局(轮次)是否进行中:用于「继续判下一局」与「提前确认」并存 */
    private Boolean currentRoundGaming;

    /**
     * 
     */
    @ExcelProperty(value = "")
    private String promotionRule;

    /**
     * 备注
     */
    @ExcelProperty(value = "备注")
    private String remark;

    @Data
    public static class RefereeVoteInfo implements Serializable {
        @Serial
        private static final long serialVersionUID = 1L;
        private Long refereeId;
        private String refereeName;
        /** LEFT/RIGHT/DRAW;未判为 null */
        private String vote;

        /**
         * 该裁判本轮是否已判。
         * 公共端在 MANUAL 未公布时会清空 {@code vote},用此字段表示「已判但不露胜负」。
         */
        private Boolean voted;
    }

    @Data
    public static class RoundVoteInfo implements Serializable {
        @Serial
        private static final long serialVersionUID = 1L;
        private Long roundId;
        private Long roundSequence;
        private String status;
        /** DRAW=平局加赛轮(已结算且非最后一轮) */
        private String outcome;
        /** 本轮左方参赛者名 */
        private String leftName;
        /** 本轮右方参赛者名 */
        private String rightName;
        /** 本轮胜方:LEFT/RIGHT/DRAW(全票平或票数持平);未决为 null */
        private String winnerSide;
        /** 本轮各裁判判罚明细(按裁判固定一行) */
        private List<RefereeVoteInfo> refereeVotes;
    }

}

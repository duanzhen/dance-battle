package com.dance.street.game.domain.bo;

import jakarta.validation.constraints.NotEmpty;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

/**
 * 批量参赛方落圈请求。
 *
 * <p>只允许把当前尚未分圈的参赛方统一分配到一个目标圈，整体事务成功或回滚。</p>
 */
@Data
public class AssignCircleBatchBo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 待分圈的参赛方 ID */
    @NotEmpty(message = "参赛方ID不能为空")
    private List<Long> competitorIds;

    /** 目标圈场次 ID */
    private Long matchId;

    /** 目标圈序号（1 起）；matchId 为空时使用 */
    private Integer zoneIndex;
}

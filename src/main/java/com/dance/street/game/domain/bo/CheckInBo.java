package com.dance.street.game.domain.bo;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 签到请求业务对象
 *
 * @author duane
 * @date 2026-02-08
 */
@Data
public class CheckInBo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 选手ID
     */
    @NotNull(message = "选手ID不能为空")
    private Long playerId;

    /**
     * 签到类型: CREATE-新建参赛单位, JOIN-加入已有参赛单位
     */
    @NotBlank(message = "签到类型不能为空")
    private String checkInType;

    /**
     * 参赛单位编号（新建时必填）
     */
    private String competitorNumber;

    /**
     * 参赛单位ID（加入时必填）
     */
    private Long competitorId;

    /**
     * 选手名称（可选，签到时可修改）
     */
    private String name;

    /**
     * 头像（可选，签到时可修改）
     */
    private String avatar;

    /**
     * 目标圈场次ID（可选）：海选分圈时指定新选手挂入的圈。
     * 多圈时必传（后端不再自行推导圈位），仅单圈时可省略；与 zoneIndex 二选一。
     * 排名赛不分圈，留空由后端自动挂入唯一场次。
     */
    private Long matchId;

    /**
     * 目标圈序号（可选，1 起）：尚未拿到圈场次ID 时用圈序号指定目标圈（按 ZONE-n 定位）。
     */
    private Integer zoneIndex;

    /**
     * 是否暂不分圈：仅多圈海选 DRAFT 状态且 CREATE 时可用。
     * 开启后先保留参赛号码并完成签到，后续再在阵容页手动/批量分配目标圈。
     */
    private Boolean deferCircle;

}

export interface PlayerVO {
  /**
   *
   */
  id: string | number;

  /**
   *
   */
  tournamentId: string | number;

  /**
   *
   */
  name: string;

  /**
   *
   */
  avatar: string;

  /**
   * 身份唯一标识
   */
  idCard: string | number;

  /**
   * 参赛选手ID（签到后生成）
   */
  competitorId?: string | number | null;

  /** 首赛段签到号；同一参赛单位(队伍)的全部成员相同 */
  checkInNumber?: number | null;

  /**
   * 参赛选手信息（签到后返回）
   */
  competitorVo?: {
    id: string | number;
    tournamentId: string | number;
    stageId: string | number;
    sourceCompetitorId: string | number | null;
    type: number;
    name: string;
    number: string | null;
    seedRank: number | null;
    finalRank: number | null;
    outcomeStatus: string | null;
    remark: string | null;
    /** 创建时间(首个赛段参赛方由签到产生,即签到时间) */
    createTime?: string | null;
    playerList: any;
  } | null;

  /**
   * 标签: ["种子", "GUEST"]
   */
  tags: string;

  /**
   * 备注
   */
  remark: string;
}

export interface PlayerForm extends BaseEntity {
  /**
   *
   */
  id?: string | number;

  /**
   *
   */
  tournamentId?: string | number;

  /**
   *
   */
  name?: string;

  /**
   *
   */
  avatar?: string;

  /**
   * 身份唯一标识
   */
  idCard?: string | number;

  /**
   * 标签: ["种子", "GUEST"]
   */
  tags?: string;

  /**
   * 备注
   */
  remark?: string;
}

export interface PlayerQuery extends PageQuery {
  /**
   *
   */
  tournamentId?: string | number;

  /**
   * 赛段ID
   */
  stageId?: string | number;

  /**
   *
   */
  name?: string;

  /**
   *
   */
  avatar?: string;

  /**
   * 身份唯一标识
   */
  idCard?: string | number;

  /**
   * 标签: ["种子", "GUEST"]
   */
  tags?: string;

  /**
   * 日期范围参数
   */
  params?: any;
}

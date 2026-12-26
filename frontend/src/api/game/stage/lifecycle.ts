import request from '@/utils/request';
import { AxiosPromise } from 'axios';

/**
 * 赛段生命周期接口(赛事流程引擎)
 */

export interface InitializeStageForm {
  stageId: string | number;
  /** 显式指定参赛方(可选,默认取本赛段所有 PENDING 参赛方) */
  competitorIds?: (string | number)[];
  /** 是否按上赛段 finalRank 自动排种子,默认 true */
  autoSeedFromRank?: boolean;
}

export interface GenerateMatchesForm {
  stageId: string | number;
  /** 覆盖 ruleConfig 后再生成(可选) */
  ruleConfig?: string;
}

/** 初始化赛段:锁定参赛方名单 + 排种子 */
export const initializeStage = (data: InitializeStageForm) => {
  return request({
    url: '/game/stage/initialize',
    method: 'post',
    data
  });
};

/** 生成对阵 */
export const generateMatches = (data: GenerateMatchesForm) => {
  return request({
    url: '/game/stage/generate-matches',
    method: 'post',
    data
  });
};

/** 海选分圈确保圈场次:按配置建齐 ZONE 圈(一个圈 = 一个 match),幂等 */
export const ensureAuditionCircles = (id: string | number) => {
  return request({
    url: '/game/stage/' + id + '/ensure-circle-slots',
    method: 'post'
  });
};

/**
 * 海选批量分圈:把一批待分圈参赛方统一分配到目标圈。
 * 后端按整批事务校验,任一人已分圈或不合法时全部回滚。
 */
export const assignCompetitorsCircle = (
  stageId: string | number,
  competitorIds: (string | number)[],
  matchId: string | number
) => {
  return request({
    url: `/game/stage/${stageId}/circle-assignments`,
    method: 'post',
    data: { competitorIds, matchId }
  });
};

/** 擂台赛参赛选手弃权:弃权后不再参与排队;进行中的对决包含该选手时作废并下一位补位 */
export const withdrawArenaCompetitor = (stageId: string | number, competitorId: string | number) => {
  return request({
    url: `/game/stage/${stageId}/competitor/${competitorId}/withdraw`,
    method: 'post'
  });
};

/** 开始赛段:DRAFT→GAMING */
export const startStage = (id: string | number) => {
  return request({
    url: '/game/stage/' + id + '/start',
    method: 'put'
  });
};

/** 完成赛段:GAMING→SETTLED(结算后需在中间态「确认晋级」) */
export const completeStage = (id: string | number) => {
  return request({
    url: '/game/stage/' + id + '/complete',
    method: 'put'
  });
};

/**
 * 撤销赛段数据(发现数据出错后重新处理):删除该赛段下属全部比赛数据
 * (场次/轮次/参赛明细/裁判/打分),参赛方回退待定,整体退回「中间态还没确认」。
 * 下游已确认名单或已开赛时必须先撤销下游。
 */
export const resetStageToDraft = (id: string | number) => {
  return request({
    url: '/game/stage/' + id + '/reset-to-draft',
    method: 'post'
  });
};

/** 擂台赛:创建并开始下一场对决(胜者守擂、败者排到队尾;平局时擂主与挑战者均排到队尾) */
export const startNextArenaMatch = (id: string | number) => {
  return request({
    url: '/game/stage/' + id + '/arena-next',
    method: 'post'
  });
};

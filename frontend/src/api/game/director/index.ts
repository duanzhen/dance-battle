import axios from 'axios';
import { attachEnvelope } from '@/utils/apiEnvelope';

/**
 * 手机导播台 API:使用赛事 auth_key 认证(Authorization: Bearer auth_key),
 * 与管理员接口完全隔离。
 */

let directorAuthKey: string | null = null;

export function setDirectorAuthKey(key: string) {
  directorAuthKey = key;
}

// 统一响应拆包:与管理端 utils/request 一致,请求结果就是 { code, msg, data } 信封
const directorRequest = attachEnvelope(axios.create({
  baseURL: import.meta.env.VITE_APP_BASE_API,
  timeout: 30000,
  headers: {
    'Content-Type': 'application/json;charset=utf-8',
    clientid: import.meta.env.VITE_APP_CLIENT_ID
  }
}) as any);

directorRequest.interceptors.request.use((config) => {
  if (directorAuthKey) {
    config.headers.Authorization = 'Bearer ' + directorAuthKey;
  }
  return config;
});

/** 获取当前认证赛事信息 */
export function getDirectorTournament() {
  return directorRequest({
    url: '/game/director/tournament',
    method: 'get'
  });
}

/** 赛段列表(仅当前赛事) */
export function listDirectorStages(tournamentId: string | number) {
  return directorRequest({
    url: '/game/director/stage/list',
    method: 'get',
    params: { tournamentId }
  });
}

/** 场次列表(按赛段) */
export function listDirectorMatches(stageId: string | number) {
  return directorRequest({
    url: '/game/director/match/list',
    method: 'get',
    params: { stageId }
  });
}

/** 开始赛段 */
export function directorStartStage(id: string | number) {
  return directorRequest({
    url: `/game/director/stage/${id}/start`,
    method: 'put'
  });
}

/** 跳过中间态确认(开启「跳过中间态确认」配置时可用):把本赛段自己的中间层名单整单物化,与其他赛段无关 */
export function directorAdvanceStage(id: string | number) {
  return directorRequest({
    url: `/game/director/stage/${id}/advance`,
    method: 'post'
  });
}

/** 完成赛段 */
export function directorCompleteStage(id: string | number) {
  return directorRequest({
    url: `/game/director/stage/${id}/complete`,
    method: 'put'
  });
}

/** 擂台赛:下一场(胜者守擂、败者排到队尾;平局时擂主与挑战者均排到队尾) */
export function directorArenaNext(id: string | number) {
  return directorRequest({
    url: `/game/director/stage/${id}/arena-next`,
    method: 'post'
  });
}

/** 擂台赛临时弃权:当前场判对手胜但不计分,该选手排到队尾后继续参与排队与排名 */
export function directorArenaTempWithdraw(id: string | number, competitorId: string | number) {
  return directorRequest({
    url: `/game/director/stage/${id}/arena-temp-withdraw`,
    method: 'post',
    params: { competitorId }
  });
}

/**
 * 擂台赛总览:轮转队列(含每人积分)与当前对决。
 * 走导播 authKey 认证,不再借用管理端 /game/stage/{id}/arena-overview,
 * 避免手机端没有管理员 JWT 时 401、弹出管理端「登录状态已过期」。
 */
export function directorArenaOverview(stageId: string | number) {
  return directorRequest({
    url: `/game/director/stage/${stageId}/arena-overview`,
    method: 'get'
  });
}

/** 开始场次 */
export function directorStartMatch(id: string | number, format?: string | null) {
  return directorRequest({
    url: `/game/director/match/${id}/start`,
    method: 'post',
    data: format ? { format } : undefined
  });
}

/** 标记场次当前上场选手(海选大屏):MC 点击选手名字后调用,仅标记并广播;competitorId 传 null 清除 */
export function directorSetCurrentCompetitor(id: string | number, competitorId: string | number | null) {
  return directorRequest({
    url: `/game/director/match/${id}/current-competitor`,
    method: 'put',
    data: { competitorId }
  });
}

/** 查询场次当前标记的上场选手(导播台高亮用) */
export function directorGetCurrentCompetitor(id: string | number) {
  return directorRequest({
    url: `/game/director/match/${id}/current-competitor`,
    method: 'get'
  });
}

/** 取消开始场次(误触回退):GAMING → PENDING,清空本场已提交分数/结果 */
export function directorCancelStartMatch(id: string | number) {
  return directorRequest({
    url: `/game/director/match/${id}/cancel-start`,
    method: 'post'
  });
}


/** 回退单场结算 */
export function directorResetMatch(id: string | number) {
  return directorRequest({
    url: `/game/director/match/${id}/reset`,
    method: 'post'
  });
}

/** 重置指定局(BO 多局制):清空该局及之后判罚,回到该局进行中 */
export function directorResetRound(id: string | number, roundSequence: string | number) {
  return directorRequest({
    url: `/game/director/match/${id}/round/${roundSequence}/reset`,
    method: 'post'
  });
}

/** 手动切换当前局(BO 多局制):不清空判罚,只切换当前生效轮 */
export function directorSwitchRound(id: string | number, roundSequence: string | number) {
  return directorRequest({
    url: `/game/director/match/${id}/round/${roundSequence}/current`,
    method: 'post'
  });
}

/** 提交比赛结果 */
export function directorSubmitResult(id: string | number, data: any) {
  return directorRequest({
    url: `/game/director/match/${id}/submit-result`,
    method: 'post',
    data
  });
}

/** 确认公布结果 */
export function directorPublishResult(id: string | number) {
  return directorRequest({
    url: `/game/director/match/${id}/publish-result`,
    method: 'post'
  });
}

/** 海选加赛「手动指定晋级」:competitorIds = 指定晋级的人员 */
export function directorDesignateTiebreakAdvance(id: string | number, competitorIds: (string | number)[]) {
  return directorRequest({
    url: `/game/director/match/${id}/tiebreak-advance`,
    method: 'post',
    data: { competitorIds }
  });
}

// ==================== 自由对抗(手动加场 + 手动选晋级) ====================

/** 本赛段参赛选手(选人对战 / 勾选晋级用) */
export function listDirectorStageCompetitors(stageId: string | number) {
  return directorRequest({
    url: `/game/director/stage/${stageId}/competitors`,
    method: 'get'
  });
}

/** 手动添加一场对战(线下抽签/指认确定的两名选手) */
export function directorCreateFreeMatch(stageId: string | number, data: { competitorAId: string | number; competitorBId: string | number }) {
  return directorRequest({
    url: `/game/director/stage/${stageId}/free-match`,
    method: 'post',
    data
  });
}

/** 删除一场对战(误加时使用,已结算场次需先重置) */
export function directorDeleteFreeMatch(matchId: string | number) {
  return directorRequest({
    url: `/game/director/match/${matchId}/free-match`,
    method: 'delete'
  });
}

/** 手动选择晋级者(任意人数),未选中的标记淘汰 */
export function directorSaveFreeMatchAdvancers(stageId: string | number, competitorIds: (string | number)[]) {
  return directorRequest({
    url: `/game/director/stage/${stageId}/free-match-advancers`,
    method: 'put',
    data: { competitorIds }
  });
}

/** 当前赛事下全部「评分详情」组件(供 MC 选择推送到哪个 widgetId) */
export function directorListScoreDetailWidgets() {
  return directorRequest({
    url: '/game/director/score-detail-widgets',
    method: 'get'
  });
}

/** 查询某个评分详情组件当前推送目标;未推送返回 null */
export function directorGetWidgetScoreDetail(widgetId: string | number) {
  return directorRequest({
    url: `/game/director/widget/${widgetId}/score-detail`,
    method: 'get'
  });
}

/** 将指定场次选手推到某个评分详情组件;matchId/competitorId 传 null 清除 */
export function directorSetWidgetScoreDetail(
  widgetId: string | number,
  matchId: string | number | null,
  competitorId: string | number | null
) {
  return directorRequest({
    url: `/game/director/widget/${widgetId}/score-detail`,
    method: 'put',
    data: { matchId, competitorId }
  });
}

export function directorCapture(id: string, playerId: string) {
  return directorRequest({ url: `/game/director/match/${id}/capture/${playerId}`, method: 'post' });
}

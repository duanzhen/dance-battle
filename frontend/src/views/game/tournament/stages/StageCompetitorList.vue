<template>
  <div class="flex flex-col bg-neutral-900 rounded-xl border border-neutral-800 overflow-hidden" :class="expanded ? '' : 'h-full'">
    <!-- 头部 -->
    <div class="flex-none px-3 sm:px-6 py-3 sm:py-4 border-b border-neutral-800 flex flex-col sm:flex-row sm:items-center sm:justify-between gap-2">
      <div class="flex items-center gap-2">
        <Users class="w-4 h-4 text-neutral-400" />
        <h3 class="text-sm font-bold text-neutral-400 uppercase tracking-wider">参赛选手</h3>
        <!-- 展开/收起:展开后卡片随名单长度变高,由外层页面滚动;收起时卡片内滚动 -->
        <button
          @click="emit('update:expanded', !expanded)"
          class="px-2.5 py-1 rounded border text-[11px] font-bold transition-colors bg-neutral-800 text-neutral-300 border-neutral-700 hover:border-amber-500 hover:text-amber-400 flex items-center gap-1"
          :title="expanded ? '收起列表(恢复卡片内滚动)' : '展开列表(卡片随名单长度变高)'"
        >
          <ChevronUp v-if="expanded" class="w-3.5 h-3.5" />
          <ChevronDown v-else class="w-3.5 h-3.5" />
          {{ expanded ? '收起' : '展开' }}
        </button>
      </div>
      <div class="flex flex-wrap items-center gap-2 text-xs">
        <!-- 海选/排名赛:号码牌 / 名次排序切换与结果导出 -->
        <template v-if="isAudition || isRank">
          <button
            @click="pickSort('NUMBER')"
            class="px-2.5 py-1 rounded border text-[11px] font-bold transition-colors flex items-center gap-1"
            :class="sortBtnClass('NUMBER')"
            title="按本赛段种子位排序（首赛段种子位与签到号相同）"
          >
            <Hash class="w-3.5 h-3.5" />
            号码/种子排序
          </button>
          <button
            @click="pickSort('SCORE')"
            class="px-2.5 py-1 rounded border text-[11px] font-bold transition-colors flex items-center gap-1"
            :class="sortBtnClass('SCORE')"
            :title="isRank ? '按官方总分/名次排序;比赛进行中按实时分数推算' : '按名次排序(结算后取最终名次,含二海结果;未结算时按分数实时推算)'"
          >
            <Trophy class="w-3.5 h-3.5" />
            名次排序
          </button>
          <button
            @click="handleExportResult"
            :disabled="exporting"
            class="px-2.5 py-1 rounded border text-[11px] font-bold transition-colors bg-emerald-600/15 text-emerald-400 border-emerald-600/30 hover:bg-emerald-600/25 disabled:opacity-40 disabled:cursor-not-allowed flex items-center gap-1"
            :title="isRank ? '导出 Excel:号码 / 选手名 / 各维度各裁判原始分 / 总分 / 排名 / 结果' : '导出 Excel:号码 / 选手名 / 各裁判分数 / 总分 / 排名(多圈时为各圈圈内排名)'"
          >
            <Download class="w-3.5 h-3.5" />
            {{ exporting ? '导出中...' : '导出结果' }}
          </button>
          <!-- 多圈海选:分圈 tab,每圈排名独立显示 -->
          <div
            v-if="circleOptions.length > 1"
            class="flex items-center gap-0.5 rounded-lg border border-neutral-700 bg-neutral-900 p-0.5"
            title="切换查看各圈(每圈按圈内名次排名)"
          >
            <button
              v-for="opt in circleTabs"
              :key="opt.key"
              @click="selectedCircleKey = opt.key"
              class="px-2.5 py-1 rounded text-[11px] font-bold transition-colors"
              :class="circleTabClass(opt.key)"
            >
              {{ opt.label }}
            </button>
          </div>
        </template>
        <span class="text-neutral-500">共</span>
        <span class="text-amber-500 font-mono">{{ visibleCount }}</span>
        <span class="text-neutral-500">名</span>
      </div>
    </div>

    <!-- 待分圈:草稿期支持多选后统一分配到目标圈 -->
    <div
      v-if="isPendingCircleView"
      class="flex-none border-b border-neutral-800 bg-amber-500/5 px-3 py-2.5 sm:px-6"
    >
      <div v-if="canBatchAssign && pendingCompetitors.length > 0" class="flex flex-wrap items-center gap-2 text-xs">
        <span class="font-bold text-amber-400">待分圈 {{ pendingCompetitors.length }} 人</span>
        <button
          @click="toggleAllPending"
          class="rounded border border-neutral-700 px-2 py-1 text-[11px] text-neutral-300 hover:border-amber-500/50 hover:text-amber-400"
        >
          {{ allPendingSelected ? '取消全选' : '全选' }}
        </button>
        <span class="text-neutral-500">已选 {{ selectedPendingIds.size }} 人</span>
        <span class="ml-auto text-neutral-400">批量分配到</span>
        <select
          v-model="batchTargetMatchId"
          class="rounded border border-neutral-700 bg-neutral-900 px-2 py-1 text-xs text-white outline-none focus:border-amber-500"
        >
          <option v-for="c in circleOptions" :key="c.key" :value="c.matchId">{{ c.label }}</option>
        </select>
        <button
          @click="assignPendingBatch"
          :disabled="selectedPendingIds.size === 0 || batchAssigning || batchTargetMatchId == null"
          class="rounded bg-amber-600 px-3 py-1 text-xs font-bold text-white hover:bg-amber-500 disabled:cursor-not-allowed disabled:opacity-40"
        >
          {{ batchAssigning ? '分配中...' : '批量分圈' }}
        </button>
      </div>
      <div v-else-if="pendingCompetitors.length === 0" class="text-xs text-neutral-500">
        当前没有待分圈选手
      </div>
      <div v-else class="text-xs text-neutral-500">
        赛段已开赛后不能再调整待分圈选手；请在开赛前完成分圈。
      </div>
    </div>

    <!-- 加载状态 -->
    <div v-if="loading" class="flex-1 flex items-center justify-center">
      <div class="text-neutral-500 text-sm">加载中...</div>
    </div>

    <!-- 空状态 -->
    <div v-else-if="competitors.length === 0" class="flex-1 flex items-center justify-center">
      <div class="text-center">
        <template v-if="hasPrevStage">
          <p class="text-neutral-500 text-sm mb-2">暂无选手</p>
          <p class="text-neutral-600 text-xs">本赛段名单来自上一赛段,请在上一赛段结束并完成中间态调整后自动进入</p>
        </template>
        <template v-else>
          <p class="text-neutral-500 text-sm mb-2">暂无参赛选手</p>
          <p class="text-neutral-600 text-xs">请先在「赛事配置 → 参赛阵容」中添加参赛选手</p>
        </template>
      </div>
    </div>

    <!-- 选手列表 -->
    <div v-else :class="expanded ? '' : 'flex-1 overflow-y-auto'">
      <div v-if="canArrangeSeed && !circleFiltered" class="flex-none px-3 sm:px-6 py-2 border-b border-neutral-800/50 text-[11px] text-neutral-500">
        <template v-if="sortPicked">当前为排序视图(不可拖动);再次点击排序按钮可切回拖动排序</template>
        <template v-else>按外部抽签结果拖动排序，保存后按 seedRank 顺序配对</template>
      </div>
      <div class="divide-y divide-neutral-800/50">
        <div
          v-for="(competitor, index) in displayList"
          :key="competitor.id"
          class="px-3 sm:px-6 py-3 sm:py-4 transition-colors"
          :class="[
            canArrangeSeed && !circleFiltered ? 'cursor-grab' : '',
            'hover:bg-neutral-900/50',
            dragIndex === index ? 'bg-amber-500/5 border-y border-amber-500/20' : ''
          ]"
          :draggable="canArrangeSeed && !circleFiltered && !sortPicked"
          @dragstart="onDragStart(index, $event)"
          @dragover="onDragOver(index, $event)"
          @drop="onDrop(index)"
          @dragend="onDragEnd"
        >
          <div class="flex items-center gap-2 sm:gap-4 flex-wrap">
            <label
              v-if="isPendingCircleView && canBatchAssign"
              class="flex-shrink-0 cursor-pointer p-1"
              title="选择该选手"
              @click.stop
            >
              <input
                type="checkbox"
                class="h-4 w-4 accent-amber-500"
                :checked="selectedPendingIds.has(String(competitor.id))"
                @change="togglePendingSelection(competitor.id)"
              />
            </label>
            <!-- 首赛段签到号与种子位相同；后续赛段统一展示本赛段种子位 -->
            <div class="flex-shrink-0 w-12 h-12 rounded-lg bg-neutral-800 text-neutral-400 flex items-center justify-center">
              <span class="text-lg font-bold">{{ competitor.seedRank ?? competitor.number ?? '-' }}</span>
            </div>

            <!-- 选手信息 -->
            <div class="flex-1 min-w-0">
              <div class="flex items-center gap-2 mb-1 flex-wrap">
                <template v-if="editingId === competitor.id">
                  <input
                    v-model="editingName"
                    autofocus
                    maxlength="50"
                    class="w-44 bg-neutral-800 border border-amber-500/40 rounded-md px-2 py-1 text-sm text-white outline-none focus:border-amber-500"
                    @keydown.enter.prevent="saveRename"
                    @keydown.esc.prevent="cancelRename"
                  />
                  <button
                    class="flex-shrink-0 p-1 rounded text-green-500 hover:bg-green-500/10 disabled:opacity-40"
                    title="保存"
                    :disabled="savingRename"
                    @click="saveRename"
                  >
                    <Check class="w-3.5 h-3.5" />
                  </button>
                  <button
                    class="flex-shrink-0 p-1 rounded text-neutral-400 hover:bg-neutral-700/50 disabled:opacity-40"
                    title="取消"
                    :disabled="savingRename"
                    @click="cancelRename"
                  >
                    <X class="w-3.5 h-3.5" />
                  </button>
                </template>
                <template v-else>
                  <span class="text-sm font-medium text-white break-words">{{ competitor.name }}
                    <span v-if="(competitor.playerList?.length || 0) > 1" class="block text-xs text-amber-400">
                      {{ competitor.playerList?.map(p => p.name).join(' · ') }}
                    </span>
                  </span>
                  <button
                    class="flex-shrink-0 p-1 rounded text-neutral-500 hover:text-amber-400 hover:bg-amber-500/10"
                    title="改名"
                    @click="startRename(competitor)"
                  >
                    <Pencil class="w-3.5 h-3.5" />
                  </button>
                  <button
                    v-if="isArena && competitor.outcomeStatus !== 'WITHDRAWN'"
                    class="flex-shrink-0 px-1.5 py-0.5 rounded text-[10px] bg-red-500/10 text-red-400 border border-red-500/30 hover:bg-red-500/20 disabled:opacity-40"
                    title="弃权(不再参与排队;若正在进行中的对决,判对手胜但不计分)"
                    :disabled="withdrawingId === competitor.id"
                    @click="handleWithdraw(competitor)"
                  >
                    弃权
                  </button>
                  <span
                    v-else-if="isArena && competitor.outcomeStatus === 'WITHDRAWN'"
                    class="flex-shrink-0 px-1.5 py-0.5 rounded text-[10px] bg-red-500/10 text-red-400 border border-red-500/30"
                  >
                    已弃权
                  </span>
                </template>
                <!-- 所属圈(以裁判命名) -->
                <span
                  v-if="isAudition && circleLabelOf(competitor.id)"
                  class="flex-shrink-0 px-1.5 py-0.5 rounded text-[10px] bg-sky-500/10 text-sky-400 border border-sky-500/30"
                  title="所在圈(以裁判命名)"
                >
                  {{ circleLabelOf(competitor.id) }}
                </span>
                <span
                  v-else-if="isAudition && isMultiCircleAudition && isPendingCircle(competitor.id)"
                  class="flex-shrink-0 rounded border border-amber-500/30 bg-amber-500/10 px-1.5 py-0.5 text-[10px] text-amber-400"
                  title="已签到拿号，等待手动或批量分圈"
                >
                  待分圈
                </span>
                <span
                  v-if="isAudition && competitor.outcomeStatus === 'PENDING' && inTiebreaker(competitor.id)"
                  class="flex-shrink-0 px-1.5 py-0.5 rounded text-[10px] bg-amber-500/15 text-amber-400 border border-amber-500/40"
                  title="同分进入二海(加赛)待判罚"
                >
                  二海待定
                </span>
                <span
                  v-if="isGuest(competitor)"
                  class="flex-shrink-0 px-1.5 py-0.5 rounded text-[10px] bg-amber-500/10 text-amber-500 border border-amber-500/30"
                >
                  GUEST
                </span>
                <span
                  v-if="isGuest(competitor) && canArrange"
                  class="flex-shrink-0 px-1.5 py-0.5 rounded text-[10px] bg-neutral-600/10 text-neutral-400 border border-neutral-600/30"
                >
                  待排位
                </span>
              </div>
              <div v-if="remarkText(competitor.remark) && !isGuest(competitor)" class="text-xs text-neutral-500 truncate">
                {{ remarkText(competitor.remark) }}
              </div>
            </div>

            <!-- 结果状态 -->
            <div v-if="competitor.outcomeStatus" class="flex-shrink-0">
              <span class="px-2 py-1 rounded text-xs font-medium" :class="getOutcomeStatusClass(competitor.outcomeStatus)">
                {{ getOutcomeStatusText(competitor.outcomeStatus) }}
              </span>
            </div>

            <!-- 最终排名(淘汰赛不展示);分圈查看显示圈内名次,多圈「全部圈」不显示(不同圈无法一起排名) -->
            <div v-if="rankOf(competitor) && !isKnockout" class="flex-shrink-0 w-16 text-center">
              <div class="text-xs text-neutral-500">{{ circleFiltered ? '圈内排名' : '排名' }}</div>
              <div
                class="text-lg font-bold"
                :class="isPendingRank(competitor) ? 'text-neutral-500' : getFinalRankClass(rankOf(competitor) as number)"
                :title="isPendingRank(competitor) ? '名次未定：该名次的同分选手正在加赛，结果出来后回填' : ''"
              >
                {{ rankOf(competitor) }}
              </div>
              <div v-if="isPendingRank(competitor)" class="text-[9px] text-neutral-600 leading-none">
                {{ isTiedRank(competitor) ? '并列待定' : '待定' }}
              </div>
            </div>

            <!-- 分数(海选:累计总分;排名赛:官方聚合总分) -->
            <div v-if="isAudition || isRank" class="flex-shrink-0 w-20 text-center">
              <div class="text-xs text-neutral-500">分数</div>
              <div class="text-base font-bold font-mono" :class="scoreOf(competitor) == null ? 'text-neutral-600' : 'text-amber-400/90'">
                {{ scoreOf(competitor) == null ? '–' : Number(scoreOf(competitor)).toFixed(2) }}
              </div>
            </div>
          </div>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { ref, computed, watch, onMounted, onUnmounted } from 'vue';
import { ElMessage, ElMessageBox } from 'element-plus';
import { Users, Pencil, Check, X, Hash, Trophy, Download, ChevronDown, ChevronUp } from 'lucide-vue-next';
import { listCompetitor, updateCompetitor } from '@/api/game/competitor';
import { setStageSeedOrder } from '@/api/game/stage';
import {
  exportAuditionResult,
  exportRankResult,
  getAuditionResult,
  getStageRankResult
} from '@/api/game/stage';
import { assignCompetitorsCircle, withdrawArenaCompetitor } from '@/api/game/stage/lifecycle';
import { listMatch } from '@/api/game/match';
import { listParticipantsByStage } from '@/api/game/matchParticipant';
import { circleLabel } from '@/utils/circleLabel';
import { isTiebreakerMatch } from '@/utils/tiebreaker';
import { CompetitorVO } from '@/api/game/competitor/types';
import { subscribeTournamentEvents, unsubscribeTournamentEvents } from '@/utils/tournamentEventSse';
import FileSaver from 'file-saver';

// Props
const props = defineProps<{
  tournamentId?: string | number | null;
  stageId: string | number;
  stageMode?: string;
  stageStatus?: string;
  isInitialized?: boolean;
  /** 是否有上一赛段(非首个赛段:名单来自上游赛段晋级,不在此手动添加) */
  hasPrevStage?: boolean;
  /** 展开:卡片高度随名单长度自适应,由外层页面滚动(默认收起,卡片内滚动) */
  expanded?: boolean;
}>();

const emit = defineEmits<{
  'update:expanded': [value: boolean];
}>();

// 状态
const loading = ref(false);
const competitors = ref<CompetitorVO[]>([]);
const exporting = ref(false);
/** 海选赛:competitorId -> 累计总分(t_match_participant.score_value 汇总) */
const scoreByCompetitor = ref<Record<string, number>>({});
/** 排名赛:competitorId -> 官方总分/名次 */
const rankByCompetitor = ref<Record<string, number>>({});
/** 海选分圈:competitorId -> 所在圈标签(以裁判命名) */
const circleLabels = ref<Record<string, string>>({});
/** 海选分圈:competitorId -> ZONE 键(供圈筛选) */
const circleZones = ref<Record<string, string>>({});
/** 海选分圈选项(按 displayRow 排序) */
const circleOptions = ref<{ key: string; label: string; matchId: string | number }[]>([]);
/** 圈内名次:competitorId -> 圈内名次(rank_in_match,结算后由后端写入) */
const circleRanks = ref<Record<string, number>>({});
/** 当前查看的圈:多圈时默认第一圈(每圈排名独立显示),可切"全部圈" */
const selectedCircleKey = ref<string>('ALL');
const circleFiltered = computed(() => selectedCircleKey.value !== 'ALL' && circleOptions.value.length > 1);
const circleTabClass = (key: string) =>
  selectedCircleKey.value === key
    ? 'bg-amber-500/15 text-amber-400 border border-amber-500/40'
    : 'text-neutral-400 border border-transparent hover:text-neutral-200';
/** 海选同分加赛(二海/三海…)参赛方(结果定案前用于标记"二海待定") */
const tiebreakerCompetitorIds = ref<Set<string>>(new Set());
/** 二海/三海…分数:competitorId -> 最近一轮加赛得分(只在原始分相同时参与排序,不计入原始总分) */
const tiebreakScoreByCompetitor = ref<Record<string, number>>({});
/** 海选赛排序:号码牌 / 名次;sortPicked=用户主动点过排序按钮(赛前也立即生效) */
const sortMode = ref<'NUMBER' | 'SCORE'>('NUMBER');
const sortPicked = ref(false);

const isAudition = computed(() => props.stageMode === 'AUDITION');
const isRank = computed(() => props.stageMode === 'RANK');
const isKnockout = computed(() => ['KNOCKOUT', 'CAPTURE'].includes(props.stageMode || ''));
const isMultiCircleAudition = computed(() => isAudition.value && circleOptions.value.length > 1);
const isPendingCircle = (competitorId?: string | number | null) =>
  competitorId != null && isMultiCircleAudition.value && !circleZones.value[String(competitorId)];
const pendingCompetitors = computed(() =>
  isMultiCircleAudition.value
    ? competitors.value.filter((c) => c.outcomeStatus !== 'WITHDRAWN' && isPendingCircle(c.id))
    : []
);
const pendingCount = computed(() => pendingCompetitors.value.length);
const isPendingCircleView = computed(() => selectedCircleKey.value === 'PENDING');
const canBatchAssign = computed(() => isMultiCircleAudition.value && props.stageStatus === 'DRAFT');
const selectedPendingIds = ref<Set<string>>(new Set());
const batchTargetMatchId = ref<string | number | null>(null);
const batchAssigning = ref(false);
const allPendingSelected = computed(() => pendingCompetitors.value.length > 0
  && pendingCompetitors.value.every((c) => selectedPendingIds.value.has(String(c.id))));
/** 分圈 tab:待分圈 + 各圈 + 全部圈 */
const circleTabs = computed(() => [
  ...(isMultiCircleAudition.value && (props.stageStatus === 'DRAFT' || pendingCount.value > 0 || isPendingCircleView.value)
    ? [{ key: 'PENDING', label: `待分圈 ${pendingCount.value}` }]
    : []),
  ...circleOptions.value,
  { key: 'ALL', label: '全部圈' }
]);

// 行内改名状态
const editingId = ref<string | number | null>(null);
const editingName = ref('');
const savingRename = ref(false);
const withdrawingId = ref<string | number | null>(null);

// 擂台赛:支持参赛选手弃权(弃权后不再参与排队;正在进行中的对决按弃权胜结算但不计分)
const isArena = computed(() => props.stageMode === 'ARENA');

// GUEST 可加入/可排位窗口:赛段处于规划中(DRAFT),且名单尚未被锁定。
// 注意 is_initialized 只在"已经物化出参赛行"时才代表名单真的锁定过——
// 历史数据里被创建流程提前置 1 的空赛段仍应可编排,否则连外卡都加不进去。
const canArrange = computed(() =>
  props.stageStatus === 'DRAFT'
  && (!props.isInitialized || competitors.value.length === 0));
/** 外部抽签重排只对非首赛段开放；首赛段 seedRank 固定等于签到号。 */
const canArrangeSeed = computed(() => canArrange.value && !!props.hasPrevStage);

/** 业务顺序统一取 seedRank，首赛段该值等于签到号；旧直接构造数据才回退 number */
const numOf = (c: CompetitorVO) => {
  const raw = c.seedRank ?? c.number;
  if (raw == null || raw === '') return Number.MAX_SAFE_INTEGER;
  const n = Number(raw);
  return Number.isNaN(n) ? Number.MAX_SAFE_INTEGER : n;
};
/** 参赛方累计总分;无分数返回 null */
const scoreOf = (c: CompetitorVO): number | null => {
  const v = scoreByCompetitor.value[String(c.id)];
  return v == null ? null : v;
};
/** 二海/三海…得分;没参加过加赛返回 null */
const tiebreakScoreOf = (c: CompetitorVO): number | null => {
  const v = tiebreakScoreByCompetitor.value[String(c.id)];
  return v == null ? null : v;
};
/**
 * 名次口径:海选为原始分降序 → 加赛分降序 → seedRank 升序;
 * 排名赛为官方聚合总分降序 → seedRank 升序。
 */
const cmpScoreRank = (a: CompetitorVO, b: CompetitorVO) => {
  const byScore = (scoreOf(b) ?? -1) - (scoreOf(a) ?? -1);
  if (byScore !== 0) return byScore;
  const byTiebreak = (tiebreakScoreOf(b) ?? -1) - (tiebreakScoreOf(a) ?? -1);
  if (byTiebreak !== 0) return byTiebreak;
  return numOf(a) - numOf(b);
};
/** 当前排序是否已生效:赛段开始后默认按种子位排序;赛前仅在用户点过排序按钮时生效(否则保留拖动顺序) */
const sortApplied = computed(() => sortPicked.value || !canArrange.value);
/** 排序按钮样式 */
const sortBtnClass = (mode: 'NUMBER' | 'SCORE') =>
  sortApplied.value && sortMode.value === mode
    ? 'bg-amber-500/15 text-amber-400 border-amber-500/40'
    : 'bg-neutral-800 text-neutral-400 border-neutral-700 hover:text-neutral-200 hover:border-neutral-600';
/** 点击排序按钮:再次点同一个则取消,回到"可拖动顺序" */
const pickSort = (mode: 'NUMBER' | 'SCORE') => {
  if (sortPicked.value && sortMode.value === mode) {
    sortPicked.value = false;
    return;
  }
  sortMode.value = mode;
  sortPicked.value = true;
};
/**
 * 实时名次(并列口径):按「原始分降序 → 二海/三海分降序」数出前面有多少人,再 +1。
 *
 * <p>号码牌只用于同分时的稳定排序,<b>不参与名次计算</b>——这点与并列的真实语义一致:
 * 16 人晋级、前 14 名已定、15~18 名同分时,这 4 个人都算<b>第 15 名</b>(灰色并列待定),
 * 而不是被号码牌拆成 15/16/17/18,更不会因为"还没有最终名次"被甩到列表最底部。</p>
 */
const liveRankOf = (c: CompetitorVO, peers: CompetitorVO[]): number | null => {
  const mine = scoreOf(c);
  if (mine == null || peers.length === 0) {
    return null;
  }
  const mineTb = tiebreakScoreOf(c);
  let ahead = 0;
  for (const x of peers) {
    if (x === c) {
      continue;
    }
    const s = scoreOf(x);
    if (s == null || s < mine) {
      continue;
    }
    if (s > mine) {
      ahead++;
      continue;
    }
    // 原始分相同:有二海分且高于当前选手的排前面;双方都没二海分视为并列(同为 15 名)
    const tb = tiebreakScoreOf(x);
    if (tb != null && (mineTb == null || tb > mineTb)) {
      ahead++;
    }
  }
  return ahead + 1;
};
/** 分圈查看时的圈内名次:优先后端名次;未结算时按圈内分数实时计算(并列同号) */
const circleRankOf = (c: CompetitorVO): number | null => {
  const id = String(c.id);
  const settled = circleRanks.value[id];
  if (settled != null) {
    return settled;
  }
  const zone = circleZones.value[id];
  if (!zone) {
    return null;
  }
  return liveRankOf(c, competitors.value.filter((x) => circleZones.value[String(x.id)] === zone));
};
/** 多圈且查看「全部圈」:不同圈的人放一起无法排名,不展示名次(单圈/分圈视图不受影响) */
const multiCircleAll = computed(() => isAudition.value && circleOptions.value.length > 1 && !circleFiltered.value);
/** 排名列取值:分圈看圈内名次;多圈「全部圈」不排名;单圈用最终名次,未定(加赛未出结果)时用实时并列名次 */
const rankOf = (c: CompetitorVO): number | null => {
  if (multiCircleAll.value) {
    return null;
  }
  if (circleFiltered.value) {
    return circleRankOf(c);
  }
  if (isRank.value) {
    const live = rankByCompetitor.value[String(c.id)];
    if (live != null) {
      return live;
    }
  }
  if (c.finalRank != null) {
    return Number(c.finalRank);
  }
  return isAudition.value || isRank.value ? liveRankOf(c, competitors.value) : null;
};
/** 名次还没定(加赛未出结果):界面上灰色显示,避免被当成最终名次 */
const isPendingRank = (c: CompetitorVO): boolean => c.finalRank == null && rankOf(c) != null;
/** 该名次是否并列(≥2 人同分同号):并列时行内提示"并列" */
const isTiedRank = (c: CompetitorVO): boolean => {
  const r = rankOf(c);
  if (r == null) {
    return false;
  }
  // 分圈查看时只在同圈内比:不同圈的第 3 名没有并列关系
  const peers = circleFiltered.value
    ? competitors.value.filter((x) => circleZones.value[String(x.id)] === circleZones.value[String(c.id)])
    : competitors.value;
  return peers.filter((x) => rankOf(x) === r).length > 1;
};
/** 名次排序键:未定名次的用实时并列名次,不再一律排到最后 */
const rankKeyOf = (c: CompetitorVO): number => {
  const r = rankOf(c);
  return r == null ? Number.MAX_SAFE_INTEGER : Number(r);
};
/** 展示列表:海选/排名赛未初始化时保持种子顺序;开始后按所选号码/名次方式排序 */
const displayList = computed(() => {
  let list = [...competitors.value];
  if ((isAudition.value || isRank.value) && sortApplied.value) {
    if (sortMode.value === 'SCORE') {
      // 名次排序:已结算按最终名次,未结算按实时分数/加赛分推算
      list.sort((a, b) => rankKeyOf(a) - rankKeyOf(b) || cmpScoreRank(a, b));
    } else {
      list.sort((a, b) => numOf(a) - numOf(b) || String(a.id).localeCompare(String(b.id)));
    }
  }
  if (isPendingCircleView.value) {
    list = list.filter((c) => c.outcomeStatus !== 'WITHDRAWN' && isPendingCircle(c.id));
  } else if (circleFiltered.value) {
    list = list.filter((c) => circleZones.value[String(c.id)] === selectedCircleKey.value);
  }
  return list;
});
const visibleCount = computed(() => displayList.value.length);

// 外卡标记:只认入场性质 entryTag(外卡只有一条路径 —— 中间态手动加人后物化,
// 由后端 copyGuestIntoStage 写 entryTag=GUEST)。remark 兜底是兼容用途:
// 旧的「赛段嘉宾直加」入口(已删除)当时把 GUEST 写在备注里,老数据的 entryTag 可能为空。
const isGuest = (competitor: CompetitorVO) =>
  competitor.entryTag === 'GUEST' || competitor.remark === 'GUEST';

/** 展示备注:兼容过滤旧版本写在备注里的内部临时弃权标记 */
const remarkText = (remark?: string) =>
  (remark || '')
    .split(';')
    .filter((s) => !s.startsWith('ARENA_SKIP:'))
    .join(';');

// 拖拽排序:按外部抽签结果调整参赛方种子顺序
const dragIndex = ref<number | null>(null);
const savingOrder = ref(false);

const onDragStart = (index: number, e: DragEvent) => {
  dragIndex.value = index;
  if (e.dataTransfer) e.dataTransfer.effectAllowed = 'move';
};

const onDragOver = (index: number, e: DragEvent) => {
  e.preventDefault();
  if (e.dataTransfer) e.dataTransfer.dropEffect = 'move';
};

const onDrop = async (index: number) => {
  if (dragIndex.value === null || dragIndex.value === index) {
    onDragEnd();
    return;
  }
  const from = dragIndex.value;
  const list = [...competitors.value];
  const [moved] = list.splice(from, 1);
  list.splice(index, 0, moved);
  competitors.value = list;
  onDragEnd();
  await saveSeedOrder();
};

const onDragEnd = () => {
  dragIndex.value = null;
};

const startRename = (competitor: CompetitorVO) => {
  editingId.value = competitor.id;
  editingName.value = competitor.name || '';
};

const cancelRename = () => {
  editingId.value = null;
  editingName.value = '';
};

const saveRename = async () => {
  const name = editingName.value.trim();
  if (!name) {
    ElMessage.warning('名称不能为空');
    return;
  }
  if (editingId.value === null) return;
  savingRename.value = true;
  try {
    // 赛段配置内单独改名:不联动同步名下唯一选手档案
    await updateCompetitor({ id: editingId.value, name, syncPlayerName: false });
    ElMessage.success('已保存');
    cancelRename();
    await loadCompetitors();
  } catch (error) {
    console.error('修改名称失败:', error);
    notifyError(error, '修改名称失败');
  } finally {
    savingRename.value = false;
  }
};

const handleWithdraw = async (competitor: CompetitorVO) => {
  try {
    await ElMessageBox.confirm(`确认「${competitor.name}」弃权?弃权后不可撤销,不再参与擂台排队;若正在对决,当前场判对手胜但不计分。`, '确认弃权', {
      type: 'warning',
      confirmButtonText: '确认弃权',
      cancelButtonText: '取消'
    });
  } catch {
    return; // 取消
  }
  withdrawingId.value = competitor.id;
  try {
    await withdrawArenaCompetitor(props.stageId, competitor.id);
    ElMessage.success('已标记弃权');
    await loadCompetitors();
  } catch (e) {
    console.error('弃权失败:', e);
    notifyError(e, '弃权失败');
  } finally {
    withdrawingId.value = null;
  }
};

const saveSeedOrder = async () => {
  if (!props.stageId || competitors.value.length === 0 || savingOrder.value) return;
  savingOrder.value = true;
  try {
    await setStageSeedOrder(
      props.stageId,
      competitors.value.map((c) => c.id)
    );
    ElMessage.success('已按抽签结果保存顺序');
    await loadCompetitors();
  } catch (error) {
    console.error('保存种子顺序失败:', error);
    notifyError(error, '保存顺序失败');
    await loadCompetitors();
  } finally {
    savingOrder.value = false;
  }
};

const togglePendingSelection = (competitorId: string | number) => {
  const key = String(competitorId);
  const next = new Set(selectedPendingIds.value);
  if (next.has(key)) {
    next.delete(key);
  } else {
    next.add(key);
  }
  selectedPendingIds.value = next;
};

const toggleAllPending = () => {
  if (allPendingSelected.value) {
    selectedPendingIds.value = new Set();
    return;
  }
  selectedPendingIds.value = new Set(pendingCompetitors.value.map((c) => String(c.id)));
};

/** 手动批量分圈:只提交当前勾选的待分圈选手,统一落入同一个目标圈。 */
const assignPendingBatch = async () => {
  const ids = pendingCompetitors.value
    .filter((c) => selectedPendingIds.value.has(String(c.id)))
    .map((c) => c.id);
  if (ids.length === 0) {
    ElMessage.warning('请先选择待分圈选手');
    return;
  }
  if (batchTargetMatchId.value == null) {
    ElMessage.warning('请选择目标圈');
    return;
  }
  const target = circleOptions.value.find((c) => String(c.matchId) === String(batchTargetMatchId.value));
  if (!target) {
    ElMessage.warning('目标圈已失效，请刷新后重试');
    return;
  }
  try {
    await ElMessageBox.confirm(
      `确认将 ${ids.length} 名待分圈选手统一分到「${target.label}」？`,
      '批量分圈',
      { type: 'warning', confirmButtonText: '确认分圈', cancelButtonText: '取消' }
    );
  } catch {
    return;
  }
  batchAssigning.value = true;
  try {
    await assignCompetitorsCircle(props.stageId, ids, target.matchId);
    ElMessage.success(`已将 ${ids.length} 名选手分到「${target.label}」`);
    selectedPendingIds.value = new Set();
    await loadCompetitors(true);
  } catch (e: any) {
    console.error('批量分圈失败:', e);
    notifyError(e, '批量分圈失败');
    await loadCompetitors(true);
  } finally {
    batchAssigning.value = false;
  }
};

watch(selectedCircleKey, () => {
  selectedPendingIds.value = new Set();
});

/** 把排名结果行写入页面映射,返回实际获得的分数数。 */
const applyRankRows = (rows: any[]) => {
  const scores: Record<string, number> = {};
  const ranks: Record<string, number> = {};
  (rows || []).forEach((c: any) => {
    if (c?.competitorId == null) return;
    const cid = String(c.competitorId);
    const score = c.score ?? c.scoreValue;
    if (score != null && score !== '') scores[cid] = Number(score);
    const rank = c.finalRank ?? c.rankInMatch;
    if (rank != null) ranks[cid] = Number(rank);
  });
  scoreByCompetitor.value = scores;
  rankByCompetitor.value = ranks;
  return Object.keys(scores).length;
};

// 加载结果分数:排名赛统一消费 rank-result,不与旧 rank-detail 维护两套口径。
const loadScores = async () => {
  rankByCompetitor.value = {};
  if (isRank.value) {
    try {
      const rr: any = await getStageRankResult(props.stageId);
      const data = rr?.data?.data || rr?.data || rr;
      applyRankRows(data?.competitors || []);
    } catch (e) {
      console.error('加载排名赛分数失败:', e);
      scoreByCompetitor.value = {};
      rankByCompetitor.value = {};
    }
    tiebreakerCompetitorIds.value = new Set();
    tiebreakScoreByCompetitor.value = {};
    return;
  }
  if (!isAudition.value) {
    scoreByCompetitor.value = {};
    tiebreakerCompetitorIds.value = new Set();
    tiebreakScoreByCompetitor.value = {};
    return;
  }
  try {
    const ar: any = await getAuditionResult(props.stageId);
    const data = ar?.data?.data || ar?.data || ar;
    const map: Record<string, number> = {};
    (data?.competitors || []).forEach((c: any) => {
      if (c.competitorId != null && c.score != null) {
        map[String(c.competitorId)] = Number(c.score);
      }
    });
    scoreByCompetitor.value = map;
    const tbIds = new Set<string>();
    const tbScores: Record<string, number> = {};
    // 按加赛轮次升序铺开:同一选手打过二海又打三海时,以最后一轮得分为准
    (data?.tiebreakers || [])
      .slice()
      .sort((a: any, b: any) => (a?.round ?? 0) - (b?.round ?? 0))
      .forEach((tb: any) => {
        (tb?.competitors || []).forEach((c: any) => {
          if (c.competitorId == null) return;
          const cid = String(c.competitorId);
          tbIds.add(cid);
          if (c.score != null) {
            tbScores[cid] = Number(c.score);
          }
        });
      });
    tiebreakerCompetitorIds.value = tbIds;
    tiebreakScoreByCompetitor.value = tbScores;
  } catch (e) {
    console.error('加载海选赛分数失败:', e);
    scoreByCompetitor.value = {};
    tiebreakerCompetitorIds.value = new Set();
    tiebreakScoreByCompetitor.value = {};
  }
};

const circleLabelOf = (competitorId?: string | number | null) => (competitorId == null ? '' : circleLabels.value[String(competitorId)] || '');
const inTiebreaker = (competitorId?: string | number | null) => competitorId != null && tiebreakerCompetitorIds.value.has(String(competitorId));

// 加载「参赛方 -> 所在圈」映射(圈名统一为 A圈/B圈…)
const loadCircleLabels = async () => {
  const previousKey = selectedCircleKey.value;
  circleLabels.value = {};
  circleZones.value = {};
  circleRanks.value = {};
  circleOptions.value = [];
  batchTargetMatchId.value = null;
  if (!isAudition.value) {
    selectedCircleKey.value = 'ALL';
    return;
  }
  try {
    const matchRes: any = await listMatch({ stageId: props.stageId, pageNum: 1, pageSize: 99 } as any);
    const matches: any[] = Array.isArray(matchRes?.data) ? matchRes.data : matchRes?.data?.data || [];
    const zones = matches
      .filter((m) => m.displayZone && String(m.displayZone).startsWith('ZONE-') && !isTiebreakerMatch(m))
      .sort((a, b) => (Number(a.displayRow) || 0) - (Number(b.displayRow) || 0) || String(a.id).localeCompare(String(b.id)));
    if (zones.length < 2) {
      selectedCircleKey.value = 'ALL';
      return;
    }
    const map: Record<string, string> = {};
    const zoneMap: Record<string, string> = {};
    const rankMap: Record<string, number> = {};
    const options: { key: string; label: string; matchId: string | number }[] = [];
    // 参赛方按赛段一次取回(此前逐圈一次请求)
    let partsByMatch: Record<string, any[]> = {};
    try {
      partsByMatch = await listParticipantsByStage(props.stageId);
    } catch {
      partsByMatch = {};
    }
    zones.forEach((m: any) => {
      const zoneKey = String(m.displayZone);
      const label = circleLabel(zoneKey.replace('ZONE-', ''));
      options.push({ key: zoneKey, label, matchId: m.id });
      (partsByMatch[String(m.id)] || []).forEach((p: any) => {
        if (p.competitorId != null) {
          const cid = String(p.competitorId);
          map[cid] = label;
          zoneMap[cid] = zoneKey;
          if (p.rankInMatch != null) {
            rankMap[cid] = Number(p.rankInMatch);
          }
        }
      });
    });
    options.sort((a, b) =>
      Number(String(a.key).replace('ZONE-', '')) - Number(String(b.key).replace('ZONE-', '')));
    circleLabels.value = map;
    circleZones.value = zoneMap;
    circleRanks.value = rankMap;
    circleOptions.value = options;
    if (batchTargetMatchId.value == null
      || !options.some((c) => String(c.matchId) === String(batchTargetMatchId.value))) {
      batchTargetMatchId.value = options[0]?.matchId ?? null;
    }
    // 多圈默认第一圈；刷新时保留用户正在看的圈/待分圈视图。
    if (previousKey === 'PENDING' && (props.stageStatus === 'DRAFT' || pendingCount.value > 0)) {
      selectedCircleKey.value = 'PENDING';
    } else if (options.some((o) => o.key === previousKey)) {
      selectedCircleKey.value = previousKey;
    } else {
      selectedCircleKey.value = options.length > 1 ? options[0].key : 'ALL';
    }
  } catch (e) {
    console.warn('加载圈标签失败:', e);
    circleLabels.value = {};
    circleZones.value = {};
    circleRanks.value = {};
    circleOptions.value = [];
    batchTargetMatchId.value = null;
    selectedCircleKey.value = 'ALL';
  }
};

// 导出结果 Excel:海选为裁判列,排名赛为「维度×裁判」原始分
const handleExportResult = async () => {
  if (!props.stageId || exporting.value) return;
  exporting.value = true;
  try {
    const blob = (isRank.value
      ? await exportRankResult(props.stageId)
      : await exportAuditionResult(props.stageId)) as unknown as Blob;
    FileSaver.saveAs(blob, isRank.value ? '排名赛原始数据.xlsx' : '海选结果.xlsx');
    ElMessage.success('导出成功');
  } catch (e) {
    console.error('导出结果失败:', e);
    notifyError(e, '导出失败');
  } finally {
    exporting.value = false;
  }
};

// 加载参赛选手列表
/** silent=true 时后台静默刷新:不显示"加载中"占位,避免事件驱动刷新把列表刷得闪 */
const loadCompetitors = async (silent = false) => {
  if (!props.stageId) {
    competitors.value = [];
    return;
  }

  if (!silent) {
    loading.value = true;
    editingId.value = null;
    editingName.value = '';
  }
  try {
    const { data } = await listCompetitor({ stageId: props.stageId, pageNum: 1, pageSize: 1000 });
    competitors.value = data || [];
    // 海选/排名赛开始后先按种子位排序,实际展示再由用户切换名次排序;
    // 其余赛制按种子排名排序;可拖拽排位时保持后端种子顺序供抽签调整
    if ((isAudition.value || isRank.value) && !canArrange.value) {
      competitors.value.sort((a, b) => numOf(a) - numOf(b) || String(a.id).localeCompare(String(b.id)));
    } else {
      competitors.value.sort((a, b) => (a.seedRank || 999) - (b.seedRank || 999));
    }
    await loadScores();
    await loadCircleLabels();
  } catch (error) {
    console.error('加载参赛选手失败:', error);
    competitors.value = [];
  } finally {
    if (!silent) {
      loading.value = false;
    }
  }
};

// 获取结果状态样式
const getOutcomeStatusClass = (status: string) => {
  const statusMap: Record<string, string> = {
    'ADVANCE': 'bg-green-500/10 text-green-500 border border-green-500/20',
    'ELIMINATED': 'bg-red-500/10 text-red-500 border border-red-500/20',
    'PENDING': 'bg-neutral-500/10 text-neutral-400 border border-neutral-500/20',
    'WITHDRAWN': 'bg-neutral-600/10 text-neutral-500 border border-neutral-600/20'
  };
  return statusMap[status] || 'bg-neutral-500/10 text-neutral-400 border border-neutral-500/20';
};

// 获取结果状态文本
const getOutcomeStatusText = (status: string) => {
  const statusMap: Record<string, string> = {
    'ADVANCE': '晋级',
    'ELIMINATED': '淘汰',
    'PENDING': '进行中',
    'WITHDRAWN': '退赛'
  };
  return statusMap[status] || status;
};

// 获取最终排名样式
const getFinalRankClass = (rank: number) => {
  if (rank === 1) return 'text-amber-500';
  if (rank === 2) return 'text-neutral-300';
  if (rank === 3) return 'text-orange-500';
  return 'text-neutral-400';
};

// 监听 stageId 变化
watch(
  () => props.stageId,
  () => {
    loadCompetitors();
  },
  { immediate: true }
);

// 组件挂载时加载数据
onMounted(() => {
  loadCompetitors();
  // 订阅赛事事件:签到/弃权/顶替等参赛方变化实时刷新选手列表
  if (props.tournamentId != null) {
    subscribeTournamentEvents(props.tournamentId, handleTournamentEvent);
  }
});

onUnmounted(() => {
  if (props.tournamentId != null) {
    unsubscribeTournamentEvents(props.tournamentId, handleTournamentEvent);
  }
});

/** 赛事事件回调:重连补偿(null)或事件属于本赛段(签到/参赛方变化等)时刷新 */
const handleTournamentEvent = (data: any) => {
  if (!data || data.stageId == null || String(data.stageId) === String(props.stageId)) {
    loadCompetitors(true);
  }
};
</script>

<style scoped>
/* 自定义滚动条 */
.overflow-y-auto::-webkit-scrollbar {
  width: 6px;
}
.overflow-y-auto::-webkit-scrollbar-track {
  background: #0a0a0a;
}
.overflow-y-auto::-webkit-scrollbar-thumb {
  background: #262626;
  border-radius: 3px;
}
.overflow-y-auto::-webkit-scrollbar-thumb:hover {
  background: #404040;
}
</style>

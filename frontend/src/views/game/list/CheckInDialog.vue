<template>
  <GameDialog
    v-model="visible"
    width="600px"
    :title="editing ? '编辑签到' : '选手签到'"
    :subtitle="editing ? '修改参赛号码与落圈，确认选手信息' : isDeferCircleActive ? '先保留参赛号码，稍后统一分圈' : '选择参赛号码并确认选手信息'"
    :icon="UserRoundCheck"
    :before-close="handleClose"
    :close-on-click-modal="false"
    dialog-class="checkin-dialog"
  >
    <div v-if="loading" class="flex items-center justify-center py-12">
      <div class="animate-spin rounded-full h-8 w-8 border-b-2 border-amber-500"></div>
    </div>

    <div v-else class="space-y-4">
      <!-- 非编辑模式:头像 + 名称同一行 -->
      <div v-if="!isEditing" class="flex items-center gap-3 bg-neutral-800/50 rounded-lg px-3 py-2.5 border border-neutral-700">
        <img v-if="playerAvatar" :src="playerAvatar" class="w-14 h-14 rounded-lg object-cover shrink-0" />
        <div v-else class="w-14 h-14 rounded-lg bg-neutral-700 flex items-center justify-center text-neutral-500 shrink-0">
          <User class="w-6 h-6" />
        </div>
        <span class="text-white font-bold text-lg flex-1 min-w-0 truncate">{{ playerName || '未命名' }}</span>
        <button
          @click="startEdit"
          class="w-8 h-8 rounded-lg flex items-center justify-center text-neutral-400 hover:text-amber-500 hover:bg-amber-500/10 transition-colors shrink-0"
          title="编辑名称与头像"
        >
          <Pencil class="w-4 h-4" />
        </button>
      </div>

      <!-- 编辑模式:名称 / 头像 分块编辑 -->
      <template v-else>
        <div>
          <label class="block text-sm font-medium text-neutral-400 mb-1.5">选手名称</label>
          <input
            v-model="editPlayerName"
            type="text"
            maxlength="50"
            class="w-full bg-neutral-950 border border-amber-500 rounded-lg px-3 py-2.5 text-white placeholder-neutral-600 focus:outline-none transition-all text-sm"
          />
        </div>
        <div>
          <label class="block text-sm font-medium text-neutral-400 mb-1.5">选手头像</label>
          <PortraitMatting ref="mattingRef" v-model="editPlayerAvatar" />
        </div>

        <!-- 编辑模式操作按钮 -->
        <div class="flex gap-2 pt-1">
          <button
            @click="cancelEdit"
            class="flex-1 py-2 text-sm rounded-lg border border-neutral-700 text-neutral-400 hover:text-neutral-200 hover:bg-neutral-800 transition-colors"
          >
            取消编辑
          </button>
          <button @click="confirmEdit" class="flex-1 py-2 text-sm font-bold rounded-lg bg-amber-600 hover:bg-amber-500 text-white transition-colors">
            确认
          </button>
        </div>
      </template>

      <!-- 分圈横排(海选分圈时,号码列表上方):圈位一律手动指定,不按号码自动分配 -->
      <div v-if="showCircleBar" class="bg-neutral-800/50 rounded-lg p-3 border border-neutral-700">
        <div class="flex items-center justify-between mb-2">
          <label class="block text-sm font-medium text-neutral-400">分圈</label>
          <span class="text-[10px] text-neutral-500">
            {{
              isDeferCircleActive
                ? '已选：暂不分圈'
                : hasCircleSelection
                  ? `已选：${targetCircleName}`
                  : canChooseDeferCircle
                    ? '可暂不分圈'
                    : '请选择该选手落圈'
            }}
          </span>
        </div>
        <div class="flex gap-2 overflow-x-auto scrollbar-hide pb-0.5">
          <button
            v-for="(c, ci) in circleBar"
            :key="c.key"
            @click="handleCircleChipClick(c, ci)"
            class="flex-none rounded-lg border px-3 py-2 text-left transition-all min-w-[88px]"
            :class="isCircleChipActive(ci) ? 'border-amber-500 bg-amber-500/10' : 'border-neutral-700 bg-neutral-900/40 hover:border-neutral-500'"
            :title="c.matchId == null ? '选择此圈(签到后生效)' : '选择此圈'"
          >
            <div class="text-xs font-bold" :class="isCircleChipActive(ci) ? 'text-amber-500' : 'text-neutral-200'">{{ c.name }}</div>
            <div class="text-[10px] mt-0.5" :class="isCircleChipActive(ci) ? 'text-amber-400' : 'text-neutral-500'">
              {{ c.count != null ? c.count + ' 人' : '—' }}<template v-if="c.quota !== null"> · 晋 {{ c.quota }}</template>
            </div>
          </button>
          <button
            v-if="canChooseDeferCircle"
            @click="handleDeferCircle"
            class="flex-none rounded-lg border px-3 py-2 text-left transition-all min-w-[104px]"
            :class="isDeferCircleActive ? 'border-amber-500 bg-amber-500/10' : 'border-neutral-700 bg-neutral-900/40 hover:border-amber-500/50'"
            title="先签到保留号码，后续在阵容页手动或批量选择圈子"
          >
            <div class="text-xs font-bold" :class="isDeferCircleActive ? 'text-amber-500' : 'text-neutral-200'">暂不分圈</div>
            <div class="text-[10px] mt-0.5" :class="isDeferCircleActive ? 'text-amber-400' : 'text-neutral-500'">先拿号 · 稍后分配</div>
          </button>
        </div>
        <p class="mt-2 text-[10px] text-neutral-500">{{ circleHint }}</p>
      </div>

      <!-- 号码选择 -->
      <div>
        <div class="flex h-6 flex-nowrap items-center justify-between gap-3 mb-1.5">
          <label class="block flex-none text-sm font-medium text-neutral-400">参赛号码</label>
          <div class="flex min-w-0 flex-nowrap items-center gap-2.5 overflow-x-auto scrollbar-hide">
            <button
              v-if="!randomSettingsExpanded"
              type="button"
              class="inline-flex h-5 w-5 items-center justify-center rounded text-neutral-500 transition-colors hover:bg-neutral-700 hover:text-neutral-200"
              title="展开取号设置"
              @click="randomSettingsExpanded = true"
            >
              <ChevronDown class="w-3 h-3" />
            </button>
            <template v-else>
              <!-- 预计人数:紧凑步进器,不占用独立一行;配置按赛事保存在浏览器本地 -->
              <div
                v-if="!editing"
                class="inline-flex flex-none items-center rounded-md border border-neutral-700 bg-neutral-900/60 p-0.5 text-[10px] leading-none"
                :title="`仅本次签到生效；随机取号上限 ${randomNumberLimit}（${expectedParticipantCount != null ? '按预计人数' : '按名单人数'}）；清空表示不配置`"
              >
                <span class="px-1 text-neutral-500">预计人数</span>
                <button
                  type="button"
                  class="inline-flex h-5 w-5 items-center justify-center rounded text-neutral-400 transition-colors hover:bg-neutral-700 hover:text-white disabled:cursor-not-allowed disabled:opacity-30 disabled:hover:bg-transparent"
                  :disabled="expectedParticipantCount == null"
                  title="减少 1 人"
                  @click="adjustExpectedParticipantCount(-1)"
                >
                  <Minus class="w-2.5 h-2.5" />
                </button>
                <input
                  v-if="expectedCountEditing"
                  ref="expectedCountInputRef"
                  v-model="expectedCountDraft"
                  type="text"
                  inputmode="numeric"
                  maxlength="4"
                  class="h-5 w-8 rounded border-0 bg-transparent p-0 text-center font-mono text-[10px] font-bold leading-none outline-none appearance-none"
                  :class="expectedParticipantCount != null ? 'text-amber-400' : 'text-neutral-400'"
                  aria-label="预计人数，清空表示不配置"
                  @keydown.enter.prevent="($event.currentTarget as HTMLInputElement).blur()"
                  @keydown.esc.prevent="cancelExpectedParticipantCountEdit"
                  @blur="commitExpectedParticipantCountEdit"
                />
                <button
                  v-else
                  type="button"
                  class="h-5 w-8 cursor-text rounded border-0 bg-transparent p-0 text-center font-mono text-[10px] font-bold leading-none outline-none appearance-none"
                  :class="expectedParticipantCount != null ? 'text-amber-400' : 'text-neutral-400'"
                  title="点击输入预计人数；清空表示不配置"
                  @click="beginExpectedParticipantCountEdit"
                >
                  {{ expectedParticipantCount ?? '' }}
                </button>
                <button
                  type="button"
                  class="inline-flex h-5 w-5 items-center justify-center rounded text-neutral-400 transition-colors hover:bg-neutral-700 hover:text-white disabled:cursor-not-allowed disabled:opacity-30 disabled:hover:bg-transparent"
                  :disabled="expectedParticipantCount != null && expectedParticipantCount >= 9999"
                  title="增加 1 人"
                  @click="adjustExpectedParticipantCount(1)"
                >
                  <Plus class="w-2.5 h-2.5" />
                </button>
              </div>
              <!-- 随机取号范围:默认就近(最小的 10 个空号内),取消勾选则在有效上限内的全部空号里随机 -->
              <label
                class="flex flex-none items-center gap-1.5 text-[11px] text-neutral-400 cursor-pointer select-none"
                :title="`勾选：在有效取号上限内最小的 10 个空号里随机（号码更连续）；不勾选：在 1~${randomNumberLimit} 的全部空号中随机`"
              >
                <input type="checkbox" v-model="randomNearbyOnly" class="accent-amber-500 w-3.5 h-3.5" />
                就近取号（最小 10 个空号）
              </label>
              <button
                type="button"
                class="inline-flex h-5 w-5 flex-none items-center justify-center rounded text-neutral-500 transition-colors hover:bg-neutral-700 hover:text-neutral-200"
                title="收起取号设置"
                @click="randomSettingsExpanded = false"
              >
                <ChevronUp class="w-3 h-3" />
              </button>
            </template>
          </div>
        </div>
        <div ref="slotListRef" class="space-y-1.5 max-h-64 overflow-y-auto pr-2 scrollbar-hide">
          <div
            v-for="slot in numberSlots"
            :key="slot.number"
            :data-slot-number="slot.number"
            @click="handleSelectSlot(slot)"
            class="relative rounded flex items-center gap-2 cursor-pointer transition-all border-2 py-2 px-2"
            :class="[
              selectedSlot?.number === slot.number ? 'border-amber-500 bg-amber-500/10' : '',
              selectedSlot?.number === slot.number
                ? ''
                : slot.competitor
                  ? 'bg-green-500/10 border-green-500/30'
                  : 'bg-neutral-800/50 border-neutral-700',
              selectedSlot?.number === slot.number
                ? ''
                : slot.competitor
                  ? 'hover:border-green-500/60'
                  : 'hover:border-neutral-500 hover:bg-neutral-800'
            ]"
          >
            <div class="w-10 h-10 flex items-center justify-center flex-shrink-0">
              <div class="text-lg font-bold" :class="slot.competitor ? 'text-green-500' : 'text-neutral-400'">
                {{ slot.number }}
              </div>
            </div>
            <div class="flex-1 min-w-0">
              <div v-if="slot.competitor" class="text-sm text-white truncate">
                {{ slotLabel(slot.competitor) }}
                <span v-if="maxMembers > 1" class="text-amber-400">{{ slot.competitor.playerList?.length || 0 }}/{{ maxMembers }}</span>
              </div>
              <div v-else class="text-sm text-neutral-500">空闲</div>
            </div>
          </div>
        </div>
      </div>

      <!-- 选中信息:常显,避免弹窗高度变化闪烁 -->
      <div class="bg-neutral-800/50 rounded-lg p-3 border border-neutral-700">
        <div class="text-sm">
          <template v-if="selectedSlot">
            <span class="text-neutral-400">已选择：</span>
            <span class="text-white font-bold">号码 {{ selectedSlot.number }}</span>
            <span v-if="selectedCircleDisplayLabel" class="text-amber-500 ml-2">· {{ selectedCircleDisplayLabel }}</span>
            <span v-if="selectedSlot.competitor" class="text-green-500 ml-2"> {{ editing ? '队员' : '加入队伍' }} · {{ slotLabel(selectedSlot.competitor) }} </span>
            <span v-else class="text-neutral-500 ml-2"> (空白号码 - 新增参赛) </span>
          </template>
          <span v-else class="text-neutral-500">尚未选择参赛号码</span>
        </div>
      </div>
    </div>

    <template #footer>
      <div class="flex items-center justify-between gap-2.5">
        <!-- 编辑模式:左侧提供解除签到,普通签到保留随机抽取 -->
        <button
          v-if="editing"
          @click="handleCancelCheckIn"
          :disabled="submitting"
          class="px-4 py-2 rounded-lg text-sm font-medium text-red-400 bg-red-500/10 border border-red-900/50 hover:bg-red-500 hover:text-white transition-all disabled:opacity-50 disabled:cursor-not-allowed flex items-center gap-1.5"
        >
          <Ban class="w-4 h-4" />
          解除签到
        </button>
        <button
          v-if="!editing"
          @click="handleRandomSelect"
          :disabled="loading || numberSlots.filter((s) => !s.competitor).length === 0"
          class="px-4 py-2 bg-green-600 hover:bg-green-500 text-white text-sm rounded-lg font-bold shadow-lg shadow-green-900/20 transition-all disabled:opacity-50 disabled:cursor-not-allowed flex items-center gap-2"
        >
          <svg xmlns="http://www.w3.org/2000/svg" class="w-4 h-4" fill="none" viewBox="0 0 24 24" stroke="currentColor" stroke-width="2">
            <path
              stroke-linecap="round"
              stroke-linejoin="round"
              d="M4 4v5h.582m15.356 2A8.001 8.001 0 004.582 9m0 0H9m11 11v-5h-.581m0 0a8.003 8.003 0 01-15.357-2m15.357 2H15"
            />
          </svg>
          随机抽取
        </button>
        <div class="flex gap-2.5">
          <button @click="handleClose" class="px-4 py-2 rounded-lg text-sm text-neutral-400 hover:text-white hover:bg-neutral-800 transition-all">
            取消
          </button>
          <button
            @click="handleSubmit"
            :disabled="!selectedSlot || submitting"
            class="px-5 py-2 bg-amber-600 hover:bg-amber-500 text-white text-sm rounded-lg font-bold shadow-lg shadow-amber-900/20 transition-all disabled:opacity-50 disabled:cursor-not-allowed flex items-center"
          >
            <svg v-if="submitting" class="animate-spin -ml-1 mr-2 h-4 w-4 text-white" fill="none" viewBox="0 0 24 24">
              <circle class="opacity-25" cx="12" cy="12" r="10" stroke="currentColor" stroke-width="4"></circle>
              <path
                class="opacity-75"
                fill="currentColor"
                d="M4 12a8 8 0 018-8V0C5.373 0 0 5.373 0 12h4zm2 5.291A7.962 7.962 0 014 12H0c0 3.042 1.135 5.824 3 7.938l3-2.647z"
              ></path>
            </svg>
            {{ submitting ? '提交中...' : editing ? '保存修改' : selectedSlot?.competitor ? '加入队伍' : '确认签到' }}
          </button>
        </div>
      </div>
    </template>
  </GameDialog>
</template>

<script setup lang="ts">
import { ref, computed, nextTick } from 'vue';
import { Pencil, User, UserRoundCheck, Ban, Minus, Plus, ChevronDown, ChevronUp } from 'lucide-vue-next';
import { ElMessage, ElMessageBox } from 'element-plus';
import { PlayerVO } from '@/api/game/player/types';
import { CompetitorVO } from '@/api/game/competitor/types';
import { listCompetitor } from '@/api/game/competitor';
import { checkInPlayer, editCheckIn, cancelCheckIn, listPlayer } from '@/api/game/player';
import { getStage } from '@/api/game/stage';
import { ensureAuditionCircles } from '@/api/game/stage/lifecycle';
import { listMatch } from '@/api/game/match';
import { listMatchParticipant, listParticipantsByStage } from '@/api/game/matchParticipant';
import { isTiebreakerMatch } from '@/utils/tiebreaker';
import { circleLabel } from '@/utils/circleLabel';
import PortraitMatting from './PortraitMatting.vue';
import GameDialog from '@/components/GameDialog/index.vue';

const props = defineProps<{
  player: PlayerVO | null;
  tournamentId: string | number;
  stageId: string | number;
}>();

const emit = defineEmits<{
  success: [];
}>();

const visible = ref(false);
const loading = ref(false);
const submitting = ref(false);
// 编辑模式:选手已签到,可改号码/换圈
const editing = ref(false);
const competitors = ref<CompetitorVO[]>([]);
const playerCount = ref(0);
/** 预计人数按赛事保存在前端本地存储，不提交后端；null 表示不配置，填写后优先作为随机取号上限。 */
const expectedParticipantCount = ref<number | null>(null);
const expectedCountEditing = ref(false);
const expectedCountDraft = ref('');
const expectedCountInputRef = ref<HTMLInputElement | null>(null);
const expectedCountStorageKey = computed(() => `dance-battle:checkin-expected-count:${props.tournamentId}`);
const randomNumberLimit = computed(() =>
  !editing.value && expectedParticipantCount.value != null ? expectedParticipantCount.value : playerCount.value
);
const selectedSlot = ref<{ number: number; competitor: CompetitorVO | null } | null>(null);
/** 随机取号范围(默认勾选):true=只在最小的 10 个空号里随机;false=阵容人数以内的全部空号随机 */
const randomNearbyOnly = ref(true);
/** 预计人数/就近取号默认折叠，避免挤占号码列表空间 */
const randomSettingsExpanded = ref(false);
const playerName = ref('');
const playerAvatar = ref('');
const currentPlayer = ref<PlayerVO | null>(null);
const isEditing = ref(false);
const editPlayerName = ref('');
const editPlayerAvatar = ref('');
const mattingRef = ref<InstanceType<typeof PortraitMatting> | null>(null);

const numberSlots = ref<{ number: number; competitor: CompetitorVO | null }[]>([]);
const slotListRef = ref<HTMLElement | null>(null);
const circleList = ref<{ matchId: string | number; name: string; count: number; quota: number | null }[]>([]);
const selectedMatchId = ref<string | number | null>(null);
// 计划圈(尚未生成真圈)时选中的圈序号 1..n
const selectedZoneIndex = ref<number | null>(null);
// 编辑模式:当前选手实际所在圈场次ID(编辑时默认选中该圈)
const currentCircleMatchId = ref<string | number | null>(null);
// 参赛方 -> 所在圈场次ID(编辑回显用)
const competitorMatchMap = ref<Record<string, string | number>>({});
const circleConfigCount = ref(1);
const maxMembers = ref(1);
const slotLabel = (c: CompetitorVO) => c.playerList?.map(p => p.name).join(' · ') || c.name;
const stageMode = ref('');
const stageStatus = ref('');
const deferCircle = ref(false);
const circleQuotaList = ref<(number | null)[]>([]);

// 加载分圈信息:赛段配置(circles/circleAdvanceCounts)+ 各圈当前人数(海选分圈且已生成对阵时)
const loadCircleInfo = async () => {
  circleList.value = [];
  selectedMatchId.value = null;
  selectedZoneIndex.value = null;
  currentCircleMatchId.value = null;
  competitorMatchMap.value = {};
  stageMode.value = '';
  stageStatus.value = '';
  deferCircle.value = false;
  circleQuotaList.value = [];
  circleConfigCount.value = 1;
  try {
    const stageRes = await getStage(props.stageId);
    const stage = stageRes.data || (stageRes as any).data;
    maxMembers.value = Number(stage?.members || 1);
    const mode = stage?.stageMode;
    if (!mode || (mode !== 'AUDITION' && mode !== 'RANK')) {
      return;
    }
    stageMode.value = mode;
    stageStatus.value = stage?.status || '';
    let circles = 0;
    let quotas: number[] = [];
    try {
      const rc = JSON.parse(stage?.ruleConfig || '{}');
      circles = Math.max(1, Number(rc.circles) || 1);
      quotas = Array.isArray(rc.circleAdvanceCounts) ? rc.circleAdvanceCounts.map(Number) : [];
    } catch {
      // 忽略解析失败,不展示分圈信息
    }
    if (circles <= 1) {
      return;
    }
    circleConfigCount.value = circles;
    circleQuotaList.value = Array.from({ length: circles }, (_, i) => (i < quotas.length && quotas[i] >= 0 ? quotas[i] : null));
    // 非海选分圈(排名赛等)不按圈展示
    if (mode !== 'AUDITION') {
      return;
    }
    // 圈 = 真实 match:抽号页打开时先确保按配置建齐 ZONE 圈(空场也可),再拉取圈场次
    try {
      await ensureAuditionCircles(props.stageId);
    } catch (error) {
      console.warn('确保海选圈场次失败,按配置展示占位圈:', error);
    }
    // 未生成对阵时 matches 为空,顶部按配置圈数展示实时预估
    const matchRes = await listMatch({ stageId: props.stageId } as any);
    const matches = (matchRes.data || (matchRes as any).data || []) as any[];
    const ordered = [...matches].sort((a, b) => (Number(a.displayRow) || 0) - (Number(b.displayRow) || 0));
    const list: typeof circleList.value = [];
    const compMatchMap: Record<string, string | number> = {};
    let zoneCursor = 0;
    // 参赛方按赛段一次取回:此前是 for + await 逐圈串行请求
    let partsByMatch: Record<string, any[]> = {};
    try {
      partsByMatch = await listParticipantsByStage(props.stageId);
    } catch {
      partsByMatch = {};
    }
    for (let i = 0; i < ordered.length; i++) {
      const m = ordered[i];
      // 只展示圈场次:分区名恒为 ZONE-k;同分加赛场次复用原圈分区,不算独立的一圈
      if (!String(m.displayZone || '').startsWith('ZONE-') || isTiebreakerMatch(m)) {
        continue;
      }
      const zoneNo = String(m.displayZone).replace('ZONE-', '');
      const participants = partsByMatch[String(m.id)] || [];
      participants.forEach((p: any) => {
        if (p.competitorId != null) {
          compMatchMap[String(p.competitorId)] = m.id;
        }
      });
      list.push({
        matchId: m.id,
        name: circleLabel(zoneNo),
        count: participants.length,
        quota: quotas.length > zoneCursor && quotas[zoneCursor] >= 0 ? quotas[zoneCursor] : null
      });
      zoneCursor++;
    }
    circleList.value = list;
    competitorMatchMap.value = compMatchMap;
    // 编辑已签到选手:记录并默认选中其当前所在圈(仍可改点其他圈)
    if (editing.value && currentPlayer.value?.competitorId) {
      const actual = compMatchMap[String(currentPlayer.value.competitorId)];
      currentCircleMatchId.value = actual ?? null;
      if (actual != null && list.some((c) => String(c.matchId) === String(actual))) {
        selectedMatchId.value = actual;
      } else if (stageStatus.value === 'DRAFT') {
        // 已签到但尚无圈：编辑弹窗默认保持待分圈；点击任一真实圈即可顺便完成分圈。
        deferCircle.value = true;
      }
    }
  } catch (error) {
    console.warn('加载分圈信息失败:', error);
    circleList.value = [];
  }
};

// 把号码列表滚到指定号码(只滚动号码列表容器,不影响页面)
const scrollToSlot = async (number: number, smooth = false) => {
  await nextTick();
  const container = slotListRef.value;
  if (!container) return;
  const el = container.querySelector(`[data-slot-number="${number}"]`) as HTMLElement | null;
  if (!el) return;
  const targetTop =
    el.getBoundingClientRect().top - container.getBoundingClientRect().top + container.scrollTop - container.clientHeight / 2 + el.clientHeight / 2;
  const top = Math.max(0, targetTop);
  if (smooth) {
    container.scrollTo({ top, behavior: 'smooth' });
  } else {
    container.scrollTop = top;
  }
};

/** 滚动到第一个空闲号码(打开时定位到可选位置) */
const scrollToFirstFreeSlot = async () => {
  const firstFree = numberSlots.value.find((slot) => !slot.competitor);
  if (!firstFree) return;
  await scrollToSlot(firstFree.number);
};

/** 根据名单人数或预计人数重建号码列表；预计人数填写后，号码列表至少覆盖到该范围。 */
const rebuildNumberSlots = () => {
  const selectedNumber = selectedSlot.value?.number ?? null;
  const usedNumbers = competitors.value.map((c) => parseInt(c.number || '0')).filter((n) => !isNaN(n) && n > 0);
  const maxUsed = usedNumbers.length > 0 ? Math.max(...usedNumbers) : 0;
  const maxNumber = Math.max(20, playerCount.value + 20, randomNumberLimit.value + 20, maxUsed);

  const competitorMap = new Map<number, CompetitorVO>();
  competitors.value.forEach((c) => {
    const num = parseInt(c.number || '0');
    if (!isNaN(num) && num > 0) {
      competitorMap.set(num, c);
    }
  });

  numberSlots.value = [];
  for (let i = 1; i <= maxNumber; i++) {
    numberSlots.value.push({
      number: i,
      competitor: competitorMap.get(i) || null
    });
  }
  if (selectedNumber != null) {
    selectedSlot.value = numberSlots.value.find((slot) => slot.number === selectedNumber) ?? null;
  }
};

const adjustExpectedParticipantCount = (delta: number) => {
  if (delta < 0) {
    if (expectedParticipantCount.value == null) return;
    const next = expectedParticipantCount.value + delta;
    expectedParticipantCount.value = next > 0 ? next : null;
  } else {
    const base = expectedParticipantCount.value ?? Math.max(0, playerCount.value);
    expectedParticipantCount.value = Math.min(9999, base + delta);
  }
  persistExpectedParticipantCount(expectedParticipantCount.value);
  rebuildNumberSlots();
};

const readExpectedParticipantCount = (): number | null => {
  if (typeof window === 'undefined') return null;
  try {
    const raw = window.localStorage.getItem(expectedCountStorageKey.value);
    if (raw == null) return null;
    const parsed: unknown = JSON.parse(raw);
    return typeof parsed === 'number' && Number.isFinite(parsed) && parsed > 0 ? Math.min(9999, Math.floor(parsed)) : null;
  } catch (e) {
    console.warn('读取预计人数配置失败', e);
    return null;
  }
};

const persistExpectedParticipantCount = (value: number | null) => {
  if (typeof window === 'undefined') return;
  try {
    window.localStorage.setItem(expectedCountStorageKey.value, JSON.stringify(value));
  } catch (e) {
    console.warn('保存预计人数配置失败', e);
  }
};

const beginExpectedParticipantCountEdit = async () => {
  expectedCountDraft.value = expectedParticipantCount.value == null ? '' : String(expectedParticipantCount.value);
  expectedCountEditing.value = true;
  await nextTick();
  expectedCountInputRef.value?.focus();
  expectedCountInputRef.value?.select();
};

const commitExpectedParticipantCountEdit = () => {
  if (!expectedCountEditing.value) return;
  const raw = expectedCountDraft.value.trim();
  if (raw === '') {
    expectedParticipantCount.value = null;
    persistExpectedParticipantCount(null);
    rebuildNumberSlots();
  } else {
    const parsed = Number(raw);
    if (Number.isFinite(parsed)) {
      expectedParticipantCount.value = parsed > 0 ? Math.min(9999, Math.floor(parsed)) : null;
      persistExpectedParticipantCount(expectedParticipantCount.value);
      rebuildNumberSlots();
    }
  }
  expectedCountDraft.value = expectedParticipantCount.value == null ? '' : String(expectedParticipantCount.value);
  expectedCountEditing.value = false;
};

const cancelExpectedParticipantCountEdit = () => {
  expectedCountDraft.value = expectedParticipantCount.value == null ? '' : String(expectedParticipantCount.value);
  expectedCountEditing.value = false;
};

const loadCompetitors = async () => {
  loading.value = true;
  try {
    // 阵容列表人数:随机取号的上限、以及号码列表范围(人数+20)都以它为基准。
    // 只要人数就用分页 total —— 之前拉 pageSize=10000 把全部选手(连带 competitorVo)取回来数长度,
    // 人一多单是打开签到弹窗就要等好几秒。
    try {
      const pResp: any = await listPlayer({
        tournamentId: props.tournamentId,
        pageNum: 1,
        pageSize: 1
      } as any);
      const total = Number(pResp?.total);
      if (Number.isFinite(total) && total >= 0) {
        playerCount.value = total;
      } else {
        const players = pResp?.data ?? [];
        playerCount.value = Array.isArray(players) ? players.length : 0;
      }
    } catch (e) {
      console.warn('加载选手总数失败:', e);
      playerCount.value = 0;
    }
    const response = await listCompetitor({
      tournamentId: props.tournamentId,
      stageId: props.stageId,
      pageNum: 1,
      pageSize: 1000
    });
    competitors.value = response.data || [];

    rebuildNumberSlots();
    // 编辑模式:预选当前选手已占用的号码
    if (editing.value && currentPlayer.value?.competitorId) {
      const ownNumber = competitors.value.find((c) => String(c.id) === String(currentPlayer.value?.competitorId))?.number;
      const ownSlot = numberSlots.value.find((s) => String(s.number) === String(ownNumber));
      if (ownSlot) {
        selectedSlot.value = ownSlot;
      }
    }
  } catch (error) {
    console.error('加载参赛选手失败:', error);
    notifyError(error, '加载参赛选手失败');
  } finally {
    loading.value = false;
    scrollToFirstFreeSlot();
  }
};

const handleSelectSlot = (slot: { number: number; competitor: CompetitorVO | null }) => {
  if (
    editing.value &&
    slot.competitor &&
    currentPlayer.value?.competitorId &&
    String(slot.competitor.id) !== String(currentPlayer.value.competitorId)
  ) {
    ElMessage.warning('该号码已被其他参赛占用，请选择空闲号码');
    return;
  }
  if (!editing.value && slot.competitor) {
    if ((slot.competitor.playerList?.length || 0) >= maxMembers.value) {
      ElMessage.warning('该号码已满，请选择其他号码');
      return;
    }
    // 点击占用号码表示 JOIN 已有参赛单位，沿用该单位现有圈位。
    deferCircle.value = false;
    selectedMatchId.value = null;
    selectedZoneIndex.value = null;
  }
  selectedSlot.value = slot;
};

// 顶部圈栏点击指定目标圈:海选多圈一律手动选,点哪个圈就落哪个圈。
// 已生成真圈时记录场次ID;尚未生成时记录计划圈序号,提交签到后由后端补建圈并落圈。
const handleCircleChipClick = (c: { matchId: string | number | null }, ci: number) => {
  deferCircle.value = false;
  if (c.matchId != null) {
    selectedMatchId.value = c.matchId;
    selectedZoneIndex.value = null;
  } else {
    selectedMatchId.value = null;
    selectedZoneIndex.value = ci + 1;
  }
};

const handleDeferCircle = () => {
  if (!canChooseDeferCircle.value) return;
  selectedMatchId.value = null;
  selectedZoneIndex.value = null;
  deferCircle.value = true;
};

// 圈卡片选中态:高亮当前手动指定的圈
const isCircleChipActive = (ci: number) => ci === selectedCircleIndex.value;

// 当前生效的圈数:已生成对阵以实际场次数为准,否则按配置圈数
const effectiveCircleCount = computed(() => (circleList.value.length > 1 ? circleList.value.length : Math.max(1, circleConfigCount.value)));

// 是否已生成实际分圈场次
const hasRealCircles = computed(() => circleList.value.length > 1);

// 顶部圈栏:已生成对阵时展示实际圈(含人数/名额),否则按配置圈数展示占位圈
const circleBar = computed(() => {
  const total = hasRealCircles.value ? circleList.value.length : Math.max(1, circleConfigCount.value);
  const items: { key: string; matchId: string | number | null; name: string; count: number | null; quota: number | null }[] = [];
  for (let i = 0; i < total; i++) {
    const actual = hasRealCircles.value ? circleList.value[i] : null;
    items.push({
      key: actual ? String(actual.matchId) : `cfg-${i}`,
      matchId: actual ? actual.matchId : null,
      name: actual ? actual.name : circleLabel(i + 1),
      // 未生成真圈时人数未知(圈位一律手动指定,不再按号码预估)
      count: actual ? actual.count : null,
      quota: actual ? actual.quota : (circleQuotaList.value[i] ?? null)
    });
  }
  return items;
});

// 海选分圈时展示顶部圈栏(圈位一律手动指定)
const showCircleBar = computed(() => stageMode.value === 'AUDITION' && effectiveCircleCount.value > 1);

// 多圈草稿期允许暂不分圈；开赛后必须立即指定目标圈。编辑已分圈选手时不允许退回待分圈。
const canDeferCircle = computed(() => showCircleBar.value && stageStatus.value === 'DRAFT');
const canChooseDeferCircle = computed(() => canDeferCircle.value && (!editing.value || currentCircleMatchId.value == null));
const isDeferCircleActive = computed(() => canChooseDeferCircle.value && deferCircle.value);

// 是否已指定目标圈；待分圈也算本次签到已完成分圈决策。
const hasCircleSelection = computed(() => selectedMatchId.value != null || selectedZoneIndex.value != null || isDeferCircleActive.value);

// 已指定目标圈在圈栏中的下标(未指定时为 -1)
const selectedCircleIndex = computed(() => {
  if (selectedMatchId.value != null) {
    return circleBar.value.findIndex((c) => c.matchId != null && String(c.matchId) === String(selectedMatchId.value));
  }
  if (selectedZoneIndex.value != null) return selectedZoneIndex.value - 1;
  return -1;
});

// 当前目标圈名(未指定时为空)
const targetCircleName = computed(() => {
  const idx = selectedCircleIndex.value;
  return idx >= 0 && idx < circleBar.value.length ? circleBar.value[idx].name : '';
});

/**
 * 落圈参数:后端不再自行推导圈位,由前端显式传入。
 * 已生成圈场次时传 matchId;尚未生成时传计划圈序号 zoneIndex。
 * 海选多圈一律手动指定:未选圈时不带圈位(提交前会拦截)。
 */
const targetCirclePayload = (): { matchId?: string | number; zoneIndex?: number } => {
  // 排名赛不分圈:整段只有一场,由后端自动落到唯一场次,前端不传圈位
  if (stageMode.value === 'RANK') {
    return {};
  }
  // 海选单圈:唯一圈即第 1 圈,无需手动选择
  if (stageMode.value === 'AUDITION' && effectiveCircleCount.value <= 1) {
    const only = circleBar.value[0];
    return only?.matchId != null ? { matchId: only.matchId } : { zoneIndex: 1 };
  }
  // 多圈:一律用手动指定的圈
  if (selectedMatchId.value != null) return { matchId: selectedMatchId.value };
  if (selectedZoneIndex.value != null) return { zoneIndex: selectedZoneIndex.value };
  return {};
};

// 已选择摘要:补充目标圈信息
const selectedCircleLabel = computed(() => (selectedSlot.value ? targetCircleName.value : ''));
const selectedCircleDisplayLabel = computed(() => {
  if (!selectedSlot.value) return '';
  if (!editing.value && selectedSlot.value.competitor) return '沿用已有圈位';
  if (isDeferCircleActive.value) return '暂不分圈';
  return selectedCircleLabel.value;
});
const circleHint = computed(() => {
  if (stageStatus.value === 'GAMING') return '开赛后签到必须选择仍可落圈的普通圈';
  if (canChooseDeferCircle.value) return '可指定目标圈，也可暂不分圈，后续在阵容页手动或批量分配';
  return '圈位不再按号码自动分配，请点击上方圈位手动指定';
});

const handleRandomSelect = () => {
  const availableSlots = numberSlots.value.filter((slot) => !slot.competitor);
  if (availableSlots.length === 0) {
    ElMessage.warning('没有可用的空闲号码');
    return;
  }
  let candidates: typeof availableSlots;
  const withinLimit = availableSlots.filter((slot) => slot.number <= randomNumberLimit.value);
  if (randomNearbyOnly.value) {
    // 默认「就近」:号码列表已按号升序,取最小的 10 个空号随机,号码更连续(空号不足 10 个就全用)
    const preferred = withinLimit.length > 0 ? withinLimit : availableSlots;
    candidates = preferred.slice(0, 10);
  } else {
    // 不勾选:在有效取号上限内随机；上限优先取预计人数，未设置时取名单人数。
    candidates = withinLimit.length > 0 ? withinLimit : availableSlots;
  }
  const picked = candidates[Math.floor(Math.random() * candidates.length)];
  selectedSlot.value = picked;
  // 随机到的号码可能在列表可视区外:自动平滑滚到它,现场一眼能看到抽中的号
  scrollToSlot(picked.number, true);
  ElMessage.success(`已随机抽取号码 ${picked.number}`);
};

const startEdit = () => {
  editPlayerName.value = playerName.value;
  editPlayerAvatar.value = playerAvatar.value;
  isEditing.value = true;
};

const cancelEdit = () => {
  isEditing.value = false;
};

const confirmEdit = async () => {
  if (mattingRef.value?.hasProcessedImg) {
    const uploadedUrl = await mattingRef.value.exportImage();
    if (uploadedUrl) {
      editPlayerAvatar.value = uploadedUrl;
    }
  }
  playerName.value = editPlayerName.value.trim() || playerName.value;
  playerAvatar.value = editPlayerAvatar.value;
  isEditing.value = false;
};

const handleSubmit = async () => {
  if (!selectedSlot.value) {
    ElMessage.warning('请选择参赛号码');
    return;
  }

  if (!currentPlayer.value) {
    ElMessage.warning('选手信息不存在');
    return;
  }

  if (!playerName.value.trim()) {
    ElMessage.warning('请输入选手名称');
    return;
  }

  const joining = !editing.value && !!selectedSlot.value.competitor;
  // 多圈海选新建时必须明确立即分圈或暂不分圈；JOIN 沿用已有参赛单位，不重新分圈。
  if (!editing.value && !joining && showCircleBar.value && !hasCircleSelection.value) {
    ElMessage.warning(canChooseDeferCircle.value ? '请选择目标圈或暂不分圈' : '请选择该选手落圈');
    return;
  }

  submitting.value = true;
  try {
    if (editing.value) {
      // 号码/圈均未变化时不再传 matchId,避免无意义地把本人从原圈移除再挂回
      const ownNumber = competitors.value.find((c) => String(c.id) === String(currentPlayer.value?.competitorId))?.number;
      const numberChanged = ownNumber != null && String(selectedSlot.value.number) !== String(ownNumber);
      const target = targetCirclePayload();
      // 目标圈与本人当前所在圈一致时不传,避免无意义地把本人从原圈移除再挂回
      const circleUnchanged =
        !numberChanged &&
        target.matchId != null &&
        currentCircleMatchId.value != null &&
        String(target.matchId) === String(currentCircleMatchId.value);
      await editCheckIn({
        playerId: currentPlayer.value.id,
        competitorNumber: String(selectedSlot.value.number),
        matchId: circleUnchanged ? undefined : target.matchId,
        name: playerName.value.trim(),
        avatar: playerAvatar.value
      });
      ElMessage.success('签到结果已更新');
    } else {
      const payload: Parameters<typeof checkInPlayer>[0] = {
        playerId: currentPlayer.value.id,
        checkInType: selectedSlot.value.competitor ? 'JOIN' : 'CREATE',
        competitorNumber: String(selectedSlot.value.number),
        competitorId: selectedSlot.value.competitor?.id,
        name: playerName.value.trim(),
        avatar: playerAvatar.value
      };
      if (!joining) {
        // 落圈由前端决定并显式传给后端；暂不分圈使用独立标志，避免漏传参数产生歧义。
        Object.assign(payload, targetCirclePayload());
        if (isDeferCircleActive.value) {
          payload.deferCircle = true;
        }
      }
      await checkInPlayer(payload);
      ElMessage.success('签到成功');
    }
    emit('success');
    handleClose();
  } catch (error) {
    console.error('签到失败:', error);
    notifyError(error, '签到失败');
  } finally {
    submitting.value = false;
  }
};

// 解除签到:回到未签到状态(已有打分记录时后端会拦截)
const handleCancelCheckIn = async () => {
  if (!currentPlayer.value) return;
  try {
    await ElMessageBox.confirm(
      `确认解除「${currentPlayer.value.name || '该选手'}」的签到？解除后选手回到未签到状态，可重新选择号码签到。`,
      '解除签到',
      {
        type: 'warning',
        confirmButtonText: '确认解除',
        cancelButtonText: '取消'
      }
    );
  } catch {
    return;
  }
  submitting.value = true;
  try {
    await cancelCheckIn(currentPlayer.value.id);
    ElMessage.success('已解除签到');
    emit('success');
    handleClose();
  } catch (error) {
    console.error('解除签到失败:', error);
    notifyError(error, '解除签到失败');
  } finally {
    submitting.value = false;
  }
};

const open = (player?: PlayerVO | null) => {
  currentPlayer.value = player ?? props.player ?? null;
  editing.value = !!currentPlayer.value?.competitorId;
  expectedCountEditing.value = false;
  expectedParticipantCount.value = readExpectedParticipantCount();
  expectedCountDraft.value = expectedParticipantCount.value == null ? '' : String(expectedParticipantCount.value);
  randomSettingsExpanded.value = false;
  selectedSlot.value = null;
  deferCircle.value = false;
  stageStatus.value = '';
  currentCircleMatchId.value = null;
  playerName.value = currentPlayer.value?.name || '';
  playerAvatar.value = currentPlayer.value?.avatar || '';
  isEditing.value = false;
  visible.value = true;
  loadCompetitors();
  loadCircleInfo();
};

const handleClose = () => {
  selectedSlot.value = null;
  isEditing.value = false;
  visible.value = false;
};

defineExpose({
  open
});
</script>

<style scoped>
.scrollbar-hide {
  -ms-overflow-style: none;
  scrollbar-width: none;
}

.scrollbar-hide::-webkit-scrollbar {
  display: none;
}
</style>

<template>
  <div class="w-full h-full">
    <!-- 查看模式:按 Redis 推送目标展示「指标行 × 裁判列」评分矩阵,不预先绑定实体 -->
    <div v-if="mode !== 'edit'" ref="viewRef" class="w-full h-full">
      <div v-if="!target" class="w-full h-full flex items-center justify-center">
        <span class="text-white/25 font-medium tracking-wider" :style="fz(14)">暂无推送</span>
      </div>
      <div v-else class="w-full h-full relative flex flex-col overflow-hidden pt-[1%] pb-[1.5%]">
        <!-- 选手展示区:头像位置/大小可调;评分矩阵固定在底部,不再撑满整个控件 -->
        <div class="relative flex-1 min-h-0 w-full">
          <div class="absolute flex w-full flex-col items-center" :style="playerAnchorStyle">
            <div v-if="showAvatar" class="flex items-center justify-center overflow-hidden flex-none" :style="avatarBoxStyle">
              <img v-if="avatar && !avatarBroken" :src="avatar" class="w-full h-full object-contain" @error="onImgError" />
              <span v-else class="text-white/35 font-black select-none" :style="fz(42)">
                {{ (competitorName || '?').slice(0, 1) }}
              </span>
            </div>
            <div class="flex items-baseline justify-center gap-3 min-w-0 max-w-full mt-[1%]">
              <span v-if="competitorNumber" class="font-mono text-amber-400/90 flex-none" :style="fz(16)"> #{{ competitorNumber }} </span>
              <span v-if="showPlayerName" class="font-bold text-white drop-shadow truncate min-w-0" :style="fz(28)" :title="competitorName">
                {{ competitorName || '待定' }}
              </span>
            </div>
            <div class="flex items-baseline justify-center gap-2 mt-1">
              <span class="text-white/50" :style="fz(13)">总分</span>
              <span class="font-black font-mono tabular-nums text-amber-300 drop-shadow" :style="fz(26)">
                {{ fmtScore(totalScore) }}
              </span>
            </div>
          </div>
        </div>

        <!-- 评分矩阵:一行一个维度,一列一个评委;未打分时用格子占位 -->
        <div class="relative z-20 w-[96%] self-center flex-none max-h-[58%] rounded-lg bg-black/60 border border-white/10 backdrop-blur px-2 py-1 overflow-auto">
          <table v-if="matrixRows.length" class="w-full border-collapse table-fixed">
            <colgroup>
              <col style="width: 22%" />
              <col v-for="ref in displayReferees" :key="'col-' + ref.key" />
              <col style="width: 13%" />
            </colgroup>
            <thead>
              <tr class="text-white/50">
                <th class="py-1 pr-2 text-left font-bold whitespace-nowrap" :style="fz(13)">维度</th>
                <th
                  v-for="ref in displayReferees"
                  :key="'h-' + ref.key"
                  class="py-1 px-2 text-center font-bold truncate"
                  :style="fz(13)"
                  :title="ref.name"
                >
                  {{ ref.name }}
                </th>
                <th class="py-1 pl-2 text-right font-bold whitespace-nowrap" :style="fz(13)">合计</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="row in matrixRows" :key="row.key" class="border-t border-white/10">
                <td class="py-1 pr-2 text-white/80 font-bold truncate" :style="fz(14)" :title="row.name">{{ row.name }}</td>
                <td
                  v-for="ref in displayReferees"
                  :key="row.key + '-' + ref.key"
                  class="py-1 px-2 text-center font-mono tabular-nums text-white"
                  :style="fz(16)"
                >
                  <span
                    v-if="row.scored[ref.key] && row.scores[ref.key] == null"
                    class="inline-flex items-center justify-center text-green-400 font-black leading-none"
                    title="裁判已打分"
                    >✓</span
                  >
                  <template v-else-if="row.scores[ref.key] != null">{{ fmtScore(row.scores[ref.key]) }}</template>
                  <span v-else class="score-placeholder" title="等待评分"></span>
                </td>
                <td class="py-1 pl-2 text-right font-mono tabular-nums font-black" :style="fz(16)">
                  <span v-if="row.total != null" class="text-amber-300">{{ fmtScore(row.total) }}</span>
                  <span v-else class="score-placeholder ml-auto" title="等待评分"></span>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
      </div>
    </div>

    <!-- 编辑模式:只提供显示选项,不绑定场次/选手 -->
    <div v-else class="space-y-4 px-2 py-4">
      <section>
        <span class="section-title">评分详情属性</span>
        <div class="p-3 rounded-lg bg-neutral-800/60 border border-neutral-700 mb-3">
          <p class="text-[10px] text-neutral-400 leading-relaxed">
            本组件不预先绑定场次或选手。导播台点击选手后,选择要推送到的组件即可;推送标记只存在现场缓存里,不写入组件配置。
          </p>
          <p v-if="widgetId" class="text-[10px] text-neutral-500 mt-2 font-mono break-all">组件 ID：{{ widgetId }}</p>
        </div>
        <CheckboxGroup
          label="显示选项"
          :model-value="{ showAvatar, showPlayerName, roundAvatar: roundAvatarEnabled }"
          :options="[
            { key: 'showAvatar', label: '显示头像' },
            { key: 'showPlayerName', label: '显示选手名' },
            { key: 'roundAvatar', label: '圆形遮罩' }
          ]"
          @update:item="handleOptionUpdate"
        />
        <div class="mt-3">
          <label class="block text-[10px] font-bold text-neutral-500 uppercase tracking-wider mb-1">头像大小</label>
          <div class="flex min-w-0 items-center gap-2.5">
            <input
              type="range"
              min="10"
              max="90"
              step="1"
              :value="avatarSizePercent"
              class="min-w-0 flex-1 accent-amber-500"
              @change="$emit('update:avatarSize', Number(($event.target as HTMLInputElement).value))"
            />
            <span class="text-xs text-neutral-400 font-mono w-14 text-right flex-none">{{ avatarSizePercent }}%</span>
          </div>
        </div>
        <div class="mt-3">
          <label class="block text-[10px] font-bold text-neutral-500 uppercase tracking-wider mb-1">头像水平位置</label>
          <div class="flex min-w-0 items-center gap-2.5">
            <input
              type="range"
              min="0"
              max="100"
              step="1"
              :value="avatarXPercent"
              class="min-w-0 flex-1 accent-amber-500"
              @change="$emit('update:avatarX', Number(($event.target as HTMLInputElement).value))"
            />
            <span class="text-xs text-neutral-400 font-mono w-14 text-right flex-none">{{ avatarXPercent }}%</span>
          </div>
        </div>
        <div class="mt-3">
          <label class="block text-[10px] font-bold text-neutral-500 uppercase tracking-wider mb-1">头像垂直位置</label>
          <div class="flex min-w-0 items-center gap-2.5">
            <input
              type="range"
              min="0"
              max="100"
              step="1"
              :value="avatarYPercent"
              class="min-w-0 flex-1 accent-amber-500"
              @change="$emit('update:avatarY', Number(($event.target as HTMLInputElement).value))"
            />
            <span class="text-xs text-neutral-400 font-mono w-14 text-right flex-none">{{ avatarYPercent }}%</span>
          </div>
        </div>
      </section>
    </div>
  </div>
</template>

<script setup lang="ts">
import { ref, computed, watch, onMounted, onUnmounted, nextTick } from 'vue';
import { useRoute } from 'vue-router';
import CheckboxGroup from './common/CheckboxGroup.vue';
import { getWidgetScoreDetail, getMatch, listCompetitor, listPlayer } from '@/api/game/screen';
import { subscribeTournamentEvents, unsubscribeTournamentEvents } from '@/utils/tournamentEventSse';

const props = defineProps<{
  mode?: 'view' | 'edit';
  tournamentId?: string | number | null;
  /** 场景里本组件自己的 ID,用来读取 Redis 推送目标;不绑定任何场次/选手 */
  widgetId?: string | number | null;
  /** 是否显示选手姓名,默认显示 */
  showPlayerName?: boolean;
  /** 是否展示头像,默认展示 */
  showAvatar?: boolean;
  /** 是否使用圆形遮罩,默认开启 */
  roundAvatar?: boolean;
  /** 头像宽度占组件宽度的百分比,默认 22 */
  avatarSize?: number;
  /** 头像大小单位;旧场景没有该字段且保存的是 px,新配置写 percent */
  avatarSizeUnit?: string;
  /** 头像水平位置(占组件宽度的百分比,50 为水平居中),默认 50 */
  avatarX?: number;
  /** 头像垂直位置(占选手展示区高度的百分比),默认 34 */
  avatarY?: number;
}>();

const emit = defineEmits<{
  'update:showPlayerName': [v: boolean];
  'update:showAvatar': [v: boolean];
  'update:roundAvatar': [v: boolean];
  'update:avatarSize': [v: number];
  'update:avatarX': [v: number];
  'update:avatarY': [v: number];
}>();

const route = useRoute();
const qid = (v: unknown) => (typeof v === 'string' || typeof v === 'number' ? v : null);
const tournamentId = computed(() => props.tournamentId ?? qid(route.query.id) ?? qid(route.query.tournamentId) ?? null);

const showPlayerName = computed(() => props.showPlayerName !== false);
const showAvatar = computed(() => props.showAvatar !== false);
const roundAvatarEnabled = computed(() => props.roundAvatar !== false);
const clampNumber = (value: unknown, fallback: number, min: number, max: number) => {
  if (value == null || value === '') return fallback;
  const n = Number(value);
  return Number.isFinite(n) ? Math.min(max, Math.max(min, n)) : fallback;
};
/** 兼容旧场景保存的 px 值:按默认 800px 组件宽度换算成百分比 */
const avatarSizePercent = computed(() => {
  const raw = clampNumber(props.avatarSize, 22, 1, 100000);
  const percent = props.avatarSizeUnit === 'percent' ? raw : raw > 60 ? raw / 8 : raw;
  return Math.round(Math.min(90, Math.max(10, percent)));
});
const avatarXPercent = computed(() => clampNumber(props.avatarX, 50, 0, 100));
const avatarYPercent = computed(() => clampNumber(props.avatarY, 34, 0, 100));

const handleOptionUpdate = (key: string, value: boolean) => {
  if (key === 'showPlayerName') emit('update:showPlayerName', value);
  if (key === 'showAvatar') emit('update:showAvatar', value);
  if (key === 'roundAvatar') emit('update:roundAvatar', value);
};

type Target = { matchId: string | number; competitorId: string | number };
type RefCol = { key: string; name: string };
type MatrixRow = { key: string; name: string; scores: Record<string, number | null>; scored: Record<string, boolean>; total: number | null };

const target = ref<Target | null>(null);
const competitorName = ref('');
const competitorNumber = ref('');
const totalScore = ref<number | null>(null);
const avatar = ref('');
const referees = ref<RefCol[]>([]);
const matrixRows = ref<MatrixRow[]>([]);
const avatarBroken = ref(false);
const displayReferees = computed<RefCol[]>(() => (referees.value.length ? referees.value : [{ key: '__pending_referee__', name: '待分配评委' }]));

const fmtScore = (v: any): string => {
  if (v == null || v === '') return '—';
  const n = Number(v);
  return Number.isNaN(n) ? '—' : n.toFixed(2);
};

const onImgError = () => {
  avatarBroken.value = true;
};

const viewRef = ref<HTMLElement | null>(null);
const scale = ref(1);
/** 组件布局宽度(px):头像百分比始终相对组件宽度计算 */
const viewWidth = ref(800);
const fz = (base: number) => ({
  fontSize: `${Math.round(base * scale.value)}px`,
  lineHeight: `${Math.round(base * scale.value * 1.25)}px`
});

const avatarBoxStyle = computed(() => ({
  width: `${Math.round((viewWidth.value * avatarSizePercent.value) / 100)}px`,
  height: `${Math.round((viewWidth.value * avatarSizePercent.value) / 100)}px`,
  borderRadius: roundAvatarEnabled.value ? '50%' : '0'
}));
const playerAnchorStyle = computed(() => ({
  left: `${avatarXPercent.value}%`,
  top: `${avatarYPercent.value}%`,
  transform: 'translate(-50%, -50%)'
}));

watch(avatar, () => {
  avatarBroken.value = false;
});

const resetView = () => {
  target.value = null;
  competitorName.value = '';
  competitorNumber.value = '';
  totalScore.value = null;
  avatar.value = '';
  referees.value = [];
  matrixRows.value = [];
};

const refKey = (rs: any): string => {
  if (rs?.refereeId != null && rs.refereeId !== '') return String(rs.refereeId);
  if (rs?.refereeName) return 'n:' + String(rs.refereeName);
  return '';
};

const collectReferees = (row: any, dims: any[]): RefCol[] => {
  const seen = new Map<string, string>();
  const take = (list: any[] | undefined) => {
    (list || []).forEach((rs) => {
      const k = refKey(rs);
      if (!k || seen.has(k)) return;
      seen.set(k, rs.refereeName || '裁判');
    });
  };
  take(row?.refereeScores);
  dims.forEach((d) => take(d?.refereeScores));
  return Array.from(seen, ([key, name]) => ({ key, name }));
};

const buildMatrix = (row: any) => {
  const dims = Array.isArray(row?.dimensions) ? row.dimensions.filter((d: any) => d && (d.key != null || d.name)) : [];
  const cols = collectReferees(row, dims);
  referees.value = cols;

  if (dims.length) {
    matrixRows.value = dims.map((d: any) => {
      const scores: Record<string, number | null> = {};
      const scored: Record<string, boolean> = {};
      const sum: number | null = d.score != null && d.score !== '' && Number.isFinite(Number(d.score)) ? Number(d.score) : null;
      (d.refereeScores || []).forEach((rs: any) => {
        const k = refKey(rs);
        if (!k) return;
        const v = rs.score == null || rs.score === '' ? null : Number(rs.score);
        scores[k] = v != null && Number.isFinite(v) ? v : null;
        scored[k] = rs.scored === true || scores[k] != null;
      });
      return {
        key: String(d.key ?? d.name ?? 'dim'),
        name: d.name || d.key || '指标',
        scores,
        scored,
        total: sum
      };
    });
    return;
  }

  // 海选等单分制:没有维度时用一行「得分」,各列是各裁判的分
  const scores: Record<string, number | null> = {};
  const scored: Record<string, boolean> = {};
  let rawSum: number | null = null;
  (row?.refereeScores || []).forEach((rs: any) => {
    const k = refKey(rs);
    if (!k) return;
    const v = rs.score == null || rs.score === '' ? null : Number(rs.score);
    scores[k] = v != null && Number.isFinite(v) ? v : null;
    scored[k] = rs.scored === true || scores[k] != null;
    if (scores[k] != null) rawSum = (rawSum ?? 0) + (scores[k] as number);
  });
  matrixRows.value = [
    {
      key: 'score',
      name: '得分',
      scores,
      scored,
      total: row?.score != null && row.score !== '' && Number.isFinite(Number(row.score)) ? Number(row.score) : rawSum
    }
  ];
};

let loadSeq = 0;
const load = async () => {
  if (props.mode === 'edit') return;
  const wid = props.widgetId;
  if (wid == null || wid === '') {
    resetView();
    return;
  }
  const seq = ++loadSeq;
  try {
    const tr: any = await getWidgetScoreDetail(wid);
    if (seq !== loadSeq) return;
    const t = tr?.data ?? tr ?? null;
    const matchId = t?.matchId;
    const competitorId = t?.competitorId;
    if (matchId == null || matchId === '' || competitorId == null || competitorId === '') {
      resetView();
      return;
    }
    target.value = { matchId, competitorId };

    const tid = tournamentId.value;
    const [mr, cr, plr] = await Promise.all([
      getMatch(matchId),
      tid != null ? listCompetitor({ tournamentId: tid, pageNum: 1, pageSize: 999 } as any).catch(() => null) : Promise.resolve(null),
      tid != null ? listPlayer({ tournamentId: tid, pageNum: 1, pageSize: 999 } as any).catch(() => null) : Promise.resolve(null)
    ]);
    if (seq !== loadSeq) return;
    const match: any = (mr as any)?.data ?? mr ?? null;
    const row = (match?.roundScores || []).find((r: any) => String(r.competitorId) === String(competitorId));
    competitorName.value = row?.competitorName || '';
    competitorNumber.value = row?.competitorNumber || '';
    totalScore.value = row?.score != null && row.score !== '' && Number.isFinite(Number(row.score)) ? Number(row.score) : null;
    buildMatrix(row || {});

    const unpack = (resp: any): any[] => {
      const list = resp?.data?.data || resp?.data || resp?.rows || [];
      return Array.isArray(list) ? list : [];
    };
    const hit = unpack(cr).find((c: any) => String(c.id) === String(competitorId));
    const player = unpack(plr).find((p: any) => String(p.competitorId) === String(competitorId));
    avatar.value = player?.avatar || hit?.avatar || hit?.playerList?.[0]?.avatar || '';
    if (!competitorName.value) competitorName.value = hit?.name || '';
    if (!competitorNumber.value) competitorNumber.value = hit?.number || '';
  } catch (e) {
    if (seq !== loadSeq) return;
    console.error('加载评分详情失败:', e);
    resetView();
  }
};

const handleTournamentEvent = () => {
  load();
};

const applyScale = () => {
  const el = viewRef.value;
  if (!el) return;
  viewWidth.value = el.clientWidth || 800;
  const s = Math.min(el.clientWidth / 800, el.clientHeight / 400);
  scale.value = Math.max(0.55, Math.min(2.4, s || 1));
};

let resizeObserver: ResizeObserver | null = null;
const startObserve = () => {
  nextTick(() => {
    resizeObserver?.disconnect();
    if (!viewRef.value) return;
    resizeObserver = new ResizeObserver(() => applyScale());
    resizeObserver.observe(viewRef.value);
    applyScale();
  });
};

onMounted(() => {
  startObserve();
  load();
  const tid = tournamentId.value;
  if (tid != null) subscribeTournamentEvents(tid, handleTournamentEvent);
});

onUnmounted(() => {
  const tid = tournamentId.value;
  if (tid != null) unsubscribeTournamentEvents(tid, handleTournamentEvent);
  resizeObserver?.disconnect();
});

watch(
  () => [props.widgetId, props.mode, tournamentId.value] as const,
  (curr, prev) => {
    if (curr[2] !== prev?.[2]) {
      if (prev?.[2] != null) unsubscribeTournamentEvents(prev[2], handleTournamentEvent);
      if (curr[2] != null) subscribeTournamentEvents(curr[2], handleTournamentEvent);
    }
    if (curr[1] !== 'edit') {
      startObserve();
    }
    load();
  }
);
</script>

<style scoped>
.score-placeholder {
  display: block;
  width: 64%;
  min-width: 14px;
  max-width: 42px;
  height: 0.7em;
  min-height: 8px;
  margin: 0 auto;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.08);
  box-shadow: inset 0 0 0 1px rgba(255, 255, 255, 0.05);
}
</style>

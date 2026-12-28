<template>
  <div class="w-full h-full">
    <!-- 查看模式:自动匹配当前进行中(GAMING)场次,否则透明 -->
    <div v-if="mode !== 'edit'" class="w-full h-full">
      <Transition name="fade" @after-leave="onCelebrationFadeDone">
        <div
          v-if="match"
          :key="match?.id"
          class="w-full h-full relative bg-cover bg-center flex items-center justify-between px-[2%]"
          :style="rootStyle"
        >
          <!-- 顶部信息:赛段 · 场次 · 轮次 -->
          <div class="absolute top-[4%] left-0 right-0 flex items-center justify-center gap-2 text-white/90">
            <span class="text-[clamp(9px,1.2vw,18px)] font-bold tracking-wider text-amber-400/90">{{ stageName || '当前场次' }}</span>
            <span class="opacity-50">·</span>
            <span class="text-[clamp(9px,1.2vw,18px)] font-bold">{{ match.name }}</span>
            <span v-if="roundSeq" class="text-[clamp(8px,1vw,14px)] text-white/60 font-mono">R{{ roundSeq }}</span>
          </div>

          <!-- 左方 -->
          <div
            class="player-col relative flex flex-col items-center gap-2 flex-1 min-w-0 h-full justify-center"
            :class="{ celebrating: celebration.active }"
            :style="playerClass('LEFT')"
          >
            <!-- 照片区域固定正方形:背景色铺满,人像 object-contain 居中内嵌;50% 圆角裁成圆形 -->
            <div v-if="leftMembers.length > 1" class="team-space" :style="{ height: avatarBoxStyle.height }">
              <div class="team-ring">
                <div v-for="(p, i) in leftMembers" :key="p.playerId" class="team-person"
                  :data-player="p.playerId" :style="ringSeat(i, leftMembers.length)">
                  <div class="team-photo" :style="{ ...avatarBoxStyle, height: '100%' }">
                    <span v-if="showPlayerNameEnabled && !p.avatar">{{ p.name?.slice(0, 1) }}</span>
                    <img v-if="p.avatar" :src="p.avatar" @error="onImgError" />
                  </div>
                  <strong v-if="showPlayerNameEnabled" :style="nameBgStyle('LEFT')" :class="leftLead ? 'text-amber-300' : 'text-white'">
                    {{ p.name }}
                  </strong>
                </div>
              </div>
            </div>
            <div v-else class="aspect-square max-w-full flex items-center justify-center overflow-hidden"
              :data-player="leftMembers[0]?.playerId" :style="avatarBoxStyle">
              <img v-if="leftAvatar" :src="leftAvatar" class="w-full h-full object-contain" @error="onImgError" />
            </div>
            <span
              v-if="showPlayerNameEnabled && leftMembers.length <= 1"
              class="absolute left-1/2 -translate-x-1/2 bottom-[22%] z-20 font-bold text-[clamp(36px,6vw,90px)] drop-shadow text-center truncate max-w-full px-3 py-1 rounded-xl"
              :class="leftLead ? 'text-amber-300' : 'text-white'"
              :style="nameBgStyle('LEFT')"
              :title="leftName"
              >{{ leftName }}</span
            >
            <span
              v-if="leftOutcome"
              class="absolute left-1/2 -translate-x-1/2 bottom-[10%] z-20 text-[clamp(8px,1vw,14px)] font-bold"
              :class="leftLead ? 'text-green-400' : 'text-white/60'"
            >
              {{ outcomeText(leftOutcome) }}
            </span>
          </div>

          <!-- 中间:最终结果(不再显示 -:- 比分占位) -->
          <div v-if="finalVerdict" class="flex flex-col items-center px-4">
            <div class="px-4 py-1 rounded-full border font-bold text-[clamp(10px,1.3vw,18px)]" :class="finalVerdictClass">
              {{ finalVerdict }}
            </div>
          </div>

          <!-- 右方 -->
          <div
            class="player-col relative flex flex-col items-center gap-2 flex-1 min-w-0 h-full justify-center"
            :class="{ celebrating: celebration.active }"
            :style="playerClass('RIGHT')"
          >
            <!-- 照片区域固定正方形:背景色铺满,人像 object-contain 居中内嵌;50% 圆角裁成圆形 -->
            <div v-if="rightMembers.length > 1" class="team-space" :style="{ height: avatarBoxStyle.height }">
              <div class="team-ring">
                <div v-for="(p, i) in rightMembers" :key="p.playerId" class="team-person"
                  :data-player="p.playerId" :style="ringSeat(i, rightMembers.length)">
                  <div class="team-photo" :style="{ ...avatarBoxStyle, height: '100%' }">
                    <span v-if="showPlayerNameEnabled && !p.avatar">{{ p.name?.slice(0, 1) }}</span>
                    <img v-if="p.avatar" :src="p.avatar" @error="onImgError" />
                  </div>
                  <strong v-if="showPlayerNameEnabled" :style="nameBgStyle('RIGHT')" :class="rightLead ? 'text-amber-300' : 'text-white'">
                    {{ p.name }}
                  </strong>
                </div>
              </div>
            </div>
            <div v-else class="aspect-square max-w-full flex items-center justify-center overflow-hidden"
              :data-player="rightMembers[0]?.playerId" :style="avatarBoxStyle">
              <img v-if="rightAvatar" :src="rightAvatar" class="w-full h-full object-contain" @error="onImgError" />
            </div>
            <span
              v-if="showPlayerNameEnabled && rightMembers.length <= 1"
              class="absolute left-1/2 -translate-x-1/2 bottom-[22%] z-20 font-bold text-[clamp(36px,6vw,90px)] drop-shadow text-center truncate max-w-full px-3 py-1 rounded-xl"
              :class="rightLead ? 'text-amber-300' : 'text-white'"
              :style="nameBgStyle('RIGHT')"
              :title="rightName"
              >{{ rightName }}</span
            >
            <span
              v-if="rightOutcome"
              class="absolute left-1/2 -translate-x-1/2 bottom-[10%] z-20 text-[clamp(8px,1vw,14px)] font-bold"
              :class="rightLead ? 'text-green-400' : 'text-white/60'"
            >
              {{ outcomeText(rightOutcome) }}
            </span>
          </div>

          <!-- 底部:裁判判罚(每个裁判红/蓝/平/未判)+ 各轮判罚明细 -->
          <div
            v-if="votePanelVisible"
            class="absolute bottom-[2.5%] left-1/2 -translate-x-1/2 w-[94%] max-w-[1700px] flex flex-col items-center gap-1.5"
          >
            <!-- 胜场汇总:BO3/BO5 显示局分;BO1 显示轮次胜场 -->
            <div
              v-if="(matchDetail && (matchDetail.bestOf || 1) > 1) || roundWins.left + roundWins.right > 0"
              class="px-4 py-1 rounded-full bg-black/60 border border-white/10 backdrop-blur text-[clamp(8px,0.9vw,13px)] font-bold"
            >
              <template v-if="matchDetail && (matchDetail.bestOf || 1) > 1">
                <span class="text-neutral-300">BO{{ matchDetail.bestOf }} · 第{{ matchDetail.currentGame || 1 }}ROUND</span>
                <template v-if="!manualPending">
                  <span class="text-white/40 mx-2">·</span>
                  <span :class="sideColorClass('LEFT')">{{ sideLabel('LEFT') }} {{ matchDetail.seriesLeftWins || 0 }}</span>
                  <span class="text-white/40 mx-2">·</span>
                  <span :class="sideColorClass('RIGHT')">{{ sideLabel('RIGHT') }} {{ matchDetail.seriesRightWins || 0 }}</span>
                </template>
                <template v-else>
                  <span class="text-white/40 mx-2">·</span>
                  <span class="text-white/50">等待公布</span>
                </template>
              </template>
              <template v-else>
                <template v-if="!manualPending">
                  <span :class="sideColorClass('LEFT')">{{ sideLabel('LEFT') }} {{ roundWins.left }} 胜</span>
                  <span class="text-white/40 mx-2">·</span>
                  <span :class="sideColorClass('RIGHT')">{{ sideLabel('RIGHT') }} {{ roundWins.right }} 胜</span>
                  <template v-if="roundWins.draw > 0">
                    <span class="text-white/40 mx-2">·</span>
                    <span class="text-neutral-400">平 {{ roundWins.draw }} 轮</span>
                  </template>
                </template>
                <span v-else class="text-white/50">等待公布</span>
              </template>
            </div>
            <!-- 判罚矩阵:每轮一行,每个裁判一列;实时公布显示红/蓝/平色块,手动公布未公布前显示 √ -->
            <div class="w-full rounded-xl bg-black/60 border border-white/10 backdrop-blur px-3 py-1.5 overflow-x-auto">
              <table class="w-full border-collapse table-fixed">
                <colgroup>
                  <col style="width: 22%" />
                  <col v-for="ref in voteReferees" :key="'col-' + String(ref.refereeId ?? ref.refereeName)" />
                  <col style="width: 28%" />
                </colgroup>
                <thead>
                  <tr class="text-[clamp(9px,1vw,15px)] text-white/50">
                    <th class="py-1 pr-2 text-left font-bold whitespace-nowrap">轮次</th>
                    <th
                      v-for="ref in voteReferees"
                      :key="'vh-' + String(ref.refereeId ?? ref.refereeName)"
                      class="py-1 px-2 text-center font-bold whitespace-nowrap"
                    >
                      {{ ref.refereeName || '裁判' }}
                    </th>
                    <th class="py-1 pl-2 text-right font-bold whitespace-nowrap">结果</th>
                  </tr>
                </thead>
                <tbody>
                  <tr v-for="(r, ri) in voteRounds" :key="r.roundId ?? ri" class="border-t border-white/10" style="height: clamp(22px, 2.4vw, 36px)">
                    <td class="py-1 pr-2 whitespace-nowrap">
                      <span class="text-[clamp(9px,1vw,15px)] font-bold" :class="r.status === 'SETTLED' ? 'text-white/60' : 'text-amber-400'">
                        R{{ r.roundSequence }} · {{ roundStatusText(r) }}
                      </span>
                    </td>
                    <td
                      v-for="ref in voteReferees"
                      :key="'vc-' + String(r.roundId ?? ri) + '-' + String(ref.refereeId ?? ref.refereeName)"
                      class="py-1 px-2 text-center align-middle"
                    >
                      <!-- 手动公布:只显示裁判是否已判,不提前露出红蓝结果 -->
                      <template v-if="manualPending">
                        <span
                          v-if="hasJudged(r, ref)"
                          class="inline-flex items-center justify-center rounded-[2px] text-green-400 font-black leading-none text-[clamp(10px,1.3vw,20px)]"
                          :style="voteBlockStyle"
                          title="裁判已判"
                          >✓</span
                        >
                        <div
                          v-else
                          class="inline-block rounded-[2px] bg-neutral-800 border border-neutral-700"
                          :style="voteBlockStyle"
                          title="未判"
                        ></div>
                      </template>
                      <div
                        v-else
                        class="inline-block rounded-[2px]"
                        :class="voteBlockClass(refereeVote(r, ref))"
                        :style="voteBlockStyle"
                        :title="`${ref.refereeName || '裁判'}:${voteText(refereeVote(r, ref))}`"
                      ></div>
                    </td>
                    <td class="py-1 pl-2 text-right whitespace-nowrap">
                      <template v-if="manualPending">
                        <span class="text-[clamp(9px,1.05vw,15px)] font-mono text-white/50">
                          {{ roundVoteCounts(r).total > 0 ? `已判 ${roundVoteCounts(r).voted}/${roundVoteCounts(r).total}` : '无裁判分配' }}
                        </span>
                      </template>
                      <template v-else>
                        <span v-if="r.winnerSide" class="text-[clamp(11px,1.35vw,20px)] font-black" :class="roundWinnerClass(r.winnerSide)">
                          {{ roundWinnerText(r.winnerSide) }}
                        </span>
                        <span v-if="roundVoteCounts(r).total > 0" class="text-[clamp(9px,1.05vw,15px)] font-mono text-white/50 ml-2">
                          {{ sideLabel('LEFT') }} {{ roundVoteCounts(r).left }} · {{ sideLabel('RIGHT') }} {{ roundVoteCounts(r).right }}
                          <template v-if="roundVoteCounts(r).draw > 0"> · 平 {{ roundVoteCounts(r).draw }}</template>
                        </span>
                        <span v-else class="text-[clamp(9px,1vw,14px)] text-white/40">无裁判分配</span>
                      </template>
                    </td>
                  </tr>
                </tbody>
              </table>
            </div>
          </div>
        </div>
      </Transition>
    </div>

    <!-- 编辑模式:绑定赛段 + 显示选项 + 背景图 -->
    <div v-else class="space-y-4 px-2 py-4">
      <section>
        <span class="section-title">当前场次属性</span>
        <!-- <div class="p-3 rounded-lg bg-amber-500/10 border border-amber-500/20 mb-3">
          <p class="text-[10px] text-amber-400">仅淘汰赛赛段显示，自动关联当前进行(GAMING)的场次，无需手动绑定；SSE 实时刷新。</p>
        </div> -->
        <div class="mb-3">
          <StageSelector
            label="绑定赛段(不选=跟随当前进行中)"
            :model-value="(stageId as any) ?? null"
            only-mode="KNOCKOUT"
            clearable
            @update:model-value="$emit('update:stageId', $event)"
          />
          <p class="text-[10px] text-neutral-600 mt-1">
            多赛段同时进行时,绑定赛段让本控件只跟随该赛段的场次;不绑定则跟随链上第一个进行中赛段(保持旧行为)。
          </p>
        </div>
        <div>
          <AssetUpload
            label="背景图片"
            :model-value="bgImage ?? ''"
            :is-image="true"
            accept="image/*"
            :show-url-input="true"
            @update:model-value="$emit('update:bgImage', $event as string)"
          />
        </div>
        <div class="mt-3">
          <CheckboxGroup
            label="显示选项"
            :model-value="{ showPlayerName: showPlayerNameEnabled, showVotePanel, roundAvatar: roundAvatarEnabled }"
            :options="[
              { key: 'showPlayerName', label: '显示选手名' },
              { key: 'showVotePanel', label: '显示裁判判罚' },
              { key: 'roundAvatar', label: '圆形头像框' }
            ]"
            @update:item="handleOptionUpdate"
          />
        </div>
        <div class="mt-3">
          <label class="block text-[10px] font-bold text-neutral-500 uppercase tracking-wider mb-1">图片大小</label>
          <div class="flex items-center gap-3">
            <input
              type="range"
              min="20"
              max="90"
              step="1"
              :value="avatarSizePct"
              class="flex-1 accent-amber-500"
              @change="$emit('update:avatarSize', Number(($event.target as HTMLInputElement).value))"
            />
            <span class="text-xs text-neutral-400 font-mono w-10 text-right flex-none">{{ avatarSizePct }}%</span>
          </div>
        </div>
        <div class="mt-3">
          <label class="block text-[10px] font-bold text-neutral-500 uppercase tracking-wider mb-1">选手距离</label>
          <div class="flex items-center gap-3">
            <input
              type="range"
              min="0"
              max="20"
              step="1"
              :value="playerGapPct"
              class="flex-1 accent-amber-500"
              @change="$emit('update:playerGap', Number(($event.target as HTMLInputElement).value))"
            />
            <span class="text-xs text-neutral-400 font-mono w-10 text-right flex-none">{{ playerGapPct }}%</span>
          </div>
          <p class="text-[10px] text-neutral-600 mt-1">左右两名选手之间的水平间距(占控件宽度)</p>
        </div>
        <div class="mt-3">
          <span class="block text-[10px] font-bold text-neutral-500 uppercase tracking-wider mb-1">选手照片背景颜色</span>
          <div class="flex items-center gap-1.5">
            <div class="flex-1 min-w-0">
              <ColorInput :model-value="avatarBgColor ?? ''" @update:model-value="$emit('update:avatarBgColor', $event)" />
            </div>
            <button
              class="shrink-0 w-7 h-7 rounded flex items-center justify-center transition-colors"
              :class="avatarBgColor === '' ? 'text-amber-400 bg-amber-500/10' : 'text-neutral-500 hover:text-amber-400 hover:bg-neutral-800'"
              title="设为透明"
              @click="$emit('update:avatarBgColor', '')"
            >
              <Ban class="w-3.5 h-3.5" />
            </button>
          </div>
        </div>
        <div class="mt-3">
          <label class="block text-[10px] font-bold text-neutral-500 uppercase tracking-wider mb-1">姓名背景大小</label>
          <div class="flex items-center gap-3">
            <input
              type="range"
              min="20"
              max="100"
              step="1"
              :value="nameBgSizePct"
              class="flex-1 accent-amber-500"
              @change="$emit('update:nameBgSize', Number(($event.target as HTMLInputElement).value))"
            />
            <span class="text-xs text-neutral-400 font-mono w-10 text-right flex-none">{{ nameBgSizePct }}%</span>
          </div>
        </div>
        <div class="mt-3">
          <label class="block text-[10px] font-bold text-neutral-500 uppercase tracking-wider mb-1">姓名背景透明度</label>
          <div class="flex items-center gap-3">
            <input
              type="range"
              min="0"
              max="100"
              step="1"
              :value="nameBgOpacityPct"
              class="flex-1 accent-amber-500"
              @change="$emit('update:nameBgOpacity', Number(($event.target as HTMLInputElement).value))"
            />
            <span class="text-xs text-neutral-400 font-mono w-10 text-right flex-none">{{ nameBgOpacityPct }}%</span>
          </div>
        </div>
        <p class="text-[10px] text-neutral-600 mt-2">
          显示当前淘汰赛赛段的进行中场次：赛段名、场次、轮次、双方姓名/头像，领先方高亮。姓名背景跟随红蓝方配色，可调大小与透明度。
          「显示选手名」默认开启；关闭后双方姓名文字与姓名底同时不渲染，不留空底条。
          选手照片背景颜色默认透明（抠图人像可直接叠在背景上）；底部裁判判罚明细默认关闭，
          需要时在「显示选项」里开启；非淘汰赛赛段或暂无进行中场次时控件保持透明。
        </p>
      </section>
    </div>
  </div>
</template>

<script setup lang="ts">
import { ringSeat } from './ring';
import { teamName } from '../../team';
import { ref, reactive, watch, onMounted, onUnmounted, computed } from 'vue';
import { useRoute } from 'vue-router';
import { Ban } from 'lucide-vue-next';
import AssetUpload from './common/AssetUpload.vue';
import CheckboxGroup from './common/CheckboxGroup.vue';
import ColorInput from './common/ColorInput.vue';
import StageSelector from '../stages/StageSelector.vue';
import { getStageFlow, getMatch, getTournament } from '@/api/game/screen';
import {
  parseTournamentColorConfig,
  isMatchMirrored,
  DEFAULT_TOURNAMENT_COLOR_CONFIG,
  TournamentColorConfig
} from '@/utils/tournamentColorConfig';
import { subscribeTournamentEvents, unsubscribeTournamentEvents } from '@/utils/tournamentEventSse';
import { StageMode } from '../stages/types';

const route = useRoute();

const props = defineProps<{
  bgImage?: string;
  mode?: 'view' | 'edit';
  tournamentId?: string | number | null;
  /** 绑定的赛段ID:非空时只跟随该赛段的当前场次;为空则跟随链上第一个进行中赛段(全局兜底) */
  stageId?: string | number | null;
  /** 是否显示底部裁判判罚明细(默认关闭,在组件属性里开启) */
  showVotePanel?: boolean;
  /** 选手照片背景颜色:空字符串 = 透明(默认) */
  avatarBgColor?: string;
  /** 图片大小:选手头像高度占控件的百分比(默认 75) */
  avatarSize?: number;
  /** 选手距离:左右两名选手之间的水平间距,占控件宽度的百分比(默认 0) */
  playerGap?: number;
  /** 是否圆形头像框:默认 true;false = 方形 */
  roundAvatar?: boolean;
  /** 是否显示选手姓名及姓名底。true 时渲染;false 时文字与底色整段不渲染 */
  showPlayerName?: boolean;
  /** 选手姓名背景宽度:占选手列的百分比(默认 70) */
  nameBgSize?: number;
  /** 选手姓名背景透明度:0~100(默认 50) */
  nameBgOpacity?: number;
}>();
/** 事件:编辑面板的选项开关统一走 update:<key>,由 PropertyPanel 写回 dataConfig */
const emit = defineEmits<{
  'update:bgImage': [v: string];
  'update:stageId': [v: string | number | null];
  'update:showVotePanel': [v: boolean];
  'update:avatarBgColor': [v: string];
  'update:avatarSize': [v: number];
  'update:playerGap': [v: number];
  'update:roundAvatar': [v: boolean];
  'update:showPlayerName': [v: boolean];
  'update:nameBgSize': [v: number];
  'update:nameBgOpacity': [v: number];
}>();
const handleOptionUpdate = (key: string, value: boolean) => {
  emit(`update:${key}` as any, value);
};

const match = ref<any | null>(null);
const matchDetail = ref<any | null>(null);
const stageName = ref('');
const roundSeq = ref<number | null>(null);
const participants = ref<any[]>([]);
let lastStageId: string | null = null;
let lastMatchId: string | null = null;

/** 获胜动画状态:结算后保留场次播 2 秒动画,停 1 秒后淡出(由 Transition 完成)再切换 */
const celebration = reactive({ active: false, winner: null as 'LEFT' | 'RIGHT' | null });
let celebrationTimer: ReturnType<typeof setTimeout> | null = null;
/** 动画+停顿结束后允许切换场次(淡出期间保持获胜姿态,淡出完成后再复位) */
let celebrationSwitchReady = false;
/** 已播过获胜动画的场次ID:防止动画结束后重新检测到同一场次导致死循环 */
let celebratedMatchId: string | null = null;

/** 获胜动画:胜者放大并向中间靠,败者缩小向边缘退 */
const playerClass = (side: 'LEFT' | 'RIGHT') => {
  if (!celebration.active || !celebration.winner) return {};
  if (celebration.winner === side) {
    const dir = side === 'LEFT' ? 1 : -1;
    return { transform: `translateX(${dir * 16}vw) scale(1.18)`, zIndex: 2 };
  }
  const dir = side === 'LEFT' ? -1 : 1;
  return { transform: `translateX(${dir * 12}vw) scale(0.75)`, opacity: 0.65 };
};

/** 播放获胜动画:2 秒动画 → 停 1 秒 → 淡出(1 秒)→ 切换到新场次 */
const startCelebration = (winner: 'LEFT' | 'RIGHT') => {
  celebration.active = true;
  celebration.winner = winner;
  celebrationSwitchReady = false;
  celebratedMatchId = match.value?.id != null ? String(match.value.id) : null;
  if (celebrationTimer) clearTimeout(celebrationTimer);
  // 2 秒动画 → 停 1 秒 → 允许切场,由 Transition 淡出(约 1 秒)
  celebrationTimer = setTimeout(() => {
    celebrationSwitchReady = true;
    celebrationTimer = null;
    loadData();
    // 兜底:无论 Transition 是否触发,1.5 秒后强制复位动画状态
    celebrationTimer = setTimeout(() => {
      celebration.active = false;
      celebration.winner = null;
      celebrationSwitchReady = false;
      celebrationTimer = null;
    }, 1500);
  }, 3000);
};

/** 淡出动画结束后复位获胜姿态(此时元素已不可见,不会产生回弹) */
const onCelebrationFadeDone = () => {
  if (!celebration.active) return;
  if (celebrationTimer) clearTimeout(celebrationTimer);
  celebrationTimer = null;
  celebration.active = false;
  celebration.winner = null;
  celebrationSwitchReady = false;
};

const qid = (v: unknown) => (typeof v === 'string' || typeof v === 'number' ? v : null);
const tournamentId = computed(() => props.tournamentId ?? qid(route.query.id) ?? qid(route.query.tournamentId) ?? null);

// ---- 赛事级红蓝配色(当前场次/裁判列表 左红右蓝 或 右红左蓝)----
const colorConfig = ref<TournamentColorConfig>({ ...DEFAULT_TOURNAMENT_COLOR_CONFIG });
/** 展示配置缓存 TTL:改赛事配置后,现场大屏不必刷新,几秒内自动跟上 */
const COLOR_CONFIG_TTL_MS = 5000;
let colorLoadedAt = 0;
const loadColorConfig = async () => {
  if (!tournamentId.value) return;
  if (Date.now() - colorLoadedAt < COLOR_CONFIG_TTL_MS) return;
  colorLoadedAt = Date.now();
  try {
    const tr: any = await getTournament(tournamentId.value);
    colorConfig.value = parseTournamentColorConfig(tr?.data?.themeConfig);
  } catch (e) {
    colorConfig.value = { ...DEFAULT_TOURNAMENT_COLOR_CONFIG };
  }
};
const isLeftRed = computed(() => colorConfig.value.matchColorOrder !== 'BLUE_LEFT');
/** 当前场次朝向:上右下左=左右互换(纯展示,不改 match 生成、不影响对战树) */
const mirrored = computed(() => isMatchMirrored(colorConfig.value));
/** LEFT <-> RIGHT 互换(其余值原样返回) */
const flipSide = (side?: string | null) =>
  side === 'LEFT' ? 'RIGHT' : side === 'RIGHT' ? 'LEFT' : side;
/** 把当前场次详情整体翻到显示口径:翻一次后,模板里的 LEFT/RIGHT 就是屏幕上的左/右 */
const mirrorMatchDetail = (d: any) => {
  if (!d || !mirrored.value) return d;
  const flipVotes = (votes: any[]) => (votes || []).map((v) => ({ ...v, vote: flipSide(v.vote) }));
  return {
    ...d,
    leftMembers: d.rightMembers,
    rightMembers: d.leftMembers,
    leftWin: d.rightWin,
    rightWin: d.leftWin,
    // BO 局分按屏幕左右跟随翻转
    seriesLeftWins: d.seriesRightWins,
    seriesRightWins: d.seriesLeftWins,
    refereeVotes: flipVotes(d.refereeVotes),
    roundVotes: (d.roundVotes || []).map((r: any) => ({
      ...r,
      leftName: r.rightName,
      rightName: r.leftName,
      winnerSide: flipSide(r.winnerSide),
      refereeVotes: flipVotes(r.refereeVotes)
    }))
  };
};
/** 参赛方槽位整体左右互换(无槽位信息的旧数据直接反序兜底) */
const mirrorParticipants = (list: any[]) => {
  if (!mirrored.value) return list;
  if (list.some((p) => p?.displaySlotIndex != null)) {
    return list.map((p) =>
      p?.displaySlotIndex == null ? p : { ...p, displaySlotIndex: 1 - Number(p.displaySlotIndex) }
    );
  }
  return list.slice().reverse();
};
/** LEFT/RIGHT 对应的红蓝文字色 */
const sideColorClass = (side: 'LEFT' | 'RIGHT') => {
  const red = side === 'LEFT' ? isLeftRed.value : !isLeftRed.value;
  return red ? 'text-red-400' : 'text-blue-400';
};
/** 姓名背景宽度(占选手列百分比),限制 20~100 防止过窄/溢出 */
const nameBgSizePct = computed(() => {
  const v = Number(props.nameBgSize);
  return Number.isFinite(v) && v > 0 ? Math.min(100, Math.max(20, v)) : 70;
});
/** 姓名背景透明度 0~100,默认 50 */
const nameBgOpacityPct = computed(() => {
  const v = Number(props.nameBgOpacity);
  return Number.isFinite(v) ? Math.min(100, Math.max(0, v)) : 50;
});
/** 是否显示选手姓名:未配置(含旧控件/模板控件)时默认显示,显式关闭才隐藏 */
const showPlayerNameEnabled = computed(() => props.showPlayerName !== false);
/** LEFT/RIGHT 对应的红蓝姓名底色:宽度与透明度均可配置 */
const nameBgStyle = (side: 'LEFT' | 'RIGHT') => {
  const red = side === 'LEFT' ? isLeftRed.value : !isLeftRed.value;
  const alpha = nameBgOpacityPct.value / 100;
  return {
    width: `${nameBgSizePct.value}%`,
    backgroundColor: red ? `rgba(220, 38, 38, ${alpha})` : `rgba(37, 99, 235, ${alpha})`
  };
};
/** LEFT/RIGHT 对应的红蓝文案 */
const sideLabel = (side: 'LEFT' | 'RIGHT') => {
  const red = side === 'LEFT' ? isLeftRed.value : !isLeftRed.value;
  return red ? '红' : '蓝';
};

const loadData = async () => {
  if (celebration.active && !celebrationSwitchReady) return;
  if (!tournamentId.value) {
    match.value = null;
    matchDetail.value = null;
    return;
  }
  await loadColorConfig();
  try {
    // 用赛程流转接口定位当前进行中赛段及其场次(大屏投射窗口没有路由 id,依赖组件注入)。
    // 绑定了 stageId 时只跟随该赛段;未绑定则跟随链上第一个进行中赛段。
    const flow: any = await getStageFlow(tournamentId.value, props.stageId);
    const data = flow.data;
    const currentStage = (data?.stages || []).find((s: any) => s.id === data?.currentStageId);
    lastStageId = currentStage?.id != null ? String(currentStage.id) : null;
    stageName.value = currentStage?.name || '';
    // 场次控件仅服务淘汰赛:非淘汰赛赛段(海选/擂台/排名/自由对抗等)保持透明
    if (currentStage?.stageMode !== StageMode.KNOCKOUT) {
      match.value = null;
      matchDetail.value = null;
      participants.value = [];
      lastMatchId = null;
      return;
    }
    const current = data?.currentMatch;
    // 获胜动画:之前展示的场次已不在进行中(被结算/切走),且结算明细带胜者时,
    // 先保留该场数据播放动画,动画结束后再切换,避免结果一出就消失
    if (current?.id !== match.value?.id && match.value && celebratedMatchId !== String(match.value.id)) {
      try {
        const md: any = await getMatch(match.value.id);
        const detail = mirrorMatchDetail(md.data || null);
        const winnerSide = detail?.leftWin === true ? 'LEFT' : detail?.rightWin === true ? 'RIGHT' : null;
        if (winnerSide) {
          matchDetail.value = detail;
          startCelebration(winnerSide);
          return;
        }
      } catch (e) {
        // 结算明细拉取失败时走正常切换,不阻塞刷新
      }
    }
    if (!current) {
      match.value = null;
      matchDetail.value = null;
      participants.value = [];
      lastMatchId = null;
      return;
    }
    match.value = current;
    lastMatchId = current?.id != null ? String(current.id) : null;
    participants.value = mirrorParticipants(
      ((data?.currentMatchParticipants || []) as any[])
        .slice()
        .sort((a: any, b: any) => (a.displaySlotIndex ?? 0) - (b.displaySlotIndex ?? 0))
    );

    // 场次详情:裁判判罚(refereeVotes)与各轮判罚明细(roundVotes)
    try {
      const md: any = await getMatch(current.id);
      matchDetail.value = mirrorMatchDetail(md.data || null);
      const rounds: any[] = matchDetail.value?.roundVotes || [];
      const currentRound = rounds.find((r: any) => r.status === 'GAMING')
        || [...rounds].reverse().find((r: any) => r.status === 'SETTLED');
      roundSeq.value = currentRound?.roundSequence || 1;
    } catch (e) {
      console.warn('MatchDetailWidget 加载场次详情失败', e);
      matchDetail.value = null;
      roundSeq.value = 1;
    }

  } catch (e) {
    console.error('MatchDetailWidget 加载失败', e);
  }
};

onMounted(() => {
  loadData();
  // 赛事事件 SSE 实时推送为主,30 秒心跳兜底
  subscribeTournamentEvents(tournamentId.value, handleTournamentEvent);
});
onUnmounted(() => {
  if (celebrationTimer) clearTimeout(celebrationTimer);
  celebrationTimer = null;
  unsubscribeTournamentEvents(tournamentId.value, handleTournamentEvent);
});

watch(tournamentId, (newTid, oldTid) => {
  if (oldTid !== newTid) {
    unsubscribeTournamentEvents(oldTid, handleTournamentEvent);
    subscribeTournamentEvents(newTid, handleTournamentEvent);
  }
  loadData();
});

// 绑定赛段变化:重新定位该赛段的当前场次
watch(
  () => props.stageId,
  () => loadData()
);

/** 事件回调:重连补偿(null)或事件涉及当前进行中的赛段/场次时才刷新 */
const handleTournamentEvent = (data: any) => {
  if (!data) {
    loadData();
    return;
  }
  const sid = data.stageId != null ? String(data.stageId) : null;
  const mid = data.matchId != null ? String(data.matchId) : null;
  // 绑定了赛段:其它赛段的事件与本次展示无关,直接忽略(避免并行时被别段刷屏)
  if (props.stageId != null && sid != null && sid !== String(props.stageId)) {
    return;
  }
  // 尚未定位当前赛段/场次(如首屏加载时比赛未开始):任何赛事事件都尝试刷新,避免首屏未就绪后永远不显示
  if (!lastStageId && !lastMatchId) {
    loadData();
    return;
  }
  // 赛段级事件且赛段已切换(如从海选进入淘汰赛):刷新以切换显示/隐藏
  if (!mid && sid && sid !== lastStageId) {
    loadData();
    return;
  }
  if ((sid && sid === lastStageId) || (mid && mid === lastMatchId)) {
    loadData();
  }
};

// 按槽位取左右:轮空一侧不落 participant 行,数组下标不能当左右槽(否则轮空时选手会串位)
const hasSlotInfo = computed(() => participants.value.some((p: any) => p.displaySlotIndex != null));
const slotOf = (slot: number) => participants.value.find((p: any) => Number(p.displaySlotIndex) === slot) ?? null;
const leftP = computed(() => slotOf(0) ?? (hasSlotInfo.value ? null : (participants.value[0] ?? null)));
const rightP = computed(() => slotOf(1) ?? (hasSlotInfo.value ? null : (participants.value[1] ?? null)));

const leftMembers = computed(() => leftP.value?.members || matchDetail.value?.leftMembers || []);
const leftName = computed(() => teamName(leftMembers.value, leftP.value?.competitorName || 'TBD'));
const rightMembers = computed(() => rightP.value?.members || matchDetail.value?.rightMembers || []);
const rightName = computed(() => teamName(rightMembers.value, rightP.value?.competitorName || 'TBD'));
const avatarOf = (p: any) => p?.avatar || '';
const onImgError = (e: Event) => {
  (e.target as HTMLImageElement).style.display = 'none';
};
const leftAvatar = computed(() => avatarOf(leftP.value));
const rightAvatar = computed(() => avatarOf(rightP.value));
/**
 * 选手照片背景色:空字符串 = 用户选了「透明」,显式映射为 transparent;
 * 未配置(旧场景)时为 undefined,不产出样式,保持原有透明效果。
 */
const avatarStyle = computed(() => ({
  backgroundColor: props.avatarBgColor === '' ? 'transparent' : props.avatarBgColor || undefined
}));

/** 图片大小默认值(占控件高度百分比) */
const DEFAULT_AVATAR_SIZE = 75;
/** 图片大小:限制在 10%~90%,配置异常时不至于头像消失或撑满整屏 */
const avatarSizePct = computed(() => {
  const v = Number(props.avatarSize);
  return Number.isFinite(v) && v > 0 ? Math.min(90, Math.max(10, v)) : DEFAULT_AVATAR_SIZE;
});
/** 选手距离:左右两名选手之间的水平间距(占控件宽度),0%~30% */
const playerGapPct = computed(() => {
  const v = Number(props.playerGap);
  return Number.isFinite(v) && v > 0 ? Math.min(30, v) : 0;
});
/** 是否圆形头像框:未配置时保持原有圆形 */
const roundAvatarEnabled = computed(() => props.roundAvatar !== false);
/** 头像外框:图片大小 / 圆角(圆形或方形) / 背景色 */
const avatarBoxStyle = computed(() => ({
  height: `${avatarSizePct.value}%`,
  borderRadius: roundAvatarEnabled.value ? '50%' : '0',
  ...avatarStyle.value
}));
/** 根容器:背景图 + 左右选手间距 */
const rootStyle = computed(() => ({
  ...(props.bgImage ? { backgroundImage: `url(${props.bgImage})` } : { backgroundColor: '#0a0a0a' }),
  gap: `${playerGapPct.value}%`
}));
const leftLead = computed(() => {
  if (matchDetail.value?.leftWin === true) return true;
  if (matchDetail.value?.rightWin === true) return false;
  return leftP.value?.rankInMatch === 1 && leftP.value?.scoreValue != null;
});
const rightLead = computed(() => {
  if (matchDetail.value?.rightWin === true) return true;
  if (matchDetail.value?.leftWin === true) return false;
  return rightP.value?.rankInMatch === 1 && rightP.value?.scoreValue != null;
});
const leftOutcome = computed(() => leftP.value?.outcomeStatus || '');
const rightOutcome = computed(() => rightP.value?.outcomeStatus || '');

// ---- 裁判判罚展示 ----
const voteRounds = computed<any[]>(() => (matchDetail.value?.roundVotes || []).slice());
/** 当前场次确有裁判分配/判罚明细 */
const hasVoteData = computed(() => {
  const d = matchDetail.value;
  if (!d) return false;
  return (d.roundVotes || []).some((r: any) => (r.refereeVotes || []).length > 0) || (d.refereeVotes || []).length > 0;
});
/** 底部判罚面板:需在组件属性里显式开启(默认关闭),且本场确有判罚数据 */
const votePanelVisible = computed(() => props.showVotePanel === true && hasVoteData.value);
/** 手动公布模式且尚未公布:只显示裁判是否已判(√),不提前露出红蓝结果 */
const manualPending = computed(() => {
  const d = matchDetail.value;
  return !!d && String(d.publishMode || '').toUpperCase() === 'MANUAL' && d.status !== 'SETTLED';
});

const voteText = (v: string | null | undefined) =>
  v === 'LEFT' ? sideLabel('LEFT') : v === 'RIGHT' ? sideLabel('RIGHT') : v === 'DRAW' ? '平' : '未判';

/** 判罚矩阵列:所有轮次出现过的裁判(按首次出现顺序,列顺序稳定) */
const voteReferees = computed(() => {
  const map = new Map<string, { refereeId?: string | number; refereeName?: string }>();
  for (const r of voteRounds.value) {
    for (const v of r.refereeVotes || []) {
      const key = String(v.refereeId ?? v.refereeName ?? '');
      if (key && !map.has(key)) {
        map.set(key, { refereeId: v.refereeId, refereeName: v.refereeName });
      }
    }
  }
  return Array.from(map.values());
});

/** 某轮某裁判的判罚:LEFT / RIGHT / DRAW / null(未判) */
const refereeVote = (r: any, ref: { refereeId?: string | number; refereeName?: string }): string | null => {
  return findVote(r, ref)?.vote ?? null;
};

/** 该裁判本轮是否已判:优先看 voted(公布前公共接口会清空 vote) */
const hasJudged = (r: any, ref: { refereeId?: string | number; refereeName?: string }): boolean => {
  const hit = findVote(r, ref);
  if (!hit) return false;
  if (hit.voted === true || hit.scored === true) return true;
  return hit.vote != null && hit.vote !== '';
};

const findVote = (r: any, ref: { refereeId?: string | number; refereeName?: string }): any | undefined => {
  const votes: any[] = r?.refereeVotes || [];
  return votes.find((v) =>
    ref.refereeId != null ? String(v.refereeId) === String(ref.refereeId) : String(v.refereeName || '') === String(ref.refereeName || '')
  );
};

/** 判罚色块:红/蓝实心、平局灰色、未判深色空块 */
const voteBlockClass = (v: string | null | undefined) => {
  if (v === 'LEFT' || v === 'RIGHT') {
    const red = v === 'LEFT' ? isLeftRed.value : !isLeftRed.value;
    return red ? 'bg-red-500' : 'bg-blue-500';
  }
  if (v === 'DRAW') return 'bg-neutral-500';
  return 'bg-neutral-800 border border-neutral-700';
};
/** 色块尺寸随大屏缩放 */
const voteBlockStyle = { width: 'clamp(12px, 1.5vw, 28px)', height: 'clamp(10px, 1.1vw, 20px)' };

const roundStatusText = (r: any) => {
  if (r.outcome === 'DRAW') return '平局加赛';
  if (r.status === 'SETTLED') return '已结算';
  if (r.status === 'PENDING') return '未开始';
  return '判罚中';
};

/** 单轮各裁判票数统计 */
const roundVoteCounts = (r: any) => {
  const votes: any[] = r.refereeVotes || [];
  let left = 0;
  let right = 0;
  let draw = 0;
  let voted = 0;
  for (const v of votes) {
    const judged = v.voted === true || v.scored === true || v.vote === 'LEFT' || v.vote === 'RIGHT' || v.vote === 'DRAW';
    if (v.vote === 'LEFT') {
      left++;
      voted++;
    } else if (v.vote === 'RIGHT') {
      right++;
      voted++;
    } else if (v.vote === 'DRAW') {
      draw++;
      voted++;
    } else if (judged) {
      voted++;
    }
  }
  return { left, right, draw, voted, total: votes.length };
};

/** 本轮胜方文案与样式(后端 winnerSide:LEFT/RIGHT/DRAW) */
const roundWinnerText = (s: string) => (s === 'LEFT' ? sideLabel('LEFT') + '胜' : s === 'RIGHT' ? sideLabel('RIGHT') + '胜' : '平局');
const roundWinnerClass = (s: string) => (s === 'LEFT' ? sideColorClass('LEFT') : s === 'RIGHT' ? sideColorClass('RIGHT') : 'text-neutral-400');

/** 胜场汇总:统计各轮胜方(平局轮不计入任何一方) */
const roundWins = computed(() => {
  let left = 0;
  let right = 0;
  let draw = 0;
  for (const r of voteRounds.value) {
    if (r.winnerSide === 'LEFT') left++;
    else if (r.winnerSide === 'RIGHT') right++;
    else if (r.winnerSide === 'DRAW') draw++;
  }
  return { left, right, draw };
});

/** 最终结果(已结算/已判定):显示胜者 */
const finalVerdict = computed(() => {
  const d = matchDetail.value;
  if (!d) return '';

  if (d.leftWin === true && leftName.value) return `${leftName.value} 胜`;
  if (d.rightWin === true && rightName.value) return `${rightName.value} 胜`;
  return '';
});
const finalVerdictClass = computed(() =>
  matchDetail.value?.status === 'SETTLED'
    ? 'bg-green-500/15 text-green-400 border-green-500/40'
    : 'bg-amber-500/15 text-amber-400 border-amber-500/40'
);

const outcomeText = (o: string) =>
  ({
    WIN: '胜',
    LOSS: '负',
    DRAW: '平',
    ADVANCE: '晋级',
    ELIMINATED: '淘汰'
  })[o] || '';
</script>

<style scoped>
.team-space {
  container-type: size;
  width: 100%;
  display: grid;
  place-items: center;
}
.team-ring {
  position: relative;
  width: min(96cqw, 96cqh);
  aspect-ratio: 1;
}
.team-person {
  position: absolute;
  transform: translate(-50%, -50%);
  aspect-ratio: 1;
  container-type: inline-size;
}
.team-photo {
  position: relative;
  overflow: hidden;
  display: grid;
  place-items: center;
  background: #202638;
  color: #e2e8f0;
  font-size: 36cqw;
  box-shadow: inset 0 0 0 2px #ffffff40;
}
.team-photo img {
  position: absolute;
  width: 100%;
  height: 100%;
  object-fit: cover;
}
.team-person strong {
  position: absolute;
  bottom: 0;
  left: 50%;
  transform: translateX(-50%);
  font-size: 13cqw;
  line-height: 1.2;
  padding: 0.15em 0.3em;
  border-radius: 0.3em;
  text-align: center;
  max-width: 110%;
  overflow-wrap: anywhere;
  text-shadow: 0 1px 4px #000;
}
/* 场次出现/消失:淡入淡出,避免透明度瞬间跳变 */
.fade-enter-active,
.fade-leave-active {
  transition: opacity 1s ease-in-out;
}
.fade-enter-from,
.fade-leave-to {
  opacity: 0;
}

/* 获胜动画:胜者/败者位移与缩放过渡(2 秒),缓启缓停(ease-in-out) */
.player-col.celebrating {
  transition:
    transform 2s cubic-bezier(0.45, 0, 0.55, 1),
    opacity 1.5s ease-in-out;
  will-change: transform, opacity;
}
</style>

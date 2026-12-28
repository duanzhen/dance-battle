<template>
  <div class="h-full flex flex-col bg-[#0a0a0a] text-neutral-200 font-sans overflow-visible">
    <div id="top" class="flex-none bg-neutral-900 border-b border-neutral-800 py-0 px-3 sm:px-8 relative">
      <div class="overflow-x-auto !overflow-y-visible">
        <div class="flex items-center min-w-max px-2 pt-6 pb-6">
          <template v-for="(stage, index) in stages" :key="stage.id">
            <div
              @click="selectStage(stage.id)"
              class="relative z-10 w-40 sm:w-48 h-28 flex flex-col items-center justify-center gap-2 rounded-xl border-2 cursor-pointer group bg-[#0a0a0a] hover:-translate-y-1 transition-all duration-200 ease-out"
              :class="[
                selection.type === 'STAGE' && selection.id === stage.id
                  ? 'border-amber-500 selected-glow'
                  : 'border-neutral-800 hover:border-neutral-600'
              ]"
            >
              <div
                class="absolute -top-3 left-1/2 -translate-x-1/2 px-2.5 py-0.5 text-[10px] font-bold rounded-full shadow-lg z-20 flex items-center gap-1"
                :class="{
                  'bg-gradient-to-r from-blue-600 to-blue-500 text-white shadow-blue-500/30': stage.status === 'DRAFT',
                  'bg-gradient-to-r from-amber-600 to-amber-500 text-white shadow-amber-500/30': stage.status === 'GAMING',
                  'bg-gradient-to-r from-green-600 to-green-500 text-white shadow-green-500/30': stage.status === 'SETTLED',
                  'bg-gradient-to-r from-red-600 to-red-500 text-white shadow-red-500/30': stage.status === 'DISCARD'
                }"
              >
                {{ getStatusText(stage.status) }}
              </div>
              <!-- <span
                v-if="incomingBadge(stage)"
                :title="incomingTooltip(stage)"
                class="absolute -top-1 -right-1 px-1.5 py-0.5 rounded text-[9px] font-bold bg-amber-500 text-neutral-900 shadow-lg z-20 cursor-help"
              >
                {{ incomingBadge(stage) }}
              </span> -->
              <span class="text-xs font-mono text-neutral-500 uppercase tracking-wider">赛段 {{ index + 1 }}</span>
              <h3
                class="text-sm font-bold text-center px-2 truncate w-full"
                :class="selection.type === 'STAGE' && selection.id === stage.id ? 'text-white' : 'text-neutral-400'"
              >
                {{ stage.name }}
              </h3>
              <div class="flex items-center gap-2 text-xs font-mono bg-neutral-900 px-2 py-1 rounded border border-neutral-800">
                <span class="text-neutral-500">{{ stageStartText(stage) }}</span>
                <ArrowRight class="w-3 h-3 text-neutral-600" />
                <span class="text-amber-500">{{ stage.teamCountEnd }}</span>
              </div>
              <div
                v-if="selection.type === 'STAGE' && selection.id === stage.id"
                class="absolute -bottom-3 w-4 h-4 bg-amber-500 rotate-45 border-b border-r border-amber-600 z-0"
              ></div>
            </div>

            <div v-if="index < stages.length - 1" class="relative flex items-center justify-center w-24">
              <div class="absolute w-full h-0.5 bg-neutral-800 -z-10"></div>

              <div
                v-if="selection.type === 'TRANSITION' && selection.id === index"
                class="absolute w-full h-0.5 bg-amber-500/50 shadow-[0_0_10px_rgba(245,158,11,0.5)] -z-0"
              ></div>

              <button
                @click="selectTransition(index)"
                class="w-8 h-8 rounded-full border-2 flex items-center justify-center transition-all bg-[#0a0a0a] z-10"
                :class="[
                  selection.type === 'TRANSITION' && selection.id === index
                    ? 'border-amber-500 text-amber-500 scale-110 shadow-[0_0_15px_rgba(245,158,11,0.4)]'
                    : 'border-neutral-700 text-neutral-600 hover:border-neutral-500 hover:text-neutral-400'
                ]"
                title="配置转场规则"
              >
                <SlidersHorizontal class="w-4 h-4" />
              </button>

              <!-- 插入赛段按钮 - 只有当前赛段不是已结束状态时才显示 -->
              <button
                v-if="stage.status !== 'SETTLED' && stage.nextStageId"
                @click.stop="insertStageAfter(stage.id)"
                class="absolute -bottom-8 w-6 h-6 rounded-full border border-dashed border-neutral-600 flex items-center justify-center transition-all bg-neutral-900 z-10 text-neutral-600 hover:scale-110 hover:border-amber-500 hover:text-amber-500"
                title="在此处插入赛段"
              >
                <Plus class="w-3 h-3" />
              </button>

              <span class="absolute -bottom-6 text-[10px] font-mono text-neutral-600 uppercase"> </span>
            </div>
          </template>

          <button
            @click="addStage"
            class="w-10 h-10 rounded-full border border-dashed border-neutral-700 flex items-center justify-center text-neutral-600 hover:text-amber-500 hover:border-amber-500 transition-all ml-8"
          >
            <Plus class="w-5 h-5" />
          </button>
          <!-- <button
            v-if="hasFlowView"
            @click="flowExpanded = !flowExpanded"
            class="ml-4 px-3 py-1.5 text-[11px] rounded-lg border transition-all flex items-center gap-1.5 flex-none"
            :class="
              flowExpanded
                ? 'border-amber-500 text-amber-500 bg-amber-500/10'
                : 'border-neutral-700 text-neutral-500 hover:border-neutral-500 hover:text-neutral-300'
            "
            title="查看名单流向(来源→赛段)"
          >
            <GitFork class="w-3.5 h-3.5" />
            {{ flowExpanded ? '收起名单流向' : '名单流向' }}
          </button> -->
        </div>
        <RosterFlowView v-if="flowExpanded && hasFlowView" :stages="stages" @open-stage="handleFlowOpenStage" />
      </div>
    </div>

    <div class="flex-1 overflow-y-auto animate-fade-in bg-black/20">
      <!-- 新建赛段模式:类型选择 + 配置(中间区域) -->
      <div v-if="isCreatingStage" class="flex justify-center p-3 sm:p-8">
        <div class="w-full max-w-[900px] flex-shrink-0">
          <!-- 步骤1: 选择赛段类型 -->
          <div v-if="createStep === 1" class="bg-neutral-900 border border-neutral-800 rounded-xl p-6">
            <div class="flex items-center justify-between mb-4">
              <h3 class="text-sm font-bold text-neutral-400 uppercase tracking-wider">选择赛段类型</h3>
              <span v-if="insertAfterStageId" class="text-[10px] text-amber-500">插入位置:{{ insertAfterName }} 之后</span>
            </div>
            <div class="grid grid-cols-1 sm:grid-cols-2 gap-3">
              <button
                v-for="type in stageTypes"
                :key="type.mode"
                @click="selectCreateType(type.mode)"
                class="flex flex-col items-center justify-center gap-2 p-5 rounded-xl border-2 transition-all bg-neutral-800/40 hover:bg-neutral-800"
                :class="selectedCreateMode === type.mode ? 'border-amber-500' : 'border-neutral-700 hover:border-neutral-500'"
              >
                <component :is="type.icon" class="w-6 h-6 mb-1" />
                <div class="text-sm font-medium text-neutral-200">{{ type.label }}</div>
                <div class="text-xs text-neutral-500">{{ type.description }}</div>
              </button>
            </div>
            <div class="pt-4 border-t border-neutral-800 mt-4">
              <button
                @click="handleCancelCreate"
                class="w-full py-2.5 text-sm font-medium rounded-lg border border-neutral-700 text-neutral-400 hover:bg-neutral-800 transition-colors"
              >
                取消
              </button>
            </div>
          </div>

          <!-- 步骤2: 配置赛段 -->
          <div v-else class="space-y-4">
            <div class="bg-neutral-900 border border-neutral-800 rounded-xl p-6">
              <div class="flex items-center justify-between mb-4">
                <h3 class="text-sm font-bold text-neutral-400 uppercase tracking-wider">配置{{ getStageModeLabel(selectedCreateMode) }}</h3>
                <span v-if="insertAfterStageId" class="text-[10px] text-amber-500">插入位置:{{ insertAfterName }} 之后</span>
              </div>
              <div>
                <label class="text-xs text-neutral-500 mb-2 block">赛段名称</label>
                <input
                  v-model="newStageData.name"
                  class="w-full bg-black border border-neutral-700 rounded-lg p-2.5 text-sm text-white focus:border-amber-500 focus:outline-none transition-colors"
                  placeholder="输入赛段名称"
                />
              </div>
              <label v-if="!stages.length" class="mt-4 flex items-center gap-3 text-xs text-neutral-400">
                每队签到人数上限
                <el-input-number v-model="tempStage.members" :min="1" :precision="0" size="small" />
                同一号码为一队，共用一个对阵席位
              </label>
              <div class="mt-6 pt-6 border-t border-neutral-800">
                <component
                  v-if="getStageConfigComponent(selectedCreateMode)"
                  :is="getStageConfigComponent(selectedCreateMode)"
                  :stage="tempStage"
                  :mode="ConfigMode.CREATE"
                  @update="handleTempStageUpdate"
                />
              </div>
            </div>
            <div class="flex justify-end gap-3">
              <button
                @click="createStep = 1"
                class="px-6 py-2.5 text-sm font-medium rounded-lg border border-neutral-700 text-neutral-400 hover:bg-neutral-800 transition-colors"
              >
                返回
              </button>
              <button
                @click="completeCreate"
                :disabled="!canCompleteCreate"
                class="px-6 py-2.5 text-sm font-medium rounded-lg bg-amber-500 text-white hover:bg-amber-600 transition-colors disabled:opacity-50 disabled:cursor-not-allowed"
              >
                完成配置
              </button>
            </div>
          </div>
        </div>
      </div>

      <!-- 编辑已有赛段 -->
      <div v-else-if="selection.type === 'STAGE' && currentStage" class="flex justify-center p-3 sm:p-8">
        <div class="flex flex-col lg:flex-row gap-4 w-full max-w-[1240px]">
          <!-- 左侧:专用配置。宽屏最多占 900px(stage-config 自身 max-width 约束),
               中等宽度(如 iPad 横屏)改为弹性收缩,避免两栏定宽把整页顶出横向滚动 -->
          <div class="w-full min-w-0 lg:flex-1">
            <!-- 参赛选手列表限高,内部滚动,避免把下方赛段配置顶出屏幕 -->
            <div class="mb-4" :class="competitorExpanded ? '' : 'h-[min(38vh,420px)]'">
              <StageCompetitorList
                :key="'comp-' + currentStage.id"
                :tournament-id="tournamentId"
                :stage-id="currentStage.id"
                :stage-mode="currentStage.stageMode"
                :stage-status="currentStage.status"
                :is-initialized="currentStage.isInitialized"
                :has-prev-stage="!!currentStage.prevStageId"
                v-model:expanded="competitorExpanded"
              />
            </div>

            <component
              :key="'config-' + currentStage.id"
              :is="getStageConfigComponent(currentStage.stageMode)"
              :stage="currentStage as StageData"
              :mode="currentConfigMode"
              @update="handleStageUpdate"
            />
            <div v-if="!getStageConfigComponent(currentStage.stageMode)" class="bg-neutral-900 border border-neutral-800 rounded-xl p-8 text-center">
              <p class="text-neutral-500">该赛段类型暂无配置界面</p>
              <p class="text-xs text-neutral-600 mt-2">赛段类型: {{ currentStage?.stageMode }}</p>
            </div>
          </div>

          <!-- 右侧:通用配置 -->
          <div class="w-full lg:w-[320px] lg:flex-none">
            <div class="bg-neutral-900 border-2 border-neutral-800 rounded-2xl shadow-2xl overflow-hidden">
              <StageSidebar
                :key="'sidebar-' + currentStage.id"
                :stage="currentStage as StageData"
                :stages="stages"
                @update="handleStageUpdate"
                @delete="handleDeleteStage"
                @refresh="loadStages(true)"
              />
            </div>
          </div>
        </div>
      </div>

      <!-- 空状态提示 -->
      <div v-else-if="selection.type === 'STAGE' && !currentStage" class="flex items-center justify-center h-full">
        <div class="text-center">
          <p class="text-neutral-500 mb-4">暂无赛段数据</p>
          <button @click="addStage" class="px-6 py-2.5 bg-amber-500 text-neutral-900 rounded-lg font-medium hover:bg-amber-600 transition-colors">
            创建第一个赛段
          </button>
        </div>
      </div>

      <div
        v-else-if="selection.type === 'TRANSITION' && selection.id >= 0 && stages[selection.id] && stages[selection.id + 1]"
        class="max-w-4xl mx-auto animate-fade-in w-full px-3 sm:px-0"
      >
        <TransitionConfig
          :source-stage-id="stages[selection.id].id"
          :source-stage-name="stages[selection.id].name"
          :target-stage-id="stages[selection.id + 1].id"
          :target-stage-name="stages[selection.id + 1].name"
          :transition-index="selection.id"
          :incoming="stages[selection.id + 1].incoming"
          :stage-names="stageNameMap"
          @confirmed="handleAdvancementConfirmed"
        />
      </div>

      <!-- 兜底:选中态异常或列表为空时给出空状态,避免界面卡死无响应 -->
      <div v-else class="flex items-center justify-center h-full">
        <div class="text-center">
          <p class="text-neutral-500 mb-4">暂无赛段数据</p>
          <button @click="addStage" class="px-6 py-2.5 bg-amber-500 text-neutral-900 rounded-lg font-medium hover:bg-amber-600 transition-colors">
            创建第一个赛段
          </button>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { ref, computed, markRaw, onMounted, onUnmounted } from 'vue';
import { Plus, ArrowRight, SlidersHorizontal, Trophy, Mic, Target, ListOrdered, GitFork, Swords } from 'lucide-vue-next';
import { useRoute } from 'vue-router';
import { ElMessage, ElMessageBox } from 'element-plus';
import { listStage, addStage as addStageApi, updateStageConfig as updateStageConfigApi, delStage as delStageApi } from '@/api/game/stage';
import { StageVO, StageForm, StageConfigForm } from '@/api/game/stage/types';
import { RosterVO } from '@/api/game/stage/rosterTypes';
import { subscribeTournamentEvents, unsubscribeTournamentEvents } from '@/utils/tournamentEventSse';
import { circleLabel } from '@/utils/circleLabel';
import StageSidebar from './stages/StageSidebar.vue';
import TransitionConfig from './TransitionConfig.vue';
import KnockoutStageConfig from './stages/KnockoutStageConfig.vue';
import AuditionStageConfig from './stages/AuditionStageConfig.vue';
import ArenaStageConfig from './stages/ArenaStageConfig.vue';
import FreeMatchStageConfig from './stages/FreeMatchStageConfig.vue';
import RankingStageConfig from './stages/RankingStageConfig.vue';
import StageCompetitorList from './stages/StageCompetitorList.vue';
import RosterFlowView from './RosterFlowView.vue';
import { StageMode, StageData, ConfigMode } from './stages/types';

// --- 类型定义 ---
interface Stage {
  members?: number;
  id: string;
  name: string;
  stageMode: string;
  format: string;
  teamCountStart: number;
  teamCountEnd: number;
  status: 'DRAFT' | 'GAMING' | 'SETTLED' | 'DISCARD';
  ruleConfig: string;
  prevStageId: string | null; // 上一赛段ID
  nextStageId: string | null; // 下一赛段ID
  remark?: string; // 备注
  isInitialized?: boolean; // 名单是否已锁定(已初始化/已排种子);空赛段不代表锁定
  tournamentId?: string; // 赛事ID
  incoming?: RosterVO[]; // 名单摘要(roster)
  /** 来源已全部结束但晋级者尚未确认(开赛按钮依赖以此为准,替代旧的"链上前驱是否结束") */
  awaitingAdvancement?: boolean;
  /** 赛事开启「跳过中间态确认」 */
  skipConfirm?: boolean;
}

// 通知父页面赛段链已变化(删除赛段后需要刷新大屏组件绑定)
const emit = defineEmits<{
  stagesChanged: [];
}>();

// --- 路由和数据加载 ---
const route = useRoute();
const tournamentId = ref<string | number>('');
const loading = ref(false);

// --- 状态数据 ---
const stages = ref<Stage[]>([]);

// --- 辅助函数 ---
// 安全的 ID 转换，过滤对象和无效值
const safeId = (id: any): string | null => {
  if (!id || typeof id === 'object') return null;
  return String(id);
};

// 海选为入口赛段,起始人数不设限;其余赛段展示计划起始人数
const stageStartText = (stage: Pick<Stage, 'stageMode' | 'teamCountStart'>) => {
  if (stage.stageMode === StageMode.AUDITION) return '不限';
  return stage.teamCountStart ?? 0;
};

/** 来源组列表(收敛模型:一行池内含多组;默认单组隐藏) */
const visibleGroups = (stage: Stage): any[] => {
  const rosters = stage.incoming || [];
  if (rosters.length === 0) return [];
  // 收敛模型:后端始终返回 config_json.groups,不做旧列回退
  const groupsOfRoster = (p: any): any[] => p?.groups ?? [];
  const groups = rosters.flatMap((p) => groupsOfRoster(p).map((g) => ({ ...p, ...g })));
  const first = groups[0];
  const isEntryCheckinGroup = (g: any): boolean => g.sourceStageId == null && (g.fillMode || '') === 'STREAM';
  const defaultOnly =
    groups.length === 1 &&
    (isEntryCheckinGroup(first) ||
      // 系统自动补的链式衔接按 generated 出处判断(不再看"source 是不是链上前一段"+长相)
      first.generated === 1);
  return defaultOnly ? [] : groups;
};

const incomingBadge = (stage: Stage): string => {
  const groups = visibleGroups(stage);
  if (groups.length === 0) return '';
  return groups.length > 1 ? `${groups.length}组来源` : '自定义来源';
};

const incomingTooltip = (stage: Stage): string => {
  return visibleGroups(stage)
    .map((g) => {
      const source = stages.value.find((s) => String(s.id) === String(g.sourceStageId));
      const name = source?.name || (g.sourceStageId == null ? '外部/签到' : '未知赛段');
      const result = g.resultFilter === 'ELIMINATED' ? '落选' : g.resultFilter === 'ADVANCE' ? '晋级' : g.resultFilter || '不限';
      const zone = g.zone ? zoneText(g.zone) : '';
      const rank = g.rankStart != null || g.rankEnd != null ? `${g.rankByZone ? '圈内' : '全场'}第${g.rankStart ?? ''}~${g.rankEnd ?? '末'}名` : '';
      const quota = g.quota && g.quota > 0 ? `取前${g.quota}` : '';
      const mode = g.fillMode === 'MANUAL' ? '手动' : g.fillMode === 'STREAM' ? '流式签到' : '自动';
      return [name, zone, result, rank, quota, mode].filter(Boolean).join('·');
    })
    .join('\n');
};

/** ZONE-2 → A圈(无法识别时原样返回) */
const zoneText = (zone?: string | null): string => {
  const m = /^ZONE-(\d+)$/.exec(zone || '');
  return m ? circleLabel(m[1]) : zone || '';
};

// --- 加载赛段数据 ---
const loadStages = async (keepSelection: boolean = false) => {
  const id = route.query.id;
  if (!id || Array.isArray(id)) {
    console.warn('⚠️ URL 中未找到 id 参数');
    return;
  }

  // 保存当前选中状态
  const currentSelection = keepSelection ? selection.value : null;

  tournamentId.value = String(id);
  loading.value = true;

  try {
    const { data } = await listStage({ tournamentId: tournamentId.value } as any);
    const loadedStages = (data || []).map((item: StageVO) => ({
      id: String(item.id),
      name: item.name,
      stageMode: item.stageMode,
      members: Number(item.members || 1),
      format: item.format,
      teamCountStart: item.teamCountStart,
      teamCountEnd: item.teamCountEnd,
      status: item.status as Stage['status'],
      ruleConfig: item.ruleConfig,
      prevStageId: safeId(item.prevStageId),
      nextStageId: safeId(item.nextStageId),
      remark: item.remark,
      isInitialized: item.isInitialized === 1,
      tournamentId: String(item.tournamentId || ''),
      incoming: item.incoming,
      awaitingAdvancement: item.awaitingAdvancement,
      skipConfirm: item.skipConfirm
    }));

    // 按照双向链表顺序排序
    if (loadedStages.length > 0) {
      // 创建 ID 到 Stage 的映射
      const stageMap = new Map<string, Stage>();
      loadedStages.forEach((stage) => stageMap.set(stage.id, stage));

      // 找到头节点（prevStageId 为 null 的节点）
      let headStage: Stage | null = null;
      for (const stage of loadedStages) {
        if (!stage.prevStageId) {
          headStage = stage;
          break;
        }
      }

      // 如果找不到头节点，可能链表有问题，使用原始顺序
      if (!headStage && loadedStages.length > 0) {
        console.warn('⚠️ 未找到链表头节点，使用原始顺序');
        stages.value = loadedStages;
      } else if (headStage) {
        // 从头节点开始遍历链表，按顺序排列
        const sortedStages: Stage[] = [];
        let currentStage: Stage | null = headStage;
        const visited = new Set<string>();

        while (currentStage && !visited.has(currentStage.id)) {
          sortedStages.push(currentStage);
          visited.add(currentStage.id);

          // 通过 nextStageId 找下一个节点
          if (currentStage.nextStageId) {
            currentStage = stageMap.get(currentStage.nextStageId) || null;
          } else {
            currentStage = null;
          }
        }

        // 如果有节点没有被访问到（链表不完整），追加到末尾
        if (sortedStages.length < loadedStages.length) {
          console.warn('⚠️ 链表不完整，部分节点使用原始顺序');
          for (const stage of loadedStages) {
            if (!visited.has(stage.id)) {
              sortedStages.push(stage);
            }
          }
        }

        stages.value = sortedStages;
      }
    } else {
      stages.value = loadedStages;
    }

    // 需要保留选中状态时:赛段按 id 保持,转场按索引保持(仅当索引仍有效)
    if (keepSelection && currentSelection) {
      if (currentSelection.type === 'STAGE') {
        const stillExists = stages.value.some((s) => String(s.id) === currentSelection.id);
        if (stillExists) {
          selection.value = currentSelection;
        } else if (stages.value.length > 0) {
          selection.value = { type: 'STAGE', id: String(stages.value[0].id) };
        }
      } else if (currentSelection.type === 'TRANSITION' && currentSelection.id < stages.value.length - 1) {
        selection.value = currentSelection;
      } else if (stages.value.length > 0) {
        selection.value = { type: 'STAGE', id: String(stages.value[0].id) };
      } else {
        // 赛段列表为空时兜底复位,避免停留在 TRANSITION 导致渲染崩溃
        selection.value = { type: 'STAGE', id: '' };
      }
    } else if (stages.value.length > 0) {
      // 默认选中第一个赛段
      selection.value = { type: 'STAGE', id: String(stages.value[0].id) };
    } else {
      selection.value = { type: 'STAGE', id: '' };
    }
    // 通知父页面:场景组件需要重新加载,自动清除对被删赛段的旧绑定
    emit('stagesChanged');
  } catch (error) {
    console.error('❌ 加载赛段数据失败:', error);
  } finally {
    loading.value = false;
  }
};

// 选中状态管理
type SelectionType = { type: 'STAGE'; id: string } | { type: 'TRANSITION'; id: number };
const selection = ref<SelectionType>({ type: 'STAGE', id: '' });

// 新建赛段模式
const isCreatingStage = ref(false);

// --- 新建赛段状态(中间区域两步流程) ---
const createStep = ref<1 | 2>(1);
const selectedCreateMode = ref<StageMode>(StageMode.KNOCKOUT);
const newStageData = ref({ name: '' });
const insertAfterStageId = ref<string | null>(null);
const insertAfterName = computed(() => {
  if (!insertAfterStageId.value) return '';
  return stages.value.find((s) => s.id === insertAfterStageId.value)?.name || '';
});

// 默认配置与类型列表(新建赛段时使用)
const defaultConfigs: Record<StageMode, any> = {
  [StageMode.KNOCKOUT]: { template: 'ROUND_16', format: 'BO1', teamsCount: 16, advanceCount: 8 },
  [StageMode.CAPTURE]: { template: 'ROUND_16', format: 'BO1', teamsCount: 16, advanceCount: 8 },
  [StageMode.AUDITION]: { advanceCondition: 'score', advanceCount: 16 },
  [StageMode.ARENA]: { format: 'BO1', scale: 8, drawBothScore: true, publishMode: 'AUTO' },
  [StageMode.FREE_MATCH]: { mode: 'FREE_MATCH', format: 'BO1', scoring: { type: 'WIN_LOSS_DRAW', matchMode: 'STANDARD' } },
  [StageMode.RANK]: {
    mode: 'RANK',
    scale: 32,
    advanceCount: 16,
    publishMode: 'AUTO',
    publishScope: 'ALL',
    showScore: true,
    scoreDisplay: 'TOTAL',
    scoring: {
      type: 'MULTI_DIM',
      matchMode: 'RANKING',
      refereeAggregateRule: 'SUM',
      aggregateRule: 'SUM',
      trimRatio: 0.1,
      dimensions: [
        { key: 'TECH', name: '技术', weight: 40, maxScore: 10 },
        { key: 'SHOW', name: '表现力', weight: 30, maxScore: 10 },
        { key: 'CREAT', name: '创意', weight: 30, maxScore: 10 }
      ]
    }
  }
};

const stageTypes = [
  { mode: StageMode.AUDITION, label: '海选赛', description: '海选晋级·人数不限', icon: Mic },
  { mode: StageMode.KNOCKOUT, label: '淘汰赛', description: '单败淘汰制', icon: Trophy },
  { mode: StageMode.CAPTURE, label: '俘虏赛', description: '胜方从败方选一人晋级', icon: Trophy },
  { mode: StageMode.ARENA, label: '擂台赛', description: 'SEVEN TO SMOKE', icon: Target },
  { mode: StageMode.RANK, label: '排名赛', description: '多维度打分排名', icon: ListOrdered },
  { mode: StageMode.FREE_MATCH, label: '自由对抗', description: '手动加场·手动晋级', icon: Swords }
];

const stageModeLabels: Record<string, string> = {
  [StageMode.KNOCKOUT]: '淘汰赛',
  [StageMode.CAPTURE]: '俘虏赛',
  [StageMode.AUDITION]: '海选赛',
  [StageMode.ARENA]: '擂台赛',
  [StageMode.RANK]: '排名赛',
  [StageMode.FREE_MATCH]: '自由对抗'
};
const getStageModeLabel = (mode: string) => stageModeLabels[mode] || mode;

const tempStage = ref<StageData>({
  id: 'temp',
  name: '',
  stageMode: StageMode.KNOCKOUT,
  status: 'DRAFT',
  ruleConfig: JSON.stringify(defaultConfigs[StageMode.KNOCKOUT]),
  teamCountStart: 0,
  teamCountEnd: 0
});

// 赛段配置组件映射
const stageConfigComponents = {
  [StageMode.KNOCKOUT]: markRaw(KnockoutStageConfig),
  [StageMode.CAPTURE]: markRaw(KnockoutStageConfig),
  [StageMode.AUDITION]: markRaw(AuditionStageConfig),
  [StageMode.FREE_MATCH]: markRaw(FreeMatchStageConfig),
  [StageMode.ARENA]: markRaw(ArenaStageConfig),
  [StageMode.RANK]: markRaw(RankingStageConfig)
};

// 获取赛段配置组件
const getStageConfigComponent = (stageMode: string) => {
  return stageConfigComponents[stageMode as StageMode] || null;
};

// --- Computed Helpers ---

const currentStage = computed(() => {
  if (selection.value.type !== 'STAGE') return null;
  return stages.value.find((s) => s.id === selection.value.id);
});

/** 赛段名映射(供转场工作区展示非相邻来源名称) */
const stageNameMap = computed<Record<string, string>>(() => Object.fromEntries(stages.value.map((s) => [String(s.id), s.name])));

/**
 * 是否展示"名单流向"展开按钮。
 * 重新开启:恢复"每赛段一列(赛段卡+池卡)"的既有版式,仅保留赛段卡右缘统一出线。
 */
const FLOW_VIEW_ENABLED = true;
const hasFlowView = computed(() => FLOW_VIEW_ENABLED && stages.value.some((s) => visibleGroups(s).length > 0));
const flowExpanded = ref(false);
/** 参赛选手卡片:展开后卡片随名单长度变高(整页滚动),不再卡片内滚动 */
const competitorExpanded = ref(false);

/** 点击流向图中的池:跳到其目标赛段的名单工作区(前驱箭头)或赛段编辑 */
const handleFlowOpenStage = (stageId: string) => {
  const idx = stages.value.findIndex((s) => String(s.id) === String(stageId));
  if (idx > 0) {
    selection.value = { type: 'TRANSITION', id: idx - 1 };
  } else if (idx === 0) {
    selection.value = { type: 'STAGE', id: String(stageId) };
  }
  isCreatingStage.value = false;
  flowExpanded.value = false;
};

// 计算当前配置模式
const currentConfigMode = computed<ConfigMode>(() => {
  if (isCreatingStage.value) {
    return ConfigMode.CREATE;
  }
  // 赛段开始(进行中/已结束/已取消)后:创建+初始配置只读,仅开始后参数可编辑
  const status = currentStage.value?.status;
  if (status === 'GAMING' || status === 'SETTLED' || status === 'DISCARD') {
    return ConfigMode.STARTED;
  }
  // 已创建但未开始(规划中/未开始):初始配置可继续修改
  return ConfigMode.INIT;
});

// --- Action Methods ---

const getStatusText = (status: Stage['status']) => {
  const statusMap = {
    'DRAFT': '规划中',
    'GAMING': '进行中',
    'SETTLED': '已结束',
    'DISCARD': '已取消'
  };
  return statusMap[status];
};

const selectStage = (id: string) => {
  // 如果处于新建模式，点击已有赛段会取消新建
  if (isCreatingStage.value) {
    isCreatingStage.value = false;
  }
  selection.value = { type: 'STAGE', id: String(id) };
};

const selectTransition = (index: number) => {
  // 如果处于新建模式，点击转场配置会取消新建
  if (isCreatingStage.value) {
    isCreatingStage.value = false;
  }
  // 无效索引(列表变更后)直接忽略,避免渲染阶段访问 undefined
  if (index < 0 || index >= stages.value.length - 1) return;
  selection.value = { type: 'TRANSITION', id: index };
};

/** 中间态确认晋级成功后:刷新赛段列表并自动跳转到下一赛段 */
const handleAdvancementConfirmed = async (targetStageId: string | number) => {
  if (targetStageId == null) return;
  await loadStages(true);
  selectStage(String(targetStageId));
};

const addStage = () => {
  // 进入新建赛段模式
  isCreatingStage.value = true;
  createStep.value = 1;
  insertAfterStageId.value = null;
  selectedCreateMode.value = StageMode.KNOCKOUT;
  newStageData.value = { name: '' };
  tempStage.value = {
    id: 'temp',
    name: '',
    stageMode: StageMode.KNOCKOUT,
    status: 'DRAFT',
    ruleConfig: JSON.stringify(defaultConfigs[StageMode.KNOCKOUT]),
    teamCountStart: 0,
    teamCountEnd: 0
  };
};

// 选择赛段类型:进入第二步配置
const selectCreateType = (mode: StageMode) => {
  selectedCreateMode.value = mode;
  const typeInfo = stageTypes.find((t) => t.mode === mode);
  newStageData.value.name = typeInfo?.label || '';
  tempStage.value = {
    id: 'temp',
    name: newStageData.value.name,
    stageMode: mode,
    members: 1,
    status: 'DRAFT',
    ruleConfig: JSON.stringify(defaultConfigs[mode]),
    teamCountStart: 0,
    teamCountEnd: 0
  };
  createStep.value = 2;
};

// 处理临时赛段更新(配置组件回写)
const handleTempStageUpdate = (updated: StageData) => {
  tempStage.value = { ...tempStage.value, ...updated };
};

/**
 * 排名赛创建校验:参赛人数、晋级名额必填,且至少配置一个评分维度。
 * 维度权重合计 100% 在「开始赛段」时统一校验(配置允许边改边存)。
 *
 * @returns 错误提示;null 表示通过
 */
const rankConfigError = (parsed: any): string | null => {
  const scale = Number(parsed?.scale);
  const advance = Number(parsed?.advanceCount);
  if (!Number.isFinite(scale) || scale < 2) return '请设置参赛人数(至少 2 人)';
  if (!Number.isFinite(advance) || advance < 1 || advance >= scale) return '请设置晋级名额(需大于 0 且小于参赛人数)';
  const dims = parsed?.scoring?.dimensions;
  if (!Array.isArray(dims) || dims.length === 0) return '请至少配置一个评分维度';
  if (dims.some((d: any) => !String(d?.name || '').trim())) return '请填写所有评分维度的名称';
  return null;
};

// 验证是否可以完成创建
const canCompleteCreate = computed(() => {
  if (!newStageData.value.name.trim()) return false;
  try {
    const parsed = JSON.parse(tempStage.value.ruleConfig);
    if ([StageMode.KNOCKOUT, StageMode.CAPTURE].includes(selectedCreateMode.value)) {
      const k = parsed.knockout || parsed;
      return k.teamsCount > 0 && k.advanceCount > 0;
    }
    if (selectedCreateMode.value === StageMode.AUDITION) {
      return parsed.advanceCount > 0;
    }
    if (selectedCreateMode.value === StageMode.ARENA) {
      return parsed.scale > 0 || parsed.challengerCount > 0;
    }
    if (selectedCreateMode.value === StageMode.RANK) {
      return rankConfigError(parsed) == null;
    }
    return true;
  } catch (e) {
    return false;
  }
});

// 完成创建:调用创建接口(末尾追加或中间插入)
const completeCreate = () => {
  if (!canCompleteCreate.value) return;
  handleCreateStage(selectedCreateMode.value, newStageData.value.name, 'DRAFT', tempStage.value.ruleConfig);
};

/**
 * 赛段人数(本段/晋级)在各赛制配置里的位置不同,统一在这里解析,避免只读顶层写成 0:
 *   KNOCKOUT → knockout.teamsCount / knockout.advanceCount
 *   AUDITION → 入口不限(start=0) / advanceCount
 *   RANK     → scale / advanceCount;  ARENA → scale / 1;  FREE_MATCH → 动态
 */
const resolveStageSize = (stageMode: StageMode, config: any): { start: number; end: number } => {
  const c = config || {};
  const ko = c.knockout ?? {};
  const num = (v: any) => Number(v) || 0;
  switch (stageMode) {
    case StageMode.AUDITION:
      return { start: 0, end: num(c.advanceCount ?? c.advanceQuota) };
    case StageMode.ARENA:
      return { start: num(c.scale), end: 1 };
    case StageMode.CAPTURE:
    case StageMode.KNOCKOUT:
      return { start: num(ko.teamsCount ?? c.teamsCount), end: num(ko.advanceCount ?? c.advanceCount) };
    case StageMode.RANK:
      return { start: num(c.scale), end: num(c.advanceCount ?? c.advanceQuota) };
    default:
      return { start: 0, end: 0 };
  }
};

// 处理新建赛段
const handleCreateStage = async (stageMode: StageMode, name: string, status: string, ruleConfig?: string) => {
  // 解析配置(如果有)或使用默认配置
  let config: any;
  if (ruleConfig) {
    try {
      config = JSON.parse(ruleConfig);
    } catch (e) {
      console.warn('Failed to parse ruleConfig, using default');
      config = {};
    }
  } else {
    // 默认配置(向后兼容)
    const defaultConfigs: Record<string, any> = {
      [StageMode.KNOCKOUT]: { template: 'ROUND_16', format: 'BO1', teamsCount: 16, advanceCount: 8 },
      [StageMode.CAPTURE]: { template: 'ROUND_16', format: 'BO1', teamsCount: 16, advanceCount: 8 },
      [StageMode.AUDITION]: { advanceCondition: 'score', advanceCount: 16 },
      [StageMode.ARENA]: { format: 'BO1', scale: 8, drawBothScore: true, publishMode: 'AUTO' },
      [StageMode.FREE_MATCH]: { mode: 'FREE_MATCH', format: 'BO1', scoring: { type: 'WIN_LOSS_DRAW', matchMode: 'STANDARD' } },
      [StageMode.RANK]: {
        mode: 'RANK',
        scale: 32,
        advanceCount: 16,
        publishMode: 'AUTO',
        publishScope: 'ALL',
        showScore: true,
        scoreDisplay: 'TOTAL',
        scoring: {
          type: 'MULTI_DIM',
          matchMode: 'RANKING',
          refereeAggregateRule: 'SUM',
          aggregateRule: 'SUM',
          trimRatio: 0.1,
          dimensions: [
            { key: 'TECH', name: '技术', weight: 40, maxScore: 10 },
            { key: 'SHOW', name: '表现力', weight: 30, maxScore: 10 },
            { key: 'CREAT', name: '创意', weight: 30, maxScore: 10 }
          ]
        }
      }
    };
    config = defaultConfigs[stageMode] || {};
  }

  // 插入位置只传意图(afterStageId = 插在这个赛段之后),不传 prev/next:
  // 前端的 nextStageId 是它本地的副本,回传后由后端写回就可能把链写歪,
  // 顺序一律由后端按现有链推导。
  let afterStageId: string | null = null;
  if (insertAfterStageId.value) {
    const insertAfterStage = stages.value.find((s) => String(s.id) === insertAfterStageId.value);
    if (insertAfterStage) {
      afterStageId = safeId(insertAfterStage.id);
    }
  } else if (stages.value.length > 0) {
    // 追加模式:插到当前链尾之后
    afterStageId = safeId(stages.value[stages.value.length - 1].id);
  }

  try {
    // 构建表单数据 - 只在值存在时才传递指针字段
    const size = resolveStageSize(stageMode, config);
    const formData: StageForm = {
      tournamentId: String(tournamentId.value),
      name: name,
      stageMode: stageMode,
      members: Number(tempStage.value.members || 1),
      // 海选为打分制,无 BO1/BO3;其余赛制按配置
      format: stageMode === StageMode.AUDITION ? '' : config.format || 'BO1',
      // 人数按赛制解析(见 resolveStageSize):各赛制配置里字段位置不同,只读顶层会写成 0
      teamCountStart: size.start,
      teamCountEnd: size.end,
      status: status,
      ruleConfig: ruleConfig || JSON.stringify(config),
      // 不传 isInitialized:该字段表示"名单已锁定/已排种子",由后端在开赛/落圈时写入,
      // 不属于赛段配置。新建赛段留空即按库默认 0,避免"填了配置"被误当成"名单已锁"。
      isInitialized: undefined
    };

    // 插入意图:不传指针,由后端把新赛段接到 afterStageId 之后
    if (afterStageId) {
      formData.afterStageId = afterStageId;
    }

    const { data } = await addStageApi(formData);
    const newId = String(data);

    // 重新加载赛段数据，确保所有链表指针都是正确的
    await loadStages();

    // 退出新建模式
    isCreatingStage.value = false;
    createStep.value = 1;
    insertAfterStageId.value = null;

    // 选中新赛段（确保新赛段已在列表中）
    const newStageExists = stages.value.some((s) => String(s.id) === newId);
    if (newStageExists) {
      selectStage(newId);
    } else {
      // 如果新赛段不在列表中，选中第一个
      if (stages.value.length > 0) {
        selectStage(stages.value[0].id);
      }
    }
  } catch (error) {
    console.error('❌ 创建赛段失败:', error);
  }
};

// 取消新建赛段
const handleCancelCreate = () => {
  isCreatingStage.value = false;
  createStep.value = 1;
  insertAfterStageId.value = null;

  // 如果有赛段,选中第一个;否则保持空状态
  if (stages.value.length > 0) {
    selectStage(stages.value[0].id);
  }
};

// 处理赛段更新
const handleStageUpdate = async (updatedStage: StageData) => {
  const index = stages.value.findIndex((s) => String(s.id) === String(updatedStage.id));
  if (index === -1) return;

  try {
    // 配置保存只走配置接口:不带 prevStageId / nextStageId。
    // 前端手里那份指针只是某一时刻的副本,回传后由后端写回就会把链(以及下游名单来源)改歪。
    // 赛段在链上的位置不允许调整,移动入口已移除。
    const formData: StageConfigForm = {
      name: updatedStage.name,
      stageMode: updatedStage.stageMode,
      members: updatedStage.members,
      teamCountStart: updatedStage.teamCountStart,
      teamCountEnd: updatedStage.teamCountEnd,
      status: updatedStage.status,
      ruleConfig: updatedStage.ruleConfig
      // 不回传 isInitialized:它由后端维护,前端本地值可能已过期,
      // 写回会把别处(开赛/落圈)刚置上的"名单已锁定"抹掉。
    };

    await updateStageConfigApi(updatedStage.id, formData);
    stages.value[index] = { ...stages.value[index], ...updatedStage } as Stage;
  } catch (error) {
    console.error('❌ 更新赛段失败:', error);
  }
};

const deleteStage = async () => {
  if (selection.value.type !== 'STAGE') return;

  const stageId = String(selection.value.id);
  const idx = stages.value.findIndex((s) => String(s.id) === stageId);
  if (idx === -1) return;

  // 破坏性操作二次确认:只允许删除未开始的空赛段,由后端再次校验参赛方和中间态名单
  const stageName = stages.value[idx]?.name || '该赛段';
  try {
    await ElMessageBox.confirm(`确定删除赛段「${stageName}」吗？仅未开始且没有参赛人员的赛段可以删除，操作不可恢复。`, '删除赛段', {
      confirmButtonText: '确定删除',
      cancelButtonText: '取消',
      type: 'warning',
      confirmButtonClass: 'el-button--danger'
    });
  } catch {
    // 取消删除
    return;
  }

  try {
    // 删除赛段（后端会自动维护链表指针）
    await delStageApi(stageId);
    // 删除后重新拉取:本地数组里的 prev/next 仍是旧链(如 16强.prev=已删的32强),
    // 不刷新的话后续任何一次赛段保存都会把悬空指针写回数据库
    await loadStages(true);

    // 选中下一个可用赛段
    if (stages.value.length > 0) {
      const nextIndex = Math.min(idx, stages.value.length - 1);
      selection.value = { type: 'STAGE', id: stages.value[nextIndex].id };
    } else {
      selection.value = { type: 'STAGE', id: '' };
    }
    ElMessage.success(`已删除赛段「${stageName}」`);
  } catch (error) {
    console.error('❌ 删除赛段失败:', error);
    notifyError(error, '删除赛段失败');
  }
};

// 供侧边栏使用的删除处理器
const handleDeleteStage = () => {
  deleteStage();
};

// 在指定赛段后插入新赛段:与正常新增一致,只是记录插入位置(创建时带上 prev/next 指针)
const insertStageAfter = (stageId: string) => {
  const stage = stages.value.find((s) => s.id === stageId);
  if (!stage || !stage.nextStageId) return;
  isCreatingStage.value = true;
  createStep.value = 1;
  insertAfterStageId.value = String(stage.id);
  selectedCreateMode.value = StageMode.KNOCKOUT;
  newStageData.value = { name: '' };
  tempStage.value = {
    id: 'temp',
    name: '',
    stageMode: StageMode.KNOCKOUT,
    status: 'DRAFT',
    ruleConfig: JSON.stringify(defaultConfigs[StageMode.KNOCKOUT]),
    teamCountStart: 0,
    teamCountEnd: 0
  };
};

// --- 生命周期 ---
onMounted(() => {
  loadStages();
  const tid = route.query.id;
  if (tid && !Array.isArray(tid)) {
    // 订阅赛事事件通道:导播台/裁判端的赛程变动实时同步到管理端
    subscribeTournamentEvents(tid, handleTournamentEvent);
  }
});

onUnmounted(() => {
  const tid = route.query.id;
  if (tid && !Array.isArray(tid)) {
    unsubscribeTournamentEvents(tid, handleTournamentEvent);
  }
});

/** 赛事事件回调:重连补偿(null)或非纯打分事件时刷新赛段列表(loading 无视觉闪烁) */
const handleTournamentEvent = (data: any) => {
  if (!data || data.type !== 'scores') {
    loadStages(true);
  }
};
</script>

<style scoped>
.custom-scrollbar::-webkit-scrollbar {
  height: 6px;
}
.custom-scrollbar::-webkit-scrollbar-track {
  background: #171717;
}
.custom-scrollbar::-webkit-scrollbar-thumb {
  background: #404040;
  border-radius: 3px;
}

.animate-fade-in {
  animation: fadeIn 0.3s ease-out;
}
@keyframes fadeIn {
  from {
    opacity: 0;
    transform: translateY(5px);
  }
  to {
    opacity: 1;
    transform: translateY(0);
  }
}

.selected-glow {
  filter: drop-shadow(0 0 8px rgba(245, 158, 11, 0.15));
}
</style>

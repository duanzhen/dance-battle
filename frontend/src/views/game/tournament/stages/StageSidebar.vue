<template>
  <div class="stage-sidebar">
    <!-- 头部 -->
    <div class="px-6 py-4 border-b border-neutral-800">
      <div class="flex items-center gap-2">
        <Settings class="w-4 h-4 text-neutral-400" />
        <h3 class="text-sm font-bold text-neutral-400 uppercase tracking-wider">通用配置</h3>
      </div>
    </div>

    <!-- 正常模式: 编辑已有赛段 -->
    <div class="p-6 space-y-6">
      <!-- 赛段名称 -->
      <div>
        <label class="text-xs text-neutral-500 mb-2 block">赛段名称</label>
        <input
          v-model="localStage.name"
          class="w-full bg-black border border-neutral-700 rounded-lg p-2.5 text-sm text-white focus:border-amber-500 focus:outline-none transition-colors"
          placeholder="输入赛段名称"
          @change="handleUpdate"
        />
      </div>

      <!-- 赛段状态:由流程操作自动流转,只读展示 -->
      <div>
        <label class="text-xs text-neutral-500 mb-2 block">赛段状态</label>
        <div class="bg-black border border-neutral-800 rounded-lg p-2.5 text-sm font-bold" :class="statusTextClass">
          {{ statusLabel }}
        </div>
      </div>

      <!-- 赛段类型 (只读) -->
      <div>
        <label class="text-xs text-neutral-500 mb-2 block">赛段类型</label>
        <div class="bg-black border border-neutral-800 rounded-lg p-2.5 text-sm text-neutral-400">
          {{ getStageModeLabel(localStage.stageMode) }}
        </div>
      </div>

      <!-- 选手数量预览 -->
      <div class="bg-black/50 border border-neutral-800 rounded-lg p-3">
        <div class="text-xs text-neutral-500 mb-1">参赛席位</div>
        <div class="flex items-center justify-between text-sm">
          <span class="text-neutral-400">起始</span>
          <span class="text-white font-mono">
            {{ localStage.stageMode === StageMode.AUDITION ? '不限' : localStage.teamCountStart }}
          </span>
        </div>
        <div class="w-full h-px bg-neutral-800 my-2"></div>
        <div class="flex items-center justify-between text-sm">
          <span class="text-neutral-400">晋级</span>
          <span class="text-amber-500 font-mono">{{ localStage.teamCountEnd }}</span>
        </div>
      </div>

      <label v-if="!localStage.prevStageId && localStage.status === 'DRAFT'" class="block text-xs text-neutral-400">
        每队签到人数上限
        <el-input-number v-model="localStage.members" :min="1" :precision="0" size="small" class="mt-2" @change="handleUpdate" />
        <span class="block mt-1 text-neutral-500">同一号码为一队，不限制后续俘虏人数</span>
      </label>

      <!-- 流程生命周期操作 -->
      <div class="pt-4 border-t border-neutral-800 space-y-2">
        <div class="text-xs text-neutral-500 mb-1">流程操作</div>
        <button
          v-if="localStage.status === 'DRAFT'"
          @click="doStart"
          :disabled="lifecycleLoading || !canStartStage"
          :title="canStartStage ? '将自动初始化并生成对阵' : '晋级者尚未确认，请先在中间态确认名单'"
          class="w-full py-2.5 text-sm font-medium rounded-lg bg-amber-500 text-white hover:bg-amber-600 transition-colors disabled:opacity-50"
        >
          开始赛段
        </button>
        <p v-if="localStage.status === 'DRAFT' && !canStartStage" class="text-[10px] text-neutral-500 leading-relaxed">
          名单来源已全部结束，晋级者尚未确认。请先在「中间态」确认晋级，确认后「开始赛段」将自动可用。
        </p>
        <p v-else-if="localStage.status === 'DRAFT'" class="text-[10px] text-neutral-500 leading-relaxed">
          点击「开始赛段」将根据初始化并生成对阵；依赖按名单来源(出口配置)判定。
        </p>
        <button
          v-if="localStage.status === 'GAMING'"
          @click="doComplete"
          :disabled="lifecycleLoading"
          class="w-full py-2.5 text-sm font-medium rounded-lg bg-green-600 text-white hover:bg-green-700 transition-colors disabled:opacity-50"
        >
          完成赛段
        </button>
      </div>

      <!-- 海选:裁判由「圈配置」按圈指定,这里不再单独配置裁判组(避免两处口径) -->
      <div v-if="localStage.id && isAudition" class="pt-4 border-t border-neutral-800 space-y-1">
        <div class="flex items-center justify-between">
          <span class="text-xs text-neutral-500">裁判</span>
          <span class="text-[10px] text-neutral-600">由圈配置决定</span>
        </div>
        <p class="text-[10px] text-neutral-600 leading-relaxed">
          海选的裁判按圈指定：在左侧配置面板点该圈的「编辑」，在向导第 1 步勾选本圈裁判（可多选）。
        </p>
      </div>

      <!-- 裁判组(非海选:整段共用一套裁判) -->
      <div v-else-if="localStage.id" class="pt-4 border-t border-neutral-800 space-y-2">
        <div class="flex items-center justify-between">
          <span class="text-xs text-neutral-500">裁判组</span>
          <span class="text-[10px] text-neutral-600">{{ selectedRefereeIds.length }} 人</span>
        </div>
        <div v-if="refereeList.length === 0" class="text-[10px] text-neutral-600 py-1">暂无裁判，请先在裁判组中添加</div>
        <div v-else class="max-h-36 overflow-y-auto space-y-1 custom-scrollbar">
          <label
            v-for="ref in refereeList"
            :key="ref.id"
            class="flex items-center gap-2 px-2 py-1.5 rounded transition-colors"
            :class="refereesLocked ? 'cursor-not-allowed opacity-50' : 'cursor-pointer hover:bg-neutral-800/50'"
          >
            <input
              type="checkbox"
              :checked="selectedRefereeIds.includes(String(ref.id))"
              :disabled="refereesLocked"
              @change="toggleReferee(String(ref.id))"
              class="w-3.5 h-3.5 rounded border-neutral-600 bg-neutral-800 text-amber-500 focus:ring-0 focus:ring-offset-0"
            />
            <span class="text-xs text-neutral-300 truncate">{{ ref.name }}</span>
          </label>
        </div>
        <!-- 赛段已开始:裁判锁定(开赛前必须每圈配好裁判,开赛后增减会让分数不可比) -->
        <p v-if="refereesLocked" class="text-[10px] text-amber-500/80 leading-relaxed pt-1">
          本赛段已开始,裁判配置已锁定。中途增减裁判会导致同场选手由不同数量的裁判打分,分数不可比。
        </p>
        <button
          v-if="refereeDirty && !refereesLocked"
          @click="saveRefereeAssignment"
          :disabled="savingReferees"
          class="w-full py-1.5 text-xs font-medium rounded bg-amber-500/10 text-amber-500 border border-amber-500/20 hover:bg-amber-500/20 transition-colors"
        >
          {{ savingReferees ? '保存中...' : '保存裁判分配' }}
        </button>
      </div>

      <!-- 删除按钮 -->
      <div class="pt-4 border-t border-neutral-800">
        <button
          @click="handleDelete"
          :disabled="!canDelete"
          class="w-full py-2.5 text-sm font-medium rounded-lg transition-colors border"
          :class="
            canDelete
              ? 'text-red-500 border-red-900/30 hover:bg-red-900/10 hover:border-red-900/50'
              : 'text-neutral-600 border-neutral-800 cursor-not-allowed opacity-50'
          "
        >
          {{ canDelete ? '删除此赛段' : '无法删除' }}
        </button>
        <p v-if="!canDelete" class="text-xs text-neutral-600 mt-2 text-center">
          {{ getDeleteDisabledReason() }}
        </p>
      </div>

      <!-- 撤销赛段数据:低频且容易误触,弱化成最底部的小字文本按钮(说明放 title) -->
      <div v-if="localStage.status !== 'DISCARD'" class="pt-2 text-center">
        <button
          @click="doUndoStageData"
          :disabled="lifecycleLoading"
          class="inline-block text-[11px] font-normal leading-none bg-transparent p-0 text-neutral-600 underline decoration-neutral-800 underline-offset-2 transition-colors hover:!bg-transparent hover:!text-red-400 hover:decoration-red-400/50 disabled:opacity-40"
          title="数据出错时用:删除本赛段下属的全部比赛数据,整体退回「中间态还没确认」,可重新调整后再次确认名单"
        >
          撤销赛段数据
        </button>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { ref, watch, computed, reactive } from 'vue';
import { Settings } from 'lucide-vue-next';
import { ElMessage, ElMessageBox } from 'element-plus';
import { startStage, completeStage, resetStageToDraft } from '@/api/game/stage/lifecycle';
import { listReferee } from '@/api/game/referee';
import { getStageRefereeIds, assignStageReferees } from '@/api/game/refereeStage';
import { StageData, StageMode } from './types';

// Props
const props = defineProps<{
  stage: StageData | null;
  stages?: Array<{
    id: number | string;
    name: string;
    status: string;
    prevStageId?: string | number | null;
  }>;
}>();

// Emits
const emit = defineEmits<{
  update: [stage: StageData];
  delete: [];
  refresh: [];
}>();

// 本地数据
const localStage = ref<StageData>(props.stage || ({} as StageData));

// 上一赛段:由父级传入的有序赛段列表反查(流程规范:上一赛段未结束不可开始下一赛段)
const prevStage = computed(() => {
  const cur = props.stages?.find((s) => String(s.id) === String(localStage.value.id));
  if (!cur?.prevStageId) return null;
  return props.stages?.find((s) => String(s.id) === String(cur.prevStageId)) || null;
});
/**
 * 能否开始本赛段:依赖以名单来源(出口配置)为准,不再看链上的"上一赛段"。
 * 来源已全部结束但晋级者未确认时 awaitingAdvancement 为真,需先在中间态确认名单;
 * 赛事开启「跳过中间态确认」时点击会弹窗自动确认后再开始。来源未结束时按钮可点,
 * 由后端拦下并点名还差哪几段(与手机导播台同一口径)。
 */
const canStartStage = computed(() => {
  if (localStage.value.status !== 'DRAFT') return false;
  if (localStage.value.awaitingAdvancement && !localStage.value.skipConfirm) return false;
  return true;
});
/** 入口赛段(链上第一个):没有中间态,撤销时人不变、只清比赛与判罚数据 */
const isEntryStage = computed(() => !prevStage.value);

// 赛段类型标签映射
const stageModeLabels: Record<string, string> = {
  [StageMode.KNOCKOUT]: '淘汰赛',
  [StageMode.CAPTURE]: '俘虏赛',
  [StageMode.AUDITION]: '海选赛',
  [StageMode.ARENA]: '擂台赛',
  [StageMode.RANK]: '排名赛',
  [StageMode.FREE_MATCH]: '自由对抗'
};

// 赛段状态:由流程操作(开始赛段/完成赛段/计算晋级)自动流转,仅展示
const statusLabel = computed(() => {
  const map: Record<string, string> = {
    DRAFT: '规划中',
    GAMING: '进行中',
    SETTLED: '已结束',
    DISCARD: '已取消'
  };
  return map[localStage.value.status] || localStage.value.status || '—';
});
const statusTextClass = computed(() => {
  const map: Record<string, string> = {
    DRAFT: 'text-neutral-400',
    GAMING: 'text-green-400',
    SETTLED: 'text-neutral-300',
    DISCARD: 'text-red-400'
  };
  return map[localStage.value.status] || 'text-neutral-400';
});

// 仅未开始的草稿赛段可删除;是否为空由后端按参赛方和中间态名单统一校验
const canDelete = computed(() => {
  return localStage.value.status === 'DRAFT';
});

// 获取删除禁用原因
const getDeleteDisabledReason = () => {
  if (localStage.value.status === 'GAMING') return '赛段进行中,无法删除';
  if (localStage.value.status === 'SETTLED') return '赛段已结束,无法删除';
  return '只有未开始的草稿赛段可以删除';
};

// 获取赛段类型标签
const getStageModeLabel = (mode: string) => {
  return stageModeLabels[mode] || mode;
};

// 更新处理
const handleUpdate = () => {
  if (localStage.value) {
    emit('update', localStage.value);
  }
};

// 删除处理
const handleDelete = () => {
  if (canDelete.value) {
    emit('delete');
  }
};

// ===== 流程生命周期操作 =====
const lifecycleLoading = ref(false);
const runLifecycle = async (fn: () => Promise<any>, successStatus?: string, successMsg?: string) => {
  if (!localStage.value?.id) {
    ElMessage.warning('请先保存赛段');
    return;
  }
  lifecycleLoading.value = true;
  try {
    await fn();
    if (successStatus) {
      localStage.value.status = successStatus as any;
    }
    ElMessage.success(successMsg || '操作成功');
    emit('update', localStage.value);
    emit('refresh');
  } catch (e: any) {
    notifyError(e, '操作失败');
  } finally {
    lifecycleLoading.value = false;
  }
};
const doStart = async () => {
  if (!localStage.value?.id) return;
  try {
    await ElMessageBox.confirm(`确认开始赛段「${localStage.value.name}」？将自动初始化并生成对阵。`, '开始赛段', {
      type: 'warning',
      confirmButtonText: '确认开始',
      cancelButtonText: '取消'
    });
  } catch {
    return;
  }
  runLifecycle(() => startStage(localStage.value.id), 'GAMING', '赛段已开始');
};
const doComplete = async () => {
  if (!localStage.value?.id) {
    ElMessage.warning('请先保存赛段');
    return;
  }
  lifecycleLoading.value = true;
  try {
    const res: any = await completeStage(localStage.value.id);
    const result = res?.data;
    if (result?.completed || result?.status === 'SETTLED') {
      localStage.value.status = 'SETTLED';
      ElMessage.success('赛段已完成');
    } else if (result?.tiebreaker) {
      // 同分加赛必须弹窗:加赛场次是刚生成的,导播要立刻安排裁判打分,
      // 一闪而过的 toast 会让人以为赛段已经结束了。
      ElMessageBox.alert(result?.message || '海选出现同分,需要加赛,请裁判完成加赛打分后再点「完成赛段」。', '需要加赛', {
        type: 'warning',
        confirmButtonText: '知道了'
      }).catch(() => {});
    } else {
      // 结算未完成不是错误:后端统一返回 completed=false + 可直接展示的原因
      // (如「海选还有 3 位选手未打分(…),判完才能结束赛段」)
      ElMessage.warning(result?.message || '赛段仍有未完成场次,完成全部判罚后才能结束赛段');
    }
    emit('update', localStage.value);
    emit('refresh');
  } catch (e: any) {
    notifyError(e, '操作失败');
  } finally {
    lifecycleLoading.value = false;
  }
};

/** 撤销赛段数据:删掉本赛段下属全部比赛数据,退回「中间态还没确认」 */
const doUndoStageData = async () => {
  if (!localStage.value?.id) {
    ElMessage.warning('请先保存赛段');
    return;
  }
  try {
    await ElMessageBox.confirm(
      `确认撤销赛段「${localStage.value.name}」的数据？\n\n` +
        '将删除本赛段下属的全部比赛数据（场次、轮次、参赛明细、裁判、打分）。\n' +
        (isEntryStage.value
          ? '这是入口赛段（没有中间态）：参赛人保持不变，只清掉比赛与判罚数据，可以直接重新开赛。\n'
          : '本赛段退回「中间态还没确认」，需要重新调整并确认名单后再开赛。\n') +
        '撤销只能从后往前：后面的赛段如果还在进行中/已结束，需要先撤销后面的赛段。',
      '撤销赛段数据',
      { type: 'warning', confirmButtonText: '确认撤销', cancelButtonText: '取消' }
    );
  } catch {
    return;
  }
  runLifecycle(
    () => resetStageToDraft(localStage.value.id),
    'DRAFT',
    isEntryStage.value ? '赛段数据已撤销,参赛人保持不变' : '赛段数据已撤销,已退回中间态未确认'
  );
};

// ===== 裁判分配 =====
const refereeList = ref<{ id: string | number; name: string }[]>([]);
const selectedRefereeIds = ref<string[]>([]);
const originalRefereeIds = ref<string[]>([]);
const refereeDirty = computed(() => {
  const sorted = [...selectedRefereeIds.value].sort();
  const orig = [...originalRefereeIds.value].sort();
  return sorted.join(',') !== orig.join(',');
});
const savingReferees = ref(false);
/**
 * 裁判锁定:赛段一旦开始(非 DRAFT)就不能再改裁判。
 * 与后端一致——开赛前必须每圈配好裁判,开赛后增减会让同场选手由不同数量的裁判打分,分数不可比。
 */
const refereesLocked = computed(() => localStage.value.status !== 'DRAFT');
/** 海选:裁判在圈配置里逐圈指定,通用配置不提供裁判组 */
const isAudition = computed(() => localStage.value.stageMode === 'AUDITION');

const loadRefereeList = async (tournamentId: string | number) => {
  try {
    const res = await listReferee({ tournamentId } as any);
    refereeList.value = ((res.data as any)?.data || (res.data as any) || []).map((r: any) => ({ id: r.id, name: r.name }));
  } catch {
    refereeList.value = [];
  }
};

const loadRefereeAssignments = async (stageId: string | number) => {
  try {
    const res = await getStageRefereeIds(stageId);
    const ids = (res.data || []).map(String);
    selectedRefereeIds.value = ids;
    originalRefereeIds.value = [...ids];
  } catch {
    selectedRefereeIds.value = [];
    originalRefereeIds.value = [];
  }
};

const toggleReferee = (refereeId: string) => {
  const idx = selectedRefereeIds.value.indexOf(refereeId);
  if (idx >= 0) {
    selectedRefereeIds.value.splice(idx, 1);
  } else {
    selectedRefereeIds.value.push(refereeId);
  }
};

const saveRefereeAssignment = async () => {
  if (!localStage.value.id) return;
  savingReferees.value = true;
  try {
    const tournamentId = localStage.value.tournamentId;
    if (!tournamentId) {
      ElMessage.warning('无法获取赛事ID');
      return;
    }
    await assignStageReferees({
      stageId: localStage.value.id,
      tournamentId,
      refereeIds: selectedRefereeIds.value
    });
    originalRefereeIds.value = [...selectedRefereeIds.value];
    ElMessage.success('裁判分配已保存');
  } catch (e: any) {
    notifyError(e, '保存失败');
  } finally {
    savingReferees.value = false;
  }
};

// 监听 props 变化
watch(
  () => props.stage,
  () => {
    if (props.stage) {
      localStage.value = { ...props.stage };
    }
  },
  { deep: true }
);

// 监听赛段变化，加载裁判分配
watch(
  () => localStage.value.id,
  (newId) => {
    if (newId && localStage.value.tournamentId) {
      loadRefereeList(localStage.value.tournamentId);
      loadRefereeAssignments(newId);
    }
  },
  { immediate: true }
);
</script>

<style scoped>
.stage-sidebar {
  height: 100%;
  display: flex;
  flex-direction: column;
}

.type-button {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  padding: 16px 12px;
  background: #0a0a0a;
  border: 2px solid #262626;
  border-radius: 8px;
  cursor: pointer;
  transition: all 0.2s;
  text-align: center;
}

.type-button:hover {
  border-color: #404040;
  background: #171717;
}

.type-button.selected {
  border-color: #f59e0b;
  background: rgba(245, 158, 11, 0.1);
}
</style>

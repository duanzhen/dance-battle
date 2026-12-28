<template>
  <div class="fixed inset-0 bg-neutral-950 text-neutral-200 font-sans flex flex-col overflow-hidden select-none">
    <!--
      三列网格:左右两列等宽(1fr),中间列按计时器宽度自适应 —— 计时器永远在正中间;
      状态点与重置按钮各自装在同宽的 32px 方盒里、与中间列间距相同,所以两侧到计时器的距离一致。
    -->
    <header
      class="h-[58px] bg-neutral-900 border-b border-neutral-800 grid grid-cols-[minmax(0,1fr)_auto_minmax(0,1fr)] items-center px-4 shrink-0 z-20"
    >
      <div class="flex items-center gap-2 min-w-0">
        <img :src="logo" class="w-6 h-6 rounded object-contain shrink-0" alt="logo" />
        <span class="font-bold text-xs text-neutral-300 truncate">{{ tournamentName || '手机导播台' }}</span>
        <!-- 计时状态点:装在与重置按钮同宽的盒子里居中,保证左右对称 -->
        <span class="ml-auto w-8 h-8 flex items-center justify-center shrink-0">
          <span class="w-1.5 h-1.5 rounded-full" :class="stopwatchRunning ? 'bg-red-500 animate-pulse' : 'bg-neutral-600'"></span>
        </span>
      </div>
      <!-- 中:大号计时器(绝对居中) -->
      <button
        @click="toggleStopwatch"
        title="开始 / 暂停计时"
        class="font-mono text-[36px] font-black leading-none text-amber-400 tabular-nums bg-transparent border-0 cursor-pointer active:opacity-60 transition-opacity"
      >
        {{ stopwatchText }}
      </button>
      <div class="flex items-center gap-2 min-w-0">
        <button
          @click="resetStopwatch"
          title="清空计时"
          class="w-8 h-8 flex items-center justify-center rounded text-neutral-600 hover:text-neutral-400 hover:bg-neutral-800/70 active:opacity-50 transition-colors bg-transparent border-0 cursor-pointer shrink-0"
        >
          <el-icon :size="16"><TimerReset /></el-icon>
        </button>
        <!-- 右上角连接标识:绿=已连上(20s 内有心跳)/ 黄呼吸=连接中 / 红=连接失败 -->
        <SseLiveBadge class="ml-auto shrink-0" :status="sseStatus" />
      </div>
    </header>

    <div v-if="authError" class="flex-1 flex items-center justify-center">
      <div class="text-center px-6">
        <div class="w-12 h-12 rounded-full bg-red-600/20 border border-red-600/30 flex items-center justify-center mx-auto mb-3">
          <svg class="w-6 h-6 text-red-500" fill="none" stroke="currentColor" viewBox="0 0 24 24">
            <path
              stroke-linecap="round"
              stroke-linejoin="round"
              stroke-width="2"
              d="M12 9v2m0 4h.01m-6.938 4h13.856c1.54 0 2.502-1.667 1.732-2.5L13.732 4c-.77-.833-1.964-.833-2.732 0L4.082 16.5c-.77.833.192 2.5 1.732 2.5z"
            />
          </svg>
        </div>
        <p class="text-sm text-red-400 font-bold mb-1">认证失败</p>
        <p class="text-xs text-neutral-500">{{ authError }}</p>
      </div>
    </div>

    <div v-else class="flex-1 flex flex-col overflow-hidden">
      <div class="flex-none px-4 pt-3 pb-2">
        <h3 class="text-[10px] font-bold text-neutral-500 uppercase tracking-wider flex items-center gap-2">
          <Layers class="w-3.5 h-3.5" /> 赛段流程
        </h3>
      </div>

      <div class="flex-none px-2 overflow-x-auto custom-scrollbar-x">
        <div class="flex items-center gap-2 pb-2 min-w-max">
          <button
            v-for="(stage, index) in stages"
            :key="stage.id"
            @click="selectStage(stage.id)"
            class="flex-none w-32 py-3 px-3 rounded-xl border-2 transition-all duration-200 text-left"
            :class="[
              selectedStageId === stage.id ? 'border-amber-500 bg-amber-500/5' : 'border-neutral-800 bg-neutral-900/50',
              stage.status === 'GAMING' && selectedStageId !== stage.id ? 'border-green-500/30' : ''
            ]"
          >
            <div class="flex items-center justify-between mb-1">
              <span class="text-[9px] font-mono text-neutral-500">赛段 {{ index + 1 }}</span>
              <span
                class="text-[8px] font-bold px-1.5 py-0.5 rounded-full"
                :class="{
                  'bg-blue-600/20 text-blue-400': stage.status === 'DRAFT',
                  'bg-green-600/20 text-green-400': stage.status === 'GAMING',
                  'bg-amber-600/20 text-amber-400': stage.status === 'SETTLED',
                  'bg-red-600/20 text-red-400': stage.status === 'DISCARD'
                }"
              >
                {{ getStatusText(stage.status) }}
              </span>
            </div>
            <h4 class="text-xs font-bold truncate" :class="selectedStageId === stage.id ? 'text-white' : 'text-neutral-300'">
              {{ stage.name }}
            </h4>
            <div class="flex items-center gap-1 mt-1 text-[9px] text-neutral-500">
              <span>{{ stageStartText(stage) }}</span>
              <ChevronRight class="w-2.5 h-2.5" />
              <span class="text-amber-500">{{ stage.teamCountEnd }}</span>
            </div>
          </button>
        </div>
      </div>

      <div class="flex-1 overflow-y-auto px-4 pt-2 pb-4" v-if="currentStage">
        <div class="bg-neutral-900 rounded-xl border border-neutral-800 overflow-hidden">
          <div class="px-4 py-3 border-b border-neutral-800 flex items-center justify-between">
            <div>
              <h4 class="text-sm font-bold text-white">{{ currentStage.name }}</h4>
            </div>
            <span
              class="text-[10px] font-bold px-2 py-1 rounded"
              :class="{
                'bg-blue-600/20 text-blue-400': currentStage.status === 'DRAFT',
                'bg-green-600/20 text-green-400': currentStage.status === 'GAMING',
                'bg-amber-600/20 text-amber-400': currentStage.status === 'SETTLED',
                'bg-red-600/20 text-red-400': currentStage.status === 'DISCARD'
              }"
            >
              {{ getStatusText(currentStage.status) }}
            </span>
          </div>

          <div class="p-4">
            <div class="grid grid-cols-2 gap-2">
              <button
                @click="handleStartStage"
                :disabled="!canStart"
                class="py-2.5 px-3 rounded-lg text-xs font-bold transition-all duration-200 flex items-center justify-center gap-1.5"
                :class="
                  canStart
                    ? 'bg-green-600/20 text-green-400 border border-green-600/30 active:bg-green-600/30'
                    : 'bg-neutral-800 text-neutral-600 border border-neutral-800 cursor-not-allowed'
                "
              >
                <Play class="w-3.5 h-3.5" /> 开始赛段
              </button>
              <button
                @click="handleComplete"
                :disabled="currentStage.status !== 'GAMING'"
                class="py-2.5 px-3 rounded-lg text-xs font-bold transition-all duration-200 flex items-center justify-center gap-1.5"
                :class="
                  canComplete
                    ? 'bg-amber-600/20 text-amber-400 border border-amber-600/30 active:bg-amber-600/30'
                    : 'bg-neutral-800 text-neutral-600 border border-neutral-800 cursor-not-allowed'
                "
              >
                <CircleCheck class="w-3.5 h-3.5" /> 完成赛段
              </button>
              <button
                v-if="isFreeMatchStage && currentStage.status === 'GAMING'"
                @click="openAddFreeMatch"
                class="py-2.5 px-3 rounded-lg text-xs font-bold transition-all duration-200 flex items-center justify-center gap-1.5 bg-amber-600/15 text-amber-400 border border-amber-600/30 active:bg-amber-600/30"
              >
                <Swords class="w-3.5 h-3.5" /> 添加对战
              </button>
              <button
                v-if="isFreeMatchStage && currentStage.status === 'GAMING'"
                @click="openAdvancePicker"
                class="py-2.5 px-3 rounded-lg text-xs font-bold transition-all duration-200 flex items-center justify-center gap-1.5 bg-blue-600/15 text-blue-400 border border-blue-600/30 active:bg-blue-600/30"
              >
                <CircleCheck class="w-3.5 h-3.5" /> 选择晋级
              </button>
              <button
                v-if="currentStage.stageMode === 'ARENA' && currentStage.status === 'GAMING'"
                @click="openTempWithdraw"
                class="py-2.5 px-3 rounded-lg text-xs font-bold transition-all duration-200 flex items-center justify-center gap-1.5 bg-red-600/15 text-red-400 border border-red-600/30 active:bg-red-600/30"
              >
                临时弃权
              </button>
            </div>

            <p v-if="currentStage && !canStart && currentStage.status === 'DRAFT'" class="mt-3 text-[10px] text-neutral-500 leading-relaxed">
              <template v-if="currentStage.awaitingAdvancement">
                名单来源已全部结束，晋级者尚未确认。请先在管理端「中间态」确认晋级，确认后「开始赛段」将自动可用。
              </template>
              <template v-else>名单来源尚未全部结束（依赖以出口配置为准，不一定是「上一赛段」），来源结束后方可开始本赛段。 </template>
            </p>

            <div v-if="currentStage.status === 'DRAFT'" class="mt-3 p-3 rounded-lg bg-blue-500/5 border border-blue-500/10">
              <p v-if="currentStage.stageMode === 'ARENA'" class="text-[10px] text-blue-400/70">
                点击「开始赛段」将自动创建第一场对决；之后每场判完，场次列表底部会自动出现「下一场」卡片，点卡片里的「开始」即开赛。胜者守擂、败者排到队尾，平局时擂主与挑战者均排到队尾。
              </p>
              <p v-if="isDirectorJudge" class="text-[10px] text-amber-400/80">
                本赛段为「导播台直接判定」：每场在下方场次卡片点「左胜 / 平 / 右胜」即可，裁判端不显示场次。
              </p>
              <p v-if="isFreeMatchStage" class="text-[10px] text-blue-400/70">
                自由对抗:名单确定后点「开始赛段」即可;比赛中点「添加对战」选两名选手生成一场,裁判正常判罚,系统只记录对战与结果;结束前点「选择晋级」手动勾选晋级者(人数不限)。
              </p>
              <p v-else class="text-[10px] text-blue-400/70">
                <template v-if="currentStage.awaitingAdvancement && currentStage.skipConfirm">
                  已开启「跳过中间态确认」：点击「开始赛段」将弹窗确认，自动按当前预排确认晋级并生成对阵。
                </template>
                <template v-else>
                  晋级选手需先在管理端「中间态」确认；确认后点击「开始赛段」将自动初始化并生成对阵，淘汰赛场次保持待开始、逐场点「开始」。
                </template>
              </p>
            </div>
            <div v-if="currentStage.status === 'GAMING'" class="mt-3 p-3 rounded-lg bg-green-500/5 border border-green-500/10">
              <p v-if="isFreeMatchStage" class="text-[10px] text-green-400/70">
                赛段进行中:点「添加对战」选两名选手开新场;逐场判完后点「选择晋级」勾选晋级者,再点"完成赛段"。
              </p>
              <p v-else-if="isDirectorJudge" class="text-[10px] text-amber-400/80">
                赛段进行中：每场由你在场次卡片点「左胜 / 平 / 右胜」判定；判完后列表底部会出现「下一场」卡片，点「开始」继续。胜者守擂、败者队尾。
              </p>
              <p v-else class="text-[10px] text-green-400/70">赛段正在进行中，裁判可录入比分。完成后点击"完成赛段"结算排名。</p>
            </div>
            <div v-if="currentStage.status === 'SETTLED'" class="mt-3 p-3 rounded-lg bg-amber-500/5 border border-amber-500/10">
              <p class="text-[10px] text-amber-400/70">赛段已结算。晋级选手需在管理端「中间态」确认晋级后写入下一赛段，确认前下一赛段无法开始。</p>
            </div>
          </div>
        </div>

        <div v-if="matches.length > 0" class="mt-3">
          <h4 class="text-[10px] font-bold text-neutral-500 uppercase tracking-wider mb-2 px-1">
            {{ isPerCompetitorStage ? (isRankStage ? '排名评分' : '海选评分') : '场次' }}
            <span
              v-if="currentStage?.stageMode === 'AUDITION' && auditionStageAdvanceCount > 0"
              class="ml-2 text-amber-400 normal-case tracking-normal"
            >
              本赛段共晋级 {{ auditionStageAdvanceCount }} 人
            </span>
          </h4>
          <!-- 淘汰赛:左红右蓝指示点,与下方选手名字列对齐 -->
          <div v-if="!isPerCompetitorStage" class="flex items-center gap-2 mb-1.5 px-1">
            <div class="flex-1 flex justify-center">
              <span class="w-2 h-2 rounded-full" :class="sideDotClass('LEFT')"></span>
            </div>
            <span class="w-14"></span>
            <div class="flex-1 flex justify-center">
              <span class="w-2 h-2 rounded-full" :class="sideDotClass('RIGHT')"></span>
            </div>
          </div>
          <!-- 逐选手赛制(海选/排名赛):场次(match) → 上场名单 + 实时评分 -->
          <div v-if="isPerCompetitorStage" class="space-y-2">
            <div v-for="match in matches" :key="match.id" class="bg-neutral-900 rounded-lg border border-neutral-800 p-3">
              <!-- 海选加赛·手动指定晋级:列出参赛方,勾选谁晋级(不打分) -->
              <div
                v-if="isAuditionStage && match.tiebreakMode === 'MANUAL'"
                class="mb-2 rounded-lg border border-amber-500/30 bg-amber-500/5 p-2 space-y-1"
              >
                <div class="flex items-center justify-between">
                  <span class="text-[10px] font-bold text-amber-400">手动指定晋级({{ manualSelCount(match) }}/{{ match.advanceCount }})</span>
                  <span class="text-[9px] text-neutral-500">按种子位升序定位次</span>
                </div>
                <label
                  v-for="r in (match.roundScores || [])"
                  :key="'m-' + String(match.id) + '-' + String(r.competitorId)"
                  class="flex items-center gap-2 py-1 px-1 rounded cursor-pointer hover:bg-neutral-800/40"
                >
                  <input
                    type="checkbox"
                    :checked="manualSelected(match, r.competitorId)"
                    @change="toggleManualSel(match, r.competitorId)"
                    class="accent-amber-500"
                  />
                  <span class="text-[10px] font-mono px-1.5 py-0.5 rounded bg-amber-500/10 text-amber-400 flex-none">{{ r.competitorNumber || '—' }}</span>
                  <span class="text-xs text-neutral-200 flex-1 truncate">{{ r.competitorName || '待定' }}</span>
                </label>
                <button
                  @click="saveManualAdvance(match)"
                  :disabled="savingManual[String(match.id)]"
                  class="w-full py-1.5 rounded-lg text-[10px] font-bold bg-amber-600/20 text-amber-400 border border-amber-600/40 active:scale-95 transition-transform disabled:opacity-40"
                >
                  {{ savingManual[String(match.id)] ? '保存中...' : '保存指定晋级' }}
                </button>
              </div>
              <div class="flex items-center justify-between mb-2">
                <span class="text-[9px] text-neutral-500">
                  {{ match.name }}
                  <!-- 海选:本圈/本次加赛晋级几人(加赛显示二海/三海…) -->
                  <span v-if="match.advanceCount > 0" class="text-amber-400 font-bold">
                    · {{ match.tiebreakerRound ? `${match.tiebreakerRound}晋级 ${match.advanceCount} 人` : `晋级 ${match.advanceCount} 人` }}
                  </span>
                </span>
                <span
                  class="text-[8px] px-1.5 py-0.5 rounded"
                  :class="{
                    'bg-amber-600/20 text-amber-400': match.status === 'SETTLED',
                    'bg-green-600/20 text-green-400': match.status === 'GAMING',
                    'bg-neutral-700 text-neutral-400': match.status === 'PENDING'
                  }"
                >
                  {{ match.status === 'SETTLED' ? '已结束' : match.status === 'GAMING' ? '进行中' : '待开始' }}
                </span>
                <span
                  v-if="isAuditionStage && match.status === 'GAMING' && auditionAllScored(match)"
                  class="text-[8px] px-1.5 py-0.5 rounded bg-green-500/20 text-green-400 border border-green-500/30"
                >
                  已全部评完
                </span>
              </div>

              <!-- 排名赛:每个选手一张卡片,卡片内一行一个裁判(列出该裁判每个维度的分) -->
              <div v-if="isRankStage" class="space-y-2">
                <div
                  v-for="r in match.roundScores"
                  :key="String(r.roundId) + '-' + String(r.competitorId ?? '')"
                  @click="r.competitorId != null && handleMarkCurrent(match, r)"
                  class="rounded-lg border border-neutral-800 bg-neutral-950/60 overflow-hidden cursor-pointer transition-colors"
                  :class="
                    String(currentCompetitorByMatch[String(match.id)] ?? '') === String(r.competitorId ?? '')
                      ? 'border-amber-500/60 bg-amber-500/5'
                      : 'hover:border-neutral-700'
                  "
                >
                  <!-- 选手卡片头:序 / 号牌 / 姓名 / 总分 / 状态 -->
                  <div class="flex items-center gap-2 px-2.5 py-2 bg-neutral-900/80">
                    <span class="w-5 text-center text-[10px] text-neutral-500 font-mono flex-none">{{ r.roundSequence ?? '—' }}</span>
                    <span
                      class="text-[10px] font-mono px-1.5 py-0.5 rounded flex-none"
                      :class="r.competitorNumber ? 'bg-amber-500/10 text-amber-400' : 'text-neutral-700'"
                    >
                      {{ r.competitorNumber || '—' }}
                    </span>
                    <span
                      class="flex-1 min-w-0 text-xs font-bold truncate"
                      :class="
                        String(currentCompetitorByMatch[String(match.id)] ?? '') === String(r.competitorId ?? '')
                          ? 'text-amber-400'
                          : 'text-neutral-200'
                      "
                    >
                      {{ r.competitorName || '待定' }}
                    </span>
                    <span class="text-[9px] text-neutral-500 flex-none">总分</span>
                    <span class="text-sm font-black text-amber-400 font-mono tabular-nums flex-none">{{ fmtScore(r.score) }}</span>
                    <span
                      v-if="String(currentCompetitorByMatch[String(match.id)] ?? '') === String(r.competitorId ?? '')"
                      class="text-[8px] px-1 py-0.5 rounded bg-amber-500/20 text-amber-400 flex-none"
                    >
                      当前
                    </span>
                    <span
                      v-else-if="r.outcomeStatus === 'ADVANCE'"
                      class="text-[8px] px-1 py-0.5 rounded bg-green-500/15 text-green-400 border border-green-500/30 flex-none"
                    >
                      晋级
                    </span>
                    <span
                      v-else-if="r.outcomeStatus === 'ELIMINATED'"
                      class="text-[8px] px-1 py-0.5 rounded bg-red-500/10 text-red-400 border border-red-500/20 flex-none"
                    >
                      淘汰
                    </span>
                  </div>

                  <!-- 裁判明细:一行一个裁判,每列一个评分维度 -->
                  <div class="overflow-x-auto">
                    <table class="w-full border-collapse text-left">
                      <thead>
                        <tr class="text-[9px] text-neutral-500">
                          <th class="py-1 px-2 font-normal whitespace-nowrap">裁判</th>
                          <th v-for="d in rankDimensions" :key="'rh-' + d.key" class="py-1 px-2 font-normal text-right whitespace-nowrap">
                            {{ d.name }}
                          </th>
                          <th class="py-1 px-2 font-normal text-right whitespace-nowrap">
                            {{ hasRankWeights ? '加权合计' : '合计' }}
                          </th>
                        </tr>
                      </thead>
                      <tbody>
                        <tr v-for="ref in refRows(r)" :key="'rr-' + String(ref.refereeId ?? ref.refereeName)" class="border-t border-neutral-800/60">
                          <td class="py-1 px-2 text-[10px] text-neutral-400 max-w-[72px] truncate">{{ ref.refereeName || '裁判' }}</td>
                          <td
                            v-for="d in rankDimensions"
                            :key="'rv-' + d.key"
                            class="py-1 px-2 text-right text-[11px] font-mono tabular-nums text-neutral-300"
                          >
                            {{ fmtScore(ref.scores[d.key]) }}
                          </td>
                          <td class="py-1 px-2 text-right text-[11px] font-mono tabular-nums text-amber-400/80">{{ fmtScore(ref.total) }}</td>
                        </tr>
                        <tr v-if="refRows(r).length === 0">
                          <td :colspan="rankDimensions.length + 2" class="py-1.5 px-2 text-center text-[9px] text-neutral-600">暂无裁判评分</td>
                        </tr>
                      </tbody>
                    </table>
                  </div>
                </div>
                <p v-if="!match.roundScores || match.roundScores.length === 0" class="text-[10px] text-neutral-600 py-1 px-1.5">暂无名单 / 评分</p>
              </div>

              <!-- 海选:列表样式(保持原样) -->
              <div v-else class="space-y-1">
                <div
                  v-for="r in match.roundScores"
                  :key="String(r.roundId) + '-' + String(r.competitorId ?? '')"
                  @click="r.competitorId != null && handleMarkCurrent(match, r)"
                  class="py-1.5 border-b border-neutral-800/60 last:border-0 cursor-pointer transition-colors"
                  :class="
                    String(currentCompetitorByMatch[String(match.id)] ?? '') === String(r.competitorId ?? '')
                      ? 'bg-amber-500/10'
                      : 'hover:bg-neutral-800/40'
                  "
                >
                  <div class="flex items-center justify-between gap-2">
                    <span class="text-[9px] text-neutral-500 w-12 flex-none">第{{ r.roundSequence }}轮</span>
                    <!-- 号牌:海选现场靠号码喊人/对号,放在名字前面一眼可见 -->
                    <span
                      class="text-[10px] font-mono px-1.5 py-0.5 rounded flex-none"
                      :class="r.competitorNumber ? 'bg-amber-500/10 text-amber-400' : 'text-neutral-700'"
                    >
                      {{ r.competitorNumber || '—' }}
                    </span>
                    <span
                      class="text-xs font-bold flex-1 truncate"
                      :class="
                        String(currentCompetitorByMatch[String(match.id)] ?? '') === String(r.competitorId ?? '')
                          ? 'text-amber-400'
                          : 'text-neutral-300'
                      "
                    >
                      {{ r.competitorName || '待定' }}
                    </span>
                    <span
                      v-if="String(currentCompetitorByMatch[String(match.id)] ?? '') === String(r.competitorId ?? '')"
                      class="text-[8px] px-1 py-0.5 rounded bg-amber-500/20 text-amber-400 flex-none"
                    >
                      当前
                    </span>
                    <span
                      v-if="r.outcomeStatus === 'ADVANCE'"
                      class="text-[8px] px-1 py-0.5 rounded bg-green-500/15 text-green-400 border border-green-500/30 flex-none"
                    >
                      晋级
                    </span>
                    <span
                      v-else-if="r.outcomeStatus === 'ELIMINATED'"
                      class="text-[8px] px-1 py-0.5 rounded bg-red-500/10 text-red-400 border border-red-500/20 flex-none"
                    >
                      淘汰
                    </span>
                    <span class="text-xs font-bold text-amber-400">{{ fmtScore(r.score) }}</span>
                  </div>
                  <div v-if="r.refereeScores && r.refereeScores.length" class="flex justify-end gap-2 mt-0.5">
                    <span v-for="rs in r.refereeScores" :key="rs.refereeId" class="text-[9px] text-neutral-600"
                      >{{ rs.refereeName || '裁判' }} {{ fmtScore(rs.score) }}</span
                    >
                  </div>
                </div>
                <p v-if="!match.roundScores || match.roundScores.length === 0" class="text-[10px] text-neutral-600 py-1">该圈暂无轮次/评分</p>
              </div>

              <div v-if="isRankStage && match.status === 'GAMING' && match.pendingPublish" class="mt-2 text-center">
                <span class="text-[9px] font-bold text-amber-400">裁判已打完，等待公布结果</span>
              </div>
              <div class="flex justify-end gap-2 mt-2">
                <button
                  v-if="isRankStage && match.status === 'GAMING' && match.pendingPublish"
                  @click="handlePublish(match)"
                  class="px-3 py-1.5 rounded-lg text-[10px] font-bold bg-amber-600/20 text-amber-400 border border-amber-600/30 active:scale-95 transition-transform"
                >
                  公布结果
                </button>
                <button
                  v-if="match.status === 'PENDING'"
                  @click="handleStartMatch(match)"
                  class="px-3 py-1.5 rounded-lg text-[10px] font-bold bg-green-600/15 text-green-400 border border-green-600/30 active:scale-95 transition-transform"
                >
                  开始
                </button>
                <!-- 默认收缩:点开下拉显示重置场次(仅赛段进行中) -->
                <div v-if="match.status === 'SETTLED' && currentStage?.status === 'GAMING'" class="relative">
                  <button
                    @click="toggleMore(match.id)"
                    class="w-6 h-6 rounded bg-transparent text-sm leading-none text-neutral-500 hover:text-neutral-300 active:opacity-60 transition-colors"
                  >
                    ⋯
                  </button>
                  <div
                    v-if="moreMatchId === match.id"
                    class="more-menu absolute right-0 top-full mt-1 z-20 rounded-lg border border-neutral-700 bg-neutral-900 shadow-lg overflow-hidden"
                  >
                    <button
                      @click="
                        handleRestartMatch(match);
                        toggleMore(match.id);
                      "
                      class="block w-full px-3 py-2 text-[10px] text-neutral-300 hover:bg-neutral-800 whitespace-nowrap bg-transparent border-0"
                    >
                      重置场次
                    </button>
                  </div>
                </div>
              </div>
            </div>
          </div>

          <!-- 其他赛制:对阵卡片 -->
          <div v-else class="space-y-2">
            <div
              v-for="match in matches"
              :key="match.id"
              class="rounded-lg border p-3 transition-all"
              :class="[
                match.status === 'GAMING'
                  ? 'border-2 border-green-400 bg-green-500/10'
                  : match.status === 'SETTLED'
                    ? 'bg-neutral-900 border-neutral-800'
                    : 'bg-neutral-900 border-neutral-800 opacity-80',
                expandedMatchId === match.id ? 'ring-1 ring-amber-500/40 shadow-lg shadow-black/40' : ''
              ]"
            >
              <div
                v-if="match.status === 'GAMING'"
                class="-mx-3 -mt-3 mb-2 rounded-t-lg bg-green-500 text-neutral-900 text-[10px] font-black py-1 flex items-center justify-center gap-1.5"
              >
                <span class="w-1.5 h-1.5 rounded-full bg-neutral-900 animate-pulse"></span> 进行中
              </div>
              <div class="flex items-center justify-between mb-1">
                <span class="text-[9px] text-neutral-500">{{ match.name }}</span>
                <span
                  class="text-[8px] px-1.5 py-0.5 rounded"
                  :class="{
                    'bg-amber-600/20 text-amber-400': match.status === 'SETTLED',
                    'bg-green-500 text-neutral-900 font-black flex items-center gap-1': match.status === 'GAMING',
                    'bg-neutral-700 text-neutral-400': match.status === 'PENDING'
                  }"
                >
                  <template v-if="match.status === 'GAMING'"> <span class="w-1 h-1 rounded-full bg-neutral-900 animate-pulse"></span> LIVE </template>
                  <template v-else>{{ match.status === 'SETTLED' ? (match.matchType === 'ARENA_FORFEIT' ? '弃权胜' : '已结束') : '待开始' }}</template>
                </span>
              </div>
              <!-- 淘汰赛 BO:待开始始终可见(含 BO1)并可临时改本场;开赛后只展示实际 BO,不可再改 -->
              <div
                v-if="['KNOCKOUT', 'CAPTURE'].includes(currentStage?.stageMode || '')"
                class="flex items-center justify-center gap-2 mb-1.5 text-[10px]"
              >
                <el-popover
                  v-if="match.status === 'PENDING'"
                  :visible="formatPopoverByMatch[String(match.id)] === true"
                  trigger="click"
                  placement="bottom"
                  :width="72"
                  :show-arrow="false"
                  popper-class="mc-bo-popover"
                  @update:visible="(visible: boolean) => setMatchFormatPopover(match, visible)"
                >
                  <template #reference>
                    <button
                      type="button"
                      class="inline-flex items-center gap-0.5 px-2 py-0.5 rounded text-[9px] font-bold border transition-colors active:scale-95"
                      :class="matchFormatButtonClass(match, selectedMatchFormat(match))"
                      title="切换本场 BO"
                    >
                      {{ selectedMatchFormat(match) }}
                      <ChevronDown class="w-3 h-3" />
                    </button>
                  </template>
                  <button
                    v-for="opt in otherKnockoutFormatOptions(match)"
                    :key="opt"
                    type="button"
                    @click.stop="selectMatchFormat(match, opt)"
                    class="block w-full px-2 py-1.5 rounded text-[10px] font-bold text-neutral-300 hover:bg-neutral-800 hover:text-white transition-colors"
                  >
                    {{ opt }}
                  </button>
                </el-popover>
                <span v-else class="text-neutral-500">BO{{ match.bestOf || 1 }} · 第{{ match.currentGame }}ROUND</span>
                <span v-if="(match.bestOf || 1) > 1 && match.status !== 'PENDING'" class="font-mono font-bold">
                  <span :class="sideColorClass('LEFT')">{{ match.seriesLeftWins || 0 }}</span>
                  <span class="text-neutral-600 mx-0.5">:</span>
                  <span :class="sideColorClass('RIGHT')">{{ match.seriesRightWins || 0 }}</span>
                </span>
              </div>
              <div class="flex items-center gap-2">
                <div class="flex-1 min-w-0 text-center">
                  <div v-if="match.leftWin" class="mb-1 flex justify-center" title="胜者">
                    <svg
                      xmlns="http://www.w3.org/2000/svg"
                      width="18"
                      height="18"
                      viewBox="0 0 24 24"
                      fill="none"
                      stroke="#f59e0b"
                      stroke-width="2"
                      stroke-linecap="round"
                      stroke-linejoin="round"
                    >
                      <path
                        d="M11.562 3.266a.5.5 0 0 1 .876 0L15.39 8.87a1 1 0 0 0 1.516.294L21.183 5.5a.5.5 0 0 1 .798.519l-2.834 10.246a2 2 0 0 1-1.943 1.484H6.796a2 2 0 0 1-1.943-1.484L2.019 6.02a.5.5 0 0 1 .798-.519l4.277 3.664a1 1 0 0 0 1.516-.294z"
                      />
                      <path d="M5 21h14" />
                    </svg>
                  </div>
                  <div class="text-xs font-bold break-words" :class="match.leftWin ? 'text-amber-400' : 'text-neutral-300'">
                    {{ match.leftName || slotText(match.leftSlotKind) }}
                  </div>
                </div>
                <span class="w-14 text-center text-[10px] text-neutral-600">VS</span>
                <div class="flex-1 min-w-0 text-center">
                  <div v-if="match.rightWin" class="mb-1 flex justify-center" title="胜者">
                    <svg
                      xmlns="http://www.w3.org/2000/svg"
                      width="18"
                      height="18"
                      viewBox="0 0 24 24"
                      fill="none"
                      stroke="#f59e0b"
                      stroke-width="2"
                      stroke-linecap="round"
                      stroke-linejoin="round"
                    >
                      <path
                        d="M11.562 3.266a.5.5 0 0 1 .876 0L15.39 8.87a1 1 0 0 0 1.516.294L21.183 5.5a.5.5 0 0 1 .798.519l-2.834 10.246a2 2 0 0 1-1.943 1.484H6.796a2 2 0 0 1-1.943-1.484L2.019 6.02a.5.5 0 0 1 .798-.519l4.277 3.664a1 1 0 0 0 1.516-.294z"
                      />
                      <path d="M5 21h14" />
                    </svg>
                  </div>
                  <div class="text-xs font-bold break-words" :class="match.rightWin ? 'text-amber-400' : 'text-neutral-300'">
                    {{ match.rightName || slotText(match.rightSlotKind) }}
                  </div>
                </div>
              </div>

              <!-- 实时判罚:一行一个裁判,行内按判定落位(判左→行左,判右→行右,判平→行中加横线,未判→行中) -->
              <div v-if="match.status === 'GAMING' && match.refereeVotes && match.refereeVotes.length" class="mt-2 space-y-1">
                <div v-for="rv in match.refereeVotes" :key="rv.refereeId" class="flex items-center gap-2 text-[9px]">
                  <div class="flex-1 min-w-0 text-center">
                    <span v-if="rv.vote === 'LEFT'" class="font-bold" :class="sideColorClass('LEFT')">{{ rv.refereeName || '裁判' }}</span>
                  </div>
                  <div class="w-14 text-center">
                    <span v-if="rv.vote === 'DRAW'" class="text-neutral-400 line-through decoration-neutral-500">{{ rv.refereeName || '裁判' }}</span>
                    <span v-else-if="!rv.vote" class="text-neutral-600">{{ rv.refereeName || '裁判' }}</span>
                  </div>
                  <div class="flex-1 min-w-0 text-center">
                    <span v-if="rv.vote === 'RIGHT'" class="font-bold" :class="sideColorClass('RIGHT')">{{ rv.refereeName || '裁判' }}</span>
                  </div>
                </div>
              </div>
              <div v-if="match.status === 'GAMING' && match.pendingPublish" class="mt-2 text-center">
                <span class="text-[9px] font-bold text-amber-400">
                  {{ canEarlyEnd(match) ? '已分出胜负：可提前结束，也可继续判下一局' : '裁判已判完，等待公布结果' }}
                </span>
              </div>

              <div v-if="currentStage?.stageMode === 'CAPTURE' && match.status === 'SETTLED' && match.leftCompetitorId && match.rightCompetitorId"
                   class="mt-3 rounded-lg border border-amber-500/25 bg-amber-500/5 p-3 text-xs">
                <div class="font-bold text-amber-400">
                  {{ match.capturedPlayer ? '已加入胜方 · ' + match.capturedPlayer.name : '请从败方选择一名队员' }}
                </div>
                <div v-if="!match.candidates.length" class="mt-1 text-red-400">未找到败方选手，请检查成员关联</div>
                <div v-if="currentStage.status === 'GAMING' && match.candidates.length > 1" class="mt-2 flex flex-wrap gap-2">
                  <button v-for="p in match.candidates" :key="p.playerId" :disabled="actionLoading || p.playerId === match.capturedPlayer?.playerId"
                    class="flex items-center gap-2 rounded-lg border px-3 py-2"
                    :class="p.playerId === match.capturedPlayer?.playerId ? 'border-amber-400 text-amber-400' : 'border-neutral-700 text-white'"
                    @click="handleCapture(match, p)">
                    <img v-if="p.avatar" :src="p.avatar" class="h-7 w-7 rounded-full object-cover" />
                    {{ p.name }}
                  </button>
                </div>
              </div>

              <!-- 导播台判定模式:直接选择谁赢 -->
              <div
                v-if="
                  match.status === 'GAMING' &&
                  match.publishMode === 'DIRECTOR' &&
                  (!match.pendingPublish || match.currentRoundGaming)
                "
                class="mt-2 grid grid-cols-3 gap-2"
              >
                <button
                  @click="handleDirectorJudge(match, 'LEFT')"
                  :disabled="actionLoading"
                  class="py-2 rounded-lg text-[10px] font-bold border transition-colors disabled:opacity-40"
                  :class="sideButtonClass('LEFT')"
                >
                  {{ sideLabel('LEFT') }}胜
                </button>
                <button
                  @click="handleDirectorJudge(match, 'DRAW')"
                  :disabled="actionLoading"
                  class="py-2 rounded-lg text-[10px] font-bold bg-neutral-800 text-neutral-300 border border-neutral-700 active:bg-neutral-700 transition-colors disabled:opacity-40"
                >
                  平
                </button>
                <button
                  @click="handleDirectorJudge(match, 'RIGHT')"
                  :disabled="actionLoading"
                  class="py-2 rounded-lg text-[10px] font-bold border transition-colors disabled:opacity-40"
                  :class="sideButtonClass('RIGHT')"
                >
                  {{ sideLabel('RIGHT') }}胜
                </button>
              </div>

              <div class="flex justify-end gap-2 mt-2">
                <button
                  v-if="match.status === 'PENDING'"
                  @click="handleStartMatch(match)"
                  class="px-3 py-1.5 rounded-lg text-[10px] font-bold bg-green-600/15 text-green-400 border border-green-600/30 active:scale-95 transition-transform"
                >
                  开始
                </button>
                <button
                  v-if="match.status === 'GAMING' && match.pendingPublish"
                  @click="handlePublish(match)"
                  class="px-3 py-1.5 rounded-lg text-[10px] font-bold bg-amber-600/20 text-amber-400 border border-amber-600/30 active:scale-95 transition-transform"
                >
                  {{ confirmButtonLabel(match) }}
                </button>
                <button
                  v-if="match.status === 'GAMING' && ['KNOCKOUT', 'CAPTURE'].includes(currentStage?.stageMode || '')"
                  @click="handleCancelStartMatch(match)"
                  class="px-3 py-1.5 rounded-lg text-[10px] font-bold bg-red-600/15 text-red-400 border border-red-600/30 active:scale-95 transition-transform"
                >
                  取消开始
                </button>
                <!-- 自由对抗:误加的场次可直接删除(已结算需先重置场次) -->
                <button
                  v-if="isFreeMatchStage && match.status !== 'SETTLED'"
                  @click="handleDeleteFreeMatch(match)"
                  class="px-3 py-1.5 rounded-lg text-[10px] font-bold bg-red-600/15 text-red-400 border border-red-600/30 active:scale-95 transition-transform"
                >
                  删除
                </button>
                <!-- 展开/收起:进行中/已结束都可查看各轮判罚明细(前几 ROUND 结果 + 当前 ROUND 谁判了谁没判) -->
                <button
                  v-if="match.status === 'SETTLED' || match.status === 'GAMING'"
                  @click="toggleExpand(match.id)"
                  class="w-7 h-7 rounded-lg flex items-center justify-center text-lg leading-none transition-colors"
                  :class="
                    expandedMatchId === match.id
                      ? 'text-amber-400 bg-amber-500/10'
                      : 'text-neutral-500 hover:text-neutral-300 active:opacity-60 bg-transparent'
                  "
                  title="展开判罚明细"
                >
                  ⋯
                </button>
              </div>

              <!-- 展开卡片:每轮参赛者 + 每个裁判判罚结果 + 重置场次(仅已结束) -->
              <div v-if="expandedMatchId === match.id" class="mt-3 rounded-xl border border-amber-500/25 bg-neutral-950/70 p-2.5 space-y-2">
                <div class="flex items-center justify-between px-0.5">
                  <span class="text-[9px] font-bold text-neutral-500 uppercase tracking-wider">轮次判罚明细</span>
                  <span class="text-[9px] text-neutral-600">{{ (match.roundVotes || []).length }} 轮</span>
                </div>
                <div v-for="r in match.roundVotes" :key="r.roundId" class="rounded-lg bg-neutral-900 border border-neutral-800 p-2">
                  <div class="flex items-center justify-between mb-1.5">
                    <span class="text-[10px] font-bold text-neutral-300">第{{ r.roundSequence }}轮</span>
                    <span class="flex items-center gap-1.5">
                      <span v-if="roundResultText(r)" class="text-[9px] font-bold" :class="roundResultClass(r)">
                        {{ roundResultText(r) }}
                      </span>
                      <span v-if="(r.refereeVotes || []).length" class="text-[8px] text-neutral-500">{{ roundJudgedText(r) }}</span>
                      <span
                        class="text-[8px] px-1.5 py-0.5 rounded"
                        :class="
                          r.outcome === 'DRAW'
                            ? 'bg-amber-500/10 text-amber-400'
                            : r.status === 'GAMING'
                              ? 'bg-green-500/10 text-green-400'
                              : 'bg-neutral-800 text-neutral-500'
                        "
                      >
                        {{ r.status === 'GAMING' ? '进行中' : r.status === 'PENDING' ? '未开始' : '已结束' }}
                      </span>
                      <button
                        v-if="['KNOCKOUT', 'CAPTURE'].includes(currentStage?.stageMode || '') && r.status !== 'PENDING'"
                        @click.stop="handleResetRound(match, r.roundSequence)"
                        class="text-[8px] px-1.5 py-0.5 rounded bg-red-600/15 text-red-400 border border-red-600/30 active:scale-95 transition-transform"
                        title="重置本局及之后各局,重新判罚"
                      >
                        重置本局
                      </button>
                      <button
                        v-if="['KNOCKOUT', 'CAPTURE'].includes(currentStage?.stageMode || '') && r.status === 'PENDING'"
                        @click.stop="handleSwitchRound(match, r.roundSequence)"
                        class="text-[8px] px-1.5 py-0.5 rounded bg-amber-600/15 text-amber-400 border border-amber-600/30 active:scale-95 transition-transform"
                        title="不重置判罚,手动把该局设为当前局"
                      >
                        切换到此局
                      </button>
                    </span>
                  </div>
                  <div class="flex items-center gap-2 text-[10px] mb-1.5">
                    <span class="flex-1 min-w-0 text-center font-bold truncate text-neutral-200">{{
                      r.leftName || match.leftName || slotText(match.leftSlotKind)
                    }}</span>
                    <span class="w-10 flex-none text-center text-neutral-600">VS</span>
                    <span class="flex-1 min-w-0 text-center font-bold truncate text-neutral-200">{{
                      r.rightName || match.rightName || slotText(match.rightSlotKind)
                    }}</span>
                  </div>
                  <div v-if="r.refereeVotes && r.refereeVotes.length" class="space-y-1">
                    <div v-for="rv in r.refereeVotes" :key="rv.refereeId" class="flex items-center justify-between gap-2 text-[9px]">
                      <span class="min-w-0 truncate text-neutral-300">{{ rv.refereeName || '裁判' }}</span>
                      <span class="flex-none font-bold" :class="voteResultClass(rv.vote)">{{ voteResultText(rv.vote) }}</span>
                    </div>
                  </div>
                  <p v-else class="text-[9px] text-neutral-600 text-center py-0.5">本轮暂无裁判判罚</p>
                </div>
                <p v-if="!match.roundVotes || match.roundVotes.length === 0" class="text-[10px] text-neutral-600 text-center py-2">
                  该场暂无轮次数据
                </p>

                <!-- 重置场次:仅已结束场次且赛段仍进行中,展开时可见 -->
                <div
                  v-if="match.status === 'SETTLED' && currentStage?.status === 'GAMING'"
                  class="flex justify-end pt-1.5 border-t border-neutral-800"
                >
                  <button
                    @click="
                      handleRestartMatch(match);
                      toggleExpand(match.id);
                    "
                    class="px-3 py-1.5 rounded-lg text-[10px] font-bold bg-neutral-950 border border-neutral-600 text-neutral-300 hover:bg-neutral-800 active:scale-95 transition-all"
                  >
                    重置场次
                  </button>
                </div>
              </div>
            </div>

            <!-- 擂台赛:下一场预览卡片(未落库)。判完上一场后自动出现在列表底部,点卡片里的「开始」才创建并开赛 -->
            <div v-if="arenaNextPair" ref="arenaNextCardRef" class="rounded-lg border border-dashed border-amber-500/40 bg-neutral-900/70 p-3">
              <div class="flex items-center justify-between mb-1">
                <span class="text-[9px] font-bold text-amber-400/80">下一场（未开始）</span>
                <span class="text-[8px] px-1.5 py-0.5 rounded bg-neutral-700 text-neutral-400">待开始</span>
              </div>
              <div class="flex items-center gap-2">
                <div class="flex-1 min-w-0 text-center">
                  <div class="text-[9px] text-neutral-500 mb-0.5">
                    擂主<span v-if="arenaOverviewLoaded"> · {{ arenaNextPair.defender?.points ?? 0 }}分</span>
                  </div>
                  <div class="text-xs font-bold truncate text-neutral-200">{{ arenaNextPair.defender?.name || '待定' }}</div>
                </div>
                <span class="w-14 text-center text-[10px] text-neutral-600">VS</span>
                <div class="flex-1 min-w-0 text-center">
                  <div class="text-[9px] text-neutral-500 mb-0.5">
                    挑战者<span v-if="arenaOverviewLoaded"> · {{ arenaNextPair.challenger?.points ?? 0 }}分</span>
                  </div>
                  <div class="text-xs font-bold truncate text-neutral-200">{{ arenaNextPair.challenger?.name || '待定' }}</div>
                </div>
              </div>
              <div class="flex justify-end mt-2">
                <button
                  @click="handleArenaNext"
                  class="px-3 py-1.5 rounded-lg text-[10px] font-bold bg-green-600/15 text-green-400 border border-green-600/30 active:scale-95 transition-transform"
                >
                  开始
                </button>
              </div>
            </div>
            <p v-if="arenaQueueShort" class="text-[10px] text-neutral-500 text-center py-3">擂台赛可上场的参赛者不足 2 人，无法开始下一场。</p>
          </div>
        </div>
      </div>

      <div v-else-if="!loading" class="flex-1 flex items-center justify-center">
        <p class="text-neutral-600 text-xs">暂无赛段数据</p>
      </div>
    </div>
  </div>

  <!-- 自由对抗:添加对战(选两名选手,对手由现场抽签/指认) -->
  <div v-if="addMatchVisible" class="fixed inset-0 z-50 flex items-center justify-center bg-black/70 p-4">
    <div class="w-full max-w-sm bg-neutral-900 border border-neutral-700 rounded-xl p-4">
      <h4 class="text-sm font-bold text-neutral-200 mb-1">添加对战</h4>
      <p class="text-[10px] text-neutral-500 mb-3">选择本场对战的两名选手(顺序即左/右方)</p>
      <div class="space-y-3">
        <div>
          <label class="block text-[10px] text-neutral-500 mb-1">左方选手</label>
          <el-select
            v-model="addMatchForm.competitorAId"
            placeholder="请选择左方选手"
            filterable
            class="w-full director-select"
            popper-class="director-select-popper"
            :teleported="true"
          >
            <el-option
              v-for="c in freeMatchCompetitors"
              :key="String(c.id)"
              :label="competitorLabel(c)"
              :value="String(c.id)"
              :disabled="String(c.id) === String(addMatchForm.competitorBId)"
            />
          </el-select>
        </div>
        <div>
          <label class="block text-[10px] text-neutral-500 mb-1">右方选手</label>
          <el-select
            v-model="addMatchForm.competitorBId"
            placeholder="请选择右方选手"
            filterable
            class="w-full director-select"
            popper-class="director-select-popper"
            :teleported="true"
          >
            <el-option
              v-for="c in freeMatchCompetitors"
              :key="String(c.id)"
              :label="competitorLabel(c)"
              :value="String(c.id)"
              :disabled="String(c.id) === String(addMatchForm.competitorAId)"
            />
          </el-select>
        </div>
        <p v-if="freeMatchCompetitors.length === 0" class="text-[10px] text-amber-400/80">
          本赛段暂无选手:请先在中间态确认名单,或在导播台点「开始赛段」。
        </p>
      </div>
      <div class="flex gap-2 mt-4">
        <button class="flex-1 px-4 py-2 rounded-lg text-xs text-neutral-400 bg-neutral-800" @click="addMatchVisible = false">取消</button>
        <button
          class="flex-1 px-4 py-2 rounded-lg text-xs font-bold bg-amber-600 text-neutral-900 disabled:opacity-40"
          :disabled="addMatchSubmitting || !addMatchForm.competitorAId || !addMatchForm.competitorBId"
          @click="handleCreateFreeMatch"
        >
          {{ addMatchSubmitting ? '添加中...' : '添加对战' }}
        </button>
      </div>
    </div>
  </div>

  <!-- 自由对抗:选择晋级者(任意人数) -->
  <div v-if="advanceVisible" class="fixed inset-0 z-50 flex items-center justify-center bg-black/70 p-4">
    <div class="w-full max-w-sm bg-neutral-900 border border-neutral-700 rounded-xl p-4">
      <h4 class="text-sm font-bold text-neutral-200 mb-1">选择晋级者</h4>
      <p class="text-[10px] text-neutral-500 mb-2">人数不限;未勾选的选手将被标记为淘汰</p>
      <div class="flex items-center gap-2 mb-2">
        <button
          class="px-2 py-1 rounded text-[10px] bg-neutral-800 text-neutral-300"
          @click="advanceSelected = freeMatchCompetitors.map((c) => String(c.id))"
        >
          全选
        </button>
        <button class="px-2 py-1 rounded text-[10px] bg-neutral-800 text-neutral-300" @click="advanceSelected = []">清空</button>
        <span class="ml-auto text-[10px] text-neutral-500">已选 {{ advanceSelected.length }} / {{ freeMatchCompetitors.length }}</span>
      </div>
      <div class="space-y-1 max-h-[45vh] overflow-y-auto">
        <label
          v-for="c in freeMatchCompetitors"
          :key="String(c.id)"
          class="w-full flex items-center gap-2 px-3 py-2 rounded-lg border border-neutral-800 bg-black cursor-pointer"
        >
          <input type="checkbox" class="accent-amber-500" :value="String(c.id)" v-model="advanceSelected" />
          <span class="flex-1 min-w-0 truncate text-sm text-neutral-200">{{ c.name }}</span>
          <span v-if="c.number" class="text-[10px] text-neutral-500">#{{ c.number }}</span>
          <span v-if="c.outcomeStatus === 'ADVANCE'" class="text-[9px] px-1 py-0.5 rounded bg-green-500/15 text-green-400">已晋级</span>
        </label>
      </div>
      <div class="flex gap-2 mt-4">
        <button class="flex-1 px-4 py-2 rounded-lg text-xs text-neutral-400 bg-neutral-800" @click="advanceVisible = false">取消</button>
        <button
          class="flex-1 px-4 py-2 rounded-lg text-xs font-bold bg-amber-600 text-neutral-900 disabled:opacity-40"
          :disabled="advanceSubmitting"
          @click="handleSaveAdvancers"
        >
          {{ advanceSubmitting ? '保存中...' : '保存晋级名单' }}
        </button>
      </div>
    </div>
  </div>

  <!-- 临时弃权弹窗:当前场判对手胜但不计分,弃权者排到队尾 -->
  <div v-if="tempWithdrawVisible" class="fixed inset-0 z-50 flex items-center justify-center bg-black/70 p-4">
    <div class="w-full max-w-sm bg-neutral-900 border border-neutral-700 rounded-xl p-4">
      <h4 class="text-sm font-bold text-neutral-200 mb-3">当前对决 · 选择临时弃权选手</h4>
      <div class="space-y-1.5 max-h-[50vh] overflow-y-auto">
        <button
          v-for="c in arenaQueue"
          :key="String(c.competitorId)"
          class="w-full flex items-center justify-between gap-2 px-3 py-2 rounded-lg text-left border transition-colors"
          :class="
            String(tempWithdrawTarget) === String(c.competitorId)
              ? 'border-red-500/50 bg-red-500/10'
              : 'border-neutral-700 bg-neutral-800/60 hover:border-neutral-600'
          "
          @click="tempWithdrawTarget = c.competitorId"
        >
          <span class="text-xs font-bold text-neutral-200 truncate">{{ c.name || '待定' }}</span>
          <span class="text-[10px] text-neutral-500 flex-none">#{{ c.queueIndex }} · {{ c.points ?? 0 }}分</span>
        </button>
        <p v-if="!arenaQueue.length" class="text-xs text-neutral-500 text-center py-4">当前无进行中对决</p>
      </div>
      <p class="text-[10px] text-neutral-500 mt-2">临时弃权:当前场立即结算为对手胜但不计分;该选手排到队尾,后续仍参与排名。</p>
      <div class="flex justify-end gap-2 mt-4">
        <button class="px-4 py-2 rounded-lg text-xs text-neutral-400 hover:bg-neutral-800" @click="tempWithdrawVisible = false">取消</button>
        <button
          class="px-4 py-2 rounded-lg text-xs font-bold bg-red-600/20 text-red-400 border border-red-600/30 disabled:opacity-40"
          :disabled="tempWithdrawTarget == null"
          @click="confirmTempWithdraw"
        >
          确认临时弃权
        </button>
      </div>
    </div>
  </div>

  <!-- 评分详情推送:赛事有 2 个及以上评分详情组件时,点选手后选择推到哪一个 -->
  <div v-if="scoreDetailPickerVisible" class="fixed inset-0 z-50 flex items-center justify-center bg-black/70 p-4" @click.self="closeScoreDetailPicker">
    <div class="w-full max-w-sm bg-neutral-900 border border-neutral-700 rounded-xl p-4">
      <h4 class="text-sm font-bold text-neutral-200 mb-1">推送到评分详情</h4>
      <p class="text-[10px] text-neutral-500 mb-3 truncate">
        <span v-if="scoreDetailPickerRound?.competitorNumber" class="font-mono text-amber-400 mr-1">#{{ scoreDetailPickerRound.competitorNumber }}</span>
        {{ scoreDetailPickerRound?.competitorName || '选手' }}
      </p>
      <div class="space-y-1.5 max-h-[50vh] overflow-y-auto">
        <div
          v-for="w in scoreDetailWidgets"
          :key="String(w.id)"
          class="w-full flex items-center gap-2 px-3 py-2 rounded-lg text-left border border-neutral-700 bg-neutral-800/60"
        >
          <button
            class="flex-1 min-w-0 text-left disabled:opacity-40"
            :disabled="scoreDetailPushingId != null"
            @click="pushScoreDetail(w)"
          >
            <div class="flex items-center gap-2">
              <span class="text-xs font-bold text-neutral-200 truncate">{{ w.name || '评分详情' }}</span>
              <span
                v-if="isPushedTo(w)"
                class="text-[8px] px-1 py-0.5 rounded bg-amber-500/20 text-amber-400 flex-none"
              >
                已推送
              </span>
              <span
                v-else-if="w.competitorId != null"
                class="text-[8px] px-1 py-0.5 rounded bg-neutral-700 text-neutral-400 flex-none"
              >
                已有推送
              </span>
            </div>
            <div class="text-[10px] text-neutral-500 truncate mt-0.5">
              <template v-if="w.screenName || w.sceneName">{{ [w.screenName, w.sceneName].filter(Boolean).join(' · ') }} · </template>
              ID {{ w.id }}
            </div>
          </button>
          <button
            v-if="w.matchId != null || w.competitorId != null"
            class="flex-none px-2 py-1 rounded text-[10px] text-neutral-400 border border-neutral-700 hover:border-red-500/40 hover:text-red-400 disabled:opacity-40"
            :disabled="scoreDetailPushingId != null"
            @click="clearScoreDetail(w)"
          >
            清除
          </button>
        </div>
      </div>
      <div class="flex justify-end mt-4">
        <button class="px-4 py-2 rounded-lg text-xs text-neutral-400 hover:bg-neutral-800" @click="closeScoreDetailPicker">取消</button>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { ref, computed, onMounted, onUnmounted, watch, nextTick } from 'vue';
import { useRoute } from 'vue-router';
import { Layers, Play, CircleCheck, ChevronDown, ChevronRight, TimerReset, Swords } from 'lucide-vue-next';
import { ElMessage, ElMessageBox } from 'element-plus';
import { useWebHaptics } from 'web-haptics/vue';
import logo from '@/assets/logo/logo.png';
import {
  setDirectorAuthKey,
  getDirectorTournament,
  listDirectorStages,
  listDirectorMatches,
  directorCapture,
  directorStartStage,
  directorAdvanceStage,
  directorCompleteStage,
  directorArenaNext,
  directorArenaOverview,
  directorArenaTempWithdraw,
  directorStartMatch,
  directorCancelStartMatch,
  directorResetMatch,
  directorResetRound,
  directorSwitchRound,
  directorSubmitResult,
  directorPublishResult,
  directorSetCurrentCompetitor,
  directorGetCurrentCompetitor,
  directorListScoreDetailWidgets,
  directorSetWidgetScoreDetail,
  listDirectorStageCompetitors,
  directorCreateFreeMatch,
  directorDeleteFreeMatch,
  directorSaveFreeMatchAdvancers,
  directorDesignateTiebreakAdvance
} from '@/api/game/director';
import {
  parseTournamentColorConfig,
  isMatchMirrored,
  DEFAULT_TOURNAMENT_COLOR_CONFIG,
  TournamentColorConfig
} from '@/utils/tournamentColorConfig';
import { subscribeTournamentEvents, unsubscribeTournamentEvents } from '@/utils/tournamentEventSse';
import type { SseStatus } from '@/utils/sseChannel';
import SseLiveBadge from '@/components/SseLiveBadge/index.vue';
import { payloadOf, listOf } from '@/utils/apiEnvelope';

const route = useRoute();

const authError = ref('');
const tournamentId = ref<string>('');
const tournamentName = ref('');
const loading = ref(false);
/** 右上角连接标识状态:由统一 SSE 客户端按"最近 20s 是否有心跳"推导 */
const sseStatus = ref<SseStatus>('connecting');
/** 赛事级红蓝配色(当前场次/裁判列表 左红右蓝 或 右红左蓝) */
const colorConfig = ref<TournamentColorConfig>({ ...DEFAULT_TOURNAMENT_COLOR_CONFIG });
/** 展示配置缓存 TTL:改赛事配置后,MC 端不必刷新,几秒内自动跟上 */
const COLOR_CONFIG_TTL_MS = 5000;
let colorLoadedAt = 0;
const loadColorConfig = async () => {
  if (!tournamentId.value) return;
  if (Date.now() - colorLoadedAt < COLOR_CONFIG_TTL_MS) return;
  colorLoadedAt = Date.now();
  try {
    // 走导播 authKey 认证的赛事信息接口(与管理端同结构),不带管理员 JWT
    const tr: any = await getDirectorTournament();
    colorConfig.value = parseTournamentColorConfig(payloadOf<any>(tr)?.themeConfig);
  } catch (e) {
    colorConfig.value = { ...DEFAULT_TOURNAMENT_COLOR_CONFIG };
  }
};
const isLeftRed = computed(() => colorConfig.value.matchColorOrder !== 'BLUE_LEFT');
/** 当前场次朝向:上右下左=左右互换(纯展示;判定按钮/票型都按显示后的左右映射回选手) */
const mirrored = computed(() => isMatchMirrored(colorConfig.value));
const flipSide = (side?: string | null) => (side === 'LEFT' ? 'RIGHT' : side === 'RIGHT' ? 'LEFT' : side);
/** 把一场比赛的 LEFT/RIGHT 口径整体翻到显示侧:翻一次后模板/HANDLER 里的左右就是屏幕左右 */
const mirrorMatch = (m: any) => {
  if (!mirrored.value) return m;
  const flipVotes = (votes: any[]) => (votes || []).map((v) => ({ ...v, vote: flipSide(v.vote) }));
  return {
    ...m,
    leftName: m.rightName,
    rightName: m.leftName,
    leftCompetitorId: m.rightCompetitorId ?? null,
    rightCompetitorId: m.leftCompetitorId ?? null,
    leftSlotKind: m.rightSlotKind ?? null,
    rightSlotKind: m.leftSlotKind ?? null,
    leftWin: !!m.rightWin,
    rightWin: !!m.leftWin,
    leftVotes: m.rightVotes ?? 0,
    rightVotes: m.leftVotes ?? 0,
    seriesLeftWins: m.seriesRightWins ?? 0,
    seriesRightWins: m.seriesLeftWins ?? 0,
    seriesWinnerSide: m.seriesWinnerSide === 'LEFT' ? 'RIGHT' : m.seriesWinnerSide === 'RIGHT' ? 'LEFT' : null,
    refereeVotes: flipVotes(m.refereeVotes),
    roundVotes: (m.roundVotes || []).map((r: any) => ({
      ...r,
      leftName: r.rightName,
      rightName: r.leftName,
      winnerSide: flipSide(r.winnerSide),
      refereeVotes: flipVotes(r.refereeVotes)
    }))
  };
};
/** LEFT/RIGHT 对应的红蓝文字色 */
const sideColorClass = (side: 'LEFT' | 'RIGHT') => {
  const red = side === 'LEFT' ? isLeftRed.value : !isLeftRed.value;
  return red ? 'text-red-400' : 'text-blue-400';
};
/** LEFT/RIGHT 对应的红蓝文案 */
const sideLabel = (side: 'LEFT' | 'RIGHT') => {
  const red = side === 'LEFT' ? isLeftRed.value : !isLeftRed.value;
  return red ? '红' : '蓝';
};
/** LEFT/RIGHT 对应的指示点颜色 */
const sideDotClass = (side: 'LEFT' | 'RIGHT') => {
  const red = side === 'LEFT' ? isLeftRed.value : !isLeftRed.value;
  return red ? 'bg-red-500' : 'bg-blue-500';
};
/** LEFT/RIGHT 对应的判定按钮样式(红胜/蓝胜) */
const sideButtonClass = (side: 'LEFT' | 'RIGHT') => {
  const red = side === 'LEFT' ? isLeftRed.value : !isLeftRed.value;
  return red
    ? 'bg-red-600/15 text-red-400 border-red-600/30 active:bg-red-600/30'
    : 'bg-blue-600/15 text-blue-400 border-blue-600/30 active:bg-blue-600/30';
};
/**
 * BO3/BO5 已分出胜负、但当前局仍可继续判(如 2:0 / 3:0):
 * 此时既可「提前结束」,也可不点继续判下一局。
 */
const canEarlyEnd = (m: MatchInfo) =>
  (m.bestOf || 1) > 1 && !!m.seriesWinnerSide && !!m.currentRoundGaming;
/** 待确认按钮文案:可提前结束=提前结束/提前确认(DIRECTOR=提前结束);打满待公布=公布结果 */
const confirmButtonLabel = (m: MatchInfo) =>
  canEarlyEnd(m) ? (m.publishMode === 'DIRECTOR' ? '提前结束' : '提前确认') : '公布结果';
/** 展开明细:每局结果(红胜/蓝胜/平局),DIRECTOR 无裁判票也算出来 */
const roundResultText = (r: MatchRoundVote) =>
  r.winnerSide === 'LEFT'
    ? sideLabel('LEFT') + '胜'
    : r.winnerSide === 'RIGHT'
      ? sideLabel('RIGHT') + '胜'
      : r.outcome === 'DRAW' || r.winnerSide === 'DRAW'
        ? '平局'
        : '';
const roundResultClass = (r: MatchRoundVote) =>
  r.winnerSide === 'LEFT' || r.winnerSide === 'RIGHT' ? sideColorClass(r.winnerSide) : 'text-neutral-400';
/** 单个裁判本轮判罚结果文案/样式(未判为「未判」) */
const voteResultText = (v?: string | null) =>
  v === 'LEFT' ? sideLabel('LEFT') + '胜' : v === 'RIGHT' ? sideLabel('RIGHT') + '胜' : v === 'DRAW' ? '平' : '未判';
const voteResultClass = (v?: string | null) =>
  v === 'LEFT' || v === 'RIGHT' ? sideColorClass(v) : v === 'DRAW' ? 'text-neutral-400' : 'text-neutral-600';
/** 本 ROUND 已判裁判数/应判裁判数 */
const roundJudgedText = (r: MatchRoundVote) => {
  const list = r.refereeVotes || [];
  const done = list.filter((v) => v.vote).length;
  return `${done}/${list.length} 已判`;
};

interface Stage {
  id: string;
  name: string;
  stageMode: string;
  format: string;
  teamCountStart: number;
  teamCountEnd: number;
  status: string;
  isInitialized: boolean;
  awaitingAdvancement?: boolean;
  skipConfirm?: boolean;
  prevStageId: string | null;
  nextStageId: string | null;
  /** 赛段规则配置(JSON 串):排名赛据此取评分维度,按「每维度一列」展示 */
  ruleConfig?: string;
}

import { teamName, type TeamMember } from '../team';

interface MatchInfo {
  capturedPlayer?: TeamMember;
  candidates: TeamMember[];
  id: string;
  name: string;
  status: string;
  matchType?: string;
  leftName: string;
  rightName: string;
  leftCompetitorId?: string | number | null;
  rightCompetitorId?: string | number | null;
  /** 座位类型:BYE=轮空 / PENDING=待定(等上游出人);空座位文案按它区分 */
  leftSlotKind?: string | null;
  rightSlotKind?: string | null;
  leftWin?: boolean;
  rightWin?: boolean;
  winnerName?: string;
  publishMode?: string;
  pendingPublish?: boolean;
  /** 海选:本场(本圈/加赛)晋级人数 / 本赛段共晋级人数 / 加赛轮次名(二海/三海…) */
  advanceCount?: number;
  stageAdvanceCount?: number;
  tiebreakerRound?: string;
  /** 海选加赛晋级方式:SCORE=打分 / MANUAL=导播手动指定 */
  tiebreakMode?: string;
  /** 手动指定模式下已指定晋级的人员 */
  designatedAdvanceIds?: (string | number)[];
  leftVotes?: number;
  rightVotes?: number;
  drawVotes?: number;
  /** 本场实际 BO 局分信息(bestOf=总局数, requiredWins=先赢几局, currentGame=第几局);待开始为赛段默认 */
  bestOf?: number;
  requiredWins?: number;
  currentGame?: number;
  seriesLeftWins?: number;
  seriesRightWins?: number;
  /** 整场胜负是否已定:LEFT/RIGHT/null */
  seriesWinnerSide?: string | null;
  /** 当前局是否还在进行(已可提前结束但未确认时,仍可继续判下一局) */
  currentRoundGaming?: boolean;
  votedReferees?: number;
  totalReferees?: number;
  refereeVotes?: { refereeId?: string | number; refereeName?: string; vote?: string | null }[];
  roundScores?: MatchRoundScore[];
  roundVotes?: MatchRoundVote[];
}

interface MatchRoundVote {
  roundId: string | number;
  roundSequence: number;
  status: string;
  outcome?: string | null;
  /** 本局胜方:LEFT/RIGHT/DRAW(裁判票或导播台判定现算) */
  winnerSide?: string | null;
  leftName?: string;
  rightName?: string;
  refereeVotes?: { refereeId?: string | number; refereeName?: string; vote?: string | null }[];
}

interface MatchRoundScore {
  roundId: string | number;
  roundSequence: number;
  competitorId?: string | number | null;
  competitorName?: string;
  /** 号牌(海选按号喊人用) */
  competitorNumber?: string;
  score?: number | null;
  outcomeStatus?: string | null;
  refereeScores?: { refereeId?: string | number; refereeName?: string; score?: number }[];
  /** 排名赛:各评分维度的聚合分 + 该维度下每个裁判的原始分 */
  dimensions?: {
    key?: string;
    name?: string;
    score?: number | null;
    refereeScores?: { refereeId?: string | number; refereeName?: string; score?: number }[];
  }[];
}

const stages = ref<Stage[]>([]);
const selectedStageId = ref<string>('');
const matches = ref<MatchInfo[]>([]);
/** 各场次当前标记的上场选手(matchId -> competitorId;海选大屏 widget 同步显示) */
const currentCompetitorByMatch = ref<Record<string, string | number | null>>({});

const currentStage = computed(() => stages.value.find((s) => s.id === selectedStageId.value));

// 开赛依赖以名单来源(出口配置)为准;prevStageId 只用于展示"上一赛段"
const canStart = computed(() => {
  if (!currentStage.value) return false;
  if (currentStage.value.status !== 'DRAFT') return false;
  // 依赖以名单来源(出口配置)为准,不再看链上的"上一赛段":
  // 来源已全部结束但名单还没确认时 awaitingAdvancement 为真,需先确认(开启「跳过中间态确认」则点击时弹窗确认)。
  // 来源还没结束时后端会拦下并点名是哪几段,这里不再用前端复制一份判断。
  if (currentStage.value.awaitingAdvancement && !currentStage.value.skipConfirm) return false;
  return true;
});

const canComplete = computed(() => {
  if (!currentStage.value) return false;
  return currentStage.value.status === 'GAMING';
});
const hasGamingMatch = computed(() => matches.value.some((m) => m.status === 'GAMING'));

/**
 * 擂台赛轮转队列(含积分),由 arena-overview 拉取。
 * 只用于在列表底部预览「下一场」(擂主 vs 下一位挑战者),不落库——
 * 点卡片里的「开始」才真正创建并开赛场次,和淘汰赛逐场开始的观感保持一致,
 * 免得导播每次都要滚回页面顶部点「开始下一场」。
 */
const arenaQueueList = ref<any[]>([]);
/** 队列是否已成功拉取(区分「还没拉到」与「确实不足 2 人」) */
const arenaOverviewLoaded = ref(false);
/** 下一场预览卡片节点:上一场判完后滚动到可视区,省去手动下滑 */
const arenaNextCardRef = ref<HTMLElement | null>(null);
/**
 * 擂台赛下一场对阵预览(未开始)。
 * 当前有进行中对决、或非进行中赛段时为 null;队列确实不足 2 人时为 null(提示无法开赛)。
 * 队列接口没拉到时不返回 null——保留卡片与「开始」入口,名字退化为「待定」,
 * 免得接口偶发失败时导播台连开赛按钮都没有。
 */
const arenaNextPair = computed(() => {
  const st = currentStage.value;
  if (!st || st.stageMode !== 'ARENA' || st.status !== 'GAMING') return null;
  if (hasGamingMatch.value) return null;
  const q = arenaQueueList.value;
  if (q.length < 2 && arenaOverviewLoaded.value) return null;
  return { defender: q[0] ?? null, challenger: q[1] ?? null };
});
/** 擂台赛队列已拉到但可上场的人不足 2 人(提示无法开始下一场) */
const arenaQueueShort = computed(() => {
  const st = currentStage.value;
  if (!st || st.stageMode !== 'ARENA' || st.status !== 'GAMING') return false;
  if (hasGamingMatch.value) return false;
  return arenaOverviewLoaded.value && arenaQueueList.value.length < 2;
});

// 上一场判完、「下一场」卡片新出现时自动滚到可视区,省去导播手动下滑
watch(arenaNextPair, (val, old) => {
  if (val && !old) {
    nextTick(() => arenaNextCardRef.value?.scrollIntoView({ behavior: 'smooth', block: 'center' }));
  }
});

/** 当前赛段是否由导播台直接判定(淘汰赛/擂台赛共用 publishMode=DIRECTOR) */
const isDirectorJudge = computed(() => matches.value.some((m) => m.publishMode === 'DIRECTOR'));
/** 当前赛段赛制(集中取一次,模板里复用) */
const isAuditionStage = computed(() => currentStage.value?.stageMode === 'AUDITION');
const isRankStage = computed(() => currentStage.value?.stageMode === 'RANK');
/** 逐选手赛制:海选/排名赛,按选手名单逐个评分 */
const isPerCompetitorStage = computed(() => isAuditionStage.value || isRankStage.value);
/** 排名赛评分维度(每维度一列):优先取赛段配置,缺失时按场次明细里的维度并集兜底 */
const rankDimensions = computed<{ key: string; name: string; weight?: number }[]>(() => {
  if (!isRankStage.value) return [];
  const cfg = currentStage.value?.ruleConfig;
  if (cfg) {
    try {
      const dims = JSON.parse(cfg)?.scoring?.dimensions;
      if (Array.isArray(dims) && dims.length) {
        return dims
          .filter((d: any) => d && d.key)
          .map((d: any) => ({ key: String(d.key), name: d.name || String(d.key), weight: Number(d.weight) || 0 }));
      }
    } catch {
      // 配置解析失败:回退到明细并集
    }
  }
  const seen = new Map<string, string>();
  matches.value.forEach((m) => {
    (m.roundScores || []).forEach((r) => {
      (r.dimensions || []).forEach((d) => {
        const k = d?.key != null ? String(d.key) : '';
        if (k && !seen.has(k)) seen.set(k, d.name || k);
      });
    });
  });
  return Array.from(seen, ([key, name]) => ({ key, name, weight: 0 }));
});

/** 排名赛维度间汇总规则(只有 WEIGHTED 时才使用权重) */
const rankAggregateRule = computed(() => {
  const cfg = currentStage.value?.ruleConfig;
  if (!cfg) return '';
  try {
    return String(JSON.parse(cfg)?.scoring?.aggregateRule || '').toUpperCase();
  } catch {
    return '';
  }
});
/** 维度间汇总为加权且配置了权重时,导播台每名裁判的合计按权重计算 */
const hasRankWeights = computed(() => rankAggregateRule.value === 'WEIGHTED' && rankDimensions.value.some((d) => Number(d.weight) > 0));

/** 某选手在某维度下各裁判的原始分(多裁判时逐条展示) */
const dimRefereeScores = (r: any, key: string): { refereeId?: string | number; refereeName?: string; score?: number }[] => {
  const hit = (r?.dimensions || []).find((d: any) => d?.key != null && String(d.key) === key);
  return Array.isArray(hit?.refereeScores) ? hit.refereeScores : [];
};
/** 把某选手的维度裁判分透视为「一行一个裁判」:每行含各维度分与合计 */
const refRows = (r: any): { refereeId?: string | number; refereeName?: string; scores: Record<string, number>; total: number }[] => {
  const map = new Map<
    string,
    { refereeId?: string | number; refereeName?: string; scores: Record<string, number>; rawTotal: number; weightedTotal: number }
  >();
  rankDimensions.value.forEach((d) => {
    const weight = Number(d.weight) || 0;
    dimRefereeScores(r, d.key).forEach((rs) => {
      const key = String(rs.refereeId ?? rs.refereeName ?? '');
      if (!key) return;
      let row = map.get(key);
      if (!row) {
        row = { refereeId: rs.refereeId, refereeName: rs.refereeName, scores: {}, rawTotal: 0, weightedTotal: 0 };
        map.set(key, row);
      }
      const v = Number(rs.score);
      if (Number.isFinite(v)) {
        row.scores[d.key] = v;
        row.rawTotal += v;
        row.weightedTotal += (v * weight) / 100;
      }
    });
  });
  return Array.from(map.values()).map((row) => ({
    refereeId: row.refereeId,
    refereeName: row.refereeName,
    scores: row.scores,
    total: hasRankWeights.value ? row.weightedTotal : row.rawTotal
  }));
};
/** 海选:本赛段计划晋级总人数(取自场次上的同口径字段) */
const auditionStageAdvanceCount = computed(() => Number(matches.value[0]?.stageAdvanceCount) || 0);
/** 临时弃权(擂台赛):当前场判对手胜但不计分,弃权者排到队尾(后续仍参与排名) */
// 自由对抗:本赛段选手(选人对战 / 勾选晋级)
const isFreeMatchStage = computed(() => currentStage.value?.stageMode === 'FREE_MATCH');
const freeMatchCompetitors = ref<any[]>([]);
const addMatchVisible = ref(false);
const addMatchSubmitting = ref(false);
const addMatchForm = ref<{ competitorAId: string; competitorBId: string }>({ competitorAId: '', competitorBId: '' });
const advanceVisible = ref(false);
const advanceSubmitting = ref(false);
const advanceSelected = ref<string[]>([]);

const tempWithdrawVisible = ref(false);
const arenaQueue = ref<any[]>([]);
const tempWithdrawTarget = ref<string | number | null>(null);

const getStatusText = (status: string) => {
  const map: Record<string, string> = {
    'DRAFT': '规划中',
    'GAMING': '进行中',
    'SETTLED': '已结束',
    'DISCARD': '已取消'
  };
  return map[status] || status;
};

/** 海选场次是否已全部评完(所有轮次都有分数;二海/加赛同样适用) */
const auditionAllScored = (match: any): boolean => {
  const rs = match?.roundScores || [];
  return rs.length > 0 && rs.every((r: any) => r.score != null);
};

const safeId = (id: any): string | null => {
  if (!id || typeof id === 'object') return null;
  return String(id);
};

/** 海选为入口赛段,起始人数不设限;其余赛段展示计划起始人数 */
const stageStartText = (stage: { stageMode: string; teamCountStart: number }) => {
  if (stage.stageMode === 'AUDITION') return '不限';
  return stage.teamCountStart ?? 0;
};

/** 海选分数显示:10分制两位小数;空值显示 - */
const fmtScore = (v: any): string => {
  if (v == null || v === '') return '-';
  const n = Number(v);
  return Number.isNaN(n) ? '-' : n.toFixed(2);
};

const loadStages = async () => {
  const id = route.query.id;
  if (!id || Array.isArray(id)) return;
  tournamentId.value = String(id);
  await loadColorConfig();
  loading.value = true;

  try {
    const resp = await listDirectorStages(tournamentId.value);
    const data = payloadOf<any[]>(resp) || [];
    const loadedStages: Stage[] = (data || []).map((item: any) => ({
      id: String(item.id),
      name: item.name,
      stageMode: item.stageMode,
      format: item.format,
      teamCountStart: item.teamCountStart,
      teamCountEnd: item.teamCountEnd,
      status: item.status,
      isInitialized: item.isInitialized === 1,
      awaitingAdvancement: !!item.awaitingAdvancement,
      skipConfirm: !!item.skipConfirm,
      prevStageId: safeId(item.prevStageId),
      nextStageId: safeId(item.nextStageId),
      ruleConfig: item.ruleConfig
    }));

    const stageMap = new Map<string, Stage>();
    loadedStages.forEach((s) => stageMap.set(s.id, s));

    let headStage: Stage | null = loadedStages.find((s) => s.prevStageId === null) || null;
    if (!headStage) headStage = loadedStages[0] || null;

    const sorted: Stage[] = [];
    let cur: Stage | null = headStage;
    const visited = new Set<string>();

    while (cur && !visited.has(cur.id)) {
      sorted.push(cur);
      visited.add(cur.id);
      cur = cur.nextStageId ? stageMap.get(cur.nextStageId) || null : null;
    }

    for (const s of loadedStages) {
      if (!visited.has(s.id)) sorted.push(s);
    }

    stages.value = sorted;

    if (sorted.length > 0) {
      // 保留用户当前选中的赛段:只有它已不存在时才回退到「进行中 / 第一个」。
      // 此前每次 loadStages 都无条件重置选中项,导致任何 SSE 事件或重连后的数据重拉
      // 都会把导播手动选的赛段顶掉,观感就像页面被重新加载。
      const kept = sorted.find((s) => s.id === selectedStageId.value);
      if (!kept) {
        const gamingStage = sorted.find((s) => s.status === 'GAMING');
        selectedStageId.value = (gamingStage ?? sorted[0]).id;
      }
    }
  } catch (e) {
    console.error('加载赛段失败:', e);
  } finally {
    loading.value = false;
  }
};

// ===== 海选加赛:导播手动指定晋级(不打分) =====
const manualAdvanceSel = ref<Record<string, (string | number)[]>>({});
const savingManual = ref<Record<string, boolean>>({});
const manualSelected = (match: any, competitorId: string | number | null | undefined): boolean => {
  if (competitorId == null) return false;
  const sel = manualAdvanceSel.value[String(match.id)] ?? match.designatedAdvanceIds ?? [];
  return sel.map(String).includes(String(competitorId));
};
const manualSelCount = (match: any): number =>
  (manualAdvanceSel.value[String(match.id)] ?? match.designatedAdvanceIds ?? []).length;
const toggleManualSel = (match: any, competitorId: string | number | null | undefined) => {
  if (competitorId == null) return;
  const cur = new Set<string>(
    (manualAdvanceSel.value[String(match.id)] ?? match.designatedAdvanceIds ?? []).map(String)
  );
  const key = String(competitorId);
  if (cur.has(key)) cur.delete(key);
  else cur.add(key);
  manualAdvanceSel.value = { ...manualAdvanceSel.value, [String(match.id)]: Array.from(cur) };
};
const saveManualAdvance = async (match: any) => {
  const sel = manualAdvanceSel.value[String(match.id)] ?? match.designatedAdvanceIds ?? [];
  if (sel.length !== Number(match.advanceCount)) {
    ElMessage.warning(`本场应指定 ${match.advanceCount} 人晋级,当前已选 ${sel.length} 人`);
    return;
  }
  savingManual.value = { ...savingManual.value, [String(match.id)]: true };
  try {
    await directorDesignateTiebreakAdvance(match.id, sel);
    ElMessage.success('已保存指定晋级人员');
    if (selectedStageId.value) await loadMatchesForStage(selectedStageId.value);
  } catch (e) {
    notifyError(e, '指定晋级失败');
  } finally {
    savingManual.value = { ...savingManual.value, [String(match.id)]: false };
  }
};

const loadMatchesForStage = async (stageId: string) => {
  try {
    const resp = await listDirectorMatches(stageId);
    const list = listOf(resp);
    matches.value = (list || []).map((m: any) =>
      mirrorMatch({
        id: String(m.id),
        name: m.name || `场次 #${m.id}`,
        status: m.status || 'PENDING',
        matchType: m.matchType || 'NORMAL',
        leftName: teamName(m.leftMembers, m.leftName || m.teamA || ''),
        rightName: teamName(m.rightMembers, m.rightName || m.teamB || ''),
        capturedPlayer: m.capturedPlayer,
        candidates: (m.leftWin ? m.rightMembers : m.rightWin ? m.leftMembers : []) || [],
        leftCompetitorId: m.leftCompetitorId ?? null,
        rightCompetitorId: m.rightCompetitorId ?? null,
        // 座位类型必须带过来:BYE=轮空 / PENDING=待定(等上游出人),否则空位一律被当成待定
        leftSlotKind: m.leftSlotKind ?? null,
        rightSlotKind: m.rightSlotKind ?? null,
        leftWin: !!m.leftWin,
        rightWin: !!m.rightWin,
        winnerName: m.winnerName || '',
        publishMode: m.publishMode || 'AUTO',
        pendingPublish: !!m.pendingPublish,
        advanceCount: m.advanceCount ?? 0,
        stageAdvanceCount: m.stageAdvanceCount ?? 0,
        tiebreakerRound: m.tiebreakerRound || '',
        tiebreakMode: m.tiebreakMode || 'SCORE',
        designatedAdvanceIds: m.designatedAdvanceIds || [],
        leftVotes: m.leftVotes ?? 0,
        rightVotes: m.rightVotes ?? 0,
        drawVotes: m.drawVotes ?? 0,
        bestOf: m.bestOf ?? 1,
        requiredWins: m.requiredWins ?? 1,
        currentGame: m.currentGame ?? 1,
        seriesLeftWins: m.seriesLeftWins ?? 0,
        seriesRightWins: m.seriesRightWins ?? 0,
        seriesWinnerSide: m.seriesWinnerSide ?? null,
        currentRoundGaming: !!m.currentRoundGaming,
        votedReferees: m.votedReferees ?? 0,
        totalReferees: m.totalReferees ?? 0,
        refereeVotes: m.refereeVotes || [],
        roundScores: m.roundScores || [],
        roundVotes: m.roundVotes || []
      })
    );
  } catch (e) {
    console.error('加载场次失败:', e);
    matches.value = [];
  }
  // 自由对抗:同步拉本赛段选手名单,供「添加对战」「选择晋级」使用
  await loadFreeMatchCompetitors(stageId);
  // 逐选手赛制(海选/排名赛):拉取各场次当前标记的上场选手,供导播台高亮(大屏 widget 同步显示)
  currentCompetitorByMatch.value = {};
  const perCompetitor = currentStage.value?.stageMode === 'AUDITION' || currentStage.value?.stageMode === 'RANK';
  if (perCompetitor && matches.value.length > 0) {
    await Promise.all(
      matches.value.map(async (m) => {
        try {
          const cc: any = await directorGetCurrentCompetitor(m.id);
          // 统一拆包:当前选手是 R<Long>,信封 data 即选手 ID
          const cur = payloadOf(cc);
          currentCompetitorByMatch.value[String(m.id)] = cur == null || typeof cur === 'object' ? null : String(cur);
        } catch {
          currentCompetitorByMatch.value[String(m.id)] = null;
        }
      })
    );
  }
  // 擂台赛:同步轮转队列(队首=擂主),供列表底部「下一场」预览卡片使用
  const stageMode = stages.value.find((st) => String(st.id) === String(stageId))?.stageMode;
  if (stageMode === 'ARENA') {
    try {
      const ov: any = await directorArenaOverview(stageId);
      const data = payloadOf(ov) || {};
      arenaQueueList.value = Array.isArray(data.queue) ? data.queue : [];
      arenaOverviewLoaded.value = true;
    } catch (e) {
      console.error('加载擂台队列失败:', e);
      arenaQueueList.value = [];
      arenaOverviewLoaded.value = false;
    }
  } else {
    arenaQueueList.value = [];
    arenaOverviewLoaded.value = false;
  }
};

const selectStage = (id: string) => {
  selectedStageId.value = id;
  expandedMatchId.value = null;
};

/** 弹窗确认:确认返回 true,取消/关闭返回 false */
const askConfirm = async (message: string, title = '确认操作') => {
  try {
    await ElMessageBox.confirm(message, title, {
      confirmButtonText: '确定',
      cancelButtonText: '取消',
      type: 'warning'
    });
    return true;
  } catch {
    return false;
  }
};

const handleStartStage = async () => {
  const stage = currentStage.value;
  if (!stage) return;
  // 本赛段中间态未确认 + 开启跳过确认:先弹窗确认,再把本赛段自己的中间层名单确认掉,最后开始
  const skipAdvance = stage.awaitingAdvancement && !!stage.skipConfirm;
  if (skipAdvance) {
    if (
      !(await askConfirm(
        `赛段「${stage.name}」的中间态名单尚未确认。已开启「跳过中间态确认」，是否跳过调整直接开始？确认后将按本赛段当前的中间态名单确认并生成对阵。`
      ))
    ) {
      return;
    }
  } else {
    if (!(await askConfirm(`确认开始赛段「${stage.name}」？将自动初始化并生成对阵。`))) return;
  }
  try {
    if (skipAdvance) {
      await directorAdvanceStage(stage.id);
    }
    await directorStartStage(stage.id);
    await loadStages();
    await loadMatchesForStage(stage.id);
  } catch (e: any) {
    console.error('开始赛段失败:', e);
    notifyError(e, '开始赛段失败');
  }
};

const handleComplete = async () => {
  const stage = currentStage.value;
  if (!stage) return;
  if (!(await askConfirm(`确认完成赛段「${stage.name}」？所有比赛将被结算。`))) return;
  try {
    const res: any = await directorCompleteStage(stage.id);
    await loadStages();

    // 完成后跳转到下一个赛段;二海等未真正结束时停留当前赛段,最后一赛段也停留
    const completed = stages.value.find((s) => String(s.id) === String(stage.id));
    const finished = completed?.status === 'SETTLED';
    const nextId = stage.nextStageId;
    const hasNext = finished && nextId != null && stages.value.some((s) => String(s.id) === String(nextId));
    if (hasNext) {
      selectStage(String(nextId));
    } else if (finished) {
      selectStage(String(stage.id));
    }
    await loadMatchesForStage(selectedStageId.value);

    const result = payloadOf<any>(res);
    if (result?.status && result.status !== 'SETTLED') {
      if (result.tiebreaker) {
        // 同分加赛必须弹窗:加赛场次刚生成,导播要立刻安排裁判打分;
        // toast 一闪而过,容易被当成"赛段已完成"而漏掉加赛。
        ElMessageBox.alert(result.message || '海选出现同分,需要加赛,请裁判完成加赛打分后再点「完成赛段」。', '需要加赛', {
          type: 'warning',
          confirmButtonText: '知道了'
        }).catch(() => {});
      } else {
        // 后端统一返回可直接展示的原因(如「海选还有 3 位选手未打分」);
        // 只有旧响应没有 message 时才回退到通用提示
        ElMessage.warning(result.message || '赛段仍有未完成场次,完成全部判罚后才能结束赛段');
      }
    }
  } catch (e: any) {
    console.error('完成赛段失败:', e);
    notifyError(e, '完成赛段失败');
  }
};

type ScoreDetailWidgetItem = {
  id: string | number;
  name?: string;
  sceneId?: string | number;
  sceneName?: string;
  screenName?: string;
  matchId?: string | number | null;
  competitorId?: string | number | null;
};

const scoreDetailWidgets = ref<ScoreDetailWidgetItem[]>([]);
const scoreDetailPickerVisible = ref(false);
const scoreDetailPickerMatch = ref<MatchInfo | null>(null);
const scoreDetailPickerRound = ref<any>(null);
const scoreDetailPushingId = ref<string | null>(null);

const scoreDetailWidgetLabel = (w: ScoreDetailWidgetItem) => w.name || '评分详情';

const isPushedTo = (w: ScoreDetailWidgetItem, match?: MatchInfo | null, competitorId?: any) => {
  const m = match ?? scoreDetailPickerMatch.value;
  const cid = competitorId ?? scoreDetailPickerRound.value?.competitorId;
  return (
    w.matchId != null &&
    w.competitorId != null &&
    m != null &&
    cid != null &&
    String(w.matchId) === String(m.id) &&
    String(w.competitorId) === String(cid)
  );
};

const loadScoreDetailWidgets = async () => {
  try {
    const resp = await directorListScoreDetailWidgets();
    scoreDetailWidgets.value = listOf<ScoreDetailWidgetItem>(resp);
  } catch (e) {
    // 拉列表失败不能打断「标记当前上场」,按没有评分详情组件处理
    console.error('加载评分详情组件失败:', e);
    scoreDetailWidgets.value = [];
  }
};

const closeScoreDetailPicker = () => {
  scoreDetailPickerVisible.value = false;
  scoreDetailPickerMatch.value = null;
  scoreDetailPickerRound.value = null;
};

const pushScoreDetail = async (widget: ScoreDetailWidgetItem, match?: MatchInfo | null, competitorId?: any) => {
  const m = match ?? scoreDetailPickerMatch.value;
  const cid = competitorId ?? scoreDetailPickerRound.value?.competitorId;
  if (!m || cid == null) return;
  scoreDetailPushingId.value = String(widget.id);
  try {
    await directorSetWidgetScoreDetail(widget.id, m.id, cid);
    scoreDetailWidgets.value = scoreDetailWidgets.value.map((w) =>
      String(w.id) === String(widget.id) ? { ...w, matchId: m.id, competitorId: cid } : w
    );
    ElMessage.success(`已推送到「${scoreDetailWidgetLabel(widget)}」`);
    closeScoreDetailPicker();
  } catch (e: any) {
    console.error('推送评分详情失败:', e);
    notifyError(e, '推送失败');
  } finally {
    scoreDetailPushingId.value = null;
  }
};

const clearScoreDetail = async (widget: ScoreDetailWidgetItem) => {
  scoreDetailPushingId.value = String(widget.id);
  try {
    await directorSetWidgetScoreDetail(widget.id, null, null);
    scoreDetailWidgets.value = scoreDetailWidgets.value.map((w) =>
      String(w.id) === String(widget.id) ? { ...w, matchId: null, competitorId: null } : w
    );
    ElMessage.success(`已清除「${scoreDetailWidgetLabel(widget)}」的推送`);
  } catch (e: any) {
    console.error('清除评分详情失败:', e);
    notifyError(e, '清除失败');
  } finally {
    scoreDetailPushingId.value = null;
  }
};

/**
 * 标记成功后再处理评分详情推送:
 * 0 个组件 → 不弹窗,不打断原有「标记当前上场」;
 * 1 个组件 → 直接推到该 widgetId(若已是同一选手则清除);
 * 2 个及以上 → 弹出选择器。
 */
const afterMarkCurrent = async (match: MatchInfo, round: any) => {
  const cid = round?.competitorId ?? null;
  if (cid == null) return;
  await loadScoreDetailWidgets();
  const widgets = scoreDetailWidgets.value;
  if (widgets.length === 0) return;
  if (widgets.length === 1) {
    const w = widgets[0];
    if (isPushedTo(w, match, cid)) {
      await clearScoreDetail(w);
    } else {
      await pushScoreDetail(w, match, cid);
    }
    return;
  }
  scoreDetailPickerMatch.value = match;
  scoreDetailPickerRound.value = round;
  scoreDetailPickerVisible.value = true;
};

/** 标记当前上场选手(海选大屏):MC 点击选手名字,仅标记并广播,大屏 widget 同步高亮/居中 */
const handleMarkCurrent = async (match: MatchInfo, round: any) => {
  const cid = round?.competitorId ?? null;
  // 再点一次已高亮的选手则取消标记
  const current = currentCompetitorByMatch.value[String(match.id)];
  const next = cid != null && current != null && String(current) === String(cid) ? null : cid;
  try {
    await directorSetCurrentCompetitor(match.id, next != null ? String(next) : null);
    currentCompetitorByMatch.value[String(match.id)] = next;
  } catch (e: any) {
    console.error('标记当前上场失败:', e);
    notifyError(e, '标记失败');
    return;
  }
  // 当前上场标记与评分详情推送相互独立:标记成功后,有评分详情组件再决定直推或弹出选择
  if (cid != null) {
    await afterMarkCurrent(match, round);
  }
};

/** 开始指定场次:跳过其他场次,先开始这一场 */
const knockoutFormatOptions = ['BO1', 'BO3', 'BO5'] as const;
type KnockoutFormatOption = (typeof knockoutFormatOptions)[number];

/** 待开始卡片上临时选中的本场 BO;点开始时才传给接口,不提前写库 */
const pendingFormatByMatch = ref<Record<string, KnockoutFormatOption>>({});
const formatPopoverByMatch = ref<Record<string, boolean>>({});

const parseStageFormat = (stage?: Stage | null): KnockoutFormatOption => {
  try {
    const rc = JSON.parse(stage?.ruleConfig || '{}') as { format?: string; knockout?: { format?: string } };
    const code = String(rc?.format || rc?.knockout?.format || '').toUpperCase();
    if (code === 'BO1' || code === 'BO3' || code === 'BO5') return code;
  } catch {
    /* 解析失败回退 */
  }
  const fallback = String(stage?.format || '').toUpperCase();
  if (fallback === 'BO1' || fallback === 'BO3' || fallback === 'BO5') return fallback;
  return 'BO1';
};

const toFormatOption = (bestOf?: number): KnockoutFormatOption => {
  if (bestOf === 5) return 'BO5';
  if (bestOf === 3) return 'BO3';
  return 'BO1';
};

/** 待开始:本地选择优先,否则赛段默认;开赛后展示本场实际预建 BO */
const selectedMatchFormat = (match: MatchInfo): KnockoutFormatOption => {
  if (match.status !== 'PENDING') {
    return toFormatOption(match.bestOf);
  }
  return pendingFormatByMatch.value[String(match.id)] || parseStageFormat(currentStage.value);
};

const matchFormatButtonClass = (match: MatchInfo, opt: KnockoutFormatOption) => {
  const selected = selectedMatchFormat(match) === opt;
  if (!selected) {
    return 'bg-transparent text-neutral-500 border-neutral-800';
  }
  return selectedMatchFormat(match) !== parseStageFormat(currentStage.value)
    ? 'bg-amber-600/20 text-amber-400 border-amber-600/30'
    : 'bg-neutral-700 text-neutral-200 border-neutral-600';
};

const otherKnockoutFormatOptions = (match: MatchInfo) => knockoutFormatOptions.filter((opt) => opt !== selectedMatchFormat(match));

const setMatchFormatPopover = (match: MatchInfo, visible: boolean) => {
  formatPopoverByMatch.value = {
    ...formatPopoverByMatch.value,
    [String(match.id)]: visible
  };
};

/** 只改本场卡片上的本地选择,开始时再传入接口 */
const handleChangeMatchFormat = (match: MatchInfo, format: KnockoutFormatOption) => {
  if (match.status !== 'PENDING') return;
  pendingFormatByMatch.value = { ...pendingFormatByMatch.value, [String(match.id)]: format };
};

/** Popover 中选择其他 BO:更新本场临时格式并收起浮层 */
const selectMatchFormat = (match: MatchInfo, format: KnockoutFormatOption) => {
  handleChangeMatchFormat(match, format);
  setMatchFormatPopover(match, false);
};

const handleStartMatch = async (match: MatchInfo) => {
  if (!(await askConfirm(`确认开始场次？其他未开始的场次保持待开始。`))) return;
  try {
    await directorStartMatch(match.id, selectedMatchFormat(match));
    const next = { ...pendingFormatByMatch.value };
    delete next[String(match.id)];
    pendingFormatByMatch.value = next;
    await refreshMatches();
    await loadStages();
  } catch (e: any) {
    console.error('开始场次失败:', e);
    notifyError(e, '开始场次失败');
  }
};

/** 取消开始场次(误触回退):回到待开始,清空本场已提交的判罚/分数 */
const handleCancelStartMatch = async (match: MatchInfo) => {
  if (!(await askConfirm(`确认取消场次 #${match.id} 的开始状态？将清空本场已提交的判罚与分数，回到待开始。`))) return;
  try {
    await directorCancelStartMatch(match.id);
    await refreshMatches();
    await loadStages();
  } catch (e: any) {
    console.error('取消开始失败:', e);
    notifyError(e, '取消开始失败');
  }
};

/**
 * 擂台赛:创建并开始下一场对决(胜者守擂、败者排到队尾;平局时擂主与挑战者均排到队尾)。
 * 由列表底部「下一场」预览卡片里的「开始」触发。
 */
const handleArenaNext = async () => {
  const stage = currentStage.value;
  if (!stage) return;
  const pair = arenaNextPair.value;
  const tip = pair
    ? `确认开始下一场对决？将创建并开始：${pair.defender?.name || '待定'}（擂主） vs ${pair.challenger?.name || '待定'}。`
    : `确认开始下一场对决？将按轮转队列创建：擂主 vs 下一位挑战者。`;
  if (!(await askConfirm(tip))) return;
  try {
    await directorArenaNext(stage.id);
    await refreshMatches();
    await loadStages();
  } catch (e: any) {
    console.error('开始下一场对决失败:', e);
    notifyError(e, '开始下一场对决失败');
  }
};

// ---------------- 自由对抗:手动加场 / 删场 / 手动选晋级 ----------------

/** 拉取本赛段选手名单(选人对战 / 勾选晋级用;按赛段自身模式判断,不依赖当前选中态) */
const loadFreeMatchCompetitors = async (stageId: string) => {
  const mode = stages.value.find((st: any) => String(st.id) === String(stageId))?.stageMode;
  if (mode !== 'FREE_MATCH') {
    freeMatchCompetitors.value = [];
    return;
  }
  try {
    const resp: any = await listDirectorStageCompetitors(stageId);
    freeMatchCompetitors.value = listOf(resp);
  } catch (e) {
    console.error('加载自由对抗选手失败:', e);
    freeMatchCompetitors.value = [];
  }
};

/** 下拉/列表里的选手展示名:名字 + 号码 */
const competitorLabel = (c: any) => (c?.number ? `${c.name} #${c.number}` : c?.name || '');

const openAddFreeMatch = async () => {
  addMatchForm.value = { competitorAId: '', competitorBId: '' };
  // 打开就重新拉一次,避免挂载时机/赛事切换导致列表为空
  const stageId = currentStage.value?.id;
  if (stageId) await loadFreeMatchCompetitors(String(stageId));
  addMatchVisible.value = true;
};

const handleCreateFreeMatch = async () => {
  const stageId = currentStage.value?.id;
  if (!stageId) return;
  const { competitorAId, competitorBId } = addMatchForm.value;
  if (!competitorAId || !competitorBId) {
    ElMessage.warning('请选择两名选手');
    return;
  }
  if (String(competitorAId) === String(competitorBId)) {
    ElMessage.warning('同一名选手不能与自己对战');
    return;
  }
  try {
    addMatchSubmitting.value = true;
    const resp: any = await directorCreateFreeMatch(stageId, { competitorAId, competitorBId });
    const newMatchId = payloadOf(resp);
    addMatchVisible.value = false;
    // 添加后直接开始:裁判可立即判罚(开始失败时保留场次,导播台点「开始」即可)
    if (newMatchId) {
      try {
        await directorStartMatch(newMatchId);
        ElMessage.success('已添加并开始,裁判可以判罚');
      } catch (e: any) {
        console.error('自动开始对战失败:', e);
        ElMessage.warning(e?.response?.data?.msg || e?.message || '对战已添加,但自动开始失败,请点「开始」');
      }
    }
    await loadMatchesForStage(String(stageId));
  } catch (e: any) {
    console.error('添加对战失败:', e);
    notifyError(e, '添加对战失败');
  } finally {
    addMatchSubmitting.value = false;
  }
};

const handleDeleteFreeMatch = async (match: any) => {
  if (!(await askConfirm(`确认删除「${match.leftName} vs ${match.rightName}」这场对战？该场记录会一并删除。`))) return;
  try {
    await directorDeleteFreeMatch(match.id);
    ElMessage.success('已删除该场对战');
    const stageId = currentStage.value?.id;
    if (stageId) await loadMatchesForStage(String(stageId));
  } catch (e: any) {
    console.error('删除对战失败:', e);
    notifyError(e, '删除对战失败');
  }
};

const openAdvancePicker = async () => {
  const stageId = currentStage.value?.id;
  if (!stageId) return;
  await loadFreeMatchCompetitors(String(stageId));
  // 默认沿用当前已标记的晋级者,便于微调
  advanceSelected.value = freeMatchCompetitors.value.filter((c: any) => c.outcomeStatus === 'ADVANCE').map((c: any) => String(c.id));
  advanceVisible.value = true;
};

const handleSaveAdvancers = async () => {
  const stageId = currentStage.value?.id;
  if (!stageId) return;
  try {
    advanceSubmitting.value = true;
    const resp: any = await directorSaveFreeMatchAdvancers(stageId, advanceSelected.value);
    advanceVisible.value = false;
    const saved = payloadOf(resp);
    ElMessage.success(`已保存晋级名单(${typeof saved === 'number' ? saved : advanceSelected.value.length} 人)`);
    await loadMatchesForStage(String(stageId));
    await loadFreeMatchCompetitors(String(stageId));
  } catch (e: any) {
    console.error('保存晋级名单失败:', e);
    notifyError(e, '保存晋级名单失败');
  } finally {
    advanceSubmitting.value = false;
  }
};

/** 擂台赛临时弃权弹窗:只列当前正在对决的两人供选择 */
const openTempWithdraw = async () => {
  const stage = currentStage.value;
  if (!stage) return;
  try {
    const res: any = await directorArenaOverview(stage.id);
    const data = payloadOf(res);
    const cur = data?.currentMatch || {};
    const list: any[] = [];
    if (cur.defender?.competitorId != null) {
      list.push({ ...cur.defender, queueIndex: 1 });
    }
    if (cur.challenger?.competitorId != null) {
      list.push({ ...cur.challenger, queueIndex: 2 });
    }
    arenaQueue.value = list;
    tempWithdrawTarget.value = null;
    tempWithdrawVisible.value = true;
  } catch (e: any) {
    console.error('加载擂台队列失败:', e);
    notifyError(e, '加载擂台队列失败');
  }
};

/** 确认临时弃权:当前场判对手胜但不计分,弃权者排到队尾 */
const confirmTempWithdraw = async () => {
  const stage = currentStage.value;
  if (!stage || tempWithdrawTarget.value == null) return;
  const target = arenaQueue.value.find((c) => String(c.competitorId) === String(tempWithdrawTarget.value));
  if (!(await askConfirm(`确认「${target?.name || '该选手'}」临时弃权?当前场将判对手胜但不计分,该选手排到队尾后继续参与排名。`))) return;
  try {
    await directorArenaTempWithdraw(stage.id, tempWithdrawTarget.value);
    tempWithdrawVisible.value = false;
    await refreshMatches();
    await loadStages();
  } catch (e: any) {
    console.error('临时弃权失败:', e);
    notifyError(e, '临时弃权失败');
  }
};

/** 重置场次:清空整场所有 Round 的分数/结果,整场回到进行中 */
const handleRestartMatch = async (match: MatchInfo) => {
  if (!(await askConfirm(`确认重置场次 #${match.id}？将清空整场所有 Round 的分数与结果。`))) return;
  try {
    await directorResetMatch(match.id);
    await refreshMatches();
  } catch (e: any) {
    console.error('重置场次失败:', e);
    notifyError(e, '重置场次失败');
  }
};

/** 重置某一局:清空该局及之后的判罚,回到该局重新判 */
const handleResetRound = async (match: MatchInfo, roundSequence: number) => {
  if (!(await askConfirm(`确认重置第${roundSequence}ROUND？该局及之后已提交的判罚都会清空。`))) return;
  try {
    await directorResetRound(match.id, roundSequence);
    await refreshMatches();
  } catch (e: any) {
    console.error('重置局失败:', e);
    notifyError(e, '重置局失败');
  }
};

/** 手动切换当前局:只改当前生效轮,不清空任何判罚。 */
const handleSwitchRound = async (match: MatchInfo, roundSequence: number) => {
  if (!(await askConfirm(`确认切换到第${roundSequence}ROUND？后续仍会自动进入下一局。`))) return;
  try {
    await directorSwitchRound(match.id, roundSequence);
    await refreshMatches();
  } catch (e: any) {
    console.error('切换当前局失败:', e);
    notifyError(e, '切换当前局失败');
  }
};

const refreshMatches = async () => {
  if (selectedStageId.value) {
    await loadMatchesForStage(selectedStageId.value);
  }
};

/** SSE 赛事事件回调:赛段/场次/打分变化自动刷新 */
/** 事件回调:按事件上下文决定刷新范围,避免无关事件全量拉取 */
const handleTournamentEvent = (data: any) => {
  if (!data) {
    // 重连补偿:赛段与场次都刷新一次
    loadStages();
    if (selectedStageId.value) {
      loadMatchesForStage(selectedStageId.value);
    }
    loadScoreDetailWidgets();
    return;
  }
  if (data.type === 'score-detail') {
    loadScoreDetailWidgets();
    if (selectedStageId.value) {
      loadMatchesForStage(selectedStageId.value);
    }
    return;
  }
  // 赛段级事件(开始/完成/晋级/配置变更):刷新赛段列表与当前赛段场次
  if (data.type === 'stage' || data.type === 'config') {
    loadStages();
    if (selectedStageId.value) {
      loadMatchesForStage(selectedStageId.value);
    }
    return;
  }
  // 场次级事件(打分/结算/重置/平局):仅当前选中赛段相关才刷新场次
  if (selectedStageId.value && data.stageId != null && String(data.stageId) === String(selectedStageId.value)) {
    loadMatchesForStage(selectedStageId.value);
  }
};

const actionLoading = ref(false);
const handleCapture = async (match: MatchInfo, player: TeamMember) => {
  if (!(await askConfirm(`确认${match.capturedPlayer ? '改选' : '选择'}「${player.name}」加入胜方？`))) return;
  actionLoading.value = true;
  try {
    await directorCapture(match.id, player.playerId);
    await refreshMatches();
  } catch (e) {
    notifyError(e, '选人失败');
  } finally {
    actionLoading.value = false;
  }
};
const moreMatchId = ref<string | null>(null);
const toggleMore = (id: string) => {
  moreMatchId.value = moreMatchId.value === id ? null : id;
};
/** 淘汰赛场次卡片展开态:展开后显示各轮判罚明细与重置入口 */
const expandedMatchId = ref<string | null>(null);
const toggleExpand = (id: string) => {
  expandedMatchId.value = expandedMatchId.value === id ? null : id;
};

/** 空座位文案:轮空(BYE)/ 待定(PENDING,等上游出人)—— 别把轮空写成待定,现场会以为还要等人 */
const slotText = (slotKind?: string | null) => (slotKind === 'BYE' ? '轮空' : '待定');

// --- 顶部秒表 ---
/** 触感反馈(WebHaptics):开始/停止/重置各给一次不同的震动 */
const { trigger: haptic } = useWebHaptics();

const stopwatchMs = ref(0);
const stopwatchRunning = ref(false);
let stopwatchTimer: ReturnType<typeof setInterval> | null = null;

const stopwatchText = computed(() => {
  const total = Math.floor(stopwatchMs.value / 1000);
  const m = Math.floor(total / 60);
  const s = total % 60;
  return `${String(m).padStart(2, '0')}:${String(s).padStart(2, '0')}`;
});

const toggleStopwatch = () => {
  if (stopwatchRunning.value) {
    stopwatchRunning.value = false;
    haptic('light');
    if (stopwatchTimer) {
      clearInterval(stopwatchTimer);
      stopwatchTimer = null;
    }
    return;
  }
  stopwatchRunning.value = true;
  haptic('medium');
  const startAt = Date.now() - stopwatchMs.value;
  stopwatchTimer = setInterval(() => {
    stopwatchMs.value = Date.now() - startAt;
  }, 1000);
};

const resetStopwatch = () => {
  haptic('success');
  stopwatchMs.value = 0;
  // 计时中清空:从 0 秒继续计时,不暂停
  if (stopwatchRunning.value) {
    if (stopwatchTimer) {
      clearInterval(stopwatchTimer);
      stopwatchTimer = null;
    }
    const startAt = Date.now();
    stopwatchTimer = setInterval(() => {
      stopwatchMs.value = Date.now() - startAt;
    }, 1000);
  }
};

/** 导播台判定模式(DIRECTOR):导播台直接选择谁赢 */
const handleDirectorJudge = async (match: MatchInfo, side: 'LEFT' | 'DRAW' | 'RIGHT') => {
  if (actionLoading.value || !match.leftCompetitorId || !match.rightCompetitorId) return;
  const outcomes: Record<string, string> = {};
  if (side === 'LEFT') {
    outcomes[String(match.leftCompetitorId)] = 'WIN';
    outcomes[String(match.rightCompetitorId)] = 'LOSS';
  } else if (side === 'RIGHT') {
    outcomes[String(match.leftCompetitorId)] = 'LOSS';
    outcomes[String(match.rightCompetitorId)] = 'WIN';
  } else {
    outcomes[String(match.leftCompetitorId)] = 'DRAW';
    outcomes[String(match.rightCompetitorId)] = 'DRAW';
  }
  actionLoading.value = true;
  try {
    await directorSubmitResult(match.id, { outcomes });
    await refreshMatches();
    await loadStages();
  } catch (e: any) {
    console.error('导播台判定失败:', e);
    notifyError(e, '判定失败');
  } finally {
    actionLoading.value = false;
  }
};

/** 手动公布模式(MANUAL):裁判判完确认后公布结果 */
const handlePublish = async (match: MatchInfo) => {
  if (!(await askConfirm(`确认公布场次 #${match.id} 的结果？`))) return;
  try {
    await directorPublishResult(match.id);
    await refreshMatches();
    await loadStages();
  } catch (e: any) {
    console.error('公布结果失败:', e);
    notifyError(e, '公布失败');
  }
};

watch(selectedStageId, (newId) => {
  formatPopoverByMatch.value = {};
  if (newId) {
    loadMatchesForStage(newId);
  } else {
    matches.value = [];
  }
});

onMounted(async () => {
  const key = route.query.authKey;
  if (!key || Array.isArray(key)) {
    authError.value = '缺少认证密钥，请扫描二维码进入';
    sseStatus.value = 'error';
    return;
  }
  setDirectorAuthKey(key);
  try {
    const resp = await getDirectorTournament();
    const t = payloadOf<any>(resp);
    tournamentName.value = t?.name || '';
  } catch (e: any) {
    if (e?.response?.status === 401) {
      authError.value = '认证凭证无效，请扫描最新二维码进入';
      sseStatus.value = 'error';
      return;
    }
    console.error('加载赛事信息失败:', e);
  }
  await loadStages();
  if (selectedStageId.value) {
    await loadMatchesForStage(selectedStageId.value);
  }
  await loadScoreDetailWidgets();
  if (!tournamentId.value) {
    // 没拿到赛事ID就没有可订阅的通道,标识按连接失败处理,避免一直停在"连接中"
    sseStatus.value = 'error';
    return;
  }
  // SSE 实时订阅:赛段/场次/打分变化自动刷新,替代轮询
  subscribeTournamentEvents(tournamentId.value, handleTournamentEvent, (status) => {
    sseStatus.value = status;
  });
});

onUnmounted(() => {
  unsubscribeTournamentEvents(tournamentId.value, handleTournamentEvent);
  if (stopwatchTimer) {
    clearInterval(stopwatchTimer);
    stopwatchTimer = null;
  }
});
</script>

<style scoped>
/* 不显示任何滚动条(仍可滚动) */
:deep(*) {
  scrollbar-width: none;
  -ms-overflow-style: none;
}

:deep(*)::-webkit-scrollbar {
  display: none;
}

:global(.mc-bo-popover.el-popover.el-popper) {
  min-width: 72px;
  padding: 4px;
  border-color: #404040;
  background: #171717;
  color: #e5e5e5;
  box-shadow: 0 8px 24px rgba(0, 0, 0, 0.45);
}
</style>

<template>
  <div class="fixed inset-0 bg-neutral-950 text-neutral-200 font-sans flex flex-col overflow-hidden select-none">
    <div v-if="loading" class="flex-1 flex items-center justify-center">
      <div class="flex flex-col items-center gap-3">
        <div class="animate-spin rounded-full h-8 w-8 border-b-2 border-amber-500"></div>
        <p class="text-xs text-neutral-500">正在加载裁判信息...</p>
      </div>
    </div>

    <div v-else-if="error" class="flex-1 flex items-center justify-center p-4">
      <div class="text-center">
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
        <p class="text-xs text-neutral-500">{{ error }}</p>
      </div>
    </div>

    <template v-else>
      <header class="h-12 bg-neutral-900 border-b border-neutral-800 flex items-center justify-between px-4 shrink-0 z-20">
        <div class="flex items-center gap-2 min-w-0">
          <img :src="logo" class="w-6 h-6 rounded object-contain shrink-0" alt="logo" />
          <span class="text-sm font-bold text-neutral-200 truncate">{{ refereeName || '裁判' }}</span>
        </div>
        <div class="flex items-center gap-2">
          <span class="text-[10px] text-neutral-500 hidden md:inline">{{ stageName }}</span>
          <button
            @click="loadData(stageId ?? undefined, matchId ?? undefined)"
            class="w-7 h-7 rounded-lg flex items-center justify-center text-neutral-400 hover:text-amber-400 hover:bg-neutral-800 transition-colors"
            title="刷新"
          >
            <svg class="w-4 h-4" fill="none" stroke="currentColor" viewBox="0 0 24 24">
              <path
                stroke-linecap="round"
                stroke-linejoin="round"
                stroke-width="2"
                d="M4 4v5h5M20 20v-5h-5M4.5 9A8 8 0 0 1 19 6.5M19.5 15A8 8 0 0 1 5 17.5"
              />
            </svg>
          </button>
          <span class="text-[8px] font-bold px-1.5 py-0.5 rounded bg-neutral-800 text-neutral-400 border border-neutral-700">
            {{ modeLabel }}
          </span>
          <!-- 右上角连接标识:绿=已连上(20s 内有心跳)/ 黄呼吸=连接中 / 红=连接失败 -->
          <SseLiveBadge :status="sseStatus" />
        </div>
      </header>

      <!-- 多赛段并行切换(默认自动跟随当前进行中赛段) -->
      <div v-if="stages.length > 1" class="flex-none px-4 py-2 overflow-x-auto custom-scrollbar-x bg-neutral-900/50 border-b border-neutral-800">
        <div class="flex items-center gap-2 min-w-max">
          <span class="text-[9px] text-neutral-500 font-bold uppercase tracking-wider">赛段</span>
          <button
            v-for="s in stages"
            :key="s.id"
            @click="switchStage(s.id)"
            class="px-3 py-1.5 rounded-lg text-[10px] font-bold border transition-colors"
            :class="s.id === stageId ? 'bg-amber-500/15 border-amber-500/40 text-amber-400' : 'bg-neutral-800 border-neutral-700 text-neutral-400'"
          >
            {{ s.name }}
          </button>
        </div>
      </div>

      <!-- 比赛列表:顶部横向展示当前赛段全部场次 -->
      <div v-if="stageMatches.length > 0" class="flex-none px-4 py-2 overflow-x-auto no-scrollbar bg-neutral-900/50 border-b border-neutral-800">
        <div class="flex items-center gap-2 min-w-max">
          <span class="text-[9px] text-neutral-500 font-bold uppercase tracking-wider">比赛</span>
          <button
            v-for="m in stageMatches"
            :key="m.id"
            @click="m.status === 'GAMING' && switchMatch(m.id)"
            :disabled="m.status !== 'GAMING'"
            class="flex-none px-3 py-1.5 rounded-lg text-[10px] font-bold border transition-colors"
            :class="[
              m.id === selectedMatchId ? 'bg-amber-500/15 border-amber-500/40 text-amber-400' : 'bg-neutral-800 border-neutral-700 text-neutral-400',
              m.status === 'GAMING' && m.id !== selectedMatchId ? 'border-green-500/30 text-green-400/80' : '',
              m.status !== 'GAMING' ? 'opacity-50 cursor-not-allowed' : ''
            ]"
          >
            {{ m.name }}
            <span class="ml-1 opacity-70">{{ m.status === 'GAMING' ? '进行中' : m.status === 'SETTLED' ? '已结束' : '待开始' }}</span>
          </button>
        </div>
      </div>

      <div class="flex-1 overflow-y-auto">
        <div class="p-4">
          <!-- 淘汰赛/擂台赛:中部判罚区,按选中场次状态展示(参考海选布局) -->
          <div v-if="isBattleMode || isArenaMode" class="space-y-4">
            <div
              v-if="roundSwitchFrozen && bestOf > 1"
              class="rounded-xl border border-amber-500/30 bg-amber-500/10 px-4 py-3 text-center text-xs font-bold text-amber-300"
            >
              已自动进入下一局，{{ roundSwitchFreezeRemaining }} 秒后可判罚
            </div>
            <!-- 导播台判定:本赛段由 MC 直接判,裁判端不显示判罚界面(改判罚方式后会实时切换) -->
            <div v-if="isDirectorMode" class="text-center py-16">
              <div class="w-12 h-12 mx-auto mb-3 rounded-full bg-amber-500/10 border border-amber-500/30 flex items-center justify-center">
                <span class="text-amber-400 font-bold text-lg">🎤</span>
              </div>
              <p class="text-sm text-neutral-200 font-bold mb-1">本赛段由导播台判定</p>
              <p class="text-xs text-neutral-500">裁判端无需判罚，胜负由 MC 在导播台直接判定</p>
            </div>
            <template v-else-if="selectedStageMatch">
              <!-- 进行中:可判罚 -->
              <template v-if="selectedStageMatch.status === 'GAMING'">
                <div class="flex gap-2 overflow-x-auto no-scrollbar pt-1 pb-2">
                  <div
                    v-for="r in rounds"
                    :key="r.id"
                    class="flex-none px-3 py-1.5 rounded-lg border text-[10px] font-bold"
                    :class="
                      r.id === currentRoundId
                        ? 'border-amber-500/50 bg-amber-500/10 text-amber-400'
                        : r.outcome === 'DRAW'
                          ? 'border-neutral-700 bg-neutral-800/60 text-neutral-400'
                          : 'border-neutral-800 bg-neutral-900 text-neutral-500'
                    "
                  >
                    第{{ r.roundSequence }}轮 · {{ roundChipText(r) }}
                  </div>
                </div>

                <div class="bg-neutral-900 rounded-xl border border-neutral-800 p-4">
                  <div class="text-center mb-3">
                    <div class="text-[10px] text-neutral-500">本场判罚 · {{ selectedStageMatch.name }}</div>
                    <div v-if="stageMode === 'KNOCKOUT' && bestOf > 1" class="text-[10px] font-bold mt-1">
                      <span class="ml-2 font-mono">
                        <span class="text-neutral-400">BO{{ bestOf }} · 第{{ currentGame }}ROUND</span>
                        <span :class="isLeftRed ? 'text-red-400' : 'text-blue-400'">{{ seriesLeftWins }}</span>
                        <span class="text-neutral-500 mx-0.5">:</span>
                        <span :class="isLeftRed ? 'text-blue-400' : 'text-red-400'">{{ seriesRightWins }}</span>
                      </span>
                    </div>
                    <div v-if="voteProgress" class="text-[9px] text-amber-400/80 mt-1 font-bold">裁判已判 {{ voteProgress }}</div>
                    <div v-if="pendingPublish && !currentRoundGaming" class="text-[9px] text-amber-400 mt-1 font-bold">已判完，等待导播台公布结果</div>
                    <div v-else-if="seriesWinnerSide && currentRoundGaming" class="text-[9px] text-amber-400 mt-1 font-bold">
                      已分出胜负:可等导播台提前结束，也可继续判下一局
                    </div>
                  </div>
                  <div v-if="!pendingPublish || currentRoundGaming" class="grid grid-cols-[1fr_auto_1fr] gap-2 items-stretch">
                    <button
                      @click="submitKnockout('LEFT')"
                      :disabled="submitting || roundSwitchFrozen"
                      :class="sideButtonClass('LEFT')"
                    >
                      <span class="block text-[9px] mb-1" :class="sideLabelClass('LEFT')">左方胜</span>
                      <span class="break-words block max-w-[140px] mx-auto">{{ leftParticipant?.competitorName || '待定' }}</span>
                    </button>
                    <button
                      @click="submitKnockout('DRAW')"
                      :disabled="submitting || roundSwitchFrozen"
                      class="px-8 py-5 rounded-xl text-lg font-black bg-neutral-800 text-neutral-200 border-2 border-neutral-600 active:bg-neutral-700 transition-colors disabled:opacity-40"
                    >
                      平
                    </button>
                    <button
                      @click="submitKnockout('RIGHT')"
                      :disabled="submitting || roundSwitchFrozen"
                      :class="sideButtonClass('RIGHT')"
                    >
                      <span class="block text-[9px] mb-1" :class="sideLabelClass('RIGHT')">右方胜</span>
                      <span class="break-words block max-w-[140px] mx-auto">{{ rightParticipant?.competitorName || '待定' }}</span>
                    </button>
                  </div>
                  <p v-if="stageMode === 'KNOCKOUT'" class="text-[9px] text-neutral-600 mt-2 text-center">判平局将自动新增一轮加赛</p>
                  <p v-else class="text-[9px] text-neutral-600 mt-2 text-center">判平后擂主与挑战者均排到队尾，下一场与后续参赛者依次对战</p>
                </div>
              </template>

              <!-- 待开始:等待导播台开启 -->
              <div v-else-if="selectedStageMatch.status === 'PENDING'" class="text-center py-16">
                <div class="w-12 h-12 mx-auto mb-3 rounded-full bg-neutral-800 border border-neutral-700 flex items-center justify-center">
                  <span class="text-neutral-400 font-bold text-lg">⏸</span>
                </div>
                <p class="text-sm text-neutral-200 font-bold mb-1">{{ selectedStageMatch.name }} 尚未开始</p>
                <p class="text-xs text-neutral-500">等待导播台开始该场比赛后方可判罚</p>
              </div>

              <!-- 已结束:结果 -->
              <div v-else class="bg-neutral-900 rounded-xl border border-neutral-800 p-3">
                <div class="flex items-center justify-between mb-2">
                  <span class="text-xs font-bold text-neutral-200">{{ selectedStageMatch.name }}</span>
                  <span class="text-[9px] px-1.5 py-0.5 rounded bg-amber-600/20 text-amber-400">已结束</span>
                </div>
                <div class="flex flex-wrap gap-1.5">
                  <span
                    v-for="r in selectedOverview?.rounds || []"
                    :key="r.id"
                    class="px-2 py-0.5 rounded text-[9px] font-bold bg-neutral-800 text-neutral-500"
                  >
                    第{{ r.roundSequence }}轮{{ r.outcome === 'DRAW' ? '·平局' : '·已结算' }}
                  </span>
                  <!-- 海选没有对阵胜负,不展示「胜者」:名次第一只是分数最高 -->
                  <span
                    v-if="selectedOverview?.winnerName && !isAudition"
                    class="px-2 py-0.5 rounded text-[9px] font-bold bg-amber-500/10 text-amber-400"
                  >
                    胜者 {{ selectedOverview.winnerName }}
                  </span>
                </div>
              </div>
            </template>
            <!-- 无场次时等待导播台开始 -->
            <template v-else-if="isArenaMode || stageMode === 'FREE_MATCH'">
              <div class="text-center py-16">
                <div class="w-12 h-12 mx-auto mb-3 rounded-full bg-neutral-800 border border-neutral-700 flex items-center justify-center">
                  <span class="text-neutral-400 font-bold text-lg">⏸</span>
                </div>
                <p class="text-sm text-neutral-200 font-bold mb-1">{{ isArenaMode ? '当前对决已判完' : '暂无进行中的对战' }}</p>
                <p class="text-xs text-neutral-500">等待导播台开始下一场对决</p>
              </div>
            </template>
          </div>

          <!-- 非淘汰赛:无进行中场次时展示赛段总览 -->
          <div v-else-if="!matchId" class="space-y-3">
            <div class="text-center mb-2">
              <p class="text-sm font-bold text-white">{{ stageName }}</p>
              <p class="text-[10px] text-neutral-500 mt-0.5">当前赛段进行中，等待导播台开始下一场比赛</p>
            </div>
            <div v-for="m in stageOverview" :key="m.id" class="bg-neutral-900 rounded-xl border border-neutral-800 p-3">
              <div class="flex items-center justify-between mb-2">
                <span class="text-xs font-bold text-neutral-200">{{ m.name }}</span>
                <span
                  class="text-[9px] px-1.5 py-0.5 rounded"
                  :class="{
                    'bg-green-600/20 text-green-400': m.status === 'GAMING',
                    'bg-amber-600/20 text-amber-400': m.status === 'SETTLED',
                    'bg-neutral-700 text-neutral-400': m.status === 'PENDING'
                  }"
                >
                  {{ m.status === 'GAMING' ? '进行中' : m.status === 'SETTLED' ? '已结束' : '待开始' }}
                </span>
              </div>
              <div class="flex flex-wrap gap-1.5">
                <span
                  v-for="r in m.rounds"
                  :key="r.id"
                  class="px-2 py-0.5 rounded text-[9px] font-bold"
                  :class="
                    r.outcome === 'DRAW'
                      ? 'bg-neutral-800 text-neutral-400'
                      : r.status === 'GAMING'
                        ? 'bg-green-500/10 text-green-400'
                        : 'bg-neutral-800 text-neutral-500'
                  "
                >
                  第{{ r.roundSequence }}轮{{ r.outcome === 'DRAW' ? '·平局' : r.status === 'GAMING' ? '·进行中' : r.status === 'PENDING' ? '·未开始' : '·已结算' }}
                </span>
                <span v-if="m.winnerName && !isAudition" class="px-2 py-0.5 rounded text-[9px] font-bold bg-amber-500/10 text-amber-400">
                  胜者 {{ m.winnerName }}
                </span>
              </div>
            </div>
            <p v-if="stageOverview.length === 0" class="text-center text-xs text-neutral-600 py-8">当前赛段暂无场次</p>
          </div>

          <template v-else>
            <div class="text-center mb-4">
              <p class="text-[10px] text-neutral-500 mb-1">{{ matchName || '场次 #' + matchId }}</p>
              <p class="text-[9px] text-neutral-600">
                {{ matchMode }} / Round {{ roundSeq }}
                <span v-if="!isPerCompetitor && roundSeq > 1" class="text-amber-400 font-bold">· 平局加赛轮</span>
              </p>
              <!-- 海选:本场(本圈/加赛)晋级几人 + 本赛段共晋级几人 -->
              <p v-if="isAudition && advanceCount > 0" class="text-[10px] mt-1">
                <span class="text-amber-400 font-bold">
                  {{ tiebreakerRound ? `${tiebreakerRound}晋级 ${advanceCount} 人` : `本圈晋级 ${advanceCount} 人` }}
                </span>
                <span v-if="stageAdvanceCount > 0" class="text-neutral-500"> · 本赛段共晋级 {{ stageAdvanceCount }} 人</span>
              </p>
            </div>

            <div v-if="participants.length === 0" class="text-center py-8">
              <p class="text-xs text-neutral-600">当前场次暂无参赛方信息，等待对阵生成/开赛后自动出现</p>
            </div>

            <div v-if="isPerCompetitor" class="space-y-4">
              <!-- 顶部横向选手列表 -->
              <div ref="chipStripRef" class="no-scrollbar flex gap-2 overflow-x-auto pt-3 pb-2 pl-[calc(50%-40px)] pr-[calc(50%-40px)]">
                <button
                  v-for="p in participants"
                  :key="p.competitorId"
                  :ref="setChipRef(p.competitorId)"
                  @click="switchParticipant(p)"
                  class="flex-none min-w-[80px] px-3 py-2 rounded-xl border-2 transition-all text-left"
                  :class="
                    keypadTarget?.competitorId === p.competitorId
                      ? 'border-amber-400 bg-amber-500 text-neutral-900 scale-105 shadow-lg shadow-amber-500/30'
                      : 'border-neutral-800 bg-neutral-900'
                  "
                >
                  <div
                    class="text-lg font-black leading-none"
                    :class="keypadTarget?.competitorId === p.competitorId ? 'text-neutral-800' : 'text-neutral-300'"
                  >
                    #{{ p.seedRank ?? p.number ?? p.displaySlotIndex }}
                  </div>
                  <div
                    class="text-xs font-bold truncate max-w-[88px]"
                    :class="keypadTarget?.competitorId === p.competitorId ? 'text-neutral-900' : 'text-neutral-200'"
                  >
                    {{ p.competitorName }}
                  </div>
                  <div
                    class="text-sm font-black font-mono mt-0.5"
                    :class="
                      keypadTarget?.competitorId === p.competitorId
                        ? 'text-neutral-900'
                        : myScored(p.competitorId!)
                          ? 'text-amber-400'
                          : 'text-neutral-600'
                    "
                  >
                    {{
                      myScored(p.competitorId!)
                        ? myTotal(p.competitorId!).toFixed(2)
                        : keypadTarget?.competitorId === p.competitorId
                          ? '当前'
                          : '未评'
                    }}
                  </div>
                </button>
              </div>

              <!-- 中部打分器 -->
              <div class="bg-neutral-900 rounded-xl border border-neutral-800 p-4">
                <div class="flex items-center justify-between mb-3">
                  <div class="min-w-0">
                    <div class="text-[10px] text-neutral-500">正在为以下选手评分</div>
                    <div class="text-base font-bold text-white truncate">{{ keypadTarget?.competitorName || '选择选手' }}</div>
                  </div>
                  <div v-if="!isRanking" class="text-right">
                    <div class="text-[10px] text-neutral-600">我的评分</div>
                    <div class="text-2xl font-black font-mono text-amber-400 tabular-nums">
                      {{ keypadValue === '' ? '—' : keypadValue }}<span class="text-sm font-normal text-neutral-500"> / {{ keypadMax }}</span>
                    </div>
                  </div>
                </div>

                <!-- 排名赛:多维度打分(逐选手) -->
                <template v-if="isRanking">
                  <div v-for="dim in dimensions" :key="dim.key" class="flex items-center justify-between gap-3 mb-2">
                    <div class="min-w-[72px]">
                      <div class="text-xs font-bold text-neutral-300">{{ dim.name || dim.key }}</div>
                      <div class="text-[9px] text-neutral-600">满分 {{ dimMaxScore(dim.key) }}</div>
                      <div v-if="scoringAggregateRule === 'WEIGHTED'" class="text-[9px] text-amber-500/80">
                        权重 {{ Number(dim.weight) || 0 }}%
                      </div>
                    </div>
                    <div class="flex items-center gap-2">
                      <button
                        @click="adjustDim(keypadTarget?.competitorId!, dim.key, -1)"
                        :disabled="keypadSubmitting || !keypadTarget"
                        class="w-10 h-10 rounded-lg bg-neutral-800 border border-neutral-700 text-neutral-400 active:bg-red-900/30 active:scale-90 transition-transform disabled:opacity-30"
                      >
                        <Minus class="w-4 h-4 mx-auto" />
                      </button>
                      <input
                        type="text"
                        inputmode="decimal"
                        enterkeyhint="done"
                        autocomplete="off"
                        pattern="[0-9]*[.]?[0-9]{0,2}"
                        aria-label="维度分数"
                        :disabled="keypadSubmitting"
                        :value="keypadTarget?.competitorId != null ? getDimScore(keypadTarget.competitorId, dim.key) : 0"
                        @focus="selectScoreValue"
                        @input="keypadTarget?.competitorId != null && onDimInput(keypadTarget.competitorId, dim.key, $event)"
                        @blur="keypadTarget?.competitorId != null && onDimBlur(keypadTarget.competitorId, dim.key, $event)"
                        @keydown.enter.prevent="finishScoreInput"
                        class="score-number-input w-20 h-10 bg-black text-center text-xl font-black font-mono text-amber-400 rounded-lg border border-neutral-700 focus:border-amber-500 outline-none tabular-nums"
                      />
                      <button
                        @click="adjustDim(keypadTarget?.competitorId!, dim.key, 1)"
                        :disabled="keypadSubmitting || !keypadTarget"
                        class="w-10 h-10 rounded-lg bg-neutral-800 border border-neutral-700 text-neutral-400 active:bg-green-900/30 active:scale-90 transition-transform disabled:opacity-30"
                      >
                        <Plus class="w-4 h-4 mx-auto" />
                      </button>
                    </div>
                  </div>
                  <p v-if="keypadTarget?.competitorId != null && myScored(keypadTarget.competitorId)" class="text-[9px] text-neutral-500 text-center">
                    {{ myTotalLabel }} {{ myTotal(keypadTarget.competitorId).toFixed(2) }}
                  </p>
                  <div class="grid grid-cols-2 gap-2 mt-3">
                    <button
                      @click="clearRankTarget"
                      :disabled="keypadSubmitting"
                      class="py-3 rounded-xl text-xs font-bold bg-neutral-800 text-neutral-400 border border-neutral-700 active:bg-neutral-700 transition-colors"
                    >
                      清空
                    </button>
                    <button
                      @click="confirmRankTarget()"
                      :disabled="keypadSubmitting || !keypadTarget"
                      class="py-3 rounded-xl text-xs font-bold bg-amber-600 hover:bg-amber-500 text-neutral-900 transition-colors disabled:opacity-40"
                    >
                      {{ keypadSubmitting ? '提交中...' : '提交并下一个' }}
                    </button>
                  </div>
                </template>

                <!-- 海选:单维度软键盘 -->
                <template v-else>
                  <input
                    ref="scoreInputRef"
                    type="text"
                    :readonly="blockSoftKeyboard"
                    :inputmode="blockSoftKeyboard ? 'none' : 'decimal'"
                    :value="keypadValue"
                    placeholder="0"
                    class="no-caret w-full h-11 bg-black text-center text-2xl font-black font-mono text-amber-400 rounded-lg border border-neutral-700 focus:border-amber-500 outline-none tabular-nums"
                    @input="onKeypadInput"
                    @keydown.enter.prevent="confirmKeypad"
                  />
                  <!-- <p class="text-[9px] text-neutral-600 -mt-1 mb-2 text-center">支持键盘直接输入，回车提交并跳下一位</p> -->
                  <div class="grid grid-cols-3 gap-1.5 mt-2">
                    <button
                      v-for="k in keypadKeys"
                      :key="k"
                      @click="pressKey(k)"
                      class="py-2.5 rounded-xl text-lg font-bold bg-neutral-800 border border-neutral-700 text-neutral-200 active:bg-neutral-700 transition-colors"
                      :class="k === '⌫' ? 'text-neutral-400' : ''"
                    >
                      {{ k }}
                    </button>
                  </div>

                  <div class="grid grid-cols-2 gap-2 mt-2">
                    <button
                      @click="clearKeypad"
                      class="py-3 rounded-xl text-xs font-bold bg-neutral-800 text-neutral-400 border border-neutral-700 active:bg-neutral-700 transition-colors"
                    >
                      清空
                    </button>
                    <button
                      @click="confirmKeypad"
                      :disabled="keypadSubmitting || !keypadTarget"
                      class="py-3 rounded-xl text-xs font-bold bg-amber-600 hover:bg-amber-500 text-neutral-900 transition-colors disabled:opacity-40"
                    >
                      {{ keypadSubmitting ? '提交中...' : '提交并下一个' }}
                    </button>
                  </div>
                  <p v-if="auditionAllScored" class="text-[9px] font-bold text-amber-400/90 mt-1 text-center">
                    本场选手已全部评完，等待导播台/管理端结束赛段后进入下一轮
                  </p>
                  <!-- 0 分是合法分(缺席/弃权):明确写出来,免得裁判以为 0 分不能打 -->
                  <p v-if="keypadValue !== '' && Number(keypadValue) === 0" class="text-[9px] text-neutral-500 mt-1 text-center">
                    0 分按缺席/弃权处理，不参与晋级
                  </p>
                </template>
              </div>
            </div>

            <div v-else-if="isKnockoutJudging" class="space-y-4">
              <!-- 轮次历史:平局加赛产生的历史轮判罚 -->
              <div class="flex gap-2 overflow-x-auto no-scrollbar pt-1 pb-2">
                <div
                  v-for="r in rounds"
                  :key="r.id"
                  class="flex-none px-3 py-1.5 rounded-lg border text-[10px] font-bold"
                  :class="
                    r.id === currentRoundId
                      ? 'border-amber-500/50 bg-amber-500/10 text-amber-400'
                      : r.outcome === 'DRAW'
                        ? 'border-neutral-700 bg-neutral-800/60 text-neutral-400'
                        : 'border-neutral-800 bg-neutral-900 text-neutral-500'
                  "
                >
                  第{{ r.roundSequence }}轮 · {{ roundChipText(r) }}
                </div>
              </div>

              <!-- 三按钮判罚:左 / 平 / 右(红蓝按赛事配置上色) -->
              <div class="bg-neutral-900 rounded-xl border border-neutral-800 p-4">
                <div class="text-center mb-3">
                  <div class="text-[10px] text-neutral-500">本场判罚</div>
                  <div class="text-[9px] text-neutral-600 mt-0.5">第 {{ roundSeq }} 轮：选择左方胜 / 平局 / 右方胜</div>
                  <div v-if="voteProgress" class="text-[9px] text-amber-400/80 mt-1 font-bold">裁判已判 {{ voteProgress }}</div>
                </div>
                <div v-if="!pendingPublish || currentRoundGaming" class="grid grid-cols-[1fr_auto_1fr] gap-2 items-stretch">
                  <button
                    @click="submitKnockout('LEFT')"
                    :disabled="submitting || roundSwitchFrozen"
                    :class="sideButtonClass('LEFT')"
                  >
                    <span class="block text-[9px] mb-1" :class="sideLabelClass('LEFT')">左方胜</span>
                    <span class="break-words block max-w-[140px] mx-auto">{{ leftParticipant?.competitorName || '待定' }}</span>
                  </button>
                  <button
                    @click="submitKnockout('DRAW')"
                    :disabled="submitting || roundSwitchFrozen"
                    class="px-8 py-5 rounded-xl text-lg font-black bg-neutral-800 text-neutral-200 border-2 border-neutral-600 active:bg-neutral-700 transition-colors disabled:opacity-40"
                  >
                    平
                  </button>
                  <button
                    @click="submitKnockout('RIGHT')"
                    :disabled="submitting || roundSwitchFrozen"
                    :class="sideButtonClass('RIGHT')"
                  >
                    <span class="block text-[9px] mb-1" :class="sideLabelClass('RIGHT')">右方胜</span>
                    <span class="break-words block max-w-[140px] mx-auto">{{ rightParticipant?.competitorName || '待定' }}</span>
                  </button>
                </div>
                <p class="text-[9px] text-neutral-600 mt-2 text-center">判平局将自动新增一轮加赛</p>
              </div>
            </div>

            <div v-else class="space-y-4">
              <div v-for="p in participants" :key="p.competitorId" class="bg-neutral-900 rounded-xl border border-neutral-800 overflow-hidden">
                <div class="px-4 py-3 flex items-center justify-between border-b border-neutral-800">
                  <h3 class="text-sm font-bold text-white">{{ p.competitorName }}</h3>
                  <div class="flex items-center gap-2">
                    <span v-if="p.rankInMatch" class="text-[9px] font-mono text-amber-400">#{{ p.rankInMatch }}</span>
                    <span class="text-sm font-bold font-mono text-neutral-300">#{{ p.seedRank ?? p.number ?? p.displaySlotIndex }}</span>
                  </div>
                </div>

                <!-- STANDARD: 胜平负 -->
                <div v-if="isStandard" class="p-4">
                  <div class="grid grid-cols-3 gap-3">
                    <button
                      v-for="opt in outcomeOptions"
                      :key="opt.value"
                      @click="selectOutcome(p.competitorId!, opt.value)"
                      class="py-4 rounded-xl border-2 text-sm font-bold transition-all"
                      :class="
                        outcomes[p.competitorId!] === opt.value
                          ? opt.className + ' border-current'
                          : 'bg-neutral-800 border-neutral-700 text-neutral-400'
                      "
                    >
                      {{ opt.label }}
                    </button>
                  </div>
                  <p class="text-[9px] text-neutral-600 mt-3 text-center">选择该选手本场判定结果</p>
                </div>

                <!-- RANKING: 多维度打分 -->
                <div v-else-if="isRanking" class="p-4 space-y-4">
                  <div v-for="dim in dimensions" :key="dim.key" class="flex items-center justify-between gap-3">
                    <div class="min-w-[72px]">
                      <div class="text-xs font-bold text-neutral-300">{{ dim.name || dim.key }}</div>
                      <div class="text-[9px] text-neutral-600">满分 {{ dimMaxScore(dim.key) }}</div>
                      <div v-if="scoringAggregateRule === 'WEIGHTED'" class="text-[9px] text-amber-500/80">
                        权重 {{ Number(dim.weight) || 0 }}%
                      </div>
                    </div>
                    <div class="flex items-center gap-2">
                      <button
                        @click="adjustDim(p.competitorId!, dim.key, -1)"
                        class="w-10 h-10 rounded-lg bg-neutral-800 border border-neutral-700 text-neutral-400 active:bg-red-900/30 active:scale-90 transition-transform"
                      >
                        <Minus class="w-4 h-4 mx-auto" />
                      </button>
                      <input
                        type="text"
                        inputmode="decimal"
                        enterkeyhint="done"
                        autocomplete="off"
                        pattern="[0-9]*[.]?[0-9]{0,2}"
                        aria-label="维度分数"
                        :value="getDimScore(p.competitorId!, dim.key)"
                        @focus="selectScoreValue"
                        @input="onDimInput(p.competitorId!, dim.key, $event)"
                        @blur="onDimBlur(p.competitorId!, dim.key, $event)"
                        @keydown.enter.prevent="finishScoreInput"
                        class="score-number-input w-20 h-10 bg-black text-center text-xl font-black font-mono text-amber-400 rounded-lg border border-neutral-700 focus:border-amber-500 outline-none tabular-nums"
                      />
                      <button
                        @click="adjustDim(p.competitorId!, dim.key, 1)"
                        class="w-10 h-10 rounded-lg bg-neutral-800 border border-neutral-700 text-neutral-400 active:bg-green-900/30 active:scale-90 transition-transform"
                      >
                        <Plus class="w-4 h-4 mx-auto" />
                      </button>
                    </div>
                  </div>
                  <p v-if="myScored(p.competitorId!)" class="text-[9px] text-neutral-500 text-center">
                    {{ myTotalLabel }} {{ myTotal(p.competitorId!).toFixed(2) }} · 当前累计 {{ p.currentScore == null ? 0 : Number(p.currentScore).toFixed(2) }}
                  </p>
                </div>

                <!-- VOTING(非海选): 单分加减 -->
                <div v-else class="p-4">
                  <div class="flex items-center justify-center gap-3">
                    <button
                      @click="adjustDim(p.competitorId!, 'MAIN', -1)"
                      class="w-12 h-12 rounded-xl bg-neutral-800 border border-neutral-700 text-neutral-400 flex items-center justify-center active:scale-90 transition-transform active:bg-red-900/30"
                    >
                      <Minus class="w-5 h-5" />
                    </button>

                    <div class="text-center min-w-[80px]">
                      <div class="text-4xl font-black font-mono text-amber-400 tabular-nums leading-none">
                        {{ getDimScore(p.competitorId!, 'MAIN') }}
                      </div>
                      <div class="text-[9px] text-neutral-600 mt-1">我的打分</div>
                      <div v-if="p.currentScore > 0" class="text-[9px] text-neutral-500 mt-0.5">当前累计: {{ p.currentScore }}</div>
                    </div>

                    <button
                      @click="adjustDim(p.competitorId!, 'MAIN', 1)"
                      class="w-12 h-12 rounded-xl bg-neutral-800 border border-neutral-700 text-neutral-400 flex items-center justify-center active:scale-90 transition-transform active:bg-green-900/30"
                    >
                      <Plus class="w-5 h-5" />
                    </button>
                  </div>

                  <div class="flex justify-center gap-3 mt-3">
                    <button
                      v-for="quick in [1, 5, 10]"
                      :key="quick"
                      @click="adjustDim(p.competitorId!, 'MAIN', quick)"
                      class="px-3 py-1 text-[10px] font-bold rounded-lg transition-colors bg-neutral-800 text-neutral-400 border border-neutral-700 active:bg-amber-500/20 active:text-amber-400 active:border-amber-500/30"
                    >
                      +{{ quick }}
                    </button>
                  </div>
                </div>
              </div>
            </div>

            <!-- 逐选手赛制(海选/排名赛)一律用上方的「提交并下一个」逐人提交,不再出现整批提交按钮 -->
            <div v-if="!isPerCompetitor && participants.length > 0" class="mt-6 px-1">
              <button
                @click="handleSubmit"
                :disabled="submitting || !hasChanges"
                class="w-full py-3.5 bg-amber-600 hover:bg-amber-500 text-neutral-900 font-bold rounded-xl transition-colors disabled:opacity-40 disabled:cursor-not-allowed text-sm"
              >
                {{ submitting ? '提交中...' : '提交判罚结果' }}
              </button>
              <p v-if="submitted" class="text-center text-xs text-green-400 mt-2">判罚已提交</p>
            </div>
          </template>
        </div>
      </div>
    </template>
  </div>
</template>

<script setup lang="ts">
import { ref, computed, nextTick, watch, onMounted, onUnmounted } from 'vue';
import { useRoute } from 'vue-router';
import { Plus, Minus } from 'lucide-vue-next';
import { ElMessage } from 'element-plus';
import NoSleep from 'nosleep.js';
import logo from '@/assets/logo/logo.png';
import { setRefereeAuthKey, getRefereeMyMatch, submitRefereeScore, getRefereeMatchScores } from '@/api/game/referee/scoring';
import { getTournament } from '@/api/game/screen';
import { subscribeChannel } from '@/utils/sseChannel';
import type { SseStatus } from '@/utils/sseChannel';
import SseLiveBadge from '@/components/SseLiveBadge/index.vue';
import { payloadOf } from '@/utils/apiEnvelope';
import { sanitizeScoreInput } from '@/utils/scoreInput';
import {
  parseTournamentColorConfig,
  isMatchMirrored,
  DEFAULT_TOURNAMENT_COLOR_CONFIG,
  TournamentColorConfig
} from '@/utils/tournamentColorConfig';

const noSleep = new NoSleep();
const route = useRoute();

/** 裁判页保持屏幕常亮:NoSleep 必须在用户手势后启用。 */
let noSleepEnabling = false;
let noSleepWarned = false;
const noSleepGestureEvents: Array<'pointerdown' | 'keydown'> = ['pointerdown', 'keydown'];

const removeNoSleepGestureListeners = () => {
  noSleepGestureEvents.forEach((eventName) =>
    document.removeEventListener(eventName, handleNoSleepGesture, true)
  );
};

const tryEnableNoSleep = async () => {
  if (noSleep.isEnabled || noSleepEnabling) return;
  noSleepEnabling = true;
  try {
    await noSleep.enable();
    removeNoSleepGestureListeners();
  } catch (e) {
    if (!noSleepWarned) {
      noSleepWarned = true;
      console.warn('屏幕常亮启用失败，将在下次页面交互时重试', e);
    }
  } finally {
    noSleepEnabling = false;
  }
};

function handleNoSleepGesture() {
  void tryEnableNoSleep();
}

const handleNoSleepVisibility = () => {
  if (document.visibilityState === 'visible') {
    void tryEnableNoSleep();
  }
};

const setupNoSleep = () => {
  noSleepGestureEvents.forEach((eventName) =>
    document.addEventListener(eventName, handleNoSleepGesture, true)
  );
  document.addEventListener('visibilitychange', handleNoSleepVisibility);
};

const stopNoSleep = () => {
  removeNoSleepGestureListeners();
  document.removeEventListener('visibilitychange', handleNoSleepVisibility);
  noSleep.disable();
};

/** 兼容旧场次名 R{轮次}-M{场次},统一展示为 第{场次}场 */
const fmtMatchName = (name?: string) => {
  const m = /^R(\d+)-M(\d+)$/.exec(name || '');
  return m ? `第${m[2]}场` : name || '';
};

const loading = ref(true);
const error = ref('');
/** 右上角连接标识状态:由统一 SSE 客户端按"最近 20s 是否有心跳"推导 */
const sseStatus = ref<SseStatus>('connecting');
const tournamentId = ref<number | string | null>(null);
/** 赛事级展示配置(当前场次朝向 + 红蓝位置) */
const colorConfig = ref<TournamentColorConfig>({ ...DEFAULT_TOURNAMENT_COLOR_CONFIG });
let colorLoadedFor = '';
/** 展示配置缓存 TTL:改赛事配置后,裁判端不必刷新,几秒内自动跟上 */
const COLOR_CONFIG_TTL_MS = 5000;
let colorLoadedAt = 0;
const loadColorConfig = async () => {
  const tid = tournamentId.value;
  if (tid == null) return;
  if (colorLoadedFor === String(tid) && Date.now() - colorLoadedAt < COLOR_CONFIG_TTL_MS) return;
  colorLoadedFor = String(tid);
  colorLoadedAt = Date.now();
  try {
    // 大屏公开接口取主题配置(裁判端没有管理员 JWT,不能走 /game/tournament/{id})
    const tr: any = await getTournament(tid);
    colorConfig.value = parseTournamentColorConfig(payloadOf<any>(tr)?.themeConfig);
  } catch (e) {
    colorConfig.value = { ...DEFAULT_TOURNAMENT_COLOR_CONFIG };
  }
};
/** 当前场次朝向:上右下左=左右互换(与赛事高级配置一致;不改 match 生成) */
const mirrored = computed(() => isMatchMirrored(colorConfig.value));
/** 左/右哪边是红色(赛事级红蓝位置,与导播台/大屏同一口径) */
const isLeftRed = computed(() => colorConfig.value.matchColorOrder !== 'BLUE_LEFT');
/** 判定按钮配色:按「显示后的左右」上色,与朝向配置配合 */
const sideButtonClass = (side: 'LEFT' | 'RIGHT') => {
  const red = side === 'LEFT' ? isLeftRed.value : !isLeftRed.value;
  return red
    ? 'py-5 rounded-xl text-sm font-bold bg-red-600/15 text-red-400 border border-red-600/30 active:bg-red-600/30 transition-colors disabled:opacity-40'
    : 'py-5 rounded-xl text-sm font-bold bg-blue-600/15 text-blue-400 border border-blue-600/30 active:bg-blue-600/30 transition-colors disabled:opacity-40';
};
const sideLabelClass = (side: 'LEFT' | 'RIGHT') => {
  const red = side === 'LEFT' ? isLeftRed.value : !isLeftRed.value;
  return red ? 'text-red-500/70' : 'text-blue-500/70';
};
const submitting = ref(false);
const submitted = ref(false);

const refereeName = ref('');
const stageId = ref<number | null>(null);
const stageName = ref('');
const stageMode = ref('');
const scoreType = ref('');
/** 维度间汇总规则:排名赛裁判端“我的总分”与后端结算使用同一口径 */
const scoringAggregateRule = ref('SUM');
const scoringTrimRatio = ref(0.1);
const matchId = ref<number | null>(null);
const matchName = ref('');
const matchMode = ref('');
const roundSeq = ref(0);
/** 淘汰赛 BO 局分(BO3/BO5):总局数/先赢局数/第几局/左右已赢局数 */
const bestOf = ref(1);
const requiredWins = ref(1);
const currentGame = ref(1);
const seriesLeftWins = ref(0);
const seriesRightWins = ref(0);
const seriesWinnerSide = ref<string | null>(null);
const currentRoundGaming = ref(false);

interface Dimension {
  key: string;
  name?: string;
  weight?: number;
  maxScore?: number;
}

interface MatchInfo {
  id: number;
  name: string;
  status: string;
  matchMode: string;
}

interface StageInfo {
  id: number;
  name: string;
  stageMode: string;
  status: string;
}

interface RoundInfo {
  id: number;
  roundSequence: number;
  status: string;
  outcome?: string;
}

interface Participant {
  competitorId: number | null;
  competitorName: string;
  /** 参赛号码(抽签号) */
  number?: string | number | null;
  /** 本赛段种子位；逐选手赛制排序依据 */
  seedRank?: number | null;
  displaySlotIndex: number;
  currentScore: number;
  myScore?: number;
  rankInMatch?: number;
}

interface MyScore {
  competitorId: number;
  dimension: string;
  score: number;
}

const dimensions = ref<Dimension[]>([]);
const stages = ref<StageInfo[]>([]);
const matches = ref<MatchInfo[]>([]);
const stageMatches = ref<MatchInfo[]>([]);
const stageOverview = ref<any[]>([]);
const voteProgress = ref('');
const publishMode = ref('AUTO');
/** 海选晋级人数:本场(本圈/加赛)晋级几人、本赛段共晋级几人 */
const advanceCount = ref(0);
const stageAdvanceCount = ref(0);
/** 加赛轮次名(二海/三海…);非加赛场次为空 */
const tiebreakerRound = ref('');
const pendingPublish = ref(false);
const rounds = ref<RoundInfo[]>([]);
const currentRoundId = ref<number | null>(null);
/** 自动进入下一局后短暂冻结判罚按钮,手动切局不会触发。 */
const roundSwitchFreezeUntil = ref(0);
const roundSwitchClock = ref(Date.now());
let roundSwitchFreezeTimer: ReturnType<typeof setInterval> | null = null;
let pendingAutoRoundFreeze = false;
const roundSwitchFreezeRemaining = computed(() =>
  Math.max(0, Math.ceil((roundSwitchFreezeUntil.value - roundSwitchClock.value) / 1000))
);
const roundSwitchFrozen = computed(() => roundSwitchFreezeRemaining.value > 0);
const roundChipText = (r: RoundInfo) => {
  if (r.id === currentRoundId.value) return '当前';
  if (r.outcome === 'DRAW') return '平局';
  if (r.status === 'PENDING') return '未开始';
  if (r.status === 'GAMING') return '进行中';
  return '已结算';
};
const participants = ref<Participant[]>([]);

// 本裁判已提交的明细(仅用于回显自己的分,绝不用其他裁判的累计分当自己的)
const myScores = ref<MyScore[]>([]);
// 编辑态:competitorId -> dimension -> score
const edits = ref<Record<string, Record<string, number>>>({});
// 编辑态:competitorId -> WIN/LOSS/DRAW
const outcomes = ref<Record<string, string>>({});
const touched = ref<Set<string>>(new Set());

const isStandard = computed(() => matchMode.value === 'STANDARD' || scoreType.value === 'WIN_LOSS_DRAW');
const isRanking = computed(() => scoreType.value === 'MULTI_DIM' || dimensions.value.length > 0);
const isAudition = computed(() => stageMode.value === 'AUDITION');
/** 逐选手轮次:海选/排名赛,顶部选手卡片逐个评分 */
const isPerCompetitor = computed(() => isAudition.value || stageMode.value === 'RANK');
const isArenaMode = computed(() => stageMode.value === 'ARENA');
/** 导播台判定模式:本赛段由 MC 直接判胜负/平局,裁判端不显示判罚界面 */
const isDirectorMode = computed(() => publishMode.value === 'DIRECTOR');
/** 淘汰赛判罚视图:STANDARD 且恰好两名参赛方(左/右) */
const isKnockoutJudging = computed(() => {
  return isStandard.value && !isPerCompetitor.value && participants.value.length === 2;
});
const isBattleMode = computed(() => (stageMode.value === 'KNOCKOUT' || stageMode.value === 'FREE_MATCH') && isStandard.value);
const sortedParticipants = computed(() => {
  const list = participants.value.slice().sort((a, b) => (a.displaySlotIndex || 0) - (b.displaySlotIndex || 0));
  // 上右下左:交换左右两名选手的展示位置(判定按钮/提交结果都跟着走,按人而不是按边)
  return mirrored.value ? list.reverse() : list;
});
const leftParticipant = computed(() => sortedParticipants.value[0] || null);
const rightParticipant = computed(() => sortedParticipants.value[1] || null);

// 顶部 match 列表选中态:进行中场次自动选中;无进行中时自动跳到下一场(待开始,不可判罚)
const selectedMatchId = ref<number | string | null>(null);
const selectedStageMatch = computed(() => stageMatches.value.find((m) => m.id === selectedMatchId.value) || null);
const selectedOverview = computed(() => stageOverview.value.find((m) => m.id === selectedMatchId.value) || null);

const modeLabel = computed(() => {
  if (isArenaMode.value) return '擂台判罚';
  if (stageMode.value === 'FREE_MATCH') return '自由对抗判罚';
  if (isStandard.value) return '胜平负判定';
  if (isRanking.value) return '多维度打分';
  return '总分打分';
});

const outcomeOptions = [
  { value: 'WIN', label: '胜', className: 'bg-green-600/15 text-green-400' },
  { value: 'DRAW', label: '平', className: 'bg-neutral-600/20 text-neutral-300' },
  { value: 'LOSS', label: '负', className: 'bg-red-600/15 text-red-400' }
];

const hasChanges = computed(() => touched.value.size > 0);

// --- 海选软键盘评分器 ---
const keypadKeys = ['1', '2', '3', '4', '5', '6', '7', '8', '9', '.', '0', '⌫'];
const keypadTarget = ref<Participant | null>(null);
const keypadValue = ref('');
const keypadSubmitting = ref(false);
/** 海选分数输入框:选中选手后自动聚焦,支持物理键盘直接输入 */
const scoreInputRef = ref<HTMLInputElement | null>(null);
/**
 * 触屏设备标记:裁判端主要在手机上使用,页面自带软键盘/加减按钮打分。
 * 若让原生输入框获得焦点,系统会弹出手机键盘遮挡打分界面,因此触屏设备给海选分数输入框
 * 加 readonly + inputmode="none",只接受页面内键盘/按钮的输入;
 * 桌面端不限制,仍可用物理键盘直接输入(见 keyboard 事件处理)。
 */
const blockSoftKeyboard = ref(
  typeof window !== 'undefined' && typeof window.matchMedia === 'function' && window.matchMedia('(hover: none), (pointer: coarse)').matches
);
/** 海选满分:来自后端 my-match 的 maxScore,按赛段配置切换 10分制/100分制 */
const auditionMaxScore = ref(10);
const keypadMax = computed(() => Math.max(1, Number(auditionMaxScore.value) || 10));
/** 小数位数:10 分制与 100 分制都支持两位小数 */
const keypadDecimals = computed(() => 2);

/** 点击排名赛分数后全选当前值,方便直接输入覆盖 */
const selectScoreValue = (event: FocusEvent) => {
  const el = event.target as HTMLInputElement | null;
  if (!el) return;
  nextTick(() => el.select());
};

/** 手机数字键盘点“完成”时收起键盘 */
const finishScoreInput = (event: KeyboardEvent) => {
  (event.target as HTMLInputElement | null)?.blur();
};

/** 选手卡片 DOM 引用(用于选中时自动居中滚动) */
const chipEls = new Map<number, HTMLElement>();
/** 顶部横向选手列表的滚动容器 */
const chipStripRef = ref<HTMLElement | null>(null);
const setChipRef = (cid: number | null) => (el: unknown) => {
  if (cid == null) return;
  if (el) {
    chipEls.set(cid, el as HTMLElement);
  } else {
    chipEls.delete(cid);
  }
};

/**
 * 把某位选手的卡片滚到横向列表的正中。
 *
 * <p>这里按容器几何显式计算,不用 {@code scrollIntoView({inline:'center'})}:
 * 后者会把整条祖先滚动链一起滚,再叠加容器左右各 50% 的内边距(为了让首尾卡片也能居中),
 * 在移动端(微信/Safari)常常只把目标滚到"刚好露出",「提交并下一个」之后下一位并不在屏幕中央。</p>
 */
const centerChip = (cid?: number | null) => {
  if (cid == null) return;
  const strip = chipStripRef.value;
  const el = chipEls.get(cid);
  if (!strip || !el) return;
  const stripRect = strip.getBoundingClientRect();
  const elRect = el.getBoundingClientRect();
  // 目标卡片中心与可视区中心的差值 = 还需要向右滚动的距离
  const delta = elRect.left + elRect.width / 2 - (stripRect.left + stripRect.width / 2);
  const max = Math.max(0, strip.scrollWidth - strip.clientWidth);
  strip.scrollTo({ left: Math.max(0, Math.min(strip.scrollLeft + delta, max)), behavior: 'smooth' });
};

// 当前选手一变化就把他的卡片滚到正中:提交并下一个 / 加载后自动选中 / 选人跳转都覆盖
watch(
  () => keypadTarget.value?.competitorId ?? null,
  (cid) => {
    if (cid == null) return;
    nextTick(() => centerChip(cid));
  }
);

const selectParticipant = (p: Participant) => {
  const sameTarget = keypadTarget.value?.competitorId === p.competitorId;
  keypadTarget.value = p;
  // 已打过分(含 0 分)就把分数回填到输入框,没打过才留空:否则 0 分选手的输入框
  // 每次都显示空白,裁判无法确认自己那 0 分到底提交上没有
  keypadValue.value = p.competitorId != null && myScored(p.competitorId) ? String(myTotal(p.competitorId)) : '';
  // 自动横向滚动,让当前选手卡片居中
  if (p.competitorId != null) {
    nextTick(() => {
      // 再次点同一张卡时 watch 不会触发,这里补一次居中
      if (sameTarget) centerChip(p.competitorId as number);
      // 聚焦分数输入框:桌面端可直接用物理键盘输入,触屏端为 readonly 不会弹出系统键盘
      // (仍可聚焦以便物理键盘输入);已有分数时全选便于覆盖
      scoreInputRef.value?.focus();
      scoreInputRef.value?.select();
    });
  }
};

/**
 * 自动选中下一位:优先 after 之后第一个未评选手,全部已评时停在当前/第一个。
 * 「已评」看有没有分数记录(0 分也算),不能看总分是否大于 0。
 */
const autoSelectNext = (after?: Participant | null) => {
  const list = participants.value;
  if (list.length === 0) {
    keypadTarget.value = null;
    keypadValue.value = '';
    return;
  }
  const startIdx = after ? list.findIndex((p) => p.competitorId === after.competitorId) : -1;
  for (let i = startIdx + 1; i < list.length; i++) {
    const p = list[i];
    if (p.competitorId != null && !myScored(p.competitorId)) {
      selectParticipant(p);
      return;
    }
  }
  for (let i = 0; i <= startIdx; i++) {
    const p = list[i];
    if (p.competitorId != null && !myScored(p.competitorId)) {
      selectParticipant(p);
      return;
    }
  }
  // 全部已评:停在当前选手。这里必须直接返回、不能再走 selectParticipant——
  // selectParticipant 会无条件 focus() + select() 分数框,判完最后一个人时那个刚提交的分数
  // 会被整块"自动选中"(触屏上还会弹选择手柄),看起来像还等着再提交一次。
  // 要改分自己点选手卡片即可(那条路径仍然 focus + 全选,方便直接覆盖)。
  if (after && list.some((p) => p.competitorId === after.competitorId)) {
    return;
  }
  // 页面刚加载/上下文切换(没有"刚刚评完的人"):选中第一位,保证界面不停在未选中态
  selectParticipant(list[0]);
};

const pressKey = (k: string) => {
  if (k === '⌫') {
    keypadValue.value = keypadValue.value.slice(0, -1);
    return;
  }
  if (k === '.') {
    if (keypadValue.value.includes('.')) return;
    keypadValue.value = keypadValue.value === '' ? '0.' : keypadValue.value + '.';
    return;
  }
  // 10 分制与 100 分制都最多两位小数
  if (keypadValue.value.includes('.')) {
    const dec = keypadValue.value.split('.')[1] || '';
    if (dec.length >= keypadDecimals.value) return;
  }
  const next = keypadValue.value === '0' ? k : keypadValue.value + k;
  if (Number(next) > keypadMax.value) return;
  keypadValue.value = next;
};

const clearKeypad = () => {
  keypadValue.value = '';
};

/**
 * 海选键盘直接输入:仅允许数字与一个小数点,小数位按满分切换,
 * 并且**超过满分的那一次输入整条不接受**(回退到上一次有效值)。
 *
 * <p>与软键盘 {@link pressKey} 口径一致(超限不追加),不再把超限值留在框里等提交时才拦;
 * 选择"整条不接受"而不是"截断成满分",是为了保留裁判的输入意图——
 * 在 10 分制里敲 15 时框里仍是 1,接着敲 .5 就是 1.5,不会被吃成 10。</p>
 */
const onKeypadInput = (e: Event) => {
  const el = e.target as HTMLInputElement;
  let v = el.value.replace(/[^0-9.]/g, '');
  const dotIdx = v.indexOf('.');
  if (dotIdx >= 0) {
    v = v.slice(0, dotIdx + 1) + v.slice(dotIdx + 1).replace(/\./g, '');
  }
  const [intRaw, decPart] = v.split('.');
  // 去掉多余前导零(保留单个 0 与空串)
  const intText = intRaw.replace(/^0+(?=\d)/, '');
  v = decPart !== undefined ? intText + '.' + decPart.slice(0, keypadDecimals.value) : intText;
  // 最高分限制:超限直接回退,输入框与已存值保持同步
  if (v !== '' && Number(v) > keypadMax.value) {
    el.value = keypadValue.value;
    return;
  }
  keypadValue.value = v;
  el.value = v;
};

/** 海选键盘评分:数字键/小数点/退格输入,回车确认提交 */
const isKeypadActive = computed(() => isPerCompetitor.value && !isRanking.value && !!keypadTarget.value && matchId.value != null);

const onKeydown = (e: KeyboardEvent) => {
  if (!isKeypadActive.value) return;
  // 避免干扰排名赛等输入框/下拉框的键盘操作
  const el = e.target as HTMLElement | null;
  const tag = el?.tagName;
  if (tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT' || el?.isContentEditable) return;

  const key = e.key;
  if (/^[0-9]$/.test(key)) {
    e.preventDefault();
    pressKey(key);
    return;
  }
  if (key === '.' || key === ',') {
    e.preventDefault();
    pressKey('.');
    return;
  }
  if (key === 'Backspace') {
    e.preventDefault();
    pressKey('⌫');
    return;
  }
  if (key === 'Enter') {
    e.preventDefault();
    confirmKeypad();
  }
};

const confirmKeypad = async () => {
  if (keypadSubmitting.value) return;
  const target = keypadTarget.value;
  if (!target || target.competitorId == null) return;
  // 空输入 ≠ 0 分:空着点提交以前会被 Number('') 悄悄当成 0 分提交(等于误判缺席),
  // 想打 0 分请显式输入 0,这样才能区分"没填"和"确实给 0 分"
  if (keypadValue.value === '' || keypadValue.value === '.') {
    ElMessage.warning('请输入分数(0 分请明确输入 0)');
    return;
  }
  const score = Number(keypadValue.value);
  if (Number.isNaN(score) || score < 0 || score > keypadMax.value) {
    ElMessage.warning(`请输入 0-${keypadMax.value} 的有效分数（最多 ${keypadDecimals.value} 位小数）`);
    return;
  }
  keypadSubmitting.value = true;
  try {
    const resp = await submitRefereeScore(matchId.value, {
      scores: [{ competitorId: target.competitorId, dimension: 'MAIN', action: 'SCORE', score }]
    });
    // 提交成功后本地回显并跳下一位,不再 await 整页刷新:
    // 用提交响应里的权威累计分直接校正(SSE 的 scores 事件只做轻量合并)。
    applyLocalScore(target.competitorId, 'MAIN', score);
    applyServerParticipants(payloadOf<any>(resp)?.participants);
    autoSelectNext(target);
  } catch (e: any) {
    console.error('提交打分失败:', e);
    notifyError(e, '提交失败');
  } finally {
    keypadSubmitting.value = false;
  }
};

/** 排名赛:清空当前选手的维度打分 */
const clearRankTarget = () => {
  const t = keypadTarget.value;
  if (!t || t.competitorId == null) return;
  for (const dim of Object.keys(edits.value[t.competitorId] || {})) {
    touched.value.delete(`${t.competitorId}:${dim}`);
  }
  edits.value[t.competitorId] = {};
  submitted.value = false;
};

// 只在裁判手动切换时保存。初始化、后台刷新和提交后的自动选中不触发提交。
const switchParticipant = async (next: Participant) => {
  if (stageMode.value === 'RANK') {
    if (keypadSubmitting.value) return;
    const id = keypadTarget.value?.competitorId;
    if (id != null && id !== next.competitorId &&
        Object.keys(edits.value[id] || {}).some(dim => touched.value.has(`${id}:${dim}`))) {
      await confirmRankTarget(next);
      return;
    }
  }
  selectParticipant(next);
};

/** 排名赛提交成功后，优先选中手动指定的选手。 */
const confirmRankTarget = async (next?: Participant) => {
  if (keypadSubmitting.value) return;
  const match = matchId.value;
  const round = currentRoundId.value;
  const target = keypadTarget.value;
  if (!target || target.competitorId == null) return;
  const dims = edits.value[target.competitorId] || {};
  const scores: any[] = [];
  Object.entries(dims).forEach(([dim, score]) => {
    // 0 分也要提交:总分 0 是合法结果(缺席/弃权),不能因为"看起来是空"就把这一项丢给后端
    if (score != null && Number.isFinite(Number(score))) {
      scores.push({ competitorId: target.competitorId, dimension: dim, action: 'SCORE', score });
    }
  });
  if (scores.length === 0) {
    ElMessage.warning('请至少为当前选手打一个维度分');
    return;
  }
  keypadSubmitting.value = true;
  try {
    const resp = await submitRefereeScore(match, { scores });
    if (matchId.value !== match || currentRoundId.value !== round) return;
    // 本地回显并跳下一位,不再 await 整页刷新;用提交响应校正累计分
    scores.forEach((s: any) => {
      applyLocalScore(s.competitorId, s.dimension, s.score);
      touched.value.delete(`${s.competitorId}:${s.dimension}`);
    });
    applyServerParticipants(payloadOf<any>(resp)?.participants);
    if (keypadTarget.value?.competitorId !== target.competitorId) return;
    if (next) {
      const selected = participants.value.find(p => p.competitorId === next.competitorId);
      if (selected) selectParticipant(selected);
    } else {
      autoSelectNext(target);
    }
  } catch (e: any) {
    console.error('提交维度打分失败:', e);
    notifyError(e, '提交失败');
  } finally {
    keypadSubmitting.value = false;
  }
};

/** 淘汰赛三按钮判罚:左胜 / 平 / 右胜,点击立即提交 */
const submitKnockout = async (side: 'LEFT' | 'DRAW' | 'RIGHT') => {
  if (submitting.value || roundSwitchFrozen.value) return;
  const left = leftParticipant.value;
  const right = rightParticipant.value;
  if (!left || !right || left.competitorId == null || right.competitorId == null) return;
  const outcomes: Record<string, string> = {};
  if (side === 'LEFT') {
    outcomes[String(left.competitorId)] = 'WIN';
    outcomes[String(right.competitorId)] = 'LOSS';
  } else if (side === 'RIGHT') {
    outcomes[String(left.competitorId)] = 'LOSS';
    outcomes[String(right.competitorId)] = 'WIN';
  } else {
    outcomes[String(left.competitorId)] = 'DRAW';
    outcomes[String(right.competitorId)] = 'DRAW';
  }
  submitting.value = true;
  try {
    await submitRefereeScore(matchId.value, { outcomes });
    if (side === 'DRAW') {
      // 平局:淘汰赛会自动开加赛轮,需要整页刷新才能拿到新一轮
      await loadData(stageId.value ?? undefined, matchId.value ?? undefined, undefined, true);
    } else {
      // 分出胜负:不再阻塞按钮等整页 my-match,交给(提交中会延后的)SSE match 事件异步校正
      scheduleFullRefresh();
    }
  } catch (e: any) {
    console.error('提交判罚失败:', e);
    notifyError(e, '提交失败');
  } finally {
    submitting.value = false;
    // 提交后清除按钮 focus:避免下一场仍停留在旧按钮上,导致红/蓝高亮丢失显示为灰色
    nextTick(() => (document.activeElement as HTMLElement | null)?.blur());
  }
};

const getDimScore = (competitorId: number, dim: string): number => {
  return edits.value[competitorId]?.[dim] ?? 0;
};

/** 维度满分:与后端一致,未配置或非法时按 10 分处理 */
const dimMaxScore = (dim: string): number | null => {
  const max = Number(dimensions.value.find((d) => d.key === dim)?.maxScore);
  return Number.isFinite(max) && max > 0 ? max : 10;
};

/** 维度展示名(提示语里用) */
const dimLabel = (dim: string): string => {
  const cfg = dimensions.value.find((d) => d.key === dim);
  return cfg?.name || dim;
};

/** 超限提示限流:连续敲键时不要刷屏 */
let lastLimitTipAt = 0;
const tipOverLimit = (text: string) => {
  const now = Date.now();
  if (now - lastLimitTipAt < 1500) return;
  lastLimitTipAt = now;
  ElMessage.warning(text);
};

const setDimScore = (competitorId: number, dim: string, raw: string) => {
  const v = Math.max(0, Number(raw) || 0);
  if (!edits.value[competitorId]) edits.value[competitorId] = {};
  edits.value[competitorId][dim] = v;
  touched.value.add(`${competitorId}:${dim}`);
  submitted.value = false;
};

/**
 * 排名赛维度分键盘输入:只接受数字和一个小数点,小数最多两位;
 * 超满分的输入整条不接受,回退到上一次有效值。按钮与键盘走同一上限。
 */
const onDimInput = (competitorId: number, dim: string, event: Event) => {
  const el = event.target as HTMLInputElement;
  const max = dimMaxScore(dim);
  const fallback = String(getDimScore(competitorId, dim));
  const sanitized = sanitizeScoreInput(el.value, { max, fallback });
  el.value = sanitized.value;
  if (sanitized.overMax) {
    tipOverLimit(`「${dimLabel(dim)}」满分 ${max} 分`);
    return;
  }
  if (sanitized.invalid) {
    tipOverLimit('分数只能输入数字和小数点');
    return;
  }
  setDimScore(competitorId, dim, sanitized.value);
};

/** 失焦时把空输入和单独的小数点规范成 0,避免输入框看起来仍是空值 */
const onDimBlur = (competitorId: number, dim: string, event: FocusEvent) => {
  const el = event.target as HTMLInputElement;
  if (el.value === '' || el.value === '.') {
    el.value = '0';
    setDimScore(competitorId, dim, '0');
  }
};

const adjustDim = (competitorId: number, dim: string, delta: number) => {
  const current = getDimScore(competitorId, dim);
  const max = dimMaxScore(dim);
  let next = Math.max(0, current + delta);
  if (max != null) {
    next = Math.min(next, max);
  }
  if (next === current) return;
  if (!edits.value[competitorId]) edits.value[competitorId] = {};
  edits.value[competitorId][dim] = next;
  touched.value.add(`${competitorId}:${dim}`);
  submitted.value = false;
};

const selectOutcome = (competitorId: number, outcome: string) => {
  outcomes.value[competitorId] = outcome;
  touched.value.add(`${competitorId}:outcome`);
  submitted.value = false;
};

const myTotalLabel = computed(() =>
  isRanking.value && scoringAggregateRule.value === 'WEIGHTED' ? '我的加权总分' : '我的总分'
);

/** 当前裁判自己的合计:排名赛按维度间规则计算,加权时使用维度百分比权重。 */
const myTotal = (competitorId: number): number => {
  const rows = myScores.value.filter((s) => s.competitorId === competitorId);
  if (!isRanking.value || dimensions.value.length === 0) {
    return rows.reduce((sum, s) => sum + (Number(s.score) || 0), 0);
  }
  const byDimension = new Map(rows.map((s) => [s.dimension || 'MAIN', Number(s.score) || 0]));
  if (scoringAggregateRule.value === 'WEIGHTED') {
    return dimensions.value.reduce(
      (sum, d) => sum + (byDimension.get(d.key) || 0) * (Number(d.weight) || 0) / 100,
      0
    );
  }
  const values = dimensions.value
    .map((d) => byDimension.get(d.key))
    .filter((v): v is number => v != null && Number.isFinite(v));
  if (values.length === 0) return 0;
  if (scoringAggregateRule.value === 'AVG') {
    return values.reduce((sum, v) => sum + v, 0) / values.length;
  }
  if (scoringAggregateRule.value === 'TRIMMED_MEAN') {
    const sorted = [...values].sort((a, b) => a - b);
    if (sorted.length <= 2) return sorted.reduce((sum, v) => sum + v, 0) / sorted.length;
    const drop = Math.min(
      Math.ceil(sorted.length * (Number(scoringTrimRatio.value) || 0)),
      Math.floor((sorted.length - 1) / 2)
    );
    const kept = sorted.slice(drop, sorted.length - drop);
    return kept.reduce((sum, v) => sum + v, 0) / kept.length;
  }
  return values.reduce((sum, v) => sum + v, 0);
};

/**
 * 当前裁判是否已经给该选手的这一项打过分(打 0 分也算「已评」)。
 *
 * <p>海选允许打 0 分(缺席/弃权,0 分不参与晋级),所以「已评」不能再用「总分 &gt; 0」判断:
 * 那样 0 分会被当成没填——胶囊一直显示"未评"、"提交并下一个"又会跳回同一个人,
 * 裁判的体感就是「0 分填不进去」。判定口径必须是"有没有这一行的记录",不是分值大小。</p>
 *
 * <p>不传 {@code dim} 时按「任一维度已评」判断:排名赛是多维度打分,明细里没有 MAIN 这一列,
 * 若默认仍按 MAIN 查,排名赛选手胶囊会永远显示"未评"。海选只有单一维度,行为不变。</p>
 */
const myScored = (competitorId: number, dim?: string): boolean => {
  if (dim) {
    return myScores.value.some((s) => s.competitorId === competitorId && (s.dimension || 'MAIN') === dim);
  }
  return myScores.value.some((s) => s.competitorId === competitorId);
};

/**
 * 本地回显"我的分":提交成功后立即更新,不必等整页 my-match 刷新回来。
 * SSE 的 scores 事件随后会触发一次后台 refresh,用服务端值校正。
 */
const applyLocalScore = (competitorId: number, dimension: string, score: number) => {
  const dim = dimension || 'MAIN';
  myScores.value = [
    ...myScores.value.filter((s) => !(s.competitorId === competitorId && (s.dimension || 'MAIN') === dim)),
    { competitorId, dimension: dim, score } as MyScore
  ];
};

/** 用提交响应的权威累计分/名次校正本地列表(不再等 SSE 全量刷新) */
const applyServerParticipants = (list: any[]) => {
  if (!Array.isArray(list) || list.length === 0) return;
  const byCid = new Map(list.map((r: any) => [String(r.competitorId), r]));
  participants.value.forEach((p: any) => {
    const r = byCid.get(String(p.competitorId));
    if (!r) return;
    p.currentScore = Number(r.scoreValue) || 0;
    p.rankInMatch = r.rankInMatch;
  });
};

/** 海选逐选手打分:本场所有选手是否已被当前裁判评完(二海/加赛同样适用;0 分也算评完) */
const auditionAllScored = computed(() => {
  if (!isAudition.value || isRanking.value) return false;
  const list = participants.value;
  return list.length > 0 && list.every((p) => p.competitorId != null && myScored(p.competitorId));
});

const buildPayload = () => {
  if (isStandard.value) {
    const outcomesMap: Record<string, string> = {};
    participants.value.forEach((p) => {
      if (p.competitorId !== null && touched.value.has(`${p.competitorId}:outcome`)) {
        outcomesMap[String(p.competitorId)] = outcomes.value[p.competitorId];
      }
    });
    return { outcomes: outcomesMap };
  }
  const scores: any[] = [];
  participants.value.forEach((p) => {
    if (p.competitorId === null) return;
    const dims = edits.value[p.competitorId] || {};
    Object.entries(dims).forEach(([dim, score]) => {
      // 0 分也要提交(海选 0 分 = 弃权/缺席,是有意义的分数),只按"有没有填"过滤
      if (touched.value.has(`${p.competitorId}:${dim}`) && score != null && Number.isFinite(Number(score))) {
        scores.push({ competitorId: p.competitorId, dimension: dim, score, action: 'SCORE' });
      }
    });
  });
  return { scores };
};

const handleSubmit = async () => {
  if (!matchId.value) return;
  const payload = buildPayload();
  if (payload.scores && payload.scores.length === 0 && (!payload.outcomes || Object.keys(payload.outcomes).length === 0)) {
    return;
  }
  submitting.value = true;
  try {
    await submitRefereeScore(matchId.value, payload);
    submitted.value = true;
    touched.value.clear();
    // 本地回显自己刚提交的分,不再 await 整页刷新(SSE 的 scores 事件会后台校正)
    (payload.scores || []).forEach((s: any) => applyLocalScore(s.competitorId, s.dimension, s.score));
  } catch (e: any) {
    console.error('提交打分失败:', e);
    notifyError(e, '提交失败');
  } finally {
    submitting.value = false;
  }
};

const switchMatch = async (id: number) => {
  selectedMatchId.value = id;
  await loadData(stageId.value ?? undefined, id);
};

const switchStage = async (id: number) => {
  await loadData(id, undefined);
};

/** 号码数值(空/非数字排最后) */
const numValue = (n?: string | number | null) => {
  const v = parseInt(String(n ?? ''), 10);
  return Number.isNaN(v) ? Number.MAX_SAFE_INTEGER : v;
};

const clearRoundSwitchFreeze = () => {
  pendingAutoRoundFreeze = false;
  if (roundSwitchFreezeTimer) {
    clearInterval(roundSwitchFreezeTimer);
    roundSwitchFreezeTimer = null;
  }
  roundSwitchFreezeUntil.value = 0;
  roundSwitchClock.value = Date.now();
};

const startRoundSwitchFreeze = () => {
  clearRoundSwitchFreeze();
  roundSwitchFreezeUntil.value = Date.now() + 5000;
  roundSwitchClock.value = Date.now();
  roundSwitchFreezeTimer = setInterval(() => {
    roundSwitchClock.value = Date.now();
    if (roundSwitchClock.value >= roundSwitchFreezeUntil.value) {
      if (roundSwitchFreezeTimer) {
        clearInterval(roundSwitchFreezeTimer);
        roundSwitchFreezeTimer = null;
      }
      roundSwitchFreezeUntil.value = 0;
    }
  }, 200);
};

/** SSE 可能先于 my-match 数据到达:等 bestOf 明确后再决定是否冻结。 */
const applyPendingAutoRoundFreeze = () => {
  if (!pendingAutoRoundFreeze) return;
  if (bestOf.value > 1) {
    pendingAutoRoundFreeze = false;
    startRoundSwitchFreeze();
  } else if (bestOf.value > 0) {
    pendingAutoRoundFreeze = false;
  }
};

/** 完整应用一份 my-match 数据(切换赛段/场次/模式时调用,会重置编辑态) */
const applyData = (data: any) => {
  error.value = '';
  tournamentId.value = data?.tournamentId ?? null;
  refereeName.value = data?.refereeName || '';
  stageId.value = data?.stage?.id;
  stageName.value = data?.stage?.name || '';
  stageMode.value = data?.stage?.stageMode || '';
  scoreType.value = data?.scoreType || '';
  scoringAggregateRule.value = String(data?.aggregateRule || 'SUM').toUpperCase();
  scoringTrimRatio.value = data?.trimRatio != null ? Number(data.trimRatio) : 0.1;
  auditionMaxScore.value = data?.maxScore != null ? Number(data.maxScore) : 10;
  matchId.value = data?.match?.id;
  matchName.value = fmtMatchName(data?.match?.name || '');
  matchMode.value = data?.match?.matchMode || 'STANDARD';
  roundSeq.value = data?.currentRound?.roundSequence || 1;
  bestOf.value = Number(data?.bestOf) || 1;
  requiredWins.value = Number(data?.requiredWins) || 1;
  currentGame.value = Number(data?.currentGame) || 1;
  applyPendingAutoRoundFreeze();
  seriesLeftWins.value = Number(data?.seriesLeftWins) || 0;
  seriesRightWins.value = Number(data?.seriesRightWins) || 0;
  seriesWinnerSide.value = data?.seriesWinnerSide ?? null;
  currentRoundGaming.value = !!data?.currentRoundGaming;
  currentRoundId.value = data?.currentRound?.id ?? null;

  stages.value = (data?.stages || []).map((s: any) => ({
    id: s.id,
    name: s.name,
    stageMode: s.stageMode,
    status: s.status
  }));
  matches.value = (data?.matches || []).map((m: any) => ({
    id: m.id,
    name: fmtMatchName(m.name),
    status: m.status,
    matchMode: m.matchMode
  }));
  stageMatches.value = (data?.stageMatches || data?.matches || []).map((m: any) => ({
    id: m.id,
    name: fmtMatchName(m.name),
    status: m.status,
    matchMode: m.matchMode
  }));
  stageOverview.value = (data?.stageOverview || []).map((m: any) => ({
    id: m.id,
    name: fmtMatchName(m.name),
    status: m.status,
    matchMode: m.matchMode,
    rounds: m.rounds || [],
    participants: m.participants || [],
    winnerName: m.winnerName || ''
  }));
  voteProgress.value = data?.voteProgress || '';
  publishMode.value = data?.publishMode || 'AUTO';
  pendingPublish.value = !!data?.pendingPublish;
  advanceCount.value = Number(data?.advanceCount) || 0;
  stageAdvanceCount.value = Number(data?.stageAdvanceCount) || 0;
  tiebreakerRound.value = data?.tiebreakerRound || '';
  rounds.value = (data?.rounds || []).map((r: any) => ({
    id: r.id,
    roundSequence: r.roundSequence,
    status: r.status,
    outcome: r.outcome
  }));
  dimensions.value = (data?.dimensions || []).map((d: any) => ({
    key: d.key,
    name: d.name,
    weight: d.weight,
    maxScore: d.maxScore
  }));
  myScores.value = (data?.myScores || []).map((s: any) => ({
    competitorId: s.competitorId,
    dimension: s.dimension || 'MAIN',
    score: Number(s.score) || 0
  }));

  const rawParts = ((data?.participants || []) as any[]).map((p) => ({
    competitorId: p.competitorId,
    competitorName: p.competitorName,
    number: p.number,
    seedRank: p.seedRank,
    displaySlotIndex: p.displaySlotIndex,
    currentScore: Number(p.currentScore) || 0,
    myScore: p.myScore,
    rankInMatch: p.rankInMatch
  }));
  // 海选/排名赛:统一按本赛段种子位排序;旧数据无种子位时再回退号码/槽位
  // 其余赛制按场次槽位排序
  participants.value = isPerCompetitor.value
    ? rawParts.sort((a, b) => numValue(a.seedRank) - numValue(b.seedRank)
      || numValue(a.number) - numValue(b.number)
      || (a.displaySlotIndex || 0) - (b.displaySlotIndex || 0))
    : rawParts.sort((a, b) => (a.displaySlotIndex || 0) - (b.displaySlotIndex || 0));

  // 切换场次/轮次(如 一海结算 → 二海)后,旧的选中态与输入框内容必须失效:
  // 否则选中态还停在上一位选手、输入框还留着上一轮敲进去的分。
  // 这里只清空,真正选谁由调用方决定(loadData / refresh 会重新选中第一位未评选手)。
  keypadTarget.value = null;
  keypadValue.value = '';

  // 只用自己的分回显,不拿累计分顶替
  edits.value = {};
  participants.value.forEach((p) => {
    if (p.competitorId === null) return;
    const dims: Record<string, number> = {};
    myScores.value.forEach((s) => {
      if (s.competitorId === p.competitorId) {
        dims[s.dimension] = s.score;
      }
    });
    if (Object.keys(dims).length > 0) {
      edits.value[p.competitorId] = dims;
    }
  });
  outcomes.value = {};
  touched.value.clear();
  submitted.value = false;
  // 淘汰赛/擂台赛:自动跟随进行中场次;淘汰赛无进行中时自动选中下一场(待开始,等待导播台开启)
  if (isBattleMode.value || isArenaMode.value) {
    if (matchId.value != null) {
      selectedMatchId.value = matchId.value;
    } else if (isArenaMode.value) {
      // 擂台赛:无进行中对决时进入等待态,不自动选中已结束场次
      selectedMatchId.value = null;
    } else {
      const list = stageMatches.value;
      if (list.length > 0) {
        const cur = selectedMatchId.value ? list.find((m) => m.id === selectedMatchId.value) : null;
        // 当前选中的场次仍待开始(未结束):保持不变,避免 SSE/轮询刷新导致轮流跳动
        if (cur && cur.status !== 'SETTLED') {
          // keep current selection
        } else {
          // 未选中,或当前选中场次已结束:自动跳到下一场(待开始,等待导播台开启)
          const prevIdx = cur ? list.findIndex((m) => m.id === cur.id) : -1;
          let next: any = null;
          for (let i = prevIdx + 1; i < list.length; i++) {
            if (list[i].status !== 'SETTLED') {
              next = list[i];
              break;
            }
          }
          if (!next) {
            for (let i = 0; i < list.length; i++) {
              if (list[i].status !== 'SETTLED') {
                next = list[i];
                break;
              }
            }
          }
          selectedMatchId.value = (next || list[list.length - 1])?.id ?? null;
        }
      } else {
        selectedMatchId.value = null;
      }
    }
  } else {
    selectedMatchId.value = matchId.value ?? null;
  }
};

/** 定时跟随:上下文不变时只更新累计分数/排名,不打断编辑 */
/**
 * 轻量合并:只覆盖调用方真的带了的字段。
 *
 * <p>打分后的 SSE `scores` 事件只拉 `/referee-match/{id}/scores`,返回的是 participants 数组;
 * 以前这里把 `data` 当完整响应处理,会把没带的字段一律写成空 ——
 * 海选「本圈晋级 N 人 / 本赛段共晋级 M 人」正是这样在裁判一打分后就整行消失的
 * (模板是 `v-if="advanceCount > 0"`),顺带还会清空 stages/matches 列表。</p>
 */
const mergeLive = (data: any) => {
  if (data?.stages) {
    stages.value = (data.stages || []).map((s: any) => ({
      id: s.id,
      name: s.name,
      stageMode: s.stageMode,
      status: s.status
    }));
  }
  if (data?.matches) {
    matches.value = (data.matches || []).map((m: any) => ({
      id: m.id,
      name: fmtMatchName(m.name),
      status: m.status,
      matchMode: m.matchMode
    }));
  }
  if (data?.stageMatches || data?.matches) {
    stageMatches.value = (data?.stageMatches || data?.matches || []).map((m: any) => ({
      id: m.id,
      name: fmtMatchName(m.name),
      status: m.status,
      matchMode: m.matchMode
    }));
  }
  if (data?.stageOverview) {
    stageOverview.value = (data.stageOverview || []).map((m: any) => ({
      id: m.id,
      name: fmtMatchName(m.name),
      status: m.status,
      matchMode: m.matchMode,
      rounds: m.rounds || [],
      participants: m.participants || [],
      winnerName: m.winnerName || ''
    }));
  }
  if (data?.voteProgress !== undefined) {
    voteProgress.value = data.voteProgress || '';
  }
  if (data?.publishMode !== undefined) {
    publishMode.value = data.publishMode || 'AUTO';
  }
  if (data?.pendingPublish !== undefined) {
    pendingPublish.value = !!data.pendingPublish;
  }
  // 海选晋级人数:只有完整响应(my-match)才带这两个字段,轻量 scores 合并不能把它们清零
  if (data?.advanceCount !== undefined) {
    advanceCount.value = Number(data.advanceCount) || 0;
  }
  if (data?.stageAdvanceCount !== undefined) {
    stageAdvanceCount.value = Number(data.stageAdvanceCount) || 0;
  }
  if (data?.tiebreakerRound !== undefined) {
    tiebreakerRound.value = data.tiebreakerRound || '';
  }
  const liveParts = new Map<number, any>((data?.participants || []).map((p: any) => [p.competitorId, p]));
  participants.value.forEach((p) => {
    const lp = p.competitorId !== null ? liveParts.get(p.competitorId) : undefined;
    if (lp) {
      p.currentScore = Number(lp.currentScore) || 0;
      p.rankInMatch = lp.rankInMatch;
    }
  });
};

/** 轮询跟随:当前 赛段/场次/轮次 变化时自动切换(可能改变判罚模式),否则只刷新累计 */
const refresh = async () => {
  if (submitting.value) {
    // 正在提交判罚:这次事件先别丢,等提交结束后再刷(否则页面会停在旧场次)
    scheduleFullRefresh();
    return;
  }
  try {
    const resp = await getRefereeMyMatch(stageId.value ?? undefined, matchId.value ?? undefined);
    const data = payloadOf<any>(resp);
    const nextStageId = data?.stage?.id;
    const nextMatchId = data?.match?.id;
    const nextRoundId = data?.currentRound?.id ?? null;
    const contextChanged =
      !stageId.value || !matchId.value || nextStageId !== stageId.value || nextMatchId !== matchId.value || nextRoundId !== currentRoundId.value;
    // 名单是否变化(如开赛后补签到、换圈):mergeLive 只更新已有选手的分数/名次,
    // 不会把新签到的人加进横向列表,所以名单一变就必须整页应用。
    const serverIds = (data?.participants || [])
      .map((p: any) => String(p.competitorId))
      .sort()
      .join(',');
    const localIds = participants.value
      .map((p: any) => String(p.competitorId))
      .sort()
      .join(',');
    const rosterChanged = serverIds !== localIds;
    // 上下文变化、名单变化,或本地为空但服务端已有参赛方时,整页应用(避免残留空态)
    const serverHasParticipants = (data?.participants || []).length > 0;
    if (contextChanged || rosterChanged || (participants.value.length === 0 && serverHasParticipants)) {
      // 补签到这类"名单变化"不该把裁判从正在打分的人身上拽走:上下文没变时保留当前选中
      const keepCid = contextChanged ? null : (keypadTarget.value?.competitorId ?? null);
      applyData(data);
      const keep = keepCid == null ? null : participants.value.find((p) => p.competitorId === keepCid);
      if (keep) {
        selectParticipant(keep);
      } else if (isPerCompetitor.value) {
        // 海选/排名赛逐选手评分:上下文变化后重新选中第一位未评选手,
        // 与 loadData 口径一致(applyData 已清掉旧选中态,不补选的话页面会停在"未选中")。
        autoSelectNext(null);
      }
    } else {
      mergeLive(data);
    }
  } catch (e) {
    // 轮询失败保持现状(如当前赛段已全部结束,等管理员开启下一赛段)
  }
};

const loadData = async (stageIdParam?: number, matchIdParam?: number, selectAfter?: Participant | null, silent = false) => {
  // 静默刷新(如提交打分后)不切换全页 loading,避免内容卸载重建导致滚动位置丢失/闪烁
  if (!silent) {
    loading.value = true;
  }
  error.value = '';
  try {
    const resp = await getRefereeMyMatch(stageIdParam, matchIdParam);
    applyData(payloadOf<any>(resp));
    // 拿到 tournamentId 后加载赛事展示配置(朝向/红蓝),供本页左右位置与上色使用
    await loadColorConfig();
    // 海选/排名赛:刷新后按需选中选手(默认第一个未评;提交后跳下一位),只滚动一次
    if (isPerCompetitor.value) {
      autoSelectNext(selectAfter ?? null);
    }
  } catch (e: any) {
    console.error('加载失败:', e);
    error.value = e?.response?.data?.msg || '认证失败，请确认二维码是否有效';
  } finally {
    if (!silent) {
      loading.value = false;
    }
  }
};

let unsubSse: (() => void) | null = null;
let sseRefreshTimer: ReturnType<typeof setTimeout> | null = null;
let sseScoresTimer: ReturnType<typeof setTimeout> | null = null;

/** 合并 150ms 内的多次全量刷新(跨赛段/场次切换等非打分事件) */
const scheduleFullRefresh = () => {
  if (sseRefreshTimer) return;
  sseRefreshTimer = setTimeout(() => {
    sseRefreshTimer = null;
    refresh();
  }, 150);
};

/** 打分事件:只拉当前场次的累计分并合并,不再全量 my-match */
const mergeCurrentMatchScores = async () => {
  if (submitting.value || matchId.value == null) return;
  try {
    const resp = await getRefereeMatchScores(matchId.value);
    mergeLive({ participants: payloadOf<any>(resp) });
  } catch (e) {
    // 轻量刷新失败不打断打分;断线重连的 onRefresh 会做全量校正
  }
};

const scheduleScoresMerge = () => {
  if (sseScoresTimer) return;
  sseScoresTimer = setTimeout(() => {
    sseScoresTimer = null;
    mergeCurrentMatchScores();
  }, 150);
};

/**
 * 裁判 SSE 长连接:复用赛事事件通道,按 authKey 身份订阅,只收命中自己的定向事件。
 *
 * 只带 authKey(不带 tournamentId):赛事由后端按裁判身份解析。这样**页面一打开就连上**,
 * 不必等 my-match 成功——开赛前访问时 my-match 会返回"当前没有进行中的赛段",
 * 拿不到 tournamentId 就跳过连接的话,主办开赛后页面不会有任何推送,只能手动刷新。
 */
const connectRefereeSse = (authKey: string) => {
  unsubSse?.();
  const baseUrl = (import.meta.env.VITE_APP_BASE_API as string) || '';
  const clientId = (import.meta.env.VITE_APP_CLIENT_ID as string) || '';
  unsubSse = subscribeChannel({
    key: `referee:${authKey}`,
    buildUrl: () => `${baseUrl}/tournament/event/sse?authKey=${encodeURIComponent(authKey)}&clientid=${clientId}`,
    onMessage: (data: any) => {
      // 打分事件且就是当前场次:只拉轻量累计分合并,避免每次打分都全量 my-match;
      // 其余事件(开赛/换场/换赛段/海选或排名赛补签到)仍走全量 refresh,
      // 保证新签到的选手能实时进入裁判页名单。
      const evtMatchId = data?.matchId;
      if (data?.type === 'round-auto' && evtMatchId != null
        && String(evtMatchId) === String(matchId.value)) {
        pendingAutoRoundFreeze = true;
        applyPendingAutoRoundFreeze();
      }
      if (data?.type === 'round-manual' && evtMatchId != null
        && String(evtMatchId) === String(matchId.value)) {
        clearRoundSwitchFreeze();
      }
      if (data?.type === 'scores' && evtMatchId != null && String(evtMatchId) === String(matchId.value)) {
        scheduleScoresMerge();
      } else {
        scheduleFullRefresh();
      }
    },
    // 断线重连成功后全量刷新,补回错过的事件
    onRefresh: () => refresh(),
    // 右上角标识:由统一 SSE 客户端按"最近 20s 是否有心跳"推导三态
    onStatus: (status) => {
      sseStatus.value = status;
    }
  });
};

onMounted(async () => {
  const authKey = route.query.authKey;
  if (!authKey || Array.isArray(authKey)) {
    error.value = '缺少认证密钥，请扫描二维码进入';
    sseStatus.value = 'error';
    loading.value = false;
    return;
  }
  setupNoSleep();
  window.addEventListener('keydown', onKeydown);
  setRefereeAuthKey(authKey as string);
  // 先连 SSE:此时可能还没有进行中的赛段,但连接本身必须建立,否则开赛事件收不到
  connectRefereeSse(authKey as string);
  await loadData();
  // 数据为空(赛段未开始)时订阅仍在,靠推送触发 refresh;断线由 subscribeChannel 自动重连并全量刷新
});

onUnmounted(() => {
  stopNoSleep();
  window.removeEventListener('keydown', onKeydown);
  unsubSse?.();
  unsubSse = null;
  if (roundSwitchFreezeTimer) {
    clearInterval(roundSwitchFreezeTimer);
    roundSwitchFreezeTimer = null;
  }
});
</script>

<style scoped>
/* 隐藏横向选手列表滚动条 */
.no-scrollbar::-webkit-scrollbar {
  display: none;
}
.no-scrollbar {
  scrollbar-width: none;
  -ms-overflow-style: none;
}
/* 打分输入框不显示闪烁光标:裁判打分/投屏录制时更干净 */
.no-caret {
  caret-color: transparent;
}
/* 排名赛分数框点击后直接输入:覆盖根节点的 select-none,并隐藏数字框步进箭头 */
.score-number-input {
  user-select: text;
  appearance: textfield;
  -moz-appearance: textfield;
}
.score-number-input::-webkit-inner-spin-button,
.score-number-input::-webkit-outer-spin-button {
  margin: 0;
  appearance: none;
}
</style>

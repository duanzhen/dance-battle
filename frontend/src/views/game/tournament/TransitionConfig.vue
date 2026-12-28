<template>
  <div class="transition-config">
    <div class="flex items-center justify-between my-6">
      <div class="flex items-center gap-4 text-neutral-400">
        <span class="font-bold text-neutral-200">{{ sourceStageName }}</span>
        <ArrowRight class="w-4 h-4" />
        <div class="px-3 py-1 bg-amber-500/10 text-amber-500 border border-amber-500/20 rounded-lg text-sm font-bold flex items-center gap-2">
          <SlidersHorizontal class="w-4 h-4" /> 中间态调整
        </div>
        <ArrowRight class="w-4 h-4" />
        <span class="font-bold text-neutral-200">{{ targetStageName }}</span>
      </div>
    </div>

    <div class="bg-neutral-900 border border-neutral-800 rounded-xl p-8 space-y-8">
      <!-- 名单来源摘要(多来源组/自定义来源时显示;默认单来源组隐藏) -->
      <div
        v-if="rosterSummaryText"
        class="flex items-center gap-2 px-4 py-2 rounded-lg bg-amber-500/5 border border-amber-500/20 text-xs text-amber-400"
      >
        <span class="font-bold uppercase tracking-wider text-[10px] text-amber-500/80">名单来源</span>
        <span>{{ rosterSummaryText }}</span>
      </div>

      <!-- 入边来源(只读):来源组在「赛段配置 · 出口去向」维护,中间态只展示 -->
      <div v-if="!targetLocked" class="rounded-lg border border-neutral-800 bg-black/40 p-3 space-y-2">
        <div class="flex items-center justify-between">
          <span class="text-[10px] font-bold text-neutral-500 uppercase tracking-wider">选手来源 · {{ totalGroupCount }} 组</span>
          <span class="text-[10px] text-neutral-600">来源在「赛段配置 · 出口去向」中维护</span>
        </div>
        <div v-if="rosters.length === 0" class="text-[10px] text-neutral-600">暂无名单来源,刷新后仍为空请检查赛段创建</div>
        <div v-for="p in rosters" :key="String(p.id)" class="rounded bg-neutral-900/70 border border-neutral-800 px-2 py-1 text-[11px] space-y-1">
          <div class="flex items-center gap-2">
            <span class="text-neutral-500 font-mono">名单</span>
            <span class="ml-auto px-1.5 py-0.5 rounded text-[9px]" :class="rosterStateClass(p.state)">
              {{ rosterStateLabel(p.state) }}
            </span>
            <button
              v-if="p.state === 'READY' || p.state === 'WAIT_SOURCE'"
              @click="handleSkipRoster(p)"
              class="px-1.5 py-0.5 text-[9px] rounded border border-neutral-700 text-neutral-500 hover:text-neutral-300 transition-colors"
              title="跳过(0人/不需要)"
            >
              跳过
            </button>
          </div>
          <div v-for="(g, gi) in groupsOfRoster(p)" :key="'g' + gi" class="flex items-center gap-2">
            <span class="text-[10px] text-neutral-300 flex-1 min-w-0 truncate">{{ groupText(g) }}</span>
          </div>
        </div>
      </div>

      <!-- 本赛段名单:拖动排序、× 移出,加人走「＋ 加人」弹窗 -->
      <div v-if="rosters.length > 0" class="rounded-lg border border-neutral-800 bg-black/40 p-3 space-y-2">
        <div class="flex items-center justify-between">
          <span class="text-[12px] font-bold text-neutral-500 uppercase tracking-wider"> 本赛段名单 · {{ listItems.length }} 人 </span>
          <div class="flex items-center gap-2">
            <span v-if="overridePreview?.capacity" class="text-[11px] text-neutral-600"> 计划 {{ overridePreview.capacity }} 人 </span>
            <template v-if="['KNOCKOUT', 'CAPTURE'].includes(targetMode || '') && isSeedKnockoutTransition && !rosterReadonly && !anyRowLocked">
              <button
                @click="clearRosterOrder"
                class="px-2 py-1 text-[12px] rounded border border-neutral-700 text-neutral-400 hover:text-neutral-200 transition-colors flex items-center gap-1"
                title="恢复为按来源名次排列的原始顺序"
              >
                <RotateCcw class="w-3 h-3" /> 恢复
              </button>
            </template>
            <button
              v-if="!rosterReadonly && targetMode !== 'AUDITION'"
              @click="openAddDialog"
              class="px-2 py-1 text-[12px] rounded border border-amber-500/30 text-amber-400 bg-amber-500/10 hover:bg-amber-500/20 transition-colors"
            >
              ＋ 加人
            </button>
          </div>
        </div>

        <div class="px-1 text-[11px]">
          <span v-if="overridePreview?.applied" class="text-green-500">名单已确认</span>
          <span v-else-if="overridePreview?.skipped" class="text-neutral-500">已跳过(本赛段不带人)</span>
          <span v-else-if="rosterWaitingSource" class="text-orange-400">
            还有来源赛段没结束:多入口汇合可以先排位(选手后续可能变化),单入口自动排座要等它结束再调
          </span>
          <span v-else class="text-neutral-500">
            {{
              ['KNOCKOUT', 'CAPTURE'].includes(targetMode || '')
                ? '拖动选手:放到别人身上是交换,放到空位是搬过去(原位留空);× 移出;加人点右上角「＋ 加人」'
                : targetMode === 'ARENA'
                  ? '拖动可调整出场顺序(1 号位为擂主);× 移出;加人点右上角「＋ 加人」'
                  : targetMode === 'FREE_MATCH'
                    ? '自由对抗只要名单:不排序,点右上角「＋ 加人」补充,× 移出'
                    : '拖动可调整顺序,× 移出;加人点右上角「＋ 加人」'
            }}
          </span>
        </div>
        <p v-for="(w, wi) in overridePreview?.warnings || []" :key="'w' + wi" class="text-orange-400/90 px-1">⚠ {{ w }}</p>

        <!-- 已确认/已跳过/赛段已开始:整单只能看不能改 -->
        <div v-if="rosterReadonly" class="px-2 py-1.5 rounded bg-neutral-900/50 border border-neutral-800 text-[11px] text-neutral-500">
          {{ targetLocked ? '赛段已开始,名单已锁定,只能查看;如需调整请先重置赛段。' : '名单已定,如需调整请先在下方「重置赛段」。' }}
        </div>
        <!-- 部分来源还没结算:带锁标记的行不能动,其余可调 -->
        <div v-else-if="anyRowLocked" class="px-2 py-1.5 rounded bg-amber-500/5 border border-amber-600/30 text-[11px] text-amber-400/90">
          本赛段按来源名次自动排座,来源还没结束的「未结算」选手会被重新落座,先锁着;其余选手现在就能拖动或移出。
        </div>

        <!-- 待落位区:多入口汇合的人先到这里(没有座位号),拖到座位才算落位。
             已落位的人(含对战树里的)也能临时拖回来,取消座位号。
             赛段已开始/已结束(整页只读)时不再显示——那时既不能拖也另有下游名单接手。 -->
        <div
          v-if="!targetLocked"
          class="sticky top-0 z-20 rounded border border-dashed p-1.5 transition-colors bg-neutral-900/95 backdrop-blur"
          :class="holdingHover ? 'border-amber-500/60 ring-2 ring-amber-500/40' : 'border-amber-600/40'"
          @dragover.prevent="holdingHover = true"
          @dragleave="holdingHover = false"
          @drop.stop.prevent="onDropToHolding"
        >
          <div class="flex items-center justify-between gap-2 px-1 pb-1">
            <span class="text-[11px] font-bold text-amber-400/90">待落位 · {{ holdingItems.length }} 人</span>
            <button
              v-if="canRotateFillHolding"
              :disabled="rotatingHolding"
              class="px-2 py-1 rounded border border-amber-500/40 bg-amber-500/10 text-amber-400 text-[10px] hover:bg-amber-500/20 disabled:opacity-40 disabled:cursor-not-allowed flex items-center gap-1"
              title="仅处理带圈信息的待落位选手，按 A1、B1、C1、A2… 填入空位；已落位人员不动"
              @click="rotateFillHolding"
            >
              <ListOrdered class="w-3 h-3" />
              {{ rotatingHolding ? '填充中...' : '按圈轮转填充' }}
            </button>
          </div>
          <div v-if="holdingItems.length > 0" class="flex flex-wrap gap-1 px-1 pb-0.5">
            <div
              v-for="(it, idx) in holdingItems"
              :key="itemKeyOf(it)"
              :draggable="rowAdjustable(it)"
              @dragstart="onHoldingDragStart(idx, $event)"
              @dragend="onDragEnd"
              class="px-2 py-1 rounded bg-neutral-900 border border-neutral-700 text-[11px] text-neutral-300"
              :class="rowAdjustable(it) ? 'cursor-grab hover:border-amber-600/50' : 'opacity-70'"
            >
              <span v-if="it.number" class="text-[10px] font-mono text-amber-400/80 mr-1">{{ it.number }}</span>
              {{ it.name || '未命名' }}
              <span v-if="it.finalRank" class="text-[10px] text-neutral-600 ml-1">#{{ it.finalRank }}</span>
              <span v-if="it.sourcePending" class="ml-1 px-1 py-0.5 rounded bg-neutral-800 text-[9px] text-neutral-500" :title="pendingTitle(it)"
                >未结算</span
              >
              <button
                v-if="rowAdjustable(it)"
                @click.stop="askRemoveItem(it)"
                title="从待落位区移出"
                class="ml-1.5 px-1 text-[11px] rounded border border-neutral-700 text-neutral-500 hover:text-red-400 hover:border-red-900/40 transition-colors"
              >
                ×
              </button>
            </div>
          </div>
          <p v-else class="px-1 pb-0.5 text-[10px] text-neutral-500">空置位:把名单里的选手拖到这里可取消落位(这个人不再占座位号)。</p>
          <p class="px-1 text-[10px] text-neutral-500">
            多入口汇合不自动排座:多圈海选可点右上角「按圈轮转填充」，也可手动拖到座位；有待落位的人时不能确认名单。
          </p>
        </div>

        <!-- 淘汰赛:左半区/右半区对战树(名单即对阵框架,空位照常占位) -->
        <div v-if="['KNOCKOUT', 'CAPTURE'].includes(targetMode || '')" class="grid grid-cols-2 gap-3">
          <div v-for="zone in BRACKET_ZONES" :key="zone.key" class="space-y-2">
            <div class="text-[10px] font-bold text-neutral-500 uppercase tracking-wider text-center pb-1 border-b border-neutral-800">
              {{ zone.label }}
            </div>
            <div v-for="p in bracketPairsOf(zone.key)" :key="zone.key + p.position" class="rounded-lg bg-black border border-neutral-800 p-2">
              <div class="space-y-1.5">
                <template v-for="side in BRACKET_SIDES" :key="side">
                  <div
                    v-if="p[side]"
                    class="flex items-center gap-2 px-2 h-9 rounded bg-neutral-900/60 border transition-colors"
                    :class="[
                      bracketDragItem === p[side] ? 'border-amber-500/60 bg-amber-500/10 opacity-60' : 'border-neutral-800',
                      bracketDropKey === slotKeyOf(p, side) ? 'border-amber-500 ring-1 ring-amber-500/50' : '',
                      rowAdjustable(p[side]) ? 'cursor-grab active:cursor-grabbing' : 'opacity-70'
                    ]"
                    :draggable="rowAdjustable(p[side])"
                    @dragstart="onBracketSlotDragStart(p[side], p, side, $event)"
                    @dragend="onBracketSlotDragEnd"
                    @dragover.prevent="onBracketSlotDragOver(p, side)"
                    @dragleave="onBracketSlotDragLeave(p, side)"
                    @drop.stop.prevent="onBracketSlotDrop(p, side)"
                    :title="rowAdjustable(p[side]) ? '拖到另一个位置即可交换' : '来源赛段还没结束,这名选手还没定案'"
                  >
                    <span class="w-6 h-6 rounded flex items-center justify-center text-[10px] font-bold bg-neutral-800 text-neutral-400 flex-none">
                      {{ slotSeedAt(p, side) }}
                    </span>
                    <span class="flex-1 min-w-0 text-sm text-neutral-200 break-words">{{ p[side].name || '未命名' }}</span>
                    <span
                      v-if="p[side].sourcePending"
                      class="text-[9px] px-1 py-0.5 rounded bg-neutral-800 text-neutral-500 flex-none"
                      :title="pendingTitle(p[side])"
                      >未结算</span
                    >
                    <span v-if="entryTagLabel(p[side].entryTag)" class="text-[10px] px-1 py-0.5 rounded bg-neutral-800 text-neutral-400 flex-none">{{
                      entryTagLabel(p[side].entryTag)
                    }}</span>
                    <button
                      v-if="rowAdjustable(p[side])"
                      @click.stop="askRemoveItem(p[side])"
                      class="w-6 h-6 rounded border border-neutral-700 text-neutral-500 hover:text-red-500 hover:border-red-900/40 transition-colors flex items-center justify-center flex-none"
                      title="移出名单"
                    >
                      ×
                    </button>
                  </div>
                  <div
                    v-else
                    class="flex items-center gap-2 px-2 h-9 rounded bg-neutral-900/30 border border-dashed transition-colors"
                    :class="[bracketDropKey === slotKeyOf(p, side) ? 'border-amber-500 ring-1 ring-amber-500/50' : 'border-neutral-800']"
                    @dragover.prevent="onBracketSlotDragOver(p, side)"
                    @dragleave="onBracketSlotDragLeave(p, side)"
                    @drop.stop.prevent="onBracketSlotDrop(p, side)"
                  >
                    <!-- 结构对齐有人时的格子,保证两种状态高度一致 -->
                    <span
                      class="w-6 h-6 rounded flex items-center justify-center text-[10px] font-bold flex-none"
                      :class="bracketDropKey === slotKeyOf(p, side) ? 'bg-amber-500/20 text-amber-400' : 'bg-neutral-800 text-neutral-500'"
                    >
                      {{ slotSeedAt(p, side) }}
                    </span>
                    <span
                      class="flex-1 min-w-0 text-sm truncate"
                      :class="bracketDropKey === slotKeyOf(p, side) ? 'text-amber-400' : 'text-neutral-600'"
                    >
                      {{ rosterWaitingSource ? '待定' : '轮空' }}
                    </span>
                    <span class="w-6 h-6 flex-none"></span>
                  </div>
                  <div v-if="side === 'left'" class="text-center text-[10px] text-neutral-700">VS</div>
                </template>
              </div>
            </div>
            <div v-if="bracketPairsOf(zone.key).length === 0" class="text-[11px] text-neutral-600 text-center py-4">
              赛段还没有设置参赛人数,无法预览对阵框架
            </div>
          </div>
        </div>

        <!-- 其他赛段模式:上下拖动即排序,× 移出;加人走右上角弹窗 -->
        <div v-else class="space-y-2">
          <div
            v-if="targetMode !== 'ARENA' && targetMode !== 'FREE_MATCH'"
            class="rounded bg-neutral-900/70 border border-neutral-800 overflow-y-auto custom-scrollbar max-h-96 p-1 pt-1 space-y-0.5"
          >
            <div v-if="seatItems.length === 0 && emptySlots.length === 0" class="text-[11px] text-neutral-600 text-center py-6">
              还没有人进来;点右上角「＋ 加人」添加
            </div>
            <div
              v-for="(it, idx) in seatItems"
              :key="'r' + idx"
              :draggable="rowAdjustable(it)"
              @dragstart="onDragStartItem(idx, $event)"
              @dragend="onDragEnd"
              @dragover.prevent="hoverIndex = idx"
              @drop.stop.prevent="onDropToRoster(idx)"
              class="flex items-center gap-2 px-1.5 h-7 rounded text-[12px]"
              :class="dragIndex !== null && hoverIndex === idx ? 'bg-amber-500/10 border-t border-amber-500/50' : 'hover:bg-neutral-800/60'"
            >
              <span class="text-neutral-600 font-mono w-5 flex-none">{{ it.seedRank }}</span>
              <span v-if="it.number" class="text-[10px] font-mono text-neutral-500 flex-none">#{{ it.number }}</span>
              <span class="flex-1 min-w-0 break-words text-neutral-300">{{ it.name || '未命名' }}</span>
              <span v-if="it.sourcePending" class="px-1 py-0.5 rounded bg-neutral-800 text-[9px] text-neutral-500 flex-none" :title="pendingTitle(it)"
                >未结算</span
              >
              <span class="text-[10px] text-neutral-600 flex-none">{{ entryTagLabel(it.entryTag) }}</span>
              <button
                v-if="rowAdjustable(it)"
                @click.stop="askRemoveItem(it)"
                class="px-1.5 text-[11px] rounded border border-neutral-700 text-neutral-500 hover:text-red-400 hover:border-red-900/40 transition-colors flex-none"
              >
                ×
              </button>
            </div>
            <!-- 还没到齐时按计划人数补空位,位置和出场次序对得上 -->
            <div
              v-for="n in emptySlots"
              :key="'slot-' + n"
              class="flex items-center gap-2 px-1.5 h-7 rounded text-[12px] text-neutral-700"
              @dragover.prevent="hoverIndex = -n"
              @drop.stop.prevent="onDropHoldingToEmptySlot(n)"
              :class="hoverIndex === -n ? 'bg-amber-500/10 ring-1 ring-amber-500/40' : ''"
            >
              <span class="font-mono w-5 flex-none">{{ n }}</span>
              <span class="flex-1 min-w-0">{{ dragHoldingIndex != null ? '放到此位' : '空位' }}</span>
            </div>
          </div>

          <!-- 擂台赛:出场队列(1 号位=擂主,拖动可调整出场顺序;只列进入擂台赛的人) -->
          <div v-if="targetMode === 'ARENA'" class="space-y-1">
            <div class="flex items-center justify-between px-1 pb-1">
              <span class="text-[10px] font-bold text-neutral-500 uppercase tracking-wider">出场顺序</span>
              <span class="text-[10px] text-neutral-600">1 号位为擂主,拖动可调整顺序</span>
            </div>
            <div
              v-for="(c, idx) in rosterRows"
              :key="itemKeyOf(c)"
              :draggable="rowAdjustable(c)"
              @dragstart="onArenaDragStart(idx, $event)"
              @dragend="onDragEnd"
              @dragover.prevent="arenaHoverIndex = idx"
              @drop.stop.prevent="onDropToArena(idx)"
              class="flex items-center gap-2 px-3 py-1.5 rounded-lg bg-black border"
              :class="[
                idx === 0 ? 'border-amber-500/40' : 'border-neutral-800',
                rowAdjustable(c) ? 'cursor-grab' : 'opacity-70',
                arenaDragIndex !== null && arenaHoverIndex === idx ? 'border-amber-500 ring-1 ring-amber-500/50' : ''
              ]"
            >
              <span
                class="w-6 h-6 rounded flex items-center justify-center text-[10px] font-bold flex-none"
                :class="idx === 0 ? 'bg-amber-500 text-neutral-900' : 'bg-neutral-800 text-neutral-400'"
                >{{ idx + 1 }}</span
              >
              <span class="flex-1 min-w-0 text-sm text-neutral-200 break-words">{{ c.name || '未命名' }}</span>
              <span v-if="c.number" class="text-[10px] font-mono text-neutral-500 flex-none">#{{ c.number }}</span>
              <span v-if="c.sourcePending" class="px-1 py-0.5 rounded bg-neutral-800 text-[9px] text-neutral-500 flex-none" :title="pendingTitle(c)"
                >未结算</span
              >
              <span v-if="entryTagLabel(c.entryTag)" class="text-[10px] text-neutral-600 flex-none">{{ entryTagLabel(c.entryTag) }}</span>
              <button
                v-if="rowAdjustable(c)"
                @click.stop="askRemoveItem(c)"
                class="px-1.5 text-[11px] rounded border border-neutral-700 text-neutral-500 hover:text-red-400 hover:border-red-900/40 transition-colors flex-none"
                title="移出擂台赛名单"
              >
                ×
              </button>
            </div>
            <!-- 还没到齐时按计划人数补空位,位置和出场次序对得上 -->
            <div
              v-for="n in emptySlots"
              :key="'arena-slot-' + n"
              class="flex items-center gap-2 px-3 py-1.5 rounded-lg bg-black border border-dashed border-neutral-800 text-[12px] text-neutral-700"
              @dragover.prevent="arenaHoverIndex = -n"
              @drop.stop.prevent="onDropHoldingToEmptySlot(n)"
            >
              <span class="w-6 h-6 rounded flex items-center justify-center text-[10px] font-bold bg-neutral-800 text-neutral-500 flex-none">{{
                n
              }}</span>
              <span class="flex-1 min-w-0">空位</span>
            </div>
            <div v-if="rosterRows.length === 0" class="text-[11px] text-neutral-600 text-center py-2">还没有人进来;点右上角「＋ 加人」添加</div>
          </div>

          <!-- 自由对抗:纯名单,只加人/减人,不排顺序(对手由现场抽签/指认) -->
          <div v-else-if="targetMode === 'FREE_MATCH'" class="space-y-1">
            <div class="flex items-center justify-between px-1 pb-1">
              <span class="text-[10px] font-bold text-neutral-500 uppercase tracking-wider">参赛名单</span>
              <span class="text-[10px] text-neutral-600">不排序:对手由现场抽签 / 指认决定</span>
            </div>
            <div
              v-for="c in rosterRows"
              :key="itemKeyOf(c)"
              class="flex items-center gap-2 px-3 py-1.5 rounded-lg bg-black border border-neutral-800"
            >
              <span class="flex-1 min-w-0 text-sm text-neutral-200 break-words">{{ c.name || '未命名' }}</span>
              <span v-if="entryTagLabel(c.entryTag)" class="text-[10px] text-neutral-600 flex-none">{{ entryTagLabel(c.entryTag) }}</span>
              <button
                v-if="rowAdjustable(c)"
                @click.stop="askRemoveItem(c)"
                class="px-1.5 text-[11px] rounded border border-neutral-700 text-neutral-500 hover:text-red-400 hover:border-red-900/40 transition-colors flex-none"
                title="移出名单"
              >
                ×
              </button>
            </div>
            <div v-if="rosterRows.length === 0" class="text-[11px] text-neutral-600 text-center py-2">还没有人进来;点右上角「＋ 加人」添加</div>
          </div>

          <!-- 排名赛:名单预览(排名赛不分圈,整段一场) -->
          <div v-else-if="targetMode === 'RANK'" class="rounded-lg bg-black border border-neutral-800 p-2 space-y-0.5">
            <div v-for="(c, ci) in rosterRows" :key="itemKeyOf(c) + '-' + ci" class="flex items-center gap-2 text-xs text-neutral-300">
              <span class="w-5 text-right text-neutral-600 font-mono flex-none">{{ ci + 1 }}</span>
              <span class="flex-1 min-w-0 break-words">{{ c.name }}</span>
              <span v-if="entryTagLabel(c.entryTag)" class="text-neutral-500 flex-none">·{{ entryTagLabel(c.entryTag) }}</span>
            </div>
            <div v-if="rosterRows.length === 0" class="text-[10px] text-neutral-600 text-center py-2">还没有人进来;点右上角「＋ 加人」添加</div>
          </div>
        </div>

        <p class="text-[11px] text-neutral-600 leading-relaxed">这里的手工调整只影响本赛段名单,不会改动来源赛段结果;确认名单后名单锁定。</p>
      </div>

      <!-- 加人:直接输入姓名(外卡),或从其他赛段选人;落位可选 顶上/替换 -->
      <GameDialog
        v-model="addDialogVisible"
        width="520px"
        title="加人"
        :subtitle="`加入「${targetStageName}」名单`"
        :icon="UserPlus"
        :close-on-click-modal="false"
      >
        <div class="flex gap-2 mb-3">
          <button
            type="button"
            @click="addMode = 'name'"
            class="flex-1 py-1.5 text-[12px] rounded border transition-colors"
            :class="
              addMode === 'name' ? 'border-amber-500/60 text-amber-400 bg-amber-500/10' : 'border-neutral-700 text-neutral-400 hover:text-neutral-200'
            "
          >
            输入姓名
          </button>
          <button
            type="button"
            @click="switchToStageMode"
            class="flex-1 py-1.5 text-[12px] rounded border transition-colors"
            :class="
              addMode === 'stage'
                ? 'border-amber-500/60 text-amber-400 bg-amber-500/10'
                : 'border-neutral-700 text-neutral-400 hover:text-neutral-200'
            "
          >
            从其他赛段选人
          </button>
          <button
            type="button"
            @click="switchToPlayerMode"
            class="flex-1 py-1.5 text-[12px] rounded border transition-colors"
            :class="
              addMode === 'player'
                ? 'border-amber-500/60 text-amber-400 bg-amber-500/10'
                : 'border-neutral-700 text-neutral-400 hover:text-neutral-200'
            "
          >
            从选手库选人
          </button>
        </div>

        <div v-if="addMode === 'name'" class="space-y-2">
          <input v-model="addName" class="cfg-input w-full" placeholder="姓名或选手姓名" />
        </div>
        <div v-else-if="addMode === 'stage'" class="space-y-2">
          <el-select
            v-model="addStageId"
            class="w-full add-select"
            popper-class="add-select-popper"
            placeholder="选择赛段"
            filterable
            @change="loadAddStagePeople"
          >
            <el-option v-for="s in addStages" :key="String(s.id)" :label="s.name" :value="String(s.id)" />
          </el-select>
          <el-select
            v-model="addPersonId"
            class="w-full add-select"
            popper-class="add-select-popper"
            placeholder="输入姓名筛选，或展开选择"
            filterable
            :disabled="!addStageId"
          >
            <el-option
              v-for="c in addStagePeople"
              :key="String(c.id)"
              :label="`${c.name}${c.finalRank ? ' · 第' + c.finalRank + '名' : ''}`"
              :value="String(c.id)"
            />
          </el-select>
          <div v-if="addStageId && addStagePeople.length === 0" class="text-[11px] text-neutral-600">该赛段没有可加入的人员。</div>
        </div>
        <div v-else class="space-y-2">
          <el-select
            v-model="addPlayerId"
            class="w-full add-select"
            popper-class="add-select-popper"
            placeholder="输入姓名筛选，或展开选择"
            filterable
          >
            <el-option v-for="p in addPlayers" :key="String(p.id)" :label="playerOptionLabel(p)" :value="String(p.id)" />
          </el-select>
          <div v-if="addPlayers.length === 0" class="text-[11px] text-neutral-600">本赛事选手库为空，或所有人都已在名单里。</div>
          <div v-else class="text-[11px] text-neutral-600">已签到的选手按他的参赛记录加入；没签到的按外卡挂到该选手档案上。</div>
        </div>

        <!-- 落位方式 -->
        <div class="mt-4 pt-4 border-t border-neutral-800 space-y-2">
          <div class="text-[11px] text-neutral-500">加进来的位置</div>
          <div class="flex flex-wrap gap-2">
            <button
              type="button"
              @click="addPlacement = 'INSERT'"
              :disabled="rosterWaitingSource"
              class="px-3 py-1.5 text-[12px] rounded border transition-colors"
              :class="placementBtnClass('INSERT')"
              title="插到指定位置:第 1 位就是顶前,最后一位就是加到末尾;后面的人依次后移"
            >
              插入
            </button>
            <button
              type="button"
              @click="addPlacement = 'HOLDING'"
              class="px-3 py-1.5 text-[12px] rounded border transition-colors"
              :class="placementBtnClass('HOLDING')"
              title="不占座位,先加到待落座区,稍后拖到座位"
            >
              待落座区
            </button>
            <button
              type="button"
              @click="addPlacement = 'REPLACE'"
              :disabled="rosterWaitingSource"
              class="px-3 py-1.5 text-[12px] rounded border transition-colors"
              :class="placementBtnClass('REPLACE')"
            >
              替换
            </button>
          </div>
          <p class="text-[11px] text-neutral-500 leading-relaxed">替换/顶位不再删除被挤下来的人:他会进入待落座区,可再拖到座位。</p>
          <p v-if="rosterWaitingSource" class="text-[11px] text-amber-400/90 leading-relaxed">
            上游还有赛段没结束:现在只能加到待落座区,等来源结算后再落座。
          </p>
          <p v-if="addPlacement === 'HOLDING'" class="text-[11px] text-neutral-600 leading-relaxed">
            新人先加到待落座区,不占座位;由导播拖到座位后再确认名单。
          </p>
          <p v-else class="text-[11px] text-neutral-600 leading-relaxed">
            <template v-if="addPlacement === 'INSERT'">
              插到选中的人前面:他和他后面的人依次后移一位(插第 1 个之前 = 顶前); 名单已满时最后一名会被挤出去。
            </template>
            <template v-else>选择被替换的人(或一个空位),新人放到那个位置,其他人不动。</template>
          </p>
          <el-select
            v-if="addPlacement === 'REPLACE'"
            v-model="addReplaceKey"
            class="w-full add-select"
            popper-class="add-select-popper"
            placeholder="选择要替换的人或空位"
            filterable
          >
            <el-option
              v-for="it in listItems"
              :key="itemKeyOf(it)"
              :label="`#${it.seedRank ?? '-'} ${it.name || '未命名'}${it.number ? ' · ' + it.number : ''}`"
              :value="itemKeyOf(it)"
            />
            <!-- 也可以直接落到空位上(空位不占人,只是把新人放到那个位置) -->
            <el-option v-for="n in emptySlots" :key="'slot-' + n" :label="`#${n} 空位`" :value="'slot:' + n" />
          </el-select>
          <el-select
            v-else-if="addPlacement === 'INSERT'"
            v-model="addReplaceKey"
            class="w-full add-select"
            popper-class="add-select-popper"
            placeholder="选择插到谁前面"
            filterable
          >
            <el-option
              v-for="it in listItems"
              :key="itemKeyOf(it)"
              :label="`#${it.seedRank ?? '-'} ${it.name || '未命名'}${it.number ? ' · ' + it.number : ''} 之前`"
              :value="itemKeyOf(it)"
            />
          </el-select>
        </div>

        <template #footer>
          <div class="flex justify-end gap-2">
            <button
              class="px-3 py-1.5 text-[12px] rounded border border-neutral-700 text-neutral-400 hover:bg-neutral-800 transition-colors"
              @click="addDialogVisible = false"
            >
              取消
            </button>
            <button
              class="px-3.5 py-1.5 text-[12px] rounded bg-amber-500 text-neutral-900 font-medium hover:bg-amber-400 disabled:opacity-40 transition-colors"
              :disabled="addSubmitting || (addPlacement === 'REPLACE' && !addReplaceKey)"
              @click="submitAdd"
            >
              {{ addSubmitting ? '提交中...' : '加入名单' }}
            </button>
          </div>
        </template>
      </GameDialog>

      <!-- 待落位的人拖到有人的座位:插入 / 替换(与「加人」同一套语义),取消则什么都不变 -->
      <GameDialog
        v-model="dropChoiceVisible"
        width="460px"
        title="落到这个座位"
        :subtitle="`第 ${dropChoiceSeed} 位已有人`"
        :icon="UserPlus"
        :close-on-click-modal="false"
        @closed="cancelDropChoice"
      >
        <div class="text-[13px] text-neutral-300 leading-relaxed" data-testid="drop-choice-text">
          把
          <span class="text-amber-400 font-medium">{{ dropChoiceMoved?.name || '未命名' }}</span>
          放到第 {{ dropChoiceSeed }} 位(现在是
          <span class="text-amber-400 font-medium">{{ dropChoiceOccupant?.name || '未命名' }}</span>
          )。
        </div>
        <div class="mt-3 flex flex-wrap gap-2">
          <button
            type="button"
            data-testid="drop-choice-insert"
            @click="dropChoicePlacement = 'INSERT'"
            :disabled="rosterWaitingSource"
            class="px-3 py-1.5 text-[12px] rounded border transition-colors disabled:opacity-40"
            :class="dropPlacementBtnClass('INSERT')"
            title="插到这个座位:他和他后面的人依次后移一位"
          >
            插入
          </button>
          <button
            type="button"
            data-testid="drop-choice-replace"
            @click="dropChoicePlacement = 'REPLACE'"
            class="px-3 py-1.5 text-[12px] rounded border transition-colors"
            :class="dropPlacementBtnClass('REPLACE')"
          >
            替换
          </button>
        </div>
        <p class="mt-2 text-[11px] text-neutral-500 leading-relaxed">
          <template v-if="dropChoicePlacement === 'INSERT'">
            插入:「{{ dropChoiceOccupant?.name || '未命名' }}」和他后面的人依次后移一位;名单已满时最后一位会进待落位区。
          </template>
          <template v-else>替换:「{{ dropChoiceOccupant?.name || '未命名' }}」进入待落位区,其他人的座位不动。</template>
          被挤下来的人不会被删除,但待落位区有人时不能确认名单。
        </p>
        <p v-if="rosterWaitingSource" class="mt-1 text-[11px] text-amber-400/90 leading-relaxed">上游还有赛段没结束:现在只能替换,不能插入。</p>
        <template #footer>
          <div class="flex justify-end gap-2">
            <button
              data-testid="drop-choice-cancel"
              class="px-3 py-1.5 text-[12px] rounded border border-neutral-700 text-neutral-400 hover:bg-neutral-800 transition-colors"
              @click="cancelDropChoice"
            >
              取消
            </button>
            <button
              data-testid="drop-choice-confirm"
              class="px-3.5 py-1.5 text-[12px] rounded bg-amber-500 text-neutral-900 font-medium hover:bg-amber-400 disabled:opacity-40 transition-colors"
              :disabled="dropChoiceSubmitting"
              @click="confirmDropChoice"
            >
              {{ dropChoiceSubmitting ? '提交中...' : '确定' }}
            </button>
          </div>
        </template>
      </GameDialog>

      <!-- 移出确认:顶上 or 留空位 -->
      <GameDialog v-model="removeDialogVisible" width="440px" title="移出名单" subtitle="选择移出后其他人的位置怎么处理" :icon="UserMinus">
        <div class="text-[13px] text-neutral-300 leading-relaxed">
          把
          <span class="text-amber-400 font-medium">{{ removeDialogItem?.name || '未命名' }}</span>
          <span v-if="removeDialogSeed"> （第 {{ removeDialogSeed }} 位）</span>
          移出「{{ targetStageName }}」名单?
        </div>
        <div class="mt-3 space-y-2 text-[12px]">
          <div class="rounded border border-neutral-800 bg-black/40 px-3 py-2 text-neutral-400">
            <span class="text-neutral-200">后续的人顶上</span>:他后面的人整体前移一位,名单保持连续。
          </div>
          <div class="rounded border border-neutral-800 bg-black/40 px-3 py-2 text-neutral-400">
            <span class="text-neutral-200">留下空位</span>:他的位置空着,后面的人不动(空位可稍后再补人)。
          </div>
        </div>
        <template #footer>
          <div class="flex justify-end gap-2">
            <button
              class="px-3 py-1.5 text-[12px] rounded border border-neutral-700 text-neutral-400 hover:bg-neutral-800 transition-colors"
              @click="removeDialogVisible = false"
            >
              取消
            </button>
            <button
              class="px-3.5 py-1.5 text-[12px] rounded border border-neutral-600 text-neutral-200 hover:bg-neutral-800 transition-colors"
              @click="confirmRemoveItem(true)"
            >
              后续的人顶上
            </button>
            <button
              class="px-3.5 py-1.5 text-[12px] rounded bg-amber-500 text-neutral-900 font-medium hover:bg-amber-400 transition-colors"
              @click="confirmRemoveItem(false)"
            >
              留下空位
            </button>
          </div>
        </template>
      </GameDialog>

      <!-- 目标赛段已开始:整页锁定 -->
      <!-- 名单卡片会在锁定态显示同样的提示,这里只在没有名单卡片时兜底 -->
      <div
        v-if="targetLocked && rosters.length === 0"
        class="flex items-center gap-3 px-4 py-3 rounded-lg bg-amber-500/10 border border-amber-500/30 text-amber-400 text-sm"
      >
        <Lock class="w-4 h-4 flex-none" />
        <span>{{ targetStageName }} 已开始,中间态调整已锁定,如需调整请先重置该赛段。</span>
      </div>

      <!-- 晋级确认:所有流转必须经过中间态 -->
      <div class="space-y-3">
        <h4 class="text-sm font-bold text-neutral-300 uppercase tracking-wider">晋级确认 · {{ sourceLabel }} → {{ targetStageName }}</h4>
        <div class="rounded-lg bg-black border border-neutral-800 p-4 flex items-center justify-between gap-4">
          <div class="text-sm text-neutral-300">
            <template v-if="sourcesSettled">
              {{ sourceLabel }} 已结束
              <span :class="advancementConfirmed ? 'text-green-500' : 'text-amber-400'">
                {{ advancementConfirmed ? '· 晋级已确认' : '· 待确认晋级' }}
              </span>
            </template>
            <template v-else>等待名单来源({{ sourceLabel }})结算后,在此确认晋级到 {{ targetStageName }}</template>
          </div>
          <button
            v-if="sourcesSettled && !advancementConfirmed"
            @click="handleConfirmAdvancement"
            :disabled="confirmingAdvancement || targetLocked || holdingItems.length > 0"
            :title="holdingItems.length > 0 ? `还有 ${holdingItems.length} 人没落位` : ''"
            class="flex-none px-4 py-2 rounded-lg bg-amber-500 text-neutral-900 text-xs font-bold hover:bg-amber-400 disabled:opacity-40 transition-colors"
          >
            {{ confirmingAdvancement ? '提交中...' : holdingItems.length > 0 ? `待落位 ${holdingItems.length} 人` : '确认晋级' }}
          </button>
          <span v-else-if="advancementConfirmed" class="flex-none text-[10px] px-2 py-1 rounded bg-green-500/10 text-green-500">已确认</span>
        </div>
      </div>

      <div class="h-px bg-neutral-800 w-full"></div>

      <!-- 排名赛同分待定晋级调整 -->
      <div v-if="isRankSource && pendingAdvancers.length > 0" class="space-y-4 border-t border-neutral-800 pt-6">
        <div class="flex items-center justify-between">
          <h4 class="text-sm font-bold text-neutral-300 uppercase tracking-wider">同分待定晋级调整</h4>
          <span class="text-xs text-neutral-500">晋级线同分并列,由导播台手动指定晋级者</span>
        </div>

        <div class="space-y-1.5">
          <div
            v-for="c in pendingAdvancers"
            :key="c.id"
            class="flex items-center gap-3 px-3 py-2 rounded-lg bg-black border border-neutral-800"
            :class="selectedAdvanceIds.includes(String(c.id)) ? 'border-amber-500/50' : ''"
          >
            <input
              type="checkbox"
              :checked="selectedAdvanceIds.includes(String(c.id))"
              :disabled="targetLocked"
              class="accent-amber-500 w-4 h-4"
              @change="toggleAdvance(c.id)"
            />
            <span class="flex-1 min-w-0 text-sm text-neutral-200 break-words">{{ c.name }}</span>
            <span v-if="c.number" class="text-[10px] text-neutral-600 flex-none">#{{ c.number }}</span>
            <span class="text-[10px] px-1.5 py-0.5 rounded bg-amber-500/10 text-amber-400 flex-none">待定</span>
          </div>
        </div>
        <p class="text-[10px] text-neutral-600">勾选即晋级;未勾选的待定者将标记淘汰。全部勾选 = 同分者全部晋级(名额可超限)。</p>

        <div class="flex justify-end">
          <button
            @click="saveAdvancement"
            :disabled="targetLocked || advSaving || selectedAdvanceIds.length === 0"
            class="px-4 py-2 rounded-lg bg-amber-500 text-neutral-900 text-xs font-bold hover:bg-amber-400 disabled:opacity-40 transition-colors"
          >
            {{ advSaving ? '保存中...' : '保存晋级调整' }}
          </button>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { ref, computed, onMounted, onUnmounted, watch } from 'vue';
import { useRoute } from 'vue-router';
import { ArrowRight, SlidersHorizontal, Lock, RotateCcw, UserPlus, UserMinus, ListOrdered } from 'lucide-vue-next';
import { ElMessage, ElMessageBox } from 'element-plus';
import GameDialog from '@/components/GameDialog/index.vue';
import { getStage, listStage, adjustStageAdvancement } from '@/api/game/stage';
import {
  applyStageRoster,
  getStageRoster,
  skipStageRoster,
  getRosterCandidates,
  deleteRosterOverrides,
  getRosterPreview,
  rebuildStageRoster,
  reorderStageRoster,
  moveRosterRow,
  addRosterRow,
  removeRosterRows
} from '@/api/game/stage/roster';
import { seedLayout } from '@/utils/seedLayout';
import { circleLabel } from '@/utils/circleLabel';
import { listCompetitor } from '@/api/game/competitor';
import { listPlayer } from '@/api/game/player';
import { subscribeTournamentEvents, unsubscribeTournamentEvents } from '@/utils/tournamentEventSse';

// Props
const props = defineProps<{
  sourceStageId: string | number;
  sourceStageName: string;
  targetStageId: string | number;
  targetStageName: string;
  transitionIndex: number;
  /** 目标赛段入边池摘要(池化;StageFlow 从 stage.incoming 传入) */
  incoming?: any[];
  /** 赛段名映射(用于展示非相邻来源名称) */
  stageNames?: Record<string, string>;
}>();

const emit = defineEmits<{
  /** 晋级确认成功(参数:目标赛段ID),用于导播台自动跳转到下一赛段 */
  confirmed: [targetStageId: string | number];
}>();

// 晋级确认状态
const advSaving = ref(false);
const confirmingAdvancement = ref(false);
const pendingAdvancers = ref<any[]>([]);
const selectedAdvanceIds = ref<string[]>([]);
const sourceStage = ref<any>(null);
const targetStage = ref<any>(null);

/** 来源赛段是否为排名赛(同分待定晋级调整仅排名赛需要) */
const isRankSource = computed(() => sourceStage.value?.stageMode === 'RANK');

const modeLabelMap: Record<string, string> = {
  AUDITION: '海选赛',
  KNOCKOUT: '淘汰赛',
  CAPTURE: '俘虏赛',
  ARENA: '擂台赛',
  RANK: '排名赛',
  FREE_MATCH: '自由对抗'
};

/** 目标赛段已开始(非 DRAFT)时锁定整页中间态调整 */
const targetLocked = computed(() => {
  const status = targetStage.value?.status;
  return status != null && status !== 'DRAFT';
});

/** 目标赛段名单摘要:优先用接口实时数据,接口失败时回退到 StageFlow 传入的摘要 */
const rosterItems = ref<any[] | null>(null);
const rosters = computed<any[]>(() => rosterItems.value ?? props.incoming ?? []);

/** 名单行的来源组:后端始终以 config_json.groups 返回,不做旧列回退 */
const groupsOfRoster = (p: any): any[] => p?.groups ?? [];

const totalGroupCount = computed(() => rosters.value.reduce((sum, p) => sum + groupsOfRoster(p).length, 0));

/** 是否仅"上一赛段 ADVANCE AUTO"单一来源组:是则保持简单交互(不弹来源摘要) */
const singleDefaultRoster = computed(() => {
  const list = rosters.value;
  if (list.length === 0) return false;
  if (list.length > 1) return false;
  const p = list[0];
  const groups = groupsOfRoster(p);
  if (groups.length !== 1) return false;
  const g = groups[0];
  if (g.sourceStageId == null) return false;
  if (sourceStage.value && String(g.sourceStageId) !== String(sourceStage.value.id)) return false;
  return (g.fillMode || 'AUTO') === 'AUTO' && (g.resultFilter || 'ADVANCE') === 'ADVANCE';
});

/** 多来源组/自定义来源模式:显示来源摘要,确认动作切换为整单装配 */
const sourceGroupMode = computed(() => {
  const list = rosters.value;
  return list.length > 0 && !singleDefaultRoster.value;
});

/** 名单是否全部可装配(无 WAIT_SOURCE) */
const rostersReadyForApply = computed(() => {
  const list = rosters.value;
  if (list.length === 0) return false;
  return list.every((p) => p.state !== 'WAIT_SOURCE');
});

const sourceNameOf = (id: string | number | null | undefined): string => {
  if (id == null) return '外部/签到';
  if (props.stageNames && props.stageNames[String(id)]) return props.stageNames[String(id)];
  if (String(id) === String(props.sourceStageId)) return props.sourceStageName;
  return '赛段 #' + id;
};

const rankTextOf = (g: any): string => {
  if (g.rankStart == null && g.rankEnd == null) return '';
  const range = `${g.rankStart ?? ''}~${g.rankEnd ?? '末'}名`;
  return g.rankByZone ? `圈内${range}` : `全场${range}`;
};

/** ZONE-2 → A圈 */
const zoneTextOf = (zone?: string | null): string => {
  const m = /^ZONE-(\d+)$/.exec(zone || '');
  return m ? circleLabel(m[1]) : zone || '';
};

const groupText = (g: any): string => {
  const quota = g.quota && g.quota > 0 ? ` 前${g.quota}` : '';
  const zone = g.zone ? `·${zoneTextOf(g.zone)}` : '';
  return `${sourceNameOf(g.sourceStageId)}${zone}·${resultLabelOf(g.resultFilter)}${quota}·${fillLabelOf(g.fillMode)}${
    rankTextOf(g) ? `·${rankTextOf(g)}` : ''
  }`;
};

const resultLabelOf = (filter?: string): string => {
  if (filter === 'ADVANCE') return '晋级';
  if (filter === 'ELIMINATED') return '落选';
  if (filter === 'ANY') return '不限';
  return filter || '不限';
};

const fillLabelOf = (fill?: string): string => {
  if (fill === 'MANUAL') return '手动';
  if (fill === 'STREAM') return '流式';
  return '自动';
};

const rosterSummaryText = computed(() => {
  if (!sourceGroupMode.value) return '';
  return rosters.value.flatMap((p) => groupsOfRoster(p).map((g) => groupText(g))).join(' + ');
});

const rosterStateLabel = (state?: string): string => {
  const map: Record<string, string> = {
    WAIT_SOURCE: '等来源结算',
    READY: '就绪',
    CONFIRMED: '已带入',
    SKIPPED: '跳过'
  };
  return (state && map[state]) || state || '—';
};

const rosterStateClass = (state?: string): string => {
  const map: Record<string, string> = {
    WAIT_SOURCE: 'bg-neutral-800 text-neutral-400 border border-neutral-700',
    READY: 'bg-amber-500/10 text-amber-400 border border-amber-500/30',
    CONFIRMED: 'bg-green-500/10 text-green-400 border border-green-500/30',
    SKIPPED: 'bg-neutral-800 text-neutral-500 border border-neutral-700'
  };
  return map[state || ''] || 'bg-neutral-800 text-neutral-400 border border-neutral-700';
};

const loadRosters = async () => {
  try {
    const resp: any = await getStageRoster(props.targetStageId);
    rosterItems.value = resp?.data ? [resp.data] : [];
  } catch {
    rosterItems.value = props.incoming || [];
  }
  await refreshOverrideTargets();
};

const handleSkipRoster = async (roster: any) => {
  try {
    await ElMessageBox.confirm('确认跳过本赛段的全部名单来源?本赛段将不带入任何人。', '跳过名单', {
      type: 'warning',
      confirmButtonText: '跳过',
      cancelButtonText: '取消'
    });
  } catch {
    return;
  }
  try {
    await skipStageRoster(roster.id);
    ElMessage.success('已跳过名单');
    await loadRosters();
  } catch (e: any) {
    notifyError(e, '跳过失败');
  }
};

// ---- 本赛段名单:手工增删改(两列拖动) ----
const firstRoster = computed<any>(() => rosters.value[0] || null);
const overridesOf = (roster: any): any[] => roster?.overrides ?? [];
const overridePreview = ref<any>(null);
const listItems = ref<any[]>([]);
const dragIndex = ref<number | null>(null);
const hoverIndex = ref<number | null>(null);
/** 待落位区拖动:index 是 holdingItems 里的下标 */
const dragHoldingIndex = ref<number | null>(null);
const rotatingHolding = ref(false);
const holdingHover = ref(false);
/** 擂台赛出场队列的拖动状态(1 号位=擂主) */
const arenaDragIndex = ref<number | null>(null);
const arenaHoverIndex = ref<number | null>(null);

/** 名单已确认/已跳过:只能看不能改 */
const rosterSealed = computed(() => !!overridePreview.value?.applied || !!overridePreview.value?.skipped);

/** 还有来源边没结算(部分行锁定):只影响提示文案,不再整单只读 */
const rosterWaitingSource = computed(() => !rosterSealed.value && overridePreview.value != null && overridePreview.value.ready === false);

/** 中间态是否整单只读(已确认/已跳过、赛段已开赛) */
const rosterReadonly = computed(() => rosterSealed.value || targetLocked.value);

/**
 * 行级可调整(后端同口径):多入口汇合的座位本来就得导播拖,来自未结算来源的人也能先排位;
 * 单入口是按来源名次自动排座的,来自未结算来源的人会被重新落座,先锁着。
 */
const rowAdjustable = (it: any) => !rosterReadonly.value && it?.adjustable !== false;

/** 「未结算」标记的提示文案:锁着的(单入口)与可先排位的(多入口汇合)说法不一样 */
const pendingTitle = (it: any) =>
  it?.adjustable === false ? '来源赛段还没结束:本赛段按它的名次自动排座,等它结束再调' : '来源赛段还没结束:可以先排位,但这名选手后续还可能变化';

/** 是否存在被锁住的行(用于批量操作按钮的可用性) */
const anyRowLocked = computed(() => listItems.value.some((it) => it?.adjustable === false));

/**
 * 已落位的人(有座位号)。
 * 多入口汇合时人不自动排座,全部先落在「待落位区」(没有座位号),
 * 由导播拖到座位;单入口仍然是自动排座,不会有待落位的人。
 */
const seatItems = computed<any[]>(() => listItems.value.filter((i) => Number(i.seedRank) > 0));

/** 待落位的人(没有座位号):确认名单前必须全部拖到座位上 */
const holdingItems = computed<any[]>(() => listItems.value.filter((i) => !(Number(i.seedRank) > 0)));

interface CircleQueueSource {
  sourceStageId: string;
  zone: string;
  zoneNo: number;
}

/** 来源组 ID → 来源赛段 / 圈分区(ZONE-n)。用于待落位区按圈轮转快捷填充。 */
const circleZoneByGroupId = computed(() => {
  const map = new Map<string, CircleQueueSource>();
  rosters.value.forEach((r: any) => {
    groupsOfRoster(r).forEach((g: any) => {
      const zone = String(g?.zone || '');
      if (g?.id != null && /^ZONE-\d+$/.test(zone)) {
        map.set(String(g.id), {
          sourceStageId: String(g.sourceStageId ?? r.sourceStageId ?? ''),
          zone,
          zoneNo: Number(zone.replace('ZONE-', ''))
        });
      }
    });
  });
  return map;
});

/** 按圈分组并保持每组内名次顺序:同圈 finalRank 在来源赛段内随圈内名次单调递增。 */
const holdingQueuesByCircle = computed(() => {
  const groups = new Map<string, { source: CircleQueueSource; rows: { item: any; index: number }[] }>();
  holdingItems.value.forEach((item: any, index: number) => {
    if (!rowAdjustable(item) || item?.sourceGroupId == null) return;
    const source = circleZoneByGroupId.value.get(String(item.sourceGroupId));
    if (!source) return;
    const key = `${source.sourceStageId}:${source.zone}`;
    const group = groups.get(key) || { source, rows: [] };
    group.rows.push({ item, index });
    groups.set(key, group);
  });
  return [...groups.entries()]
    .sort((a, b) => a[1].source.zoneNo - b[1].source.zoneNo || a[1].source.sourceStageId.localeCompare(b[1].source.sourceStageId))
    .map(([, group]) => ({
      sourceStageId: group.source.sourceStageId,
      zone: group.source.zone,
      items: group.rows
        .slice()
        .sort((a, b) => {
          const ra = Number(a.item?.finalRank);
          const rb = Number(b.item?.finalRank);
          const fa = Number.isFinite(ra) && ra > 0 ? ra : Number.MAX_SAFE_INTEGER;
          const fb = Number.isFinite(rb) && rb > 0 ? rb : Number.MAX_SAFE_INTEGER;
          return fa - fb || a.index - b.index;
        })
        .map((row) => row.item)
    }));
});

/** 同一多圈来源已结算且至少有两个非空圈时，才提供轮转填充。 */
const canRotateFillHolding = computed(() => {
  const queues = holdingQueuesByCircle.value;
  const sourceIds = new Set(queues.map((q) => q.sourceStageId));
  return !rosterReadonly.value && overridePreview.value?.ready === true && queues.length > 1 && sourceIds.size === 1;
});

/** A1、B1、C1、A2、B2、C2… */
const roundRobinHoldingItems = computed(() => {
  const queues = holdingQueuesByCircle.value.map((q) => q.items);
  const out: any[] = [];
  const max = Math.max(0, ...queues.map((q) => q.length));
  for (let rankIndex = 0; rankIndex < max; rankIndex++) {
    queues.forEach((queue) => {
      if (rankIndex < queue.length) out.push(queue[rankIndex]);
    });
  }
  return out;
});

/** 名单还差多少人到计划规模:多出来的位置显示为空位 */
const emptySlots = computed(() => {
  const cap = Number(overridePreview.value?.capacity || 0);
  if (cap <= 0) return [];
  // 空位 = 计划范围内没有任何人占用的种子位(删人后原来的位置保持空白)
  const used = new Set(seatItems.value.map((i) => Number(i.seedRank)).filter((n) => Number.isFinite(n) && n > 0));
  const out: number[] = [];
  for (let n = 1; n <= cap; n++) {
    if (!used.has(n)) out.push(n);
  }
  return out;
});

/** 快捷填充可用的空座位。容量未配置时，按已落座最大号继续向后补。 */
const seatsForHoldingFill = computed(() => {
  const needed = roundRobinHoldingItems.value.length;
  if (needed <= 0) return [];
  const cap = Number(overridePreview.value?.capacity || targetStage.value?.teamCountStart || 0);
  const used = new Set(seatItems.value.map((i) => Number(i.seedRank)).filter((n) => Number.isFinite(n) && n > 0));
  const upper = cap > 0 ? cap : Math.max(0, ...used) + needed;
  const out: number[] = [];
  for (let seat = 1; seat <= upper && out.length < needed; seat++) {
    if (!used.has(seat)) out.push(seat);
  }
  return out;
});

/** 待落位区快捷填充:不移动已落座人员，只将圈内选手轮转写入当前空位。 */
const rotateFillHolding = async () => {
  const p = firstRoster.value;
  const ordered = roundRobinHoldingItems.value;
  const seats = seatsForHoldingFill.value;
  if (!p || ordered.length === 0 || seats.length === 0) {
    ElMessage.warning('当前没有可填的圈内待落位选手或空座位');
    return;
  }
  rotatingHolding.value = true;
  try {
    const assignments = ordered.slice(0, seats.length).map((item, index) => ({
      overrideId: item.overrideId ?? undefined,
      sourceCompetitorId: item.sourceCompetitorId ?? undefined,
      seedRank: seats[index]
    }));
    await reorderStageRoster(p.id, { items: assignments });
    await refreshOverrideTargets();
    const left = Math.max(0, holdingItems.value.length);
    ElMessage.success(left > 0 ? `已轮转落位 ${assignments.length} 人，还有 ${left} 人留在待落位区` : `已按圈轮转落位 ${assignments.length} 人`);
  } catch (e: any) {
    notifyError(e, '轮转填充失败');
    await refreshOverrideTargets();
  } finally {
    rotatingHolding.value = false;
  }
};

/** 名单按出场次序排列(只含已落位的人;落位预览、分组预览、对战树共用) */
const rosterRows = computed<any[]>(() => [...seatItems.value].sort((a, b) => Number(a.seedRank ?? 0) - Number(b.seedRank ?? 0)));

const onDragStartItem = (idx: number, e?: DragEvent) => {
  dragIndex.value = idx;
  e?.dataTransfer?.setData('text/plain', String(seatItems.value[idx]?.sourceCompetitorId ?? idx));
  if (e?.dataTransfer) e.dataTransfer.effectAllowed = 'move';
};

const onHoldingDragStart = (idx: number, e?: DragEvent) => {
  dragHoldingIndex.value = idx;
  e?.dataTransfer?.setData('text/plain', String(holdingItems.value[idx]?.sourceCompetitorId ?? idx));
  if (e?.dataTransfer) e.dataTransfer.effectAllowed = 'move';
};

const onDragEnd = () => {
  dragIndex.value = null;
  hoverIndex.value = null;
  dragHoldingIndex.value = null;
  holdingHover.value = false;
  arenaDragIndex.value = null;
  arenaHoverIndex.value = null;
  bracketDragItem.value = null;
  bracketDropKey.value = '';
};

/** 移出名单:人工补入/外卡=撤销该条调整,来源带入=记一条移出 */
/** 移出确认弹窗:可选「后续的人顶上」或「留下空位」 */
const removeDialogVisible = ref(false);
const removeDialogItem = ref<any>(null);
/** 被移出者原来的种子位(供弹窗说明) */
const removeDialogSeed = computed(() => Number(removeDialogItem.value?.seedRank) || 0);

const askRemoveItem = async (item: any) => {
  if (!item || !rowAdjustable(item)) return;
  // 待落位的人没有座位号,"后续的人顶上 / 留下空位"都无从谈起:直接确认移出,不再弹两个选项
  if (!(Number(item.seedRank) > 0)) {
    try {
      await ElMessageBox.confirm(`把「${item.name || '未命名'}」从待落位区移出?这个人不会再进本赛段名单。`, '移出名单', {
        type: 'warning',
        confirmButtonText: '移出',
        cancelButtonText: '取消'
      });
    } catch {
      return;
    }
    await removeItem(item);
    return;
  }
  removeDialogItem.value = item;
  removeDialogVisible.value = true;
};

/**
 * 执行移出。
 *
 * @param fillGap true=后面的人整体顶上一位;false=原地留空位(后面的不动)。
 *                只对"有座位号"的人生效:没有座位号的人本来就占不到座位。
 */
const removeItem = async (item: any, fillGap = false) => {
  const p = firstRoster.value;
  if (!p || !item) return;
  try {
    // 移出意图:谁被移出、要不要"后面的人顶上一位"由后端处理,返回最新名单
    const resp: any = await removeRosterRows(p.id, {
      ids: item.overrideId != null ? [item.overrideId] : undefined,
      sourceCompetitorIds: item.overrideId == null && item.sourceCompetitorId != null ? [item.sourceCompetitorId] : undefined,
      fillGap: fillGap && Number(item.seedRank) > 0
    });
    applyPreview(resp?.data);
  } catch (e: any) {
    notifyError(e, '移出失败');
    await refreshOverrideTargets();
  }
};

const confirmRemoveItem = async (fillGap: boolean) => {
  const item = removeDialogItem.value;
  removeDialogVisible.value = false;
  removeDialogItem.value = null;
  await removeItem(item, fillGap);
};

/** 落到座位列表:把拖动的行移到目标行的座位(占位者对调);从待落位区拖进来则落到该座位 */
const onDropToRoster = async (idx: number) => {
  if (rosterReadonly.value) return;
  if (dragHoldingIndex.value != null) {
    await dropHoldingIntoSeat(idx);
    return;
  }
  if (dragIndex.value == null) return;
  const moved = seatItems.value[dragIndex.value];
  const target = seatItems.value[idx];
  onDragEnd();
  if (!moved || !target || moved === target) return;
  if (!rowAdjustable(target)) {
    ElMessage.warning(`「${target.name || '该选手'}」来自还没结束的赛段,现在不能挪动`);
    return;
  }
  await submitMove(moved, Number(target.seedRank));
};

/**
 * 把待落位的人放到指定座位号。
 * 目标座位是空的:直接落座(行为不变);目标座位有人:弹出与「加人」同一套的「插入 / 替换」选择,
 * 取消则什么都不变。
 */
const placeHoldingAtSeed = async (moved: any, seed: number) => {
  if (!moved || !(seed > 0)) return;
  const occupant = listItems.value.find((it) => Number(it.seedRank) === seed && it !== moved);
  if (occupant && !rowAdjustable(occupant)) {
    ElMessage.warning(`第 ${seed} 位的「${occupant.name || '选手'}」来自还没结束的赛段,现在不能挪动`);
    return;
  }
  if (!occupant) {
    await submitMove(moved, seed);
    return;
  }
  dropChoiceMoved.value = moved;
  dropChoiceOccupant.value = occupant;
  dropChoiceSeed.value = seed;
  // 上游还有赛段没结束:与加人一致,不能插入(会推动后面的人),只能替换
  // 拖动弹窗默认「替换」(与加人弹窗默认「插入」独立;用户拍板)
  dropChoicePlacement.value = 'REPLACE';
  dropChoiceVisible.value = true;
};

/** 拖到有人座位的「插入 / 替换」弹窗(语义同加人:插入=后面的人后移,替换=被替换的人进待落位区) */
const dropChoiceVisible = ref(false);
const dropChoiceMoved = ref<any>(null);
const dropChoiceOccupant = ref<any>(null);
const dropChoiceSeed = ref(0);
const dropChoicePlacement = ref<'INSERT' | 'REPLACE'>('REPLACE');
const dropChoiceSubmitting = ref(false);
const dropPlacementBtnClass = (mode: 'INSERT' | 'REPLACE') =>
  dropChoicePlacement.value === mode
    ? 'border-amber-500/60 text-amber-400 bg-amber-500/10'
    : 'border-neutral-700 text-neutral-400 hover:text-neutral-200';

const cancelDropChoice = () => {
  dropChoiceVisible.value = false;
  dropChoiceMoved.value = null;
  dropChoiceOccupant.value = null;
};

const confirmDropChoice = async () => {
  const moved = dropChoiceMoved.value;
  const seed = dropChoiceSeed.value;
  if (!moved || !(seed > 0)) {
    cancelDropChoice();
    return;
  }
  // 与加人一致:上游未就绪时不能插入(会推动后面的人);不发请求,强制改成替换让导播再确认
  if (dropChoicePlacement.value === 'INSERT' && rosterWaitingSource.value) {
    ElMessage.warning('上游还有赛段没结束:现在只能替换,不能插入');
    dropChoicePlacement.value = 'REPLACE';
    return;
  }
  dropChoiceSubmitting.value = true;
  try {
    await submitMove(moved, seed, dropChoicePlacement.value);
  } finally {
    dropChoiceSubmitting.value = false;
    cancelDropChoice();
  }
};

/** 待落位的人拖到座位列表的某一行 → 落到该行的座位号 */
const dropHoldingIntoSeat = async (idx: number) => {
  const from = dragHoldingIndex.value;
  const moved = from == null ? null : holdingItems.value[from];
  const seed = Number(seatItems.value[idx]?.seedRank) || 0;
  onDragEnd();
  if (!moved || seed <= 0) return;
  await placeHoldingAtSeed(moved, seed);
};

/** 待落位的人拖到空位行 → 直接落到该座位号 */
const onDropHoldingToEmptySlot = async (seed: number) => {
  if (rosterReadonly.value) return;
  const from = dragHoldingIndex.value;
  const moved = from == null ? null : holdingItems.value[from];
  onDragEnd();
  if (!moved) return;
  await placeHoldingAtSeed(moved, Number(seed));
};

/** 名单里的人(座位列表 / 擂台赛出场队列 / 对战树格子)拖回待落位区(没有座位号) */
const onDropToHolding = async () => {
  holdingHover.value = false;
  if (rosterReadonly.value) return;
  const fromSeat = dragIndex.value;
  const fromArena = arenaDragIndex.value;
  const moved = fromSeat != null ? seatItems.value[fromSeat] : fromArena != null ? rosterRows.value[fromArena] : bracketDragItem.value;
  onDragEnd();
  if (!moved) return;
  // 拖回待落位区 = 摘掉座位号;空出来的座位由后端补成空位行(其他座位不动)
  await submitMove(moved, null);
};

// ---- 擂台赛出场队列:拖动调整出场顺序(1 号位=擂主) ----
const onArenaDragStart = (idx: number, e?: DragEvent) => {
  arenaDragIndex.value = idx;
  e?.dataTransfer?.setData('text/plain', String(rosterRows.value[idx]?.sourceCompetitorId ?? idx));
  if (e?.dataTransfer) e.dataTransfer.effectAllowed = 'move';
};

/** 落到某一行 = 插到该位置;队列位置即出场顺序,拖动后按 1..N 重新编号 */
const onDropToArena = async (idx: number) => {
  if (dragHoldingIndex.value != null) {
    // 待落位的人放到擂台出场队列的某一位置:落到该位置的座位号,原占位者回待落位区
    const moved = holdingItems.value[dragHoldingIndex.value];
    const seed = Number(rosterRows.value[idx]?.seedRank) || 0;
    onDragEnd();
    if (!moved || seed <= 0) return;
    await placeHoldingAtSeed(moved, seed);
    return;
  }
  const from = arenaDragIndex.value;
  arenaDragIndex.value = null;
  arenaHoverIndex.value = null;
  if (from == null || from === idx || rosterReadonly.value) {
    return;
  }
  const moved = rosterRows.value[from];
  const target = rosterRows.value[idx];
  if (!moved || !target || moved === target) return;
  if (!rowAdjustable(target)) {
    ElMessage.warning(`「${target.name || '该选手'}」来自还没结束的赛段,现在不能挪动`);
    return;
  }
  // 出场顺序 = 座位号:移到目标行的座位,占位者换到原座位
  await submitMove(moved, Number(target.seedRank));
};

// ---- 加人弹窗:输入姓名(外卡) / 从其他赛段选人 ----
const addDialogVisible = ref(false);
const addMode = ref<'name' | 'stage' | 'player'>('name');
const addName = ref('');
const addStageId = ref('');
const addPersonId = ref('');
const addStagePeople = ref<any[]>([]);
const addStages = ref<any[]>([]);
const addPlayerId = ref('');
const addPlayers = ref<any[]>([]);
const addSubmitting = ref(false);
/** 加入位置:INSERT 插入到指定位置(顶位,后面的人后移)/ REPLACE 替换指定的人或空位 / HOLDING 加到待落座区 */
const addPlacement = ref<'INSERT' | 'REPLACE' | 'HOLDING'>('INSERT');
const addReplaceKey = ref('');

/** 名单项唯一键(源选手或人工新增行) */
const itemKeyOf = (it: any): string => (it?.overrideId != null ? 'o' + it.overrideId : 'c' + (it?.sourceCompetitorId ?? ''));
/** 名单是否已满(满了则不能直接加到末尾) */
const rosterFull = computed(() => {
  const cap = Number(overridePreview.value?.capacity || 0);
  return cap > 0 && listItems.value.length >= cap;
});
const placementBtnClass = (mode: 'INSERT' | 'REPLACE' | 'HOLDING') =>
  addPlacement.value === mode ? 'border-amber-500/60 text-amber-400 bg-amber-500/10' : 'border-neutral-700 text-neutral-400 hover:text-neutral-200';

const openAddDialog = () => {
  addMode.value = 'name';
  addName.value = '';
  addStageId.value = '';
  addPersonId.value = '';
  addStagePeople.value = [];
  addPlayerId.value = '';
  addPlayers.value = [];
  // 默认:满员时插到第 1 位(等于原「顶前」),未满时插到最后一个之前
  const lastItem = listItems.value[listItems.value.length - 1];
  addReplaceKey.value = rosterFull.value ? (listItems.value.length > 0 ? itemKeyOf(listItems.value[0]) : '') : lastItem ? itemKeyOf(lastItem) : '';
  // 上游还有赛段没结束:加人只能到待落座区
  addPlacement.value = rosterWaitingSource.value ? 'HOLDING' : 'INSERT';
  addDialogVisible.value = true;
};

/** 本赛事推进链上位于目标赛段之前的赛段(可从中取人) */
const loadAddStages = async () => {
  if (addStages.value.length > 0) return;
  const target = targetStage.value;
  if (!target) return;
  try {
    const resp: any = await listStage({ tournamentId: target.tournamentId, pageNum: 1, pageSize: 200 } as any);
    const all: any[] = resp?.data || [];
    const byId = new Map(all.map((s) => [String(s.id), s]));
    const out: any[] = [];
    const seen = new Set<string>();
    let cur: any = byId.get(String(target.prevStageId));
    while (cur && !seen.has(String(cur.id))) {
      seen.add(String(cur.id));
      out.unshift(cur);
      cur = byId.get(String(cur.prevStageId));
    }
    addStages.value = out;
  } catch {
    addStages.value = [];
  }
};

const switchToStageMode = async () => {
  addMode.value = 'stage';
  await loadAddStages();
};

const loadAddStagePeople = async () => {
  addPersonId.value = '';
  addStagePeople.value = [];
  if (!addStageId.value) return;
  const inList = new Set(listItems.value.map((i) => String(i.sourceCompetitorId)));
  try {
    const resp: any = await listCompetitor({ stageId: addStageId.value, pageNum: 1, pageSize: 1000 } as any);
    const rows: any[] = resp.data?.rows ?? resp.data?.data ?? resp.data ?? [];
    addStagePeople.value = rows
      .filter((c) => !inList.has(String(c.id)) && c.outcomeStatus !== 'WITHDRAWN')
      // 擂台赛只收「晋级进来的人」:淘汰/落选的不出现在可选列表里
      .filter((c) => targetMode.value !== 'ARENA' || c.outcomeStatus === 'ADVANCE')
      .sort((a, b) => (a.finalRank || 9999) - (b.finalRank || 9999));
  } catch {
    addStagePeople.value = [];
  }
};

/** 选手库选项文案:名字 + 是否已有参赛记录(已签到的按参赛记录加,否则按外卡挂到选手档案) */
const playerOptionLabel = (p: any): string => `${p.name}${p.competitorId != null ? ' · 已有参赛记录' : ''}`;

/** 本次选中的选手库选手 */
const selectedPlayer = computed<any>(() => addPlayers.value.find((p) => String(p.id) === String(addPlayerId.value)) || null);

const switchToPlayerMode = async () => {
  addMode.value = 'player';
  await loadAddPlayers();
};

/** 本赛事选手库:去掉已经在名单里的人(按选手ID或他的参赛方ID判重) */
const loadAddPlayers = async () => {
  addPlayerId.value = '';
  const target = targetStage.value;
  if (!target?.tournamentId) {
    addPlayers.value = [];
    return;
  }
  const usedPlayerIds = new Set(listItems.value.flatMap((i) =>
    i.playerId != null ? [String(i.playerId)] : (i.members || []).map((p: any) => String(p.playerId))
  ));
  const usedCompetitorIds = new Set(listItems.value.filter((i) => i.sourceCompetitorId != null).map((i) => String(i.sourceCompetitorId)));
  try {
    const resp: any = await listPlayer({ tournamentId: target.tournamentId, pageNum: 1, pageSize: 1000 } as any);
    const rows: any[] = resp?.data?.rows ?? resp?.data?.data ?? resp?.data ?? [];
    addPlayers.value = rows
      .filter((p) => !usedPlayerIds.has(String(p.id)))
      .filter((p) => p.competitorId == null || !usedCompetitorIds.has(String(p.competitorId)))
      .filter((p) => p.competitorVo?.outcomeStatus !== 'WITHDRAWN')
      .sort((a, b) => String(a.name || '').localeCompare(String(b.name || ''), 'zh-Hans-CN'));
  } catch {
    addPlayers.value = [];
  }
};

const submitAdd = async () => {
  const p = firstRoster.value;
  if (!p) return;
  if (addMode.value === 'name' && !addName.value.trim()) {
    ElMessage.warning('请填写姓名');
    return;
  }
  if (addMode.value === 'stage' && !addPersonId.value) {
    ElMessage.warning('请选择要加入的人员');
    return;
  }
  if (addMode.value === 'player' && !addPlayerId.value) {
    ElMessage.warning('请选择要加入的选手');
    return;
  }
  if (addPlacement.value === 'REPLACE' && !addReplaceKey.value) {
    ElMessage.warning('请选择要替换的人或空位');
    return;
  }
  if (addPlacement.value === 'INSERT' && !addReplaceKey.value) {
    ElMessage.warning('请选择插到谁前面');
    return;
  }
  addSubmitting.value = true;
  try {
    // 上游还有赛段没结束:忽略所选落位方式,强制加到待落座区(后端同样只允许待落座)
    if (rosterWaitingSource.value) {
      addPlacement.value = 'HOLDING';
    }
    // 1) 先腾位置
    //  - 替换:移出被替换的那个人(也可以选空位,那就谁都不动)
    //  - 插入且名单已满:挤出最后一名(插到第 1 位时等价于"顶前,最后一名出去")
    const replaceToSlot = addPlacement.value === 'REPLACE' && addReplaceKey.value.startsWith('slot:');
    const replacedIndex = replaceToSlot ? -1 : listItems.value.findIndex((it) => itemKeyOf(it) === addReplaceKey.value);
    const replacedSeed = replaceToSlot
      ? Number(addReplaceKey.value.slice(5)) || 0
      : replacedIndex >= 0
        ? Number(listItems.value[replacedIndex]?.seedRank) || 0
        : 0;
    // 插入:新人占被选中者的位置,他和后面所有人 +1
    if (addPlacement.value === 'INSERT') {
      if (replacedSeed <= 0) {
        ElMessage.warning('请选择插到谁前面');
        return;
      }
    }
    // 被顶掉的人:走"移出意图"(不压缩,后面的人先不动;插入的后移由后端在加人时统一算)
    // 2) 加人 + 落位:座位与"插入后移"都由后端算,直接把返回的最新名单铺上
    const body: any = {};
    if (addMode.value === 'name') {
      // 不再区分个人/选手:选手就是一个参赛方,选手只是多几个成员
      body.op = 'ADD_GUEST';
      body.guestName = addName.value.trim();
      body.guestType = 0;
    } else {
      // 从其他赛段选人:直接引用那个参赛方。
      // 从选手库选人:该选手有参赛记录(=签到过)就按参赛方加,否则按外卡挂到他的选手档案上。
      const picked = selectedPlayer.value;
      const sourceCompetitorId = addMode.value === 'stage' ? addPersonId.value : (picked?.competitorId ?? '');
      if (sourceCompetitorId) {
        // 之前被手工移出过的人:加回来 = 撤销那条移出(先撤销,再按新座位落位)
        const removed = overridesOf(p).filter(
          (o) => o.op === 'REMOVE' && o.sourceCompetitorId != null && String(o.sourceCompetitorId) === String(sourceCompetitorId)
        );
        if (removed.length > 0) {
          await deleteRosterOverrides(
            p.id,
            removed.map((o) => o.id)
          );
        }
        body.op = 'ADD_SOURCE';
        body.sourceCompetitorId = sourceCompetitorId;
      } else {
        body.op = 'ADD_GUEST';
        body.playerId = picked?.id ?? null;
        body.guestName = picked?.name ?? '';
        body.guestType = 0;
      }
    }
    if (addPlacement.value === 'HOLDING') {
      // 加到待落座区:不占座位号,后续由导播拖到座位
      body.placement = 'HOLDING';
    } else if (replacedSeed > 0) {
      body.seedRank = replacedSeed;
      body.placement = addPlacement.value === 'INSERT' ? 'INSERT' : 'REPLACE';
    }
    const resp: any = await addRosterRow(p.id, body);
    applyPreview(resp?.data);
    await loadRosters();
    ElMessage.success(
      addPlacement.value === 'HOLDING'
        ? '已加入待落座区,拖到座位后生效'
        : addPlacement.value === 'INSERT'
          ? `已插入第 ${replacedSeed} 位,后面的人依次后移`
          : '已替换入名单'
    );
    addDialogVisible.value = false;
  } catch (e: any) {
    notifyError(e, '加入名单失败');
  } finally {
    addSubmitting.value = false;
  }
};

const entryTagLabel = (tag?: string): string => {
  const map: Record<string, string> = {
    ADVANCE: '晋级',
    REVIVE: '复活',
    GUEST: '外卡'
  };
  return (tag && map[tag]) || tag || '';
};

const refreshOverrideTargets = async () => {
  const p = firstRoster.value;
  if (!p) {
    overridePreview.value = null;
    listItems.value = [];
    return;
  }
  try {
    const resp: any = await getRosterPreview(p.id);
    applyPreview(resp?.data);
  } catch {
    listItems.value = [];
  }
};

/** 用后端返回的名单预览整份替换本地状态(移动接口的返回值就是它) */
const applyPreview = (data: any) => {
  overridePreview.value = data || null;
  listItems.value = (data?.items || []).map((i: any) => ({ ...i }));
};

/**
 * 移动意图:告诉后端"把谁移到哪个座位"(targetSeed 为空 = 移到待落位区),
 * 座位计算、占位者换位、空位补全由后端做,再用返回的最新名单整份刷新。
 * 前端不再自己算种子位、也不整单回传。
 */
const submitMove = async (item: any, targetSeed: number | null, placement?: 'INSERT' | 'REPLACE') => {
  const p = firstRoster.value;
  if (!p || !item) return;
  const seed = Number(targetSeed) > 0 ? Number(targetSeed) : null;
  try {
    const resp: any = await moveRosterRow(p.id, {
      overrideId: item.overrideId ?? undefined,
      sourceCompetitorId: item.sourceCompetitorId ?? undefined,
      targetSeed: seed ?? undefined,
      toHolding: seed == null,
      placement: seed != null ? placement : undefined
    });
    applyPreview(resp?.data);
  } catch (e: any) {
    notifyError(e, '移动失败');
    await refreshOverrideTargets();
  }
};

const modeLabel = (mode?: string): string => (mode && modeLabelMap[mode]) || mode || '';

const statusLabel = (status?: string): string => {
  const map: Record<string, string> = {
    DRAFT: '规划中',
    GAMING: '进行中',
    SETTLED: '已结束',
    DISCARD: '已取消'
  };
  return (status && map[status]) || status || '';
};

const loadSourceConfig = async () => {
  try {
    const resp: any = await getStage(props.sourceStageId);
    sourceStage.value = resp.data;
    const rule = JSON.parse(sourceStage.value.ruleConfig || '{}');
    const t = rule.transition || {};
    await loadPendingAdvancers();
  } catch {
    console.warn('加载转场配置失败');
  }
};

/** 加载来源赛段中处于待定(同分)状态的参赛者 */
const loadPendingAdvancers = async () => {
  if (!sourceStage.value || sourceStage.value.stageMode !== 'RANK') {
    pendingAdvancers.value = [];
    selectedAdvanceIds.value = [];
    return;
  }
  try {
    const resp: any = await listCompetitor({
      stageId: sourceStage.value.id,
      pageNum: 1,
      pageSize: 1000
    });
    const rows: any[] = resp.data?.rows ?? resp.data?.data ?? [];
    pendingAdvancers.value = rows.filter((c) => c.outcomeStatus === 'PENDING');
    selectedAdvanceIds.value = [];
  } catch {
    pendingAdvancers.value = [];
  }
};

const toggleAdvance = (id: string | number) => {
  const key = String(id);
  const idx = selectedAdvanceIds.value.indexOf(key);
  if (idx >= 0) {
    selectedAdvanceIds.value.splice(idx, 1);
  } else {
    selectedAdvanceIds.value.push(key);
  }
};

const saveAdvancement = async () => {
  if (!sourceStage.value || selectedAdvanceIds.value.length === 0) return;
  advSaving.value = true;
  try {
    await adjustStageAdvancement(sourceStage.value.id, selectedAdvanceIds.value);
    ElMessage.success('同分晋级调整已保存');
    await loadPendingAdvancers();
    await loadRosters();
  } catch (e: any) {
    console.error('保存同分晋级调整失败:', e);
    notifyError(e, '保存失败');
  } finally {
    advSaving.value = false;
  }
};

const loadTargetStage = async () => {
  try {
    const resp: any = await getStage(props.targetStageId);
    targetStage.value = resp.data;
  } catch {
    targetStage.value = null;
  }
};

const nextPowerOfTwo = (v: number) => {
  let p = 1;
  while (p < v) p <<= 1;
  return p;
};

/** 对战树槽位的固定种子序号:SEED 按标准布局表,SEQUENTIAL 相邻配对(2i+1, 2i+2);空位同样编号 */
const slotSeedAt = (pair: any, side: 'left' | 'right') => {
  const i = pair.position - 1;
  if (directPairingMode.value === 'SEED') {
    const bs = nextPowerOfTwo(Math.max(Number(targetStage.value?.teamCountStart) || 0, 2));
    const layout = seedLayout(bs);
    return layout[2 * i + (side === 'left' ? 0 : 1)];
  }
  return 2 * i + (side === 'left' ? 1 : 2);
};

/** 通用两列对战树:按种子号排布为 LEFT/RIGHT 两半区场次(与引擎种子算法一致);
 *  plannedSize 为赛段计划规模(teamCountStart),人数不足时仍铺满完整 bracket,缺位显示空位 */
const computePairs = (list: any[], pairingMode: string, plannedSize = 0) => {
  const sorted = [...list].sort((a, b) => (a.seedRank ?? Number.MAX_SAFE_INTEGER) - (b.seedRank ?? Number.MAX_SAFE_INTEGER));
  const n = sorted.length;
  const size = Math.max(n, plannedSize || 0);
  // 名单还空着时也要按赛段计划铺满空位,让导播提前看到整个对阵框架
  if (n === 0 && (plannedSize || 0) < 2) return [];
  // 按"种子位"取人(不是按数组下标):删人留空位时,空位照常显示为空
  const bySeed = new Map<number, any>();
  sorted.forEach((it) => {
    if (it.seedRank != null) {
      bySeed.set(Number(it.seedRank), it);
    }
  });
  const at = (seedNo: number) => bySeed.get(seedNo) ?? null;
  const out: any[] = [];
  if (pairingMode === 'SEED') {
    const bs = nextPowerOfTwo(Math.max(size, 2));
    const layout = seedLayout(bs);
    const pairCount = Math.max(1, bs / 2);
    const half = Math.ceil(pairCount / 2);
    for (let i = 0; i < pairCount; i++) {
      // SEED 标准种子摆位(与后端 SEED_LAYOUT 一致):第 i 场 = layout[2i] vs layout[2i+1]
      const l = layout[2 * i];
      const r = layout[2 * i + 1];
      out.push({
        position: i + 1,
        zone: i < half ? 'LEFT' : 'RIGHT',
        left: at(l),
        right: at(r),
        leftStatus: at(l) ? 'WINNER' : 'BYE',
        rightStatus: at(r) ? 'WINNER' : 'BYE'
      });
    }
  } else {
    // SEQUENTIAL 同样按向上取整的签表规模铺满(与后端生成/大屏一致,避免非 2 的幂时场次数对不上)
    const pairs = Math.max(1, nextPowerOfTwo(Math.max(size, 2)) / 2);
    const half = Math.ceil(pairs / 2);
    for (let i = 0; i < pairs; i++) {
      out.push({
        position: i + 1,
        zone: i < half ? 'LEFT' : 'RIGHT',
        left: at(2 * i + 1),
        right: at(2 * i + 2),
        leftStatus: at(2 * i + 1) ? 'WINNER' : 'BYE',
        rightStatus: at(2 * i + 2) ? 'WINNER' : 'BYE'
      });
    }
  }
  return out;
};

// ---- 本赛段名单的两列对战树:由名单预览(规则 + 人工调整)驱动 ----
const BRACKET_ZONES = [
  { key: 'LEFT', label: '左半区' },
  { key: 'RIGHT', label: '右半区' }
] as const;
const BRACKET_SIDES = ['left', 'right'] as const;

const bracketPairs = computed<any[]>(() =>
  // 只按已落位的人排对战树:待落位的人还没座位,不能硬塞进签表
  computePairs(seatItems.value, directPairingMode.value, Number(overridePreview.value?.capacity || targetStage.value?.teamCountStart) || 0)
);

const bracketPairsOf = (zone: string) => bracketPairs.value.filter((p) => p.zone === zone);

/** 对战树换位:拖一个位置到另一个位置即交换(名单锁定后不可拖) */
const bracketDragItem = ref<any>(null);
const bracketDropKey = ref('');

const slotKeyOf = (pair: any, side: 'left' | 'right') => `${pair.zone}-${pair.position}-${side}`;

const onBracketSlotDragStart = (item: any, pair: any, side: 'left' | 'right', e: DragEvent) => {
  if (!rowAdjustable(item)) {
    e.preventDefault();
    return;
  }
  bracketDragItem.value = item;
  if (e.dataTransfer) {
    e.dataTransfer.effectAllowed = 'move';
    e.dataTransfer.setData('text/plain', String(item.sourceCompetitorId ?? item.name ?? ''));
  }
};

const onBracketSlotDragOver = (pair: any, side: 'left' | 'right') => {
  if (bracketDragItem.value || dragHoldingIndex.value != null) {
    bracketDropKey.value = slotKeyOf(pair, side);
  }
};

const onBracketSlotDragLeave = (pair: any, side: 'left' | 'right') => {
  if (bracketDropKey.value === slotKeyOf(pair, side)) {
    bracketDropKey.value = '';
  }
};

const onBracketSlotDragEnd = () => {
  bracketDragItem.value = null;
  bracketDropKey.value = '';
};

/** 搬到指定种子位(原位置空出来,后面的不顶上) */
const moveRosterSeed = async (item: any, seed: number) => {
  if (!item || !Number.isFinite(seed) || seed <= 0) return;
  const cap = Number(overridePreview.value?.capacity || 0);
  if (seed > cap && cap > 0) {
    ElMessage.warning(`第 ${seed} 位超出赛段计划人数(${cap})`);
    return;
  }
  // 目标座位有人 → 后端把占位者换到原座位;是空位 → 搬过去(原座位留空)
  await submitMove(item, seed);
};

/** 放到另一个选手上:交换两人的出场位置;放到空位上:搬过去(原位置空着) */
const onBracketSlotDrop = async (pair: any, side: 'left' | 'right') => {
  if (rosterReadonly.value) return;
  if (dragHoldingIndex.value != null) {
    await dropHoldingIntoBracketSlot(pair, side);
    return;
  }
  const from = bracketDragItem.value;
  const to = pair[side];
  const targetSeed = Number(slotSeedAt(pair, side));
  onBracketSlotDragEnd();
  if (!from) {
    return;
  }
  if (to) {
    if (from === to) return;
    await swapRosterSeeds(from, to);
    return;
  }
  await moveRosterSeed(from, targetSeed);
};

/** 待落位的人拖到对战树格子:落到该格的种子位;原占位者回待落位区,其他人的座位不动。 */
const dropHoldingIntoBracketSlot = async (pair: any, side: 'left' | 'right') => {
  const from = dragHoldingIndex.value;
  const moved = from == null ? null : holdingItems.value[from];
  const seed = Number(slotSeedAt(pair, side)) || 0;
  const cap = Number(overridePreview.value?.capacity || 0);
  onDragEnd();
  if (!moved || seed <= 0) return;
  if (cap > 0 && seed > cap) {
    ElMessage.warning(`第 ${seed} 位超出赛段计划人数(${cap})`);
    return;
  }
  await placeHoldingAtSeed(moved, seed);
};

/** 交换两人的出场位置:交换次序后整份顺序落库(位置即出场次序) */
const swapRosterSeeds = async (a: any, b: any) => {
  if (!a || !b || a.seedRank == null || b.seedRank == null) return;
  if (!rowAdjustable(b)) {
    ElMessage.warning(`「${b.name || '该选手'}」来自还没结束的赛段,现在不能挪动`);
    return;
  }
  // "交换"就是一次移动:把 a 移到 b 的座位,后端会把 b 换回 a 原来的座位
  await submitMove(a, Number(b.seedRank));
};

/**
 * 恢复:按来源组规则重建中间层,丢弃本赛段名单上的全部人工调整,
 * 回到"按来源名次自动排列"的原始顺序(位置就是数据,没有单独的 SEED 记录可删)
 */
const clearRosterOrder = async () => {
  const p = firstRoster.value;
  if (!p || rosterReadonly.value) return;
  try {
    await ElMessageBox.confirm('恢复为按来源名次自动排列的原始顺序?这会丢弃本赛段名单上全部人工调整(换位/加人/外卡/剔除)', '恢复顺序', {
      type: 'warning',
      confirmButtonText: '恢复',
      cancelButtonText: '取消'
    });
  } catch {
    return;
  }
  try {
    const res: any = await rebuildStageRoster(p.id);
    if (res?.data === false || res === false) {
      ElMessage.warning('当前名单不可重建(赛段已开赛或来源未结算)');
      return;
    }
    ElMessage.success('已恢复自动顺序');
    await loadRosters();
  } catch (e: any) {
    notifyError(e, '恢复失败');
  }
};

/** 目标赛段模式:决定 GUEST 直入的落位方式 */
const targetMode = computed(() => targetStage.value?.stageMode || '');
const targetModeLabel = computed(() => modeLabelMap[targetMode.value] || targetMode.value || '—');

const targetRuleConfig = computed(() => {
  try {
    return JSON.parse(targetStage.value?.ruleConfig || '{}');
  } catch {
    return {};
  }
});
/** 目标淘汰赛配对模式:与后端 generateMatches 口径一致——
 *  承接上一淘汰赛胜者时强制 SEQUENTIAL(覆盖本赛段配置的 SEED);
 *  否则优先取配置,未配置时按上一赛段推断(海选/排名后=SEED,其余=SEQUENTIAL) */
/** 名单来源赛段(去重) */
const sourceStageIdsOfRoster = computed<string[]>(() => {
  const p = rosters.value[0];
  if (!p) return [];
  return Array.from(
    new Set(
      groupsOfRoster(p)
        .map((g) => g.sourceStageId)
        .filter((id) => id != null)
        .map((id) => String(id))
    )
  );
});

/**
 * 目标赛段的入边(名单来源组)是否都已结算。
 * 中间态能否确认只看"入边对应的赛段是否结束",不看链上前驱——
 * 例如 B圈复活赛依赖的是海选(已结算),而不是链上排在它前面的 A圈复活赛。
 */
const sourcesSettled = computed(() => {
  if (overridePreview.value) return overridePreview.value.ready === true;
  return sourceStage.value?.status === 'SETTLED';
});

/** 中间态标题/文案里的"来源"名字:优先列出入边对应的赛段,无入边时退回链上前驱名 */
const sourceLabel = computed(() => {
  const ids = sourceStageIdsOfRoster.value;
  if (ids.length === 0) return props.sourceStageName;
  return ids.map((id) => sourceNameOf(id)).join(' / ');
});

/**
 * 首轮配对方式:只看本赛段自己的配置(与后端生成对阵、预排同一口径)。
 * 未配置 = 顺序相邻;不按来源赛制、也不按链上前一段推断。
 */
const directPairingMode = computed(() => {
  const m = targetRuleConfig.value?.knockout?.pairingMode;
  if (m && String(m).trim()) {
    return String(m).trim().toUpperCase() === 'SEED' ? 'SEED' : 'SEQUENTIAL';
  }
  // 配对方式只看本赛段配置;未配置 = 顺序相邻。不按来源赛制/链上前一段推断。
  return 'SEQUENTIAL';
});
/** 晋级是否已确认:目标赛段名单快照已物化(唯一口径) */
const advancementConfirmed = computed(() => !!overridePreview.value?.applied || rosters.value.some((p) => p.state === 'CONFIRMED'));

/** 确认名单:规则 + 覆盖合并后整单装配为下一赛段参赛行(唯一流转路径) */
const handleConfirmAdvancement = async () => {
  if (!rostersReadyForApply.value) {
    ElMessage.error('仍有来源未就绪(等待来源赛段结算),暂不能确认名单');
    return;
  }
  if (holdingItems.value.length > 0) {
    ElMessage.error(`还有 ${holdingItems.value.length} 人没落位,请先在中间态把人拖到座位上`);
    return;
  }
  confirmingAdvancement.value = true;
  try {
    await applyStageRoster(props.targetStageId, {
      // 来源(含"选哪些人进来")一律在出口方向配置,中间态只做落位与确认,不再传人工点选
      manualSelections: {}
    });
    ElMessage.success(`已确认名单到「${props.targetStageName}」`);
    emit('confirmed', props.targetStageId);
    await loadAll();
  } catch (e: any) {
    console.error('名单装配失败:', e);
    notifyError(e, '名单装配失败');
  } finally {
    confirmingAdvancement.value = false;
  }
};

/** 海选→首个淘汰赛(SEED 模式)的中间态随机交换入口 */
const isSeedKnockoutTransition = computed(() => ['KNOCKOUT', 'CAPTURE'].includes(targetMode.value || '') && directPairingMode.value === 'SEED');

const loadAll = () => {
  loadSourceConfig();
  loadTargetStage();
  loadRosters();
};

// 切换转场(来源/目标赛段变化)时整体刷新
watch([() => props.sourceStageId, () => props.targetStageId], () => {
  rosterItems.value = null;
  loadAll();
});

const route = useRoute();
const transitionTid = computed(() => {
  const id = route.query.id ?? route.query.tournamentId;
  return id && !Array.isArray(id) ? id : null;
});

/** 赛事事件回调:与本转场(source/target)相关或赛段级事件时刷新,晋级名单/预排实时同步 */
const handleTournamentEvent = (data: any) => {
  if (!data) {
    loadAll();
    return;
  }
  const sid = data.stageId != null ? String(data.stageId) : null;
  const relevant =
    data.type === 'stage' ||
    (sourceStage.value != null && sid === String(sourceStage.value.id)) ||
    (targetStage.value != null && sid === String(targetStage.value.id));
  if (relevant) {
    loadAll();
  }
};

onMounted(() => {
  loadAll();
  if (transitionTid.value != null) {
    subscribeTournamentEvents(transitionTid.value, handleTournamentEvent);
  }
});

onUnmounted(() => {
  if (transitionTid.value != null) {
    unsubscribeTournamentEvents(transitionTid.value, handleTournamentEvent);
  }
});
</script>

<style scoped>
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
</style>

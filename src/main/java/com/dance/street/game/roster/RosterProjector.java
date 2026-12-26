package com.dance.street.game.roster;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.dance.street.game.domain.TCompetitor;
import com.dance.street.game.domain.TMatch;
import com.dance.street.game.domain.TMatchParticipant;
import com.dance.street.game.domain.TStage;
import com.dance.street.game.domain.TStageRosterEntry;
import com.dance.street.game.domain.TStageRosterGroup;
import com.dance.street.game.domain.bo.TStageRosterGroupBo;
import com.dance.street.game.common.enums.OutcomeStatusEnum;
import com.dance.street.game.common.enums.StageModeEnum;
import com.dance.street.game.mapper.TCompetitorMapper;
import com.dance.street.game.mapper.TMatchMapper;
import com.dance.street.game.mapper.TMatchParticipantMapper;
import com.dance.street.game.mapper.TStageMapper;
import com.dance.street.game.mapper.TStageRosterGroupMapper;
import com.dance.street.game.service.TournamentEventNotifier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * 名单来源组存取、边类型判定与晋级切片座位投影(包内模块)。
 */
@Slf4j
@Component
@RequiredArgsConstructor
class RosterProjector {


    private final TCompetitorMapper competitorMapper;
    private final TMatchMapper matchMapper;
    private final TMatchParticipantMapper participantMapper;
    private final TStageMapper stageMapper;

    /** 装配中间结果:或来自某条来源边的人,或一张外卡 */
    public static final class AssembledRow {
        public TCompetitor source;
        /** 这个人是从哪条入边进来的({@code t_stage_roster_group.id});同一来源有多条边时用于区分 */
        public Long sourceGroupId;
        public boolean guest;
        public String guestName;
        public Long guestPlayerId;
        public Long guestType;
        public String guestNumber;
        public Long seedRank;
        public String entryTag;
    }

    /**
     * 多入口判定:<b>入边(来源组行)多于一条</b>时,系统没有依据决定谁坐哪,
     * 于是全部先进"待落位区",由导播在中间态拖到真实座位。
     *
     * <p>"多入口"按<b>边的条数</b>算,不是按不同来源赛段数算:同一个海选按圈配了
     * A圈、B圈两条出口,就是两条入边,两拨人的座号各自从 1 起算、必然重叠
     * (海选落选者是按圈名额累加编号的),只有整单进待落座才不会撞座。</p>
     */
    public boolean multiEntry(List<TStageRosterGroupBo> groups) {
        return isMultiEntry(groups);
    }

    /**
     * 目标赛段中间态的完整投影:整表重建与实时同步共用同一份结果,不再各算一套。
     *
     * @param holding    是否走待落位区(多入口汇合)
     * @param slotCount  座位总数 1..slotCount,每个座位一行实体(BYE/PENDING 也占号)
     * @param bySlot     有人的座位(seatRank -&gt; 人)
     * @param holdingRows 待落位的人(slot=null)
     */
    public record Projection(boolean holding, int slotCount,
                             Map<Long, AssembledRow> bySlot, List<AssembledRow> holdingRows) {
    }

    /**
     * 把"目标赛段的入边规则 + 来源赛段结果"投影成一份完整的中间态。
     *
     * <p>统一规则(与赛制无关,任何赛段、任何衔接都是这一套):</p>
     * <ol>
     *   <li>按出边规则取人({@link #assembleRows});</li>
     *   <li><b>入边只有一条</b> → 自动落座:按出边决定
     *       原样复制或压紧目标座号,1..N 每个座位都有一行实体,轮空不压塌陷;</li>
     *   <li><b>入边 ≥2 条</b>(汇合/多圈)→ 不做座位计算,所有人进待落位区,
     *       座位 1..N 照铺空位实体,由导播在中间态拖入。</li>
     * </ol>
     */
    public Projection project(TStage target, List<TStageRosterGroupBo> groups) {
        int plan = target.getTeamCountStart() == null || target.getTeamCountStart() <= 0
            ? 0 : target.getTeamCountStart().intValue();
        if (multiEntry(groups)) {
            List<AssembledRow> holdingRows = assembleRows(groups);
            int slots = Math.max(plan, holdingRows.size());
            return new Projection(true, slots, Map.of(), holdingRows);
        }
        // 单入边:切片 → 落座/压紧;取人按需惰性读取
        List<AssembledRow> rows = List.of();
        if (!groups.isEmpty()) {
            // 唯一的入口边(MANUAL 边不取人、不算入口);没有入口边则没有规则人
            List<TStageRosterGroupBo> entry = entryEdges(groups);
            if (!entry.isEmpty()) {
                TStageRosterGroupBo edge = entry.get(0);
                rows = exitApply(edge, () -> groupRows(edge), plan);
            }
        }
        int maxAssigned = rows.stream().map(r -> r.seedRank).filter(Objects::nonNull)
            .mapToInt(Long::intValue).max().orElse(0);
        int totalSlots = Math.max(plan, maxAssigned);
        if (totalSlots <= 0) {
            totalSlots = rows.size();
        }
        Map<Long, AssembledRow> bySlot = new LinkedHashMap<>();
        for (AssembledRow r : rows) {
            if (r.seedRank != null && r.seedRank >= 1 && r.seedRank <= totalSlots) {
                bySlot.putIfAbsent(r.seedRank, r);
            }
        }
        // 没有座位号的人 = 来源座号超出本赛段容量(或座位已被占满):进待落座区,不占座位
        List<AssembledRow> overflow = rows.stream().filter(r -> r.seedRank == null).toList();
        return new Projection(false, totalSlots, bySlot, overflow);
    }

    /**
     * 「一条自动边 + 手动边」的手动优先:在自动投影上叠加导播手动的人(origin=MANUAL 的中间层行)。
     *
     * <ul>
     *   <li>手动的人已经有座位 → 座位归他;自动投影里本来坐那个座位的人进待落位区(不顺移,别人座位不动);</li>
     *   <li>同一选手同时被自动边选中、又有手动行 → 只留手动那条,自动边的这条丢掉(座位让空);</li>
     *   <li>手动的人没有座位 → 他本来就在待落位区,与投影无关。</li>
     * </ul>
     *
     * <p>返回新的投影;入参不改。只对带 MANUAL 边的赛段调用,调用方负责判断。</p>
     */
    public Projection manualWins(Projection p, List<TStageRosterEntry> manualRows) {
        if (p.holding() || manualRows == null || manualRows.isEmpty()) {
            return p;
        }
        Set<Long> manualSources = new HashSet<>();
        Set<Long> manualSlots = new HashSet<>();
        for (TStageRosterEntry m : manualRows) {
            if (m.getSourceCompetitorId() != null) {
                manualSources.add(m.getSourceCompetitorId());
            }
            if (m.getSlot() != null) {
                manualSlots.add(m.getSlot());
            }
        }
        Map<Long, AssembledRow> bySlot = new LinkedHashMap<>();
        List<AssembledRow> holdingRows = new ArrayList<>();
        p.bySlot().forEach((seat, r) -> {
            if (r.source != null && manualSources.contains(r.source.getId())) {
                return;                      // 同一选手:手动为准
            }
            if (manualSlots.contains(seat)) {
                r.seedRank = null;           // 座位被手动的人占了:自动的人进待落位区
                holdingRows.add(r);
                return;
            }
            bySlot.put(seat, r);
        });
        for (AssembledRow r : p.holdingRows()) {
            if (r.source != null && manualSources.contains(r.source.getId())) {
                continue;
            }
            holdingRows.add(r);
        }
        return new Projection(false, p.slotCount(), bySlot, holdingRows);
    }

    /**
     * 待落位区粘性:已经在待落位区的人(被手动占座挤下来等)不因对账/重建自动回座,
     * 座位保持空位,等导播拖回去。只应在配了 MANUAL 边的赛段、且 keepManual 的路径调用。
     *
     * <p>没有 MANUAL 边的赛段不要调用(纯自动边被挤就是 bug,保持投影说了算)。</p>
     */
    public Projection stickyHolding(Projection p, Collection<Long> holdingSourceIds) {
        if (p == null || p.holding() || holdingSourceIds == null || holdingSourceIds.isEmpty()) {
            return p;
        }
        Set<Long> sticky = new HashSet<>();
        for (Long id : holdingSourceIds) {
            if (id != null) {
                sticky.add(id);
            }
        }
        if (sticky.isEmpty()) {
            return p;
        }
        Map<Long, AssembledRow> bySlot = new LinkedHashMap<>();
        List<AssembledRow> holdingRows = new ArrayList<>();
        Set<Long> alreadyHolding = new HashSet<>();
        p.bySlot().forEach((seat, r) -> {
            if (r != null && r.source != null && sticky.contains(r.source.getId())) {
                r.seedRank = null;
                holdingRows.add(r);
                alreadyHolding.add(r.source.getId());
                return;
            }
            bySlot.put(seat, r);
        });
        for (AssembledRow r : p.holdingRows()) {
            if (r != null && r.source != null && alreadyHolding.contains(r.source.getId())) {
                continue;
            }
            holdingRows.add(r);
            if (r != null && r.source != null) {
                alreadyHolding.add(r.source.getId());
            }
        }
        return new Projection(false, p.slotCount(), bySlot, holdingRows);
    }

    /**
     * 按来源组规则取人(纯规则口径):人工调整(加人/外卡/剔除/换位)不在这里参与合并——
     * 它们直接改中间层的行,只有"全量重建"这一步才会回到这里从规则重新算。
     */
    public List<AssembledRow> assembleRows(List<TStageRosterGroupBo> groups) {
        return autoCandidateRows(groups);
    }

    /** 场次内下一个可用座位号 */
    public long nextFreeSeed(Set<Long> occupiedSeeds, int plan) {
        if (plan > 0) {
            for (int s = 1; s <= plan; s++) {
                if (!occupiedSeeds.contains((long) s)) {
                    return s;
                }
            }
            return plan + 1L;
        }
        return occupiedSeeds.stream().mapToLong(Long::longValue).max().orElse(0L) + 1L;
    }

    /**
     * 对一条出边执行出口投影:取人 → quota 切片 → 目标边落座(必要时压紧)。
     * 非自动出边返回空列表且不调用候选供应器。
     */
    public List<AssembledRow> exitApply(TStageRosterGroupBo edge,
                                        Supplier<List<TCompetitor>> candidates, int plan) {
        if (!isAutoEdge(edge)) {
            return new ArrayList<>();
        }
        List<AssembledRow> rows = slice(edge, candidates.get());
        assignEdgeSeats(rows, plan, new HashSet<>(), shouldCompact(edge));
        return rows;
    }

    /** 只按出边名额切片并包装成装配行，不分配目标座位。 */
    public List<AssembledRow> sliceEdge(TStageRosterGroupBo edge,
                                        Supplier<List<TCompetitor>> candidates) {
        if (!isAutoEdge(edge)) {
            return new ArrayList<>();
        }
        return slice(edge, candidates.get());
    }

    /**
     * 该出边是否在切片后压紧目标座位。
     *
     * <p>海选/排名来源的名次是累加序号，允许压紧；淘汰等签表来源必须保留空洞座位。</p>
     */
    public boolean shouldCompact(TStageRosterGroupBo edge) {
        if (edge == null || edge.getSourceStageId() == null) {
            return false;
        }
        TStage source = stageMapper.selectById(edge.getSourceStageId());
        if (source == null) {
            return false;
        }
        return StageModeEnum.AUDITION.getCode().equals(source.getStageMode())
            || StageModeEnum.RANK.getCode().equals(source.getStageMode());
    }

    /**
     * 按出边座位规则写入 {@link AssembledRow#seedRank}。
     *
     * @param compact true = 整体下移 minRank-1 压掉前部空档；false = 原样复制来源座号
     */
    public void assignEdgeSeats(List<AssembledRow> rows, int plan,
                                Set<Long> occupiedSeeds, boolean compact) {
        Set<Long> occupied = occupiedSeeds == null ? new HashSet<>() : occupiedSeeds;
        if (compact) {
            compactAssign(rows, plan, occupied);
        } else {
            copyAssign(rows, plan, occupied);
        }
    }

    /** 按出边来源赛制的压紧口径落座。 */
    public void assignEdgeSeats(List<AssembledRow> rows, int plan, TStageRosterGroupBo edge) {
        assignEdgeSeats(rows, plan, new HashSet<>(), shouldCompact(edge));
    }

    /** 按出边 quota 截取候选并包装成装配行（纯计算，不查来源数据）。 */
    private List<AssembledRow> slice(TStageRosterGroupBo edge, List<TCompetitor> candidates) {
        List<AssembledRow> rows = new ArrayList<>();
        int quota = edge.getQuota() != null && edge.getQuota() > 0
            ? edge.getQuota() : Integer.MAX_VALUE;
        int n = 0;
        for (TCompetitor c : candidates) {
            if (n++ >= quota) {
                log.warn("来源组(源赛段 {})配额 {} 已满,剩余候选截断",
                    edge.getSourceStageId(), edge.getQuota());
                break;
            }
            AssembledRow row = new AssembledRow();
            row.source = c;
            row.sourceGroupId = edge.getId();
            row.entryTag = OutcomeStatusEnum.ADVANCE.getCode().equals(c.getOutcomeStatus())
                ? RosterConstants.ENTRY_ADVANCE : RosterConstants.ENTRY_REVIVE;
            rows.add(row);
        }
        return rows;
    }

    /** 海选/排名出口压紧:名次整体下移 min-1，中间空洞保留。 */
    private void compactAssign(List<AssembledRow> rows, int plan, Set<Long> occupied) {
        int minRank = rows.stream()
            .map(r -> r.source == null ? null : r.source.getFinalRank())
            .filter(Objects::nonNull)
            .mapToInt(Long::intValue)
            .min().orElse(1);
        long shift = Math.max(0L, (long) minRank - 1L);
        for (AssembledRow r : rows) {
            Long rank = r.source == null ? null : r.source.getFinalRank();
            Long seat = rank == null ? null : rank - shift;
            if (seat != null && seat >= 1L && (plan <= 0 || seat <= plan) && occupied.add(seat)) {
                r.seedRank = seat;
                continue;
            }
            if (rank != null) {
                r.seedRank = null;
                continue;
            }
            Long free = nextFreeSeedOrNull(occupied, plan);
            r.seedRank = free;
            if (free != null) {
                occupied.add(free);
            }
        }
    }

    /** 签表/默认:原样复制来源座号（空洞即位置）。 */
    private void copyAssign(List<AssembledRow> rows, int plan, Set<Long> occupied) {
        for (AssembledRow r : rows) {
            Long seat = r.source == null ? null : r.source.getFinalRank();
            if (seat != null && seat >= 1L && (plan <= 0 || seat <= plan) && occupied.add(seat)) {
                r.seedRank = seat;
                continue;
            }
            if (seat != null && seat >= 1L && plan > 0 && seat > plan) {
                r.seedRank = null;
                continue;
            }
            Long free = nextFreeSeedOrNull(occupied, plan);
            r.seedRank = free;
            if (free != null) {
                occupied.add(free);
            }
        }
    }

    private Long nextFreeSeedOrNull(Set<Long> occupiedSeeds, int plan) {
        if (plan > 0) {
            for (long seat = 1; seat <= plan; seat++) {
                if (!occupiedSeeds.contains(seat)) {
                    return seat;
                }
            }
            return null;
        }
        return occupiedSeeds.stream().mapToLong(Long::longValue).max().orElse(0L) + 1L;
    }

    /** 按边取人:每个人记住自己来自哪条边(汇合/平行边时中间态要能追溯到入边) */
    private List<AssembledRow> autoCandidateRows(List<TStageRosterGroupBo> groups) {
        Map<Long, AssembledRow> merged = new LinkedHashMap<>();
        for (TStageRosterGroupBo g : groups) {
            // 非自动边返回空,不取人、不落座;多条边取到同一人时先到先得
            for (AssembledRow row : sliceEdge(g, () -> groupRows(g))) {
                merged.putIfAbsent(row.source.getId(), row);
            }
        }
        return new ArrayList<>(merged.values());
    }

    private record PartInfo(String zone, Integer row, Integer rankInMatch, BigDecimal score) {
    }

    /** 按一条来源组的规则与排序取人(出口配置面板的候选列表也用它) */
    public List<TCompetitor> groupRows(TStageRosterGroupBo g) {
        Long sourceStageId = g.getSourceStageId();
        if (sourceStageId == null) {
            return List.of();
        }
        List<TCompetitor> comps = competitorMapper.selectList(Wrappers.<TCompetitor>lambdaQuery()
            .eq(TCompetitor::getStageId, sourceStageId)
            .orderByAsc(TCompetitor::getId));
        List<TMatch> matches = matchMapper.selectList(Wrappers.<TMatch>lambdaQuery()
            .eq(TMatch::getStageId, sourceStageId)
            .orderByAsc(TMatch::getDisplayRow)
            .orderByAsc(TMatch::getId));
        List<Long> matchIds = matches.stream().map(TMatch::getId).toList();
        Map<Long, PartInfo> partByComp = new HashMap<>();
        if (!matchIds.isEmpty()) {
            Map<Long, String> zoneById = matches.stream().collect(Collectors.toMap(TMatch::getId,
                m -> Objects.toString(m.getDisplayZone(), ""), (a, b) -> a));
            Map<Long, Integer> rowById = matches.stream().collect(Collectors.toMap(TMatch::getId,
                m -> m.getDisplayRow() == null ? 0 : m.getDisplayRow().intValue(), (a, b) -> a));
            participantMapper.selectList(Wrappers.<TMatchParticipant>lambdaQuery()
                    .in(TMatchParticipant::getMatchId, matchIds)
                    .isNotNull(TMatchParticipant::getCompetitorId))
                .forEach(p -> partByComp.putIfAbsent(p.getCompetitorId(), new PartInfo(
                    zoneById.get(p.getMatchId()),
                    rowById.get(p.getMatchId()),
                    p.getRankInMatch() == null ? null : p.getRankInMatch().intValue(),
                    p.getScoreValue())));
        }
        List<TCompetitor> groupList = new ArrayList<>();
        for (TCompetitor c : comps) {
            if (!outcomeMatches(c, g.getResultFilter())) {
                continue;
            }
            PartInfo part = partByComp.get(c.getId());
            if (!groupPass(g, c, part, zoneByIdOrder(matches))) {
                continue;
            }
            groupList.add(c);
        }
        groupList.sort(groupComparator(g, partByComp, zoneByIdOrder(matches)));
        return groupList;
    }

    /** 圈序:按场次展示顺序给每个 displayZone 一个序号 */
    public Map<String, Integer> zoneByIdOrder(List<TMatch> matches) {
        Map<String, Integer> order = new HashMap<>();
        int i = 0;
        for (TMatch m : matches) {
            String z = Objects.toString(m.getDisplayZone(), "");
            order.putIfAbsent(z, i++);
        }
        return order;
    }

    /** 圈名归一:ZONE-1 与 "zone-1" 视为同一圈 */
    public String normalizeZone(String zone) {
        return zone == null ? null : (zone.startsWith("ZONE-") ? zone : zone.toUpperCase());
    }

    private boolean outcomeMatches(TCompetitor c, String filter) {
        if (filter == null || RosterConstants.FILTER_ANY.equals(filter)) {
            return !OutcomeStatusEnum.WITHDRAWN.getCode().equals(c.getOutcomeStatus());
        }
        return filter.equals(c.getOutcomeStatus());
    }

    private boolean groupPass(TStageRosterGroupBo g, TCompetitor c, PartInfo part,
                              Map<String, Integer> zoneOrder) {
        boolean needPart = g.getZone() != null || g.getRound() != null || g.getScoreMin() != null
            || g.getScoreMax() != null || Boolean.TRUE.equals(g.getRankByZone());
        if (needPart && part == null) {
            return false;
        }
        if (g.getZone() != null && part != null
            && !Objects.equals(normalizeZone(g.getZone()), part.zone())) {
            return false;
        }
        if (g.getRound() != null && part != null && !Objects.equals(g.getRound(), part.row())) {
            return false;
        }
        if (g.getScoreMin() != null && (part == null || part.score() == null
            || part.score().compareTo(g.getScoreMin()) < 0)) {
            return false;
        }
        if (g.getScoreMax() != null && (part == null || part.score() == null
            || part.score().compareTo(g.getScoreMax()) > 0)) {
            return false;
        }
        if (Boolean.TRUE.equals(g.getRankByZone())) {
            if (part == null || part.rankInMatch() == null) {
                return false;
            }
            int r = part.rankInMatch();
            if (g.getRankStart() != null && r < g.getRankStart()) {
                return false;
            }
            if (g.getRankEnd() != null && r > g.getRankEnd()) {
                return false;
            }
        } else {
            if (g.getRankStart() != null && (c.getFinalRank() == null
                || c.getFinalRank() < g.getRankStart())) {
                return false;
            }
            if (g.getRankEnd() != null && (c.getFinalRank() == null
                || c.getFinalRank() > g.getRankEnd())) {
                return false;
            }
        }
        return true;
    }

    private Comparator<TCompetitor> groupComparator(TStageRosterGroupBo g,
                                                    Map<Long, PartInfo> partByComp,
                                                    Map<String, Integer> zoneOrder) {
        String orderBy = g.getOrderBy();
        if (RosterConstants.ORDER_SCORE.equals(orderBy)) {
            return (a, b) -> {
                BigDecimal sa = partByComp.get(a.getId()) == null ? null : partByComp.get(a.getId()).score();
                BigDecimal sb = partByComp.get(b.getId()) == null ? null : partByComp.get(b.getId()).score();
                int c = sb == null ? (sa == null ? 0 : -1) : (sa == null ? 1 : sb.compareTo(sa));
                return c != 0 ? c : Long.compare(a.getId(), b.getId());
            };
        }
        if (RosterConstants.ORDER_NUMBER.equals(orderBy)) {
            // 兼容旧配置值 NUMBER，但业务统一按来源赛段 seedRank 排序；
            // number 仅保留给历史无 seedRank 的直接构造数据兜底。
            return Comparator.comparingLong((TCompetitor c) ->
                    c.getSeedRank() == null ? parseNumber(c.getNumber()) : c.getSeedRank())
                .thenComparing(TCompetitor::getId);
        }
        if (RosterConstants.ORDER_RANDOM.equals(orderBy)) {
            return Comparator.comparingLong((TCompetitor c) -> Long.hashCode(c.getId()))
                .thenComparing(TCompetitor::getId);
        }
        return (a, b) -> {
            if (g.getZone() != null || Boolean.TRUE.equals(g.getRankByZone())
                || RosterConstants.ORDER_ZONE_RANK.equals(orderBy)
                || RosterConstants.ORDER_ZONE_RANK_ROTATE.equals(orderBy)) {
                PartInfo pa = partByComp.get(a.getId());
                PartInfo pb = partByComp.get(b.getId());
                int za = zoneOrder.getOrDefault(pa == null ? "" : pa.zone(), Integer.MAX_VALUE);
                int zb = zoneOrder.getOrDefault(pb == null ? "" : pb.zone(), Integer.MAX_VALUE);
                if (za != zb) {
                    return Integer.compare(za, zb);
                }
                int ra = pa != null && pa.rankInMatch() != null ? pa.rankInMatch() : Integer.MAX_VALUE;
                int rb = pb != null && pb.rankInMatch() != null ? pb.rankInMatch() : Integer.MAX_VALUE;
                int c = Integer.compare(ra, rb);
                if (c != 0) {
                    return c;
                }
            } else {
                long fa = a.getFinalRank() == null ? Long.MAX_VALUE : a.getFinalRank();
                long fb = b.getFinalRank() == null ? Long.MAX_VALUE : b.getFinalRank();
                int c = Long.compare(fa, fb);
                if (c != 0) {
                    return c;
                }
            }
            return Long.compare(a.getId(), b.getId());
        };
    }

    private long parseNumber(String number) {
        if (number == null) {
            return Long.MAX_VALUE;
        }
        try {
            String n = number.trim().replaceFirst("^G", "");
            if (n.isEmpty() || !n.matches("\\d+")) {
                return Long.MAX_VALUE;
            }
            return Long.parseLong(n);
        } catch (Exception e) {
            return Long.MAX_VALUE;
        }
    }


    // ==================== 来源组存取与边类型口径 ====================


    private final TStageRosterGroupMapper groupMapper;
    private final TournamentEventNotifier tournamentEventNotifier;

    /**
     * 读某赛段的来源组:按行 id 稳定顺序(边之间没有先后语义)。
     *
     * <p>对上层调用点保持了原来的签名,批量场景请用 {@link #groupsOfTargets} 避免 N+1。</p>
     */
    public List<TStageRosterGroupBo> groupsOf(TStage stage) {
        if (stage == null || stage.getId() == null) {
            return List.of();
        }
        return selectGroups(stage.getId());
    }

    public List<TStageRosterGroupBo> selectGroups(Long targetStageId) {
        // 返回可变的 ArrayList:调用方习惯在返回列表上原地增删改(removeGroup/addGroups/...)
        return groupMapper.selectList(Wrappers.<TStageRosterGroup>lambdaQuery()
                .eq(TStageRosterGroup::getTargetStageId, targetStageId)
                .orderByAsc(TStageRosterGroup::getId))
            .stream().map(RosterProjector::toGroupBo)
            .collect(Collectors.toCollection(ArrayList::new));
    }

    /**
     * 是否存在"固定边"(人工边 / 海选按圈边,{@code auto_generated=0}),且以这些赛段为来源或目标。
     * 用于删除守卫:含固定边的赛段不允许直接删除。
     */
    public boolean hasFixedEdgeTouching(Collection<Long> stageIds) {
        List<Long> ids = distinctIds(stageIds);
        if (ids.isEmpty()) {
            return false;
        }
        return groupMapper.selectCount(Wrappers.<TStageRosterGroup>lambdaQuery()
            .and(w -> w.in(TStageRosterGroup::getSourceStageId, ids)
                .or().in(TStageRosterGroup::getTargetStageId, ids))
            .eq(TStageRosterGroup::getAutoGenerated, 0)) > 0;
    }

    /** 以这些赛段为来源的边整体删除(被删赛段的"出边") */
    public int deleteEdgesBySource(Collection<Long> sourceStageIds) {
        List<Long> ids = distinctIds(sourceStageIds);
        if (ids.isEmpty()) {
            return 0;
        }
        return groupMapper.delete(Wrappers.<TStageRosterGroup>lambdaQuery()
            .in(TStageRosterGroup::getSourceStageId, ids));
    }

    /** 以这些赛段为来源的边(被删赛段的"出边") */
    public List<TStageRosterGroup> edgesBySource(Collection<Long> sourceStageIds) {
        List<Long> ids = distinctIds(sourceStageIds);
        if (ids.isEmpty()) {
            return List.of();
        }
        return groupMapper.selectList(Wrappers.<TStageRosterGroup>lambdaQuery()
            .in(TStageRosterGroup::getSourceStageId, ids));
    }

    /** 以这些赛段为目标的边(被删赛段的"入边"),用于原地改挂到后继 */
    public List<TStageRosterGroup> edgesByTarget(Collection<Long> targetStageIds) {
        List<Long> ids = distinctIds(targetStageIds);
        if (ids.isEmpty()) {
            return List.of();
        }
        return groupMapper.selectList(Wrappers.<TStageRosterGroup>lambdaQuery()
            .in(TStageRosterGroup::getTargetStageId, ids));
    }

    /** 原地把一条边改挂到新目标(保留行 id、规则、来源;只改 target) */
    public void retarget(Long edgeId, Long newTargetStageId) {
        if (edgeId == null || newTargetStageId == null) {
            return;
        }
        groupMapper.update(null, Wrappers.<TStageRosterGroup>lambdaUpdate()
            .eq(TStageRosterGroup::getId, edgeId)
            .set(TStageRosterGroup::getTargetStageId, newTargetStageId));
    }

    /** 删除单条边 */
    public void deleteEdge(Long edgeId) {
        if (edgeId != null) {
            groupMapper.deleteById(edgeId);
        }
    }

    private static List<Long> distinctIds(Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        return ids.stream().filter(Objects::nonNull).distinct().toList();
    }

    public List<TStageRosterGroupBo> groupsOfStage(Long targetStageId) {
        return targetStageId == null ? List.of() : selectGroups(targetStageId);
    }

    /** 批量读多个目标赛段的来源组:一次 IN 查询 + 内存分组(替代逐段查询) */
    public Map<Long, List<TStageRosterGroupBo>> groupsOfTargets(Collection<Long> targetStageIds) {
        if (targetStageIds == null || targetStageIds.isEmpty()) {
            return Map.of();
        }
        List<Long> ids = targetStageIds.stream().filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        Map<Long, List<TStageRosterGroupBo>> result = new LinkedHashMap<>();
        for (Long id : ids) {
            result.put(id, new ArrayList<>());
        }
        groupMapper.selectList(Wrappers.<TStageRosterGroup>lambdaQuery()
                .in(TStageRosterGroup::getTargetStageId, ids)
                .orderByAsc(TStageRosterGroup::getId))
            .forEach(g -> result.computeIfAbsent(g.getTargetStageId(), k -> new ArrayList<>())
                .add(toGroupBo(g)));
        return result;
    }

    /** 引用了这些来源赛段的目标赛段 ID(一次查询,替代"扫全表逐个解析 JSON") */
    public Set<Long> targetsReferencing(Collection<Long> sourceStageIds) {
        if (sourceStageIds == null || sourceStageIds.isEmpty()) {
            return Set.of();
        }
        List<Long> ids = sourceStageIds.stream().filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return Set.of();
        }
        return groupMapper.selectList(Wrappers.<TStageRosterGroup>lambdaQuery()
                .in(TStageRosterGroup::getSourceStageId, ids)
                .select(TStageRosterGroup::getTargetStageId))
            .stream().map(TStageRosterGroup::getTargetStageId).filter(Objects::nonNull)
            .collect(Collectors.toSet());
    }

    public void saveGroups(TStage stage, List<TStageRosterGroupBo> groups) {
        saveGroups(stage, groups, stage.getRosterApplied(), stage.getRosterSkipped());
    }

    /**
     * 保存来源组:按 id diff(新增 insert / 已有 update / 缺失 delete),不整包重写。
     *
     * <p>按 id 而不是"删光重插":否则每次保存都会换一遍行 ID,前端手里的 ID 立刻失效。</p>
     */
    public void saveGroups(TStage stage, List<TStageRosterGroupBo> groups, Long applied, Long skipped) {
        replaceGroups(stage, groups);
        TStage upd = new TStage();
        upd.setId(stage.getId());
        upd.setRosterApplied(applied);
        upd.setRosterSkipped(skipped);
        stageMapper.updateById(upd);
    }

    /** 名单(来源组)变更后广播,让大屏/导播台刷新 */
    public void notifyTarget(Long stageId) {
        TStage stage = stageMapper.selectById(stageId);
        if (stage != null) {
            tournamentEventNotifier.notify(stage.getTournamentId(), stageId, null, "stage");
        }
    }

    private void replaceGroups(TStage stage, List<TStageRosterGroupBo> groups) {
        List<TStageRosterGroup> existing = groupMapper.selectList(Wrappers.<TStageRosterGroup>lambdaQuery()
            .eq(TStageRosterGroup::getTargetStageId, stage.getId()));
        Map<Long, TStageRosterGroup> byId = existing.stream()
            .filter(g -> g.getId() != null)
            .collect(Collectors.toMap(TStageRosterGroup::getId, g -> g, (a, b) -> a));
        List<TStageRosterGroupBo> wanted = groups == null ? List.of() : groups;
        Set<Long> kept = new HashSet<>();
        for (TStageRosterGroupBo bo : wanted) {
            TStageRosterGroup row = bo.getId() == null ? null : byId.get(bo.getId());
            if (row == null) {
                groupMapper.insert(newGroupRow(stage, bo));
            } else {
                applyGroupBo(row, bo);
                groupMapper.updateById(row);
                kept.add(row.getId());
            }
        }
        for (TStageRosterGroup row : existing) {
            if (row.getId() != null && !kept.contains(row.getId())) {
                groupMapper.deleteById(row.getId());
            }
        }
    }

    private TStageRosterGroup newGroupRow(TStage stage, TStageRosterGroupBo bo) {
        TStageRosterGroup row = new TStageRosterGroup();
        row.setTournamentId(stage.getTournamentId());
        row.setTargetStageId(stage.getId());
        applyGroupBo(row, bo);
        return row;
    }

    private void applyGroupBo(TStageRosterGroup row, TStageRosterGroupBo bo) {
        row.setSourceStageId(bo.getSourceStageId());
        row.setResultFilter(bo.getResultFilter());
        row.setZone(bo.getZone());
        row.setRoundNo(bo.getRound());
        row.setRankStart(bo.getRankStart());
        row.setRankEnd(bo.getRankEnd());
        row.setRankByZone(Boolean.TRUE.equals(bo.getRankByZone()) ? 1 : 0);
        row.setScoreMin(bo.getScoreMin());
        row.setScoreMax(bo.getScoreMax());
        row.setFillMode(bo.getFillMode() == null ? RosterConstants.FILL_AUTO : bo.getFillMode());
        row.setQuota(bo.getQuota() == null ? 0 : bo.getQuota());
        row.setOrderBy(bo.getOrderBy());
        row.setAutoGenerated(bo.getGenerated() == null ? 0 : bo.getGenerated());
    }

    private static TStageRosterGroupBo toGroupBo(TStageRosterGroup g) {
        TStageRosterGroupBo bo = new TStageRosterGroupBo();
        bo.setId(g.getId());
        bo.setSourceStageId(g.getSourceStageId());
        bo.setResultFilter(g.getResultFilter());
        bo.setZone(g.getZone());
        bo.setRound(g.getRoundNo());
        bo.setRankStart(g.getRankStart());
        bo.setRankEnd(g.getRankEnd());
        bo.setRankByZone(Integer.valueOf(1).equals(g.getRankByZone()));
        bo.setScoreMin(g.getScoreMin());
        bo.setScoreMax(g.getScoreMax());
        bo.setFillMode(g.getFillMode());
        bo.setQuota(g.getQuota());
        bo.setOrderBy(g.getOrderBy());
        bo.setGenerated(g.getAutoGenerated());
        return bo;
    }



    

    /** 是否「按规则自动取人」的边:有来源赛段,且既不是 STREAM 也不是 MANUAL */
    public static boolean isAutoEdge(TStageRosterGroupBo g) {
        return g != null
            && g.getSourceStageId() != null
            && !RosterConstants.FILL_STREAM.equals(g.getFillMode())
            && !RosterConstants.FILL_MANUAL.equals(g.getFillMode());
    }

    public static boolean isManualEdge(TStageRosterGroupBo g) {
        return g != null && RosterConstants.FILL_MANUAL.equals(g.getFillMode());
    }

    /** 名单就绪要等这条边的来源结算吗:有来源赛段且不是 STREAM(AUTO 与带来源的 MANUAL 都要等)。 */
    public static boolean countsForReadiness(TStageRosterGroupBo g) {
        return g != null
            && g.getSourceStageId() != null
            && !RosterConstants.FILL_STREAM.equals(g.getFillMode());
    }

    /** 决定「入口数/自动落座」的边:边表里除 MANUAL 以外的边(AUTO、STREAM)。 */
    public static List<TStageRosterGroupBo> entryEdges(List<TStageRosterGroupBo> groups) {
        return groups == null ? List.of() : groups.stream().filter(g -> !isManualEdge(g)).toList();
    }

    /** 多入口:入口边(不含 MANUAL)多于一条 → 系统无依据排座,全部进待落位区。 */
    public static boolean isMultiEntry(List<TStageRosterGroupBo> groups) {
        return entryEdges(groups).size() > 1;
    }

    /** 边表里是否有 MANUAL 边(有 → 导播手动的人在对账时优先于自动边占座)。 */
    public static boolean hasManualEdge(List<TStageRosterGroupBo> groups) {
        return groups != null && groups.stream().anyMatch(RosterProjector::isManualEdge);
    }

}

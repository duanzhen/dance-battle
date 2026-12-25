package com.dance.street.game.roster;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.dance.street.game.domain.TCompetitor;
import com.dance.street.game.domain.TCompetitorMember;
import com.dance.street.game.domain.TMatch;
import com.dance.street.game.domain.TMatchParticipant;
import com.dance.street.game.domain.TPlayer;
import com.dance.street.game.domain.TStage;
import com.dance.street.game.domain.TStageRosterEntry;
import com.dance.street.game.domain.TStageRosterGroup;
import com.dance.street.game.domain.bo.TStageRosterBo;
import com.dance.street.game.domain.bo.TStageRosterGroupBo;
import com.dance.street.game.domain.bo.TStageRosterMoveBo;
import com.dance.street.game.domain.bo.TStageRosterOrderBo;
import com.dance.street.game.domain.bo.TStageRosterOverrideBo;
import com.dance.street.game.domain.bo.TStageRosterRemoveBo;
import com.dance.street.game.domain.vo.RosterCandidatesVo;
import com.dance.street.game.domain.vo.RosterPreviewItemVo;
import com.dance.street.game.domain.vo.RosterPreviewVo;
import com.dance.street.game.domain.vo.StageParticipantsVo;
import com.dance.street.game.domain.vo.TCompetitorVo;
import com.dance.street.game.domain.vo.TStageRosterOverrideVo;
import com.dance.street.game.domain.vo.TStageRosterVo;
import com.dance.street.game.common.RosterConstants;
import com.dance.street.game.common.RuleConfigHolder;
import com.dance.street.game.common.RuleConfigParser;
import com.dance.street.game.common.StageConstants;

import com.dance.street.game.common.enums.OutcomeStatusEnum;
import com.dance.street.game.common.enums.StageModeEnum;
import com.dance.street.game.mapper.TCompetitorMapper;
import com.dance.street.game.mapper.TCompetitorMemberMapper;
import com.dance.street.game.mapper.TMatchMapper;
import com.dance.street.game.mapper.TMatchParticipantMapper;
import com.dance.street.game.mapper.TPlayerMapper;
import com.dance.street.game.mapper.TStageMapper;
import com.dance.street.game.mapper.TStageRosterEntryMapper;
import com.dance.street.game.stage.StageChain;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.utils.MapstructUtils;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.SQLException;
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
import java.util.stream.Collectors;

/**
 * 赛段名单服务(Roster 模块唯一对外入口):
 * 统一承载名单确认物化、预览/大屏参赛视图、来源组规则维护、人工微调与上下游中间态联动。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class StageRosterService {

    private final TStageMapper stageMapper;
    private final TCompetitorMapper competitorMapper;
    private final TCompetitorMemberMapper competitorMemberMapper;
    private final TPlayerMapper playerMapper;
    private final TMatchMapper matchMapper;
    private final TStageRosterEntryMapper entryMapper;
    private final RosterProjector projector;
    private final RosterEntries entries;
    private final RosterGroups groups;
    private final RosterOverrides overrides;

    // ==================== 1. 名单确认物化(中间态 -> 正式参赛方) ====================

    @Transactional(rollbackFor = Exception.class)
    public int applyRoster(Long targetStageId) {
        TStage target = stageMapper.selectById(targetStageId);
        if (target == null) {
            throw new ServiceException("赛段不存在");
        }
        if (!StageConstants.STAGE_DRAFT.equals(target.getStatus())) {
            throw new ServiceException("仅规划中(DRAFT)的赛段可装配名单,当前: {}", target.getStatus());
        }
        if (groups.isLocked(target)) {
            return 0;
        }
        List<TStageRosterGroupBo> groups = projector.groupsOf(target);
        boolean anyInternal = groups.stream().anyMatch(g -> g.getSourceStageId() != null);
        // 纯签到/人工名单:没有内部来源组,也没有人工加进来的行时,本赛段不带人
        boolean hasManualRows = entryMapper.selectCount(Wrappers.<TStageRosterEntry>lambdaQuery()
            .eq(TStageRosterEntry::getTargetStageId, targetStageId)
            .eq(TStageRosterEntry::getSlotKind, StageConstants.SLOT_PLAYER)) > 0;
        if (!anyInternal && !hasManualRows) {
            return 0;
        }
        long matchCount = matchMapper.selectCount(Wrappers.<TMatch>lambdaQuery()
            .eq(TMatch::getStageId, targetStageId));
        if (matchCount > 0) {
            throw new ServiceException("赛段[{}]已生成对阵,请先重置为草稿后再确认名单", target.getName());
        }
        if (!entries.readyByGroups(groups)) {
            throw new ServiceException("名单来源尚未全部结算,请等待后再确认名单");
        }
        this.groups.assertNoPendingInSources(groups);

        List<TCompetitor> existing = competitorMapper.selectList(Wrappers.<TCompetitor>lambdaQuery()
            .eq(TCompetitor::getStageId, targetStageId)
            .orderByAsc(TCompetitor::getId));
        if (Long.valueOf(1L).equals(target.getIsInitialized()) && !existing.isEmpty()) {
            throw new ServiceException("赛段已初始化,名单已锁定,无法装配");
        }
        int plan = target.getTeamCountStart() != null && target.getTeamCountStart() > 0
            ? target.getTeamCountStart().intValue() : 0;
        Set<String> existingPlayerKeys = memberPlayerKeys(existing);
        Map<Long, TCompetitor> existingBySource = new HashMap<>();
        for (TCompetitor c : existing) {
            if (c.getSourceCompetitorId() != null) {
                existingBySource.put(c.getSourceCompetitorId(), c);
            }
        }

        // 唯一事实:中间层的行(规则生成 + 人工调整都已落在这里)
        List<TStageRosterEntry> players = entries.entriesOf(targetStageId).stream()
            .filter(e -> StageConstants.SLOT_PLAYER.equals(e.getSlotKind()))
            .toList();
        if (players.isEmpty()) {
            log.info("赛段[{}]名单装配:中间层没有可带入的人", targetStageId);
            return 0;
        }
        // 多入口汇合的人先进"待落位区"(没有座位号),必须由导播拖到真实座位上才能确认:
        // 不拦的话这些人会以 seedRank=null 物化进目标层,签表位置全空、对阵直接错。
        long unplaced = players.stream()
            .filter(e -> e.getSlot() == null || e.getSlot() < 1L)
            .count();
        if (unplaced > 0) {
            throw new ServiceException("待落位区还有 {} 人未处理，无法确认名单（请先在中间态把他们拖到座位上）", unplaced);
        }
        if (plan > 0 && players.size() > plan) {
            throw new ServiceException("名单装配 {} 人超出赛段计划 {} 人,请先调整来源组或人工调整后再确认",
                players.size(), plan);
        }
        Set<Long> occupiedSeeds = new HashSet<>();
        for (TCompetitor c : existing) {
            if (c.getSeedRank() != null) {
                occupiedSeeds.add(c.getSeedRank());
            }
        }
        List<Long> sourceIds = players.stream().map(TStageRosterEntry::getSourceCompetitorId)
            .filter(Objects::nonNull).distinct().toList();
        Map<Long, TCompetitor> sourceById = sourceIds.isEmpty() ? Map.of()
            : competitorMapper.selectByIds(sourceIds).stream()
                .collect(Collectors.toMap(TCompetitor::getId, c -> c, (a, b) -> a));
        int created = 0;
        for (TStageRosterEntry e : players) {
            RosterProjector.AssembledRow row = new RosterProjector.AssembledRow();
            row.seedRank = e.getSlot();
            row.entryTag = e.getEntryTag();
            List<Long> playersOfRow;
            if ("GUEST".equals(e.getRefType())) {
                row.guest = true;
                row.guestName = e.getGuestName();
                row.guestPlayerId = e.getPlayerId();
                row.guestType = e.getGuestType();
                row.guestNumber = e.getGuestNumber();
                row.seedRank = e.getSlot();
                playersOfRow = e.getPlayerId() == null ? List.of() : List.of(e.getPlayerId());
            } else {
                TCompetitor src = e.getSourceCompetitorId() == null ? null : sourceById.get(e.getSourceCompetitorId());
                if (src == null || existingBySource.containsKey(src.getId())) {
                    continue;
                }
                row.source = src;
                playersOfRow = memberPlayersOf(List.of(src)).getOrDefault(src.getId(), List.of());
            }
            boolean overlap = false;
            for (Long pid : playersOfRow) {
                if (pid != null && existingPlayerKeys.contains(String.valueOf(pid))) {
                    overlap = true;
                    break;
                }
            }
            if (overlap) {
                log.warn("赛段[{}]装配项与目标赛段已有选手重复,跳过: {}",
                    targetStageId, row.guest ? row.guestName : row.source.getName());
                continue;
            }
            if (plan > 0 && existing.size() + created >= plan) {
                throw new ServiceException("名单装配超出赛段计划 {} 人,请先调整来源组或人工调整后再确认", plan);
            }
            if (row.guest) {
                created += copyGuestIntoStage(target, row, occupiedSeeds);
            } else {
                created += copyIntoStage(target, row.source, occupiedSeeds, playersOfRow, row.seedRank);
            }
        }
        if (created > 0 || !players.isEmpty()) {
            TStage upd = new TStage();
            upd.setId(targetStageId);
            upd.setRosterApplied(1L);
            stageMapper.updateById(upd);
        }
        // 中间层的行与目标层参赛方挂钩:确认后可用于回溯"当时确认了谁"
        // 一次取回本赛段全部带来源的参赛方并建映射,替代逐行 selectOne(32/64 人)
        Map<Long, Long> createdIdBySource = new HashMap<>();
        if (!sourceIds.isEmpty()) {
            for (TCompetitor c : competitorMapper.selectList(Wrappers.<TCompetitor>lambdaQuery()
                .eq(TCompetitor::getStageId, targetStageId)
                .in(TCompetitor::getSourceCompetitorId, sourceIds))) {
                if (c.getSourceCompetitorId() != null) {
                    createdIdBySource.putIfAbsent(c.getSourceCompetitorId(), c.getId());
                }
            }
        }
        for (TStageRosterEntry e : players) {
            if (e.getSourceCompetitorId() == null) {
                continue;
            }
            Long createdId = createdIdBySource.get(e.getSourceCompetitorId());
            if (createdId != null && !Objects.equals(createdId, e.getCompetitorId())) {
                entryMapper.update(null, Wrappers.<TStageRosterEntry>lambdaUpdate()
                    .eq(TStageRosterEntry::getId, e.getId())
                    .set(TStageRosterEntry::getCompetitorId, createdId));
            }
        }
        log.info("赛段[{}]整单装配完成:新增 {} 人(中间层 {} 人)", targetStageId, created, players.size());
        projector.notifyTarget(targetStageId);
        return created;
    }

    /**
     * 把上一赛段的参赛方复制成本赛段的参赛方(带成员行)。
     *
     * @param seedOverride 中间态指定的座位号;为空则取下一个空位
     * @return 新增人数(1;并发下已被别处物化而命中唯一索引时为 0)
     */
    public int copyIntoStage(TStage target, TCompetitor source, Set<Long> occupiedSeeds,
                             List<Long> players, Long seedOverride) {
        int plan = target.getTeamCountStart() != null && target.getTeamCountStart() > 0
            ? target.getTeamCountStart().intValue() : 0;
        long seed;
        if (seedOverride != null) {
            if (occupiedSeeds.contains(seedOverride)) {
                throw new ServiceException(
                    "种子覆盖位[{}]已被占用(已有参赛方或其他晋级者),请先在中间态调整预排位置", seedOverride);
            }
            seed = seedOverride;
        } else {
            seed = projector.nextFreeSeed(occupiedSeeds, plan);
        }
        TCompetitor created = new TCompetitor();
        created.setTenantId(target.getTenantId());
        created.setTournamentId(target.getTournamentId());
        created.setStageId(target.getId());
        created.setSourceCompetitorId(source.getId());
        created.setSourceStageId(source.getStageId());
        created.setFromRoster(1L);
        created.setEntryTag(OutcomeStatusEnum.ADVANCE.getCode().equals(source.getOutcomeStatus())
            ? RosterConstants.ENTRY_ADVANCE : RosterConstants.ENTRY_REVIVE);
        created.setType(source.getType());
        created.setName(source.getName());
        created.setNumber(source.getNumber());
        created.setSeedRank(seed);
        created.setOutcomeStatus(OutcomeStatusEnum.PENDING.getCode());
        created.setRemark(source.getRemark());
        try {
            competitorMapper.insert(created);
        } catch (RuntimeException e) {
            if (!isDuplicateKey(e)) {
                throw e;
            }
            // 并发的另一次"确认名单"已经把同一个来源人物化进本赛段:
            // 它的结果就是我们要的结果,不重复建成员行、不占座。
            log.warn("赛段[{}]物化来源参赛方[{}]时命中唯一索引,视为已由并发请求物化,跳过",
                target.getId(), source.getId());
            return 0;
        }
        for (TCompetitorMember sourceMember : competitorMemberMapper.selectList(
            Wrappers.<TCompetitorMember>lambdaQuery()
                .eq(TCompetitorMember::getCompetitorId, source.getId()))) {
            TCompetitorMember member = new TCompetitorMember();
            member.setTenantId(created.getTenantId());
            member.setTournamentId(created.getTournamentId());
            member.setCompetitorId(created.getId());
            member.setPlayerId(sourceMember.getPlayerId());
            member.setRole(sourceMember.getRole());
            member.setRemark(sourceMember.getRemark());
            competitorMemberMapper.insert(member);
        }
        occupiedSeeds.add(seed);
        return 1;
    }

    /**
     * 是否唯一键冲突:MySQL 经 Spring 翻译成 {@link DuplicateKeyException};
     * SQLite 没有对应的错误码表,翻译后不一定是该类型,所以再按 SQLState 23xxx / 报错文案兜一层。
     */
    public static boolean isDuplicateKey(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof DuplicateKeyException) {
                return true;
            }
            if (t instanceof SQLException sql) {
                String state = sql.getSQLState();
                String msg = sql.getMessage() == null ? "" : sql.getMessage();
                if ((state != null && state.startsWith("23"))
                    || msg.contains("UNIQUE constraint failed")
                    || msg.contains("Duplicate entry")) {
                    return true;
                }
            }
            if (t.getCause() == t) {
                break;
            }
        }
        return false;
    }

    /** 把一张外卡写成目标赛段的参赛方(可选关联选手);号码缺省自动分配 G 开头 */
    public int copyGuestIntoStage(TStage target, RosterProjector.AssembledRow row,
                                  Set<Long> occupiedSeeds) {
        String number = row.guestNumber != null && !row.guestNumber.isBlank()
            ? row.guestNumber : nextGuestNumber(target);
        TCompetitor created = new TCompetitor();
        created.setTenantId(target.getTenantId());
        created.setTournamentId(target.getTournamentId());
        created.setStageId(target.getId());
        created.setFromRoster(1L);
        created.setEntryTag(RosterConstants.ENTRY_GUEST);
        created.setType(row.guestType == null ? 0L : row.guestType);
        created.setName(row.guestName);
        created.setNumber(number);
        created.setSeedRank(row.seedRank);
        created.setOutcomeStatus(OutcomeStatusEnum.PENDING.getCode());
        competitorMapper.insert(created);
        if (row.guestPlayerId != null) {
            TCompetitorMember member = new TCompetitorMember();
            member.setTenantId(target.getTenantId());
            member.setTournamentId(target.getTournamentId());
            member.setCompetitorId(created.getId());
            member.setPlayerId(row.guestPlayerId);
            member.setRole("MEMBER");
            competitorMemberMapper.insert(member);
        }
        occupiedSeeds.add(row.seedRank);
        log.info("赛段[{}]物化外卡[{}](id={}, 号={}, 种子={})",
            target.getId(), row.guestName, created.getId(), number, row.seedRank);
        return 1;
    }

    /** 目标赛段内已有键的选手:已有参赛方关联的选手(用于装配去重) */
    public Set<String> memberPlayerKeys(List<TCompetitor> competitors) {
        if (competitors.isEmpty()) {
            return Set.of();
        }
        List<Long> competitorIds = competitors.stream().map(TCompetitor::getId).toList();
        return competitorMemberMapper.selectList(Wrappers.<TCompetitorMember>lambdaQuery()
                .in(TCompetitorMember::getCompetitorId, competitorIds)
                .select(TCompetitorMember::getPlayerId))
            .stream()
            .map(TCompetitorMember::getPlayerId)
            .filter(Objects::nonNull)
            .map(String::valueOf)
            .collect(Collectors.toSet());
    }

    /** 参赛方 → 关联选手列表(装配时把成员行一起带过去) */
    public Map<Long, List<Long>> memberPlayersOf(List<TCompetitor> competitors) {
        if (competitors.isEmpty()) {
            return Map.of();
        }
        List<Long> competitorIds = competitors.stream().map(TCompetitor::getId).toList();
        return competitorMemberMapper.selectList(Wrappers.<TCompetitorMember>lambdaQuery()
                .in(TCompetitorMember::getCompetitorId, competitorIds)
                .select(TCompetitorMember::getCompetitorId, TCompetitorMember::getPlayerId))
            .stream()
            .collect(Collectors.groupingBy(TCompetitorMember::getCompetitorId,
                Collectors.mapping(TCompetitorMember::getPlayerId, Collectors.toList())));
    }

    /** 外卡号码自动分配:已有号码里取最大数值 +1,前缀 G */
    private String nextGuestNumber(TStage stage) {
        List<String> numbers = competitorMapper.selectList(Wrappers.<TCompetitor>lambdaQuery()
                .eq(TCompetitor::getStageId, stage.getId())
                .select(TCompetitor::getNumber))
            .stream().map(TCompetitor::getNumber).filter(Objects::nonNull).toList();
        long maxNum = 0L;
        for (String number : numbers) {
            if (number.matches("\\d+")) {
                maxNum = Math.max(maxNum, Long.parseLong(number));
            } else if (number.matches("G\\d+")) {
                maxNum = Math.max(maxNum, Long.parseLong(number.substring(1)));
            }
        }
        return "G" + (maxNum + 1);
    }


    // ==================== 2. 预览与大屏参赛名单视图 ====================

    public StageParticipantsVo listStageParticipants(Long stageId) {
        TStage stage = stageId == null ? null : stageMapper.selectById(stageId);
        if (stage == null) {
            throw new ServiceException("赛段不存在");
        }
        StageParticipantsVo vo = new StageParticipantsVo();
        vo.setStageId(stage.getId());
        vo.setStageName(stage.getName());
        vo.setStageMode(stage.getStageMode());
        vo.setStatus(stage.getStatus());
        int plan = stage.getTeamCountStart() == null || stage.getTeamCountStart() <= 0
            ? 0 : stage.getTeamCountStart().intValue();
        vo.setCapacity(plan);

        // 已确认晋级:名单已经物化成真实参赛方,直接读目标层
        if (this.groups.isApplied(stage)) {
            vo.setSource("COMPETITOR");
            List<TCompetitor> comps = competitorMapper.selectList(Wrappers.<TCompetitor>lambdaQuery()
                .eq(TCompetitor::getStageId, stageId)
                .orderByAsc(TCompetitor::getSeedRank)
                .orderByAsc(TCompetitor::getId));
            Map<Long, String> avatars = avatarMapOf(comps.stream()
                .map(TCompetitor::getId).filter(Objects::nonNull).toList());
            int seated = 0;
            for (TCompetitor c : comps) {
                if (OutcomeStatusEnum.WITHDRAWN.getCode().equals(c.getOutcomeStatus())) {
                    continue;   // 退赛的不上大屏,与名单预览同一口径
                }
                StageParticipantsVo.Participant p = new StageParticipantsVo.Participant();
                p.setName(c.getName());
                p.setNumber(c.getNumber());
                p.setType(c.getType());
                p.setSeedRank(c.getSeedRank());
                p.setHolding(c.getSeedRank() == null);
                p.setEntryTag(c.getEntryTag());
                p.setRefType(c.getSourceCompetitorId() != null ? "SOURCE" : "GUEST");
                p.setSourceStageId(c.getSourceStageId());
                p.setOutcomeStatus(c.getOutcomeStatus());
                p.setAvatar(avatars.get(c.getId()));
                vo.getItems().add(p);
                if (c.getSeedRank() != null) {
                    seated++;
                }
            }
            vo.setSeatedCount(seated);
            vo.setHoldingCount(vo.getItems().size() - seated);
            return vo;
        }

        // 尚未确认:读中间层名单(含还没落位的人),大屏不空白
        vo.setSource("ROSTER");
        List<TStageRosterEntry> entries = this.entries.entriesOf(stageId);
        List<Long> sourceIds = entries.stream()
            .filter(e -> StageConstants.SLOT_PLAYER.equals(e.getSlotKind()))
            .map(TStageRosterEntry::getSourceCompetitorId)
            .filter(Objects::nonNull).distinct().toList();
        Map<Long, TCompetitor> sourceById = sourceIds.isEmpty() ? Map.of()
            : competitorMapper.selectByIds(sourceIds).stream()
                .collect(Collectors.toMap(TCompetitor::getId, c -> c, (a, b) -> a));
        Map<Long, String> avatars = avatarMapOf(sourceIds);
        List<StageParticipantsVo.Participant> seatedItems = new ArrayList<>();
        List<StageParticipantsVo.Participant> holdingItems = new ArrayList<>();
        for (TStageRosterEntry e : entries) {
            if (!StageConstants.SLOT_PLAYER.equals(e.getSlotKind())) {
                continue;
            }
            TCompetitor src = e.getSourceCompetitorId() == null ? null
                : sourceById.get(e.getSourceCompetitorId());
            StageParticipantsVo.Participant p = new StageParticipantsVo.Participant();
            p.setSeedRank(e.getSlot());
            p.setHolding(e.getSlot() == null);
            p.setEntryTag(e.getEntryTag());
            p.setRefType(e.getRefType());
            if ("GUEST".equals(e.getRefType())) {
                p.setName(e.getGuestName());
                p.setNumber(e.getGuestNumber());
                p.setType(e.getGuestType());
                p.setAvatar(playerAvatar(e.getPlayerId()));
            } else {
                p.setName(src == null ? null : src.getName());
                p.setNumber(src == null ? null : src.getNumber());
                p.setType(src == null ? null : src.getType());
                p.setSourceStageId(e.getSourceStageId());
                p.setOutcomeStatus(src == null ? null : src.getOutcomeStatus());
                p.setAvatar(e.getSourceCompetitorId() == null ? null : avatars.get(e.getSourceCompetitorId()));
            }
            if (p.getHolding()) {
                holdingItems.add(p);
            } else {
                seatedItems.add(p);
            }
        }
        seatedItems.sort(Comparator.comparing(StageParticipantsVo.Participant::getSeedRank,
            Comparator.nullsLast(Comparator.naturalOrder())));
        vo.getItems().addAll(seatedItems);
        vo.getItems().addAll(holdingItems);
        vo.setSeatedCount(seatedItems.size());
        vo.setHoldingCount(holdingItems.size());
        return vo;
    }

    /** 参赛方头像表:competitor → member → player.avatar(与赛段总览/对阵同一口径) */
    private Map<Long, String> avatarMapOf(Collection<Long> competitorIds) {
        Map<Long, String> out = new HashMap<>();
        if (competitorIds == null || competitorIds.isEmpty()) {
            return out;
        }
        List<TCompetitorMember> members = competitorMemberMapper.selectList(
            Wrappers.<TCompetitorMember>lambdaQuery()
                .in(TCompetitorMember::getCompetitorId, competitorIds));
        if (members.isEmpty()) {
            return out;
        }
        List<Long> playerIds = members.stream().map(TCompetitorMember::getPlayerId)
            .filter(Objects::nonNull).distinct().toList();
        Map<Long, String> avatarByPlayer = new HashMap<>();
        if (!playerIds.isEmpty()) {
            playerMapper.selectList(Wrappers.<TPlayer>lambdaQuery().in(TPlayer::getId, playerIds))
                .forEach(pl -> {
                    if (pl.getAvatar() != null && !pl.getAvatar().isBlank()) {
                        avatarByPlayer.put(pl.getId(), pl.getAvatar());
                    }
                });
        }
        for (TCompetitorMember m : members) {
            String av = m.getPlayerId() == null ? null : avatarByPlayer.get(m.getPlayerId());
            if (av != null && m.getCompetitorId() != null) {
                out.putIfAbsent(m.getCompetitorId(), av);
            }
        }
        return out;
    }

    /** 单个选手头像(外卡行没有参赛方,只能按 playerId 取) */
    private String playerAvatar(Long playerId) {
        if (playerId == null) {
            return null;
        }
        TPlayer pl = playerMapper.selectById(playerId);
        return pl == null ? null : pl.getAvatar();
    }

    public RosterPreviewVo previewAssembled(Long stageId) {
        TStage stage = stageMapper.selectById(stageId);
        if (stage == null) {
            throw new ServiceException("赛段不存在");
        }
        RosterPreviewVo vo = new RosterPreviewVo();
        vo.setStageId(stageId);
        vo.setTargetStageId(stageId);
        List<TStageRosterGroupBo> groups = projector.groupsOf(stage);
        vo.setReady(entries.readyByGroups(groups));
        vo.setApplied(this.groups.isApplied(stage));
        vo.setSkipped(this.groups.isSkipped(stage));
        int plan = stage.getTeamCountStart() == null || stage.getTeamCountStart() <= 0
            ? 0 : stage.getTeamCountStart().intValue();
        vo.setCapacity(plan);
        // 已确认:直接展示落库的名单快照(种子位/来源标签都是真实值);
        // 不能再按规则重算——快照行已占满种子位,重算会把所有人的次序算成计划外
        if (this.groups.isApplied(stage)) {
            List<TCompetitor> snapshot = competitorMapper.selectList(Wrappers.<TCompetitor>lambdaQuery()
                .eq(TCompetitor::getStageId, stageId)
                .orderByAsc(TCompetitor::getSeedRank)
                .orderByAsc(TCompetitor::getId));
            for (TCompetitor c : snapshot) {
                if (OutcomeStatusEnum.WITHDRAWN.getCode().equals(c.getOutcomeStatus())) {
                    continue;
                }
                RosterPreviewItemVo item = new RosterPreviewItemVo();
                item.setSeedRank(c.getSeedRank());
                item.setEntryTag(c.getEntryTag());
                // 已确认的名单是快照:整单只读(与前端 rosterSealed 一致)
                item.setAdjustable(false);
                item.setName(c.getName());
                item.setType(c.getType());
                item.setNumber(c.getNumber());
                item.setOutcomeStatus(c.getOutcomeStatus());
                item.setFinalRank(c.getFinalRank());
                if (c.getSourceCompetitorId() != null) {
                    item.setRefType("SOURCE");
                    item.setSourceCompetitorId(c.getSourceCompetitorId());
                    item.setSourceStageId(c.getSourceStageId());
                } else {
                    item.setRefType("GUEST");
                }
                vo.getItems().add(item);
            }
            return vo;
        }
        // 未确认:直接读中间层——生成/重建时已经算好并落成行,读路径零计算、零重排
        List<TStageRosterEntry> entries = this.entries.entriesOf(stageId);
        if (groups.stream().anyMatch(g -> RosterConstants.FILL_MANUAL.equals(g.getFillMode()))) {
            vo.getWarnings().add("含手动来源组:来源在「赛段配置 · 出口去向」里维护,"
                + "中间态只负责落位与确认(也可用「＋ 加人」人工补人)");
        }
        List<Long> sourceIds = entries.stream()
            .filter(e -> StageConstants.SLOT_PLAYER.equals(e.getSlotKind()))
            .map(TStageRosterEntry::getSourceCompetitorId)
            .filter(Objects::nonNull).distinct().toList();
        // 行级可调整判定:多入口汇合的座位靠导播拖(对账不重排已落好的行),全放开;
        // 单入口自动排座则按来源是否结算:未结算来源的人会被投影重新落座,先锁着
        boolean multiEntry = projector.multiEntry(groups);
        Set<Long> unsettledSources = this.entries.unsettledSourceStageIds(
            entries.stream().map(TStageRosterEntry::getSourceStageId)
                .filter(Objects::nonNull).distinct().toList());
        Map<Long, TCompetitor> sourceById = sourceIds.isEmpty() ? Map.of()
            : competitorMapper.selectByIds(sourceIds).stream()
                .collect(Collectors.toMap(TCompetitor::getId, c -> c, (a, b) -> a));
        long playerCount = 0;
        for (TStageRosterEntry e : entries) {
            if (!StageConstants.SLOT_PLAYER.equals(e.getSlotKind())) {
                continue; // 空位行(BYE/PENDING)不是候选人,但它的座位号照占(见 4.11)
            }
            playerCount++;
            RosterPreviewItemVo item = new RosterPreviewItemVo();
            item.setOverrideId(e.getId());
            item.setEntryTag(e.getEntryTag());
            item.setSeedRank(e.getSlot());
            boolean sourcePending = e.getSourceStageId() != null
                && unsettledSources.contains(e.getSourceStageId());
            item.setSourcePending(sourcePending);
            item.setAdjustable(!sourcePending || multiEntry);
            if ("GUEST".equals(e.getRefType())) {
                item.setRefType("GUEST");
                item.setPlayerId(e.getPlayerId());
                item.setName(e.getGuestName());
                item.setType(e.getGuestType());
                item.setNumber(e.getGuestNumber());
            } else {
                TCompetitor src = e.getSourceCompetitorId() == null ? null
                    : sourceById.get(e.getSourceCompetitorId());
                item.setRefType("SOURCE");
                item.setSourceCompetitorId(e.getSourceCompetitorId());
                item.setSourceStageId(e.getSourceStageId());
                item.setSourceGroupId(e.getSourceGroupId());
                item.setSourceSlot(e.getSourceSlot());
                item.setName(src == null ? null : src.getName());
                item.setType(src == null ? null : src.getType());
                item.setNumber(src == null ? null : src.getNumber());
                item.setOutcomeStatus(src == null ? null : src.getOutcomeStatus());
                item.setFinalRank(src == null ? null : src.getFinalRank());
            }
            vo.getItems().add(item);
        }
        if (plan > 0 && playerCount > plan) {
            vo.getWarnings().add(String.format(
                "装配 %d 人超出赛段计划 %d 人,确认名单前请调整来源组或人工覆盖",
                playerCount, plan));
        }
        long unplaced = entries.stream()
            .filter(e -> StageConstants.SLOT_PLAYER.equals(e.getSlotKind()))
            .filter(e -> e.getSlot() == null || e.getSlot() < 1L)
            .count();
        if (unplaced > 0) {
            vo.getWarnings().add(String.format(
                "待落位区还有 %d 人未处理，无法确认名单：请先在中间态把他们拖到座位上", unplaced));
        }
        return vo;
    }


    // ==================== 3. 来源组(入口/出口边)与赛段拓扑联动 ====================

    public List<TStageRosterVo> listByTarget(Long targetStageId) {
        return groups.listByTarget(targetStageId);
    }

    public Map<Long, List<TStageRosterVo>> listByTargets(Collection<Long> targetStageIds) {
        return groups.listByTargets(targetStageIds);
    }

    public List<TStageRosterVo> listBySource(Long sourceStageId) {
        return groups.listBySource(sourceStageId);
    }

    public List<TStageRosterGroupBo> groupsOfStage(Long targetStageId) {
        return projector.groupsOfStage(targetStageId);
    }

    public TStageRosterVo addGroups(Long targetStageId, TStageRosterBo bo) {
        return groups.addGroups(targetStageId, bo);
    }

    public void removeGroup(Long targetStageId, Long groupId) {
        groups.removeGroup(targetStageId, groupId);
    }

    public void updateGroup(Long targetStageId, Long groupId, TStageRosterGroupBo group) {
        groups.updateGroup(targetStageId, groupId, group);
    }

    public void markSkipped(Long targetStageId) {
        groups.markSkipped(targetStageId);
    }

    public void resetByTarget(Long targetStageId) {
        groups.resetByTarget(targetStageId);
    }

    public RosterCandidatesVo candidates(Long stageId) {
        return groups.candidates(stageId);
    }

    public boolean isRosterReady(Long targetStageId) {
        return groups.isRosterReady(targetStageId);
    }

    public void assertStageStartable(Long targetStageId) {
        groups.assertStageStartable(targetStageId);
    }

    public void ensureRosterForStage(TStage stage) {
        groups.ensureRosterForStage(stage);
    }

    public void reconcileAfterStageInsert(Long previousStageId, Long insertedStageId, Long nextStageId) {
        groups.reconcileAfterStageInsert(previousStageId, insertedStageId, nextStageId);
    }

    public void ensureRosterForSurvivors(Collection<Long> tournamentIds) {
        groups.ensureRosterForSurvivors(tournamentIds);
    }

    public Set<Long> detachStageFromRosterGraph(Long stageId, Long successorId) {
        return groups.detachStageFromRosterGraph(stageId, successorId);
    }

    public int reconcileAfterStageDelete(Collection<Long> affectedTargetIds) {
        return groups.reconcileAfterStageDelete(affectedTargetIds);
    }

    // ==================== 4. 现场人工调整(移位 / 补人 / 剔除 / 排序) ====================

    public List<TStageRosterOverrideVo> listOverrides(Long stageId) {
        return overrides.listOverrides(stageId);
    }

    @Transactional(rollbackFor = Exception.class)
    public RosterPreviewVo moveRosterRow(Long stageId, TStageRosterMoveBo bo) {
        overrides.moveRow(stageId, bo);
        return previewAssembled(stageId);
    }

    @Transactional(rollbackFor = Exception.class)
    public RosterPreviewVo addRosterRow(Long stageId, TStageRosterOverrideBo bo) {
        overrides.addOverride(stageId, bo);
        return previewAssembled(stageId);
    }

    @Transactional(rollbackFor = Exception.class)
    public RosterPreviewVo removeRosterRows(Long stageId, TStageRosterRemoveBo bo) {
        overrides.removeRows(stageId, bo);
        return previewAssembled(stageId);
    }

    public TStageRosterOverrideVo addOverride(Long stageId, TStageRosterOverrideBo bo) {
        return overrides.addOverride(stageId, bo);
    }

    public void updateOverride(Long stageId, Long overrideId, TStageRosterOverrideBo bo) {
        overrides.updateOverride(stageId, overrideId, bo);
    }

    public void deleteOverride(Long stageId, Long overrideId) {
        overrides.deleteOverride(stageId, overrideId);
    }

    public void deleteOverrides(Long stageId, List<Long> overrideIds) {
        overrides.deleteOverrides(stageId, overrideIds);
    }

    public void reorderRoster(Long stageId, List<TStageRosterOrderBo.Item> items) {
        overrides.reorderRoster(stageId, items);
    }

    // ==================== 5. 中间态席位同步 ====================

    public List<TStageRosterEntry> entriesOf(Long targetStageId) {
        return entries.entriesOf(targetStageId);
    }

    public boolean rebuildEntries(Long targetStageId) {
        return entries.rebuildEntries(targetStageId);
    }

    public int rebuildEntriesOfDownstream(Long sourceStageId) {
        return entries.rebuildEntriesOfDownstream(sourceStageId);
    }

    public int settlePendingSeatsOfDownstream(Long sourceStageId) {
        return entries.settlePendingSeatsOfDownstream(sourceStageId);
    }

    public int syncPreAdvance(Long sourceStageId) {
        return entries.syncPreAdvance(sourceStageId);
    }

    public int syncPreAdvance(Long sourceStageId, Collection<Long> competitorIds) {
        return entries.syncPreAdvance(sourceStageId, competitorIds);
    }

    public int clearPreAdvanceFromSource(Long sourceStageId) {
        return entries.clearPreAdvanceFromSource(sourceStageId);
    }
}

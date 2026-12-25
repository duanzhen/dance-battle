package com.dance.street.game.stage;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.dance.street.game.domain.TCompetitor;
import com.dance.street.game.domain.TCompetitorMember;
import com.dance.street.game.domain.TMatch;
import com.dance.street.game.domain.TMatchParticipant;
import com.dance.street.game.domain.TPlayer;
import com.dance.street.game.domain.TStage;
import com.dance.street.game.domain.TStageRosterEntry;
import com.dance.street.game.domain.vo.PreBracketVo;
import com.dance.street.game.domain.vo.StageFlowVo;
import com.dance.street.game.stage.knockout.KnockoutStage;
import com.dance.street.game.common.RuleConfigHolder;
import com.dance.street.game.common.RuleConfigParser;
import com.dance.street.game.common.StageConstants;
import com.dance.street.game.common.enums.StageModeEnum;
import com.dance.street.game.mapper.TCompetitorMapper;
import com.dance.street.game.mapper.TCompetitorMemberMapper;
import com.dance.street.game.mapper.TMatchMapper;
import com.dance.street.game.mapper.TMatchParticipantMapper;
import com.dance.street.game.mapper.TPlayerMapper;
import com.dance.street.game.mapper.TStageMapper;
import com.dance.street.game.roster.StageRosterService;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.utils.StringUtils;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * 赛程流转与预排对阵视图组装(包内组件,由 {@link StageService} 统一对外提供)。
 */
@Component
@RequiredArgsConstructor
class StageFlowQuery {

    private final TStageMapper stageMapper;
    private final TMatchMapper matchMapper;
    private final TMatchParticipantMapper participantMapper;
    private final TCompetitorMapper competitorMapper;
    private final TCompetitorMemberMapper competitorMemberMapper;
    private final TPlayerMapper playerMapper;
    private final StageChain stageChain;
    private final StageRosterService rosterService;

    StageFlowVo getFlowByTournamentId(Long tournamentId, Long stageId) {
        StageFlowVo vo = new StageFlowVo();
        List<TStage> chain = stageChain.orderedChain(tournamentId);
        if (chain.isEmpty()) {
            vo.setStages(List.of());
            return vo;
        }

        vo.setStages(chain.stream().map(s -> {
            StageFlowVo.StageFlowItem item = new StageFlowVo.StageFlowItem();
            item.setId(s.getId());
            item.setName(s.getName());
            item.setStageMode(s.getStageMode());
            item.setStatus(s.getStatus());
            item.setTeamCountStart(s.getTeamCountStart());
            item.setTeamCountEnd(s.getTeamCountEnd());
            item.setIsInitialized(s.getIsInitialized());
            return item;
        }).toList());

        TStage current = stageId == null ? null : chain.stream()
            .filter(s -> Objects.equals(s.getId(), stageId))
            .findFirst().orElse(null);
        if (current == null) {
            current = chain.stream()
                .filter(s -> StageConstants.STAGE_GAMING.equals(s.getStatus()))
                .findFirst().orElse(null);
        }
        if (current == null) {
            return vo;
        }
        vo.setCurrentStageId(current.getId());
        if (!StageConstants.STAGE_GAMING.equals(current.getStatus())) {
            return vo;
        }

        List<TMatch> matches = matchMapper.selectList(Wrappers.<TMatch>lambdaQuery()
            .eq(TMatch::getStageId, current.getId())
            .eq(TMatch::getStatus, StageConstants.MATCH_GAMING)
            .orderByAsc(TMatch::getId));
        if (matches.isEmpty()) {
            return vo;
        }
        TMatch match = matches.get(0);
        StageFlowVo.StageFlowMatch m = new StageFlowVo.StageFlowMatch();
        m.setId(match.getId());
        m.setName(match.getName());
        m.setStatus(match.getStatus());
        m.setMatchMode(match.getMatchMode());
        vo.setCurrentMatch(m);

        List<TMatchParticipant> parts = participantMapper.selectList(Wrappers.<TMatchParticipant>lambdaQuery()
            .eq(TMatchParticipant::getMatchId, match.getId())
            .orderByAsc(TMatchParticipant::getDisplaySlotIndex));
        List<Long> compIds = parts.stream()
            .map(TMatchParticipant::getCompetitorId)
            .filter(Objects::nonNull).distinct().toList();
        Map<Long, String> avatarMap = new HashMap<>();
        if (!compIds.isEmpty()) {
            List<TCompetitorMember> members = competitorMemberMapper.selectList(Wrappers.<TCompetitorMember>lambdaQuery()
                .in(TCompetitorMember::getCompetitorId, compIds));
            if (!members.isEmpty()) {
                List<Long> playerIds = members.stream()
                    .map(TCompetitorMember::getPlayerId).filter(Objects::nonNull).distinct().toList();
                Map<Long, String> playerAvatar = playerMapper.selectList(Wrappers.<TPlayer>lambdaQuery()
                        .in(TPlayer::getId, playerIds))
                    .stream()
                    .filter(p -> StringUtils.isNotBlank(p.getAvatar()))
                    .collect(Collectors.toMap(TPlayer::getId, TPlayer::getAvatar, (a, b) -> a));
                for (TCompetitorMember mem : members) {
                    String av = playerAvatar.get(mem.getPlayerId());
                    if (StringUtils.isNotBlank(av)) {
                        avatarMap.putIfAbsent(mem.getCompetitorId(), av);
                    }
                }
            }
        }
        Map<Long, String> compNameById = new HashMap<>();
        if (!compIds.isEmpty()) {
            for (TCompetitor c : competitorMapper.selectByIds(compIds)) {
                compNameById.put(c.getId(), c.getName());
            }
        }
        vo.setCurrentMatchParticipants(parts.stream().map(p -> {
            StageFlowVo.StageFlowParticipant sp = new StageFlowVo.StageFlowParticipant();
            sp.setCompetitorId(p.getCompetitorId());
            sp.setAvatar(avatarMap.get(p.getCompetitorId()));
            sp.setDisplaySlotIndex(p.getDisplaySlotIndex());
            sp.setSlotKind(p.getSlotKind());
            sp.setScoreValue(p.getScoreValue());
            sp.setRankInMatch(p.getRankInMatch());
            sp.setOutcomeStatus(p.getOutcomeStatus());
            if (p.getCompetitorId() != null) {
                sp.setCompetitorName(compNameById.getOrDefault(p.getCompetitorId(), "选手 " + p.getCompetitorId()));
            } else {
                sp.setCompetitorName(StageConstants.SLOT_BYE.equals(p.getSlotKind()) ? "轮空" : "待定");
            }
            return sp;
        }).toList());
        return vo;
    }

    PreBracketVo getPreBracket(Long stageId) {
        TStage stage = stageMapper.selectById(stageId);
        if (stage == null) {
            throw new ServiceException("赛段不存在");
        }
        PreBracketVo vo = new PreBracketVo();
        vo.setStageId(stage.getId());
        vo.setStageName(stage.getName());
        vo.setStageMode(stage.getStageMode());

        List<TCompetitor> own = competitorMapper.selectList(Wrappers.<TCompetitor>lambdaQuery()
            .eq(TCompetitor::getStageId, stage.getId())
            .orderByAsc(TCompetitor::getSeedRank)
            .orderByAsc(TCompetitor::getId));
        boolean initialized = Long.valueOf(1L).equals(stage.getIsInitialized());
        boolean hasConfirmedAdvancer = own.stream().anyMatch(c -> c.getSourceCompetitorId() != null);
        if (!own.isEmpty() && (initialized || hasConfirmedAdvancer)) {
            vo.setStatus("GENERATED");
            List<PreBracketVo.PreSeed> generated = new ArrayList<>(own.size());
            for (TCompetitor c : own) {
                if (c.getSeedRank() != null && c.getSeedRank() > 0) {
                    generated.add(toPreSeed(c, c.getSeedRank(), null));
                }
            }
            vo.setSeededCompetitors(generated);
            return vo;
        }

        StageModeEnum targetMode = StageModeEnum.require(stage.getStageMode());
        boolean targetKnockout = targetMode == StageModeEnum.KNOCKOUT;
        boolean targetArena = targetMode == StageModeEnum.ARENA;
        if (!targetKnockout && !targetArena) {
            vo.setStatus("UNSUPPORTED");
            return vo;
        }

        List<TStageRosterEntry> entries = rosterService.entriesOf(stage.getId());
        List<TStageRosterEntry> filled = entries.stream()
            .filter(e -> StageConstants.SLOT_PLAYER.equals(e.getSlotKind()))
            .toList();
        if (filled.isEmpty()) {
            if (!own.isEmpty()) {
                vo.setSeededCompetitors(own.stream().map(c -> toPreSeed(c, c.getSeedRank(), null)).toList());
            }
            vo.setStatus("WAIT_PREV");
            return vo;
        }

        Map<Long, String> sourceMatch = new HashMap<>();
        List<Long> sourceCompetitorIds = filled.stream()
            .map(TStageRosterEntry::getSourceCompetitorId).filter(Objects::nonNull).distinct().toList();
        Map<Long, TCompetitor> sourceById = sourceCompetitorIds.isEmpty() ? Map.of()
            : competitorMapper.selectByIds(sourceCompetitorIds).stream()
                .collect(Collectors.toMap(TCompetitor::getId, c -> c, (a, b) -> a));
        List<Long> sourceStageIds = sourceById.values().stream()
            .map(TCompetitor::getStageId).filter(Objects::nonNull).distinct().toList();
        if (!sourceStageIds.isEmpty()) {
            List<TMatch> sourceMatches = matchMapper.selectList(Wrappers.<TMatch>lambdaQuery()
                .in(TMatch::getStageId, sourceStageIds));
            List<Long> sourceMatchIds = sourceMatches.stream().map(TMatch::getId).toList();
            if (!sourceMatchIds.isEmpty()) {
                Map<Long, String> matchNameById = sourceMatches.stream()
                    .collect(Collectors.toMap(TMatch::getId, TMatch::getName));
                participantMapper.selectList(Wrappers.<TMatchParticipant>lambdaQuery()
                        .in(TMatchParticipant::getMatchId, sourceMatchIds)
                        .isNotNull(TMatchParticipant::getCompetitorId))
                    .forEach(p -> sourceMatch.putIfAbsent(p.getCompetitorId(), matchNameById.get(p.getMatchId())));
            }
        }

        int totalSlots = stage.getTeamCountStart() != null && stage.getTeamCountStart() > 0
            ? stage.getTeamCountStart().intValue() : entries.size();
        totalSlots = Math.max(1, totalSlots);
        PreBracketVo.PreSeed[] seedArr = new PreBracketVo.PreSeed[totalSlots];
        for (TStageRosterEntry e : filled) {
            if (e.getSlot() == null || e.getSlot() < 1 || e.getSlot() > totalSlots) {
                continue;
            }
            PreBracketVo.PreSeed s;
            if ("GUEST".equals(e.getRefType())) {
                s = new PreBracketVo.PreSeed();
                s.setName(e.getGuestName());
            } else {
                TCompetitor src = sourceById.get(e.getSourceCompetitorId());
                s = src == null ? new PreBracketVo.PreSeed()
                    : toPreSeed(src, null, sourceMatch.get(src.getId()));
                s.setSourceCompetitorId(e.getSourceCompetitorId());
            }
            s.setSeedRank(e.getSlot());
            seedArr[(int) (e.getSlot() - 1)] = s;
        }
        List<PreBracketVo.PreSeed> seeds = new ArrayList<>();
        for (PreBracketVo.PreSeed s : seedArr) {
            if (s != null) seeds.add(s);
        }
        vo.setSeededCompetitors(seeds);
        vo.setStatus("PREVIEW");
        if (targetArena) {
            return vo;
        }

        List<PreBracketVo.PrePair> pairList = new ArrayList<>();
        boolean sourcesReady = rosterService.isRosterReady(stage.getId());
        RuleConfigHolder stageRc = RuleConfigParser.parse(stage.getRuleConfig());
        String configuredPairing = stageRc != null && stageRc.getKnockout() != null
            ? stageRc.getKnockout().getPairingMode() : null;
        String pairingMode = KnockoutStage.resolvePairingMode(configuredPairing);
        if ("SEED".equalsIgnoreCase(pairingMode)) {
            int bracketSize = Math.max(2, KnockoutStage.nextPowerOfTwo(seedArr.length));
            int[] layout = KnockoutStage.seedLayout(bracketSize);
            int pairCount = Math.max(1, bracketSize / 2);
            int half = (int) Math.ceil(pairCount / 2.0);
            for (int i = 0; i < pairCount; i++) {
                PreBracketVo.PrePair p = new PreBracketVo.PrePair();
                p.setPosition(i + 1);
                p.setZone(i < half ? "LEFT" : "RIGHT");
                int leftPos = layout[2 * i];
                int rightPos = layout[2 * i + 1];
                p.setLeft(leftPos <= seedArr.length ? seedArr[leftPos - 1] : null);
                p.setRight(rightPos <= seedArr.length ? seedArr[rightPos - 1] : null);
                p.setLeftStatus(sideStatus(p.getLeft(), sourcesReady));
                p.setRightStatus(sideStatus(p.getRight(), sourcesReady));
                pairList.add(p);
            }
        } else {
            int pairs = Math.max(1, (int) Math.ceil(seedArr.length / 2.0));
            int half = (int) Math.ceil(pairs / 2.0);
            for (int i = 0; i < pairs; i++) {
                PreBracketVo.PrePair p = new PreBracketVo.PrePair();
                p.setPosition(i + 1);
                p.setZone(i < half ? "LEFT" : "RIGHT");
                int leftPos = i * 2 + 1;
                int rightPos = i * 2 + 2;
                p.setLeft(leftPos <= seedArr.length ? seedArr[leftPos - 1] : null);
                p.setRight(rightPos <= seedArr.length ? seedArr[rightPos - 1] : null);
                p.setLeftStatus(sideStatus(p.getLeft(), sourcesReady));
                p.setRightStatus(sideStatus(p.getRight(), sourcesReady));
                pairList.add(p);
            }
        }
        vo.setPairs(pairList);
        return vo;
    }

    private static String sideStatus(PreBracketVo.PreSeed seed, boolean sourcesReady) {
        return seed != null ? "WINNER" : (sourcesReady ? "BYE" : "TBD");
    }

    private static PreBracketVo.PreSeed toPreSeed(TCompetitor c, Long seedRank, String sourceMatchName) {
        PreBracketVo.PreSeed s = new PreBracketVo.PreSeed();
        s.setCompetitorId(c.getId());
        s.setName(c.getName());
        s.setSeedRank(seedRank);
        s.setSourceCompetitorId(c.getSourceCompetitorId());
        s.setSourceMatchName(sourceMatchName);
        return s;
    }
}

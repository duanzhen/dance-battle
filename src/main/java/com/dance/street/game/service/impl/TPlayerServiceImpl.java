package com.dance.street.game.service.impl;

import org.dromara.common.core.utils.MapstructUtils;
import org.dromara.common.core.utils.StringUtils;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.mybatis.core.page.TableDataInfo;
import org.dromara.common.mybatis.core.page.PageQuery;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import com.dance.street.game.domain.bo.TPlayerBo;
import com.dance.street.game.domain.bo.CheckInBo;
import com.dance.street.game.domain.bo.CheckInEditBo;
import com.dance.street.game.domain.bo.TCompetitorBo;
import com.dance.street.game.domain.bo.TCompetitorMemberBo;
import com.dance.street.game.domain.vo.PlayerImportVo;
import com.dance.street.game.domain.vo.TPlayerVo;
import com.dance.street.game.domain.vo.TCompetitorVo;
import com.dance.street.game.domain.vo.TStageVo;
import com.dance.street.game.domain.vo.TTournamentVo;
import com.dance.street.game.domain.TCompetitor;
import com.dance.street.game.domain.TPlayer;
import com.dance.street.game.domain.TStage;
import com.dance.street.game.domain.TCompetitorMember;
import com.dance.street.game.mapper.TPlayerMapper;
import com.dance.street.game.mapper.TCompetitorMemberMapper;
import com.dance.street.game.mapper.TCompetitorMapper;
import com.dance.street.game.common.StageConstants;
import com.dance.street.game.common.SnowflakeJson;
import com.dance.street.game.common.enums.StageModeEnum;
import com.dance.street.game.service.ITPlayerService;
import com.dance.street.game.service.ITCompetitorService;
import com.dance.street.game.service.ITTournamentService;
import com.dance.street.game.service.ITCompetitorMemberService;
import com.dance.street.game.service.TournamentEventNotifier;
import com.dance.street.game.stage.StageService;
import com.dance.street.game.stage.StageCheckInService;
import com.dance.street.game.stage.FirstStageNumberService;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Map;
import java.util.Collection;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import tools.jackson.databind.ObjectMapper;

/**
 * 选手自然人Service业务层处理
 *
 * @author duane
 * @date 2026-01-06
 */
@Slf4j
@RequiredArgsConstructor
@Service
public class TPlayerServiceImpl implements ITPlayerService {

    /** tags 列的校验/序列化用独立 Jackson(不依赖 Spring 上下文),与 RuleConfigParser 同一套路 */
    private static final ObjectMapper TAG_MAPPER = SnowflakeJson.mapper();

    private final TPlayerMapper baseMapper;
    private final ITCompetitorService competitorService;
    private final TCompetitorMapper competitorMapper;
    private final ITTournamentService tournamentService;
    private final StageService stageService;
    private final ITCompetitorMemberService competitorMemberService;
    private final TCompetitorMemberMapper competitorMemberMapper;
    private final StageCheckInService checkInService;
    private final FirstStageNumberService firstStageNumberService;
    private final TournamentEventNotifier tournamentEventNotifier;

    /**
     * 查询选手自然人
     *
     * @param id 主键
     * @return 选手自然人
     */
    @Override
    public TPlayerVo queryById(Long id){
        return baseMapper.selectVoById(id);
    }

    /**
     * 分页查询选手自然人列表
     *
     * @param bo        查询条件
     * @param pageQuery 分页参数
     * @return 选手自然人分页列表
     */
    @Override
    public TableDataInfo<TPlayerVo> queryPageList(TPlayerBo bo, PageQuery pageQuery) {
        LambdaQueryWrapper<TPlayer> lqw = buildQueryWrapper(bo);
        Page<TPlayerVo> result = baseMapper.selectVoPage(pageQuery.build(), lqw);

        // 填充 competitorVo
        fillCompetitorVo(result.getRecords());

        return TableDataInfo.build(result);
    }

    /**
     * 查询符合条件的选手自然人列表
     *
     * @param bo 查询条件
     * @return 选手自然人列表
     */
    @Override
    public List<TPlayerVo> queryList(TPlayerBo bo) {
        LambdaQueryWrapper<TPlayer> lqw = buildQueryWrapper(bo);
        List<TPlayerVo> list = baseMapper.selectVoList(lqw);

        // 填充 competitorVo
        fillCompetitorVo(list);

        return list;
    }

    /**
     * 填充 competitorVo
     *
     * @param playerList 选手列表
     */
    private void fillCompetitorVo(List<TPlayerVo> playerList) {
        if (playerList == null || playerList.isEmpty()) {
            return;
        }

        // 收集所有 competitorId
        List<Long> competitorIds = playerList.stream()
            .map(TPlayerVo::getCompetitorId)
            .filter(id -> id != null)
            .distinct()
            .collect(Collectors.toList());

        if (competitorIds.isEmpty()) {
            return;
        }

        // 批量查询参赛单位
        List<TCompetitorVo> competitors = competitorService.listByIds(competitorIds);

        // 构建 id -> competitorVo 的映射
        Map<Long, TCompetitorVo> competitorMap = competitors.stream()
            .collect(Collectors.toMap(TCompetitorVo::getId, c -> c));

        // 填充 competitorVo
        playerList.forEach(player -> {
            if (player.getCompetitorId() != null) {
                player.setCompetitorVo(competitorMap.get(player.getCompetitorId()));
            }
        });
    }

    private LambdaQueryWrapper<TPlayer> buildQueryWrapper(TPlayerBo bo) {
        Map<String, Object> params = bo.getParams();
        LambdaQueryWrapper<TPlayer> lqw = Wrappers.lambdaQuery();
        lqw.orderByAsc(TPlayer::getId);
        lqw.eq(bo.getTournamentId() != null, TPlayer::getTournamentId, bo.getTournamentId());
        lqw.like(StringUtils.isNotBlank(bo.getName()), TPlayer::getName, bo.getName());
        lqw.eq(StringUtils.isNotBlank(bo.getAvatar()), TPlayer::getAvatar, bo.getAvatar());
        lqw.eq(StringUtils.isNotBlank(bo.getIdCard()), TPlayer::getIdCard, bo.getIdCard());
        lqw.eq(StringUtils.isNotBlank(bo.getTags()), TPlayer::getTags, bo.getTags());
        return lqw;
    }

    /**
     * 新增选手自然人
     *
     * @param bo 选手自然人
     * @return 新增后的选手自然人
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public TPlayerVo insertByBo(TPlayerBo bo) {
        TPlayer add = MapstructUtils.convert(bo, TPlayer.class);
        if (add.getTournamentId() == null || tournamentService.queryById(add.getTournamentId()) == null) {
            throw new ServiceException("选手必须归属一个有效赛事");
        }
        if (StringUtils.isBlank(add.getName())) {
            throw new ServiceException("选手姓名不能为空");
        }
        if (add.getCompetitorId() != null) {
            throw new ServiceException("新增选手不能直接绑定参赛方，请使用签到流程");
        }
        validEntityBeforeSave(add);
        baseMapper.insert(add);
        bo.setId(add.getId());
        return MapstructUtils.convert(add, TPlayerVo.class);
    }

    /**
     * 修改选手自然人
     *
     * @param bo 选手自然人
     * @return 修改后的选手自然人
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public TPlayerVo updateByBo(TPlayerBo bo) {
        TPlayer update = MapstructUtils.convert(bo, TPlayer.class);
        TPlayer before = update.getId() == null ? null : baseMapper.selectById(update.getId());
        if (before == null) {
            throw new ServiceException("选手不存在: {}", update.getId());
        }
        if (update.getTournamentId() != null
            && !Objects.equals(before.getTournamentId(), update.getTournamentId())) {
            throw new ServiceException("选手不允许变更所属赛事");
        }
        if (update.getCompetitorId() != null
            && !Objects.equals(before.getCompetitorId(), update.getCompetitorId())) {
            throw new ServiceException("选手与参赛方的绑定只能通过签到/解除签到流程变更");
        }
        validEntityBeforeSave(update);
        boolean nameChanged = before != null && StringUtils.isNotBlank(update.getName())
            && !Objects.equals(before.getName(), update.getName());
        // 头像判空只看 null:空串是「清除照片」,同样算一次变更需要广播
        boolean avatarChanged = before != null && update.getAvatar() != null
            && !Objects.equals(before.getAvatar(), update.getAvatar());
        // 改名联动:选手姓名更新后,若其所属参赛单位名下只有这一个选手,同步更新参赛单位名称
        if (nameChanged && before.getCompetitorId() != null) {
            syncLinkedCompetitorName(before.getCompetitorId(), update.getName(), before.getId());
        }
        baseMapper.updateById(update);
        // 姓名/照片变更后广播:大屏、导播台、裁判端据此自动刷新,不必手动刷新页面
        if (nameChanged || avatarChanged) {
            notifyPlayerProfileChanged(before.getId(), before.getTournamentId(), before.getCompetitorId());
        }
        return MapstructUtils.convert(update, TPlayerVo.class);
    }

    /**
     * 选手姓名/照片变更后广播赛事事件。
     *
     * <p>大屏组件是按事件的 stageId 过滤刷新的(只带 tournamentId 或不带 stageId 会被丢弃),
     * 所以这里要逐个「该选手所在的赛段」广播;同一个选手可能同时出现在多个赛段的参赛单位里
     * (晋级后每个赛段都有一行副本,靠 t_competitor_member 关联回选手),逐个都发。</p>
     *
     * @param playerId           变更的选手
     * @param tournamentId       所属赛事
     * @param linkedCompetitorId 选手档案上直连的参赛单位(可能为空,如中途加入的外卡)
     */
    private void notifyPlayerProfileChanged(Long playerId, Long tournamentId, Long linkedCompetitorId) {
        if (playerId == null || tournamentId == null) {
            return;
        }
        Set<Long> competitorIds = new HashSet<>();
        competitorMemberMapper.selectList(Wrappers.<TCompetitorMember>lambdaQuery()
                .eq(TCompetitorMember::getPlayerId, playerId)
                .select(TCompetitorMember::getCompetitorId))
            .forEach(m -> competitorIds.add(m.getCompetitorId()));
        if (linkedCompetitorId != null) {
            competitorIds.add(linkedCompetitorId);
        }
        competitorIds.remove(null);
        if (competitorIds.isEmpty()) {
            return;
        }
        Set<Long> stageIds = competitorMapper.selectByIds(competitorIds).stream()
            .map(TCompetitor::getStageId)
            .filter(Objects::nonNull)
            .collect(Collectors.toSet());
        for (Long stageId : stageIds) {
            tournamentEventNotifier.notify(tournamentId, stageId, null, "competitor");
        }
        log.info("选手[{}]资料变更,已广播赛事[{}]的 {} 个赛段", playerId, tournamentId, stageIds.size());
    }

    /**
     * 选手改名联动:所属参赛单位名下仅有一个选手(且就是本人)时,同步更新参赛单位名称。
     * 多成员参赛方(如组队报名)不联动,避免个人改名覆盖参赛方名。
     */
    private void syncLinkedCompetitorName(Long competitorId, String newName, Long playerId) {
        List<TCompetitorMember> members = competitorMemberMapper.selectList(Wrappers.<TCompetitorMember>lambdaQuery()
            .eq(TCompetitorMember::getCompetitorId, competitorId));
        if (members == null || members.size() != 1
                || !Objects.equals(members.get(0).getPlayerId(), playerId)) {
            return;
        }
        TCompetitor competitor = competitorMapper.selectById(competitorId);
        if (competitor != null && !Objects.equals(competitor.getName(), newName)) {
            TCompetitor upd = new TCompetitor();
            upd.setId(competitorId);
            upd.setName(newName);
            competitorMapper.updateById(upd);
            // 联动改名后广播,让裁判端/导播台等实时刷新
            tournamentEventNotifier.notify(competitor.getTournamentId(), competitor.getStageId(), null, "competitor");
            log.info("选手[{}]改名[{}],所属参赛单位[{}]已联动改名", playerId, newName, competitorId);
        }
    }

    /**
     * 保存前的数据校验
     */
    private void validEntityBeforeSave(TPlayer entity){
        //TODO 做一些数据校验,如唯一约束
    }

    /**
     * 校验并批量删除选手自然人信息
     *
     * @param ids     待删除的主键集合
     * @param isValid 是否进行有效性校验
     * @return 是否删除成功
     */
    @Override
    public Boolean deleteWithValidByIds(Collection<Long> ids, Boolean isValid) {
        if (ids == null || ids.isEmpty()) {
            return false;
        }
        // 只允许删除未签到选手:已签到的选手已关联参赛单位/赛段,必须先解除签到再删
        List<TPlayer> players = baseMapper.selectByIds(ids);
        List<String> checkedIn = players.stream()
            .filter(p -> p.getCompetitorId() != null)
            .map(p -> p.getName() == null || p.getName().isBlank() ? String.valueOf(p.getId()) : p.getName())
            .toList();
        if (!checkedIn.isEmpty()) {
            throw new ServiceException("已签到的选手不能删除,请先解除签到:{}", String.join("、", checkedIn));
        }
        return baseMapper.deleteByIds(ids) > 0;
    }

    /**
     * 选手签到
     *
     * @param bo 签到请求
     * @return 签到后的选手信息
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public TPlayerVo checkIn(CheckInBo bo) {
        // 1. 根据playerId查询player信息
        TPlayer player = baseMapper.selectById(bo.getPlayerId());
        if (player == null) {
            throw new RuntimeException("选手不存在");
        }

        // 2. 检查是否已经签到
        if (player.getCompetitorId() != null) {
            throw new RuntimeException("该选手已经签到过了");
        }

        Long tournamentId = player.getTournamentId();
        Long playerId = player.getId();

        // 3. 查询赛事信息
        TTournamentVo tournament = tournamentService.queryById(tournamentId);
        if (tournament == null) {
            throw new RuntimeException("赛事不存在");
        }

        // 4. 查询第一个赛段信息
        TStageVo firstStage = stageService.getFirstStageByTournamentId(tournamentId);
        if (firstStage == null) {
            throw new RuntimeException("赛事没有设置赛段");
        }
        // 海选/排名赛(首个赛段)已结束时禁止继续签到:迟到者无法再参与打分与后续晋级
        if (StageModeEnum.require(firstStage.getStageMode()).perCompetitor()
            && (StageConstants.STAGE_SETTLED.equals(firstStage.getStatus())
                || StageConstants.STAGE_DISCARD.equals(firstStage.getStatus()))) {
            throw new RuntimeException("海选/排名赛已结束，无法继续签到");
        }

        Long competitorId;
        if (StageModeEnum.require(firstStage.getStageMode()).knockout()
            && !StageConstants.STAGE_DRAFT.equals(firstStage.getStatus())) {
            throw new ServiceException("对阵已开始，不能变更队伍成员");
        }
        String checkInType = bo.getCheckInType();
        boolean deferCircle = Boolean.TRUE.equals(bo.getDeferCircle());
        if (deferCircle && !"CREATE".equalsIgnoreCase(checkInType)) {
            throw new RuntimeException("只有新建个人参赛单位时才能暂不分圈");
        }
        if (deferCircle && (bo.getMatchId() != null || bo.getZoneIndex() != null)) {
            throw new RuntimeException("暂不分圈时不能同时指定目标圈");
        }
        if (deferCircle) {
            checkInService.assertDeferCircleAllowed(firstStage.getId());
        }
        TStage numberStage = firstStageNumberService.requireEntryStage(firstStage.getId());
        Integer signedCheckInNumber = null;

        if ("CREATE".equalsIgnoreCase(checkInType)) {
            // 5.1 新建competitor
            if (bo.getCompetitorNumber() == null || bo.getCompetitorNumber().isBlank()) {
                throw new RuntimeException("新建参赛单位时，选手号不能为空");
            }
            int checkInNumber = firstStageNumberService.parseEntryNumber(numberStage, bo.getCompetitorNumber());
            firstStageNumberService.validateAvailable(numberStage, checkInNumber, null);
            String competitorNumber = String.valueOf(checkInNumber);

            TCompetitorBo competitorBo = new TCompetitorBo();
            competitorBo.setTournamentId(tournamentId);
            competitorBo.setStageId(firstStage.getId());
            competitorBo.setType(0L); // 个人
            competitorBo.setName(StringUtils.isNotBlank(bo.getName())
                ? bo.getName().trim() : player.getName());
            competitorBo.setNumber(competitorNumber);
            competitorBo.setSeedRank((long) checkInNumber);

            TCompetitorVo competitorVo = competitorService.insertByBo(competitorBo);
            competitorId = competitorVo.getId();

            // 创建competitor_member关联
            TCompetitorMemberBo memberBo = new TCompetitorMemberBo();
            memberBo.setTournamentId(tournamentId);
            memberBo.setCompetitorId(competitorId);
            memberBo.setPlayerId(playerId);
            memberBo.setRole("MEMBER");
            competitorMemberService.insertByBo(memberBo);
            signedCheckInNumber = checkInNumber;

            if (StageModeEnum.require(firstStage.getStageMode()).perCompetitor() && !deferCircle) {
                // 海选/排名赛:落圈由前端指定(matchId 或尚未建圈时的 zoneIndex),
                // 后端不再按号码/名额推导;多圈未指定会被 appendStageCompetitor 拒绝
                checkInService.appendStageCompetitor(firstStage.getId(), competitorId, bo.getMatchId(), bo.getZoneIndex());
            }

        } else if ("JOIN".equalsIgnoreCase(checkInType)) {
            // 5.2 加入已有competitor
            if (bo.getCompetitorId() == null) {
                throw new RuntimeException("加入已有参赛单位时，参赛单位ID不能为空");
            }

            competitorId = bo.getCompetitorId();
            TCompetitorVo competitorVo = competitorService.queryById(competitorId);
            if (competitorVo == null) {
                throw new RuntimeException("参赛单位不存在");
            }

            if (!competitorVo.getStageId().equals(firstStage.getId())) {
                throw new RuntimeException("只能加入首个赛段的参赛单位");
            }

            // 检查是否达到最大人数
            Long currentMemberCount = getCompetitorMemberCount(competitorId);
            Long maxMembers = firstStage.getMembers();

            if (maxMembers != null && currentMemberCount >= maxMembers) {
                throw new RuntimeException("该参赛单位已达到最大人数限制");
            }

            int checkInNumber = firstStageNumberService.parseEntryNumber(
                numberStage, competitorVo.getNumber());
            firstStageNumberService.validateAvailable(numberStage, checkInNumber, competitorId);

            // 创建competitor_member关联
            TCompetitorMemberBo memberBo = new TCompetitorMemberBo();
            memberBo.setTournamentId(tournamentId);
            memberBo.setCompetitorId(competitorId);
            memberBo.setPlayerId(playerId);
            memberBo.setRole("MEMBER");
            competitorMemberService.insertByBo(memberBo);
            competitorMapper.update(null, Wrappers.<TCompetitor>lambdaUpdate()
                .eq(TCompetitor::getId, competitorId).set(TCompetitor::getType, 1L));
            signedCheckInNumber = checkInNumber;

        } else {
            throw new RuntimeException("无效的签到类型: " + checkInType);
        }

        // 6. 更新player的competitorId、name、avatar
        player.setCompetitorId(competitorId);
        player.setCheckInNumber(signedCheckInNumber);
        if (bo.getName() != null && !bo.getName().isBlank()) {
            player.setName(bo.getName().trim());
        }
        if (bo.getAvatar() != null && !bo.getAvatar().isBlank()) {
            player.setAvatar(bo.getAvatar().trim());
        }
        baseMapper.updateById(player);

        // 签到成功:广播赛事事件,通知海选/排名赛参赛选手列表等页面实时更新
        tournamentEventNotifier.notify(tournamentId, firstStage.getId(), null, "competitor");

        return baseMapper.selectVoById(playerId);
    }

    /**
     * 编辑签到结果:已签到选手改号码(仅在原圈内按新号码重排,换圈需显式指定目标圈)或改名/头像。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public TPlayerVo editCheckIn(CheckInEditBo bo) {
        TPlayer player = baseMapper.selectById(bo.getPlayerId());
        if (player == null) {
            throw new RuntimeException("选手不存在");
        }
        if (player.getCompetitorId() == null) {
            throw new RuntimeException("该选手尚未签到,请先签到");
        }
        TCompetitor competitor = competitorMapper.selectById(player.getCompetitorId());
        if (competitor == null) {
            throw new RuntimeException("选手对应的参赛单位不存在");
        }
        TTournamentVo tournament = tournamentService.queryById(player.getTournamentId());
        if (tournament == null) {
            throw new RuntimeException("赛事不存在");
        }
        TStageVo firstStage = stageService.getFirstStageByTournamentId(player.getTournamentId());
        if (firstStage == null) {
            throw new RuntimeException("赛事没有设置赛段");
        }
        if (!Objects.equals(competitor.getStageId(), firstStage.getId())) {
            throw new RuntimeException("只能编辑首个赛段的签到结果");
        }
        if (StageConstants.STAGE_SETTLED.equals(firstStage.getStatus())
            || StageConstants.STAGE_DISCARD.equals(firstStage.getStatus())) {
            throw new RuntimeException("赛段已结束,无法编辑签到结果");
        }
        if (StageConstants.STAGE_GAMING.equals(firstStage.getStatus())) {
            throw new RuntimeException("赛段已开始,签到结果已锁定:开赛后仅支持新增签到,不能编辑/换号/换圈");
        }

        TStage numberStage = firstStageNumberService.requireEntryStage(firstStage.getId());
        boolean numberChanged = false;
        Integer changedNumber = null;
        if (StringUtils.isNotBlank(bo.getCompetitorNumber())) {
            int newCheckInNumber = firstStageNumberService.parseEntryNumber(numberStage, bo.getCompetitorNumber());
            String newNumber = String.valueOf(newCheckInNumber);
            if (!Objects.equals(competitor.getNumber(), newNumber)) {
                firstStageNumberService.validateAvailable(numberStage, newCheckInNumber, competitor.getId());
                TCompetitor upd = new TCompetitor();
                upd.setId(competitor.getId());
                upd.setNumber(newNumber);
                upd.setSeedRank((long) newCheckInNumber);
                competitorMapper.updateById(upd);
                competitor.setNumber(newNumber);
                competitor.setSeedRank((long) newCheckInNumber);
                numberChanged = true;
                changedNumber = newCheckInNumber;
            }
        }
        // 改号(原圈内按新号码重排)或指定换圈时,把参赛方从旧场次挪到目标圈并重排
        if (numberChanged || bo.getMatchId() != null) {
            checkInService.relocateCheckInCompetitor(firstStage.getId(), competitor.getId(), bo.getMatchId());
        }

        String oldName = player.getName();
        if (StringUtils.isNotBlank(bo.getName())) {
            String newName = bo.getName().trim();
            player.setName(newName);
            if (!Objects.equals(oldName, newName)) {
                syncLinkedCompetitorName(competitor.getId(), newName, player.getId());
            }
        }
        if (StringUtils.isNotBlank(bo.getAvatar())) {
            player.setAvatar(bo.getAvatar().trim());
        }
        baseMapper.updateById(player);
        if (changedNumber != null) {
            firstStageNumberService.syncMemberPlayers(competitor.getId(), changedNumber);
        }
        tournamentEventNotifier.notify(player.getTournamentId(), firstStage.getId(), null, "competitor");
        return baseMapper.selectVoById(player.getId());
    }

    /**
     * 解除签到:撤销选手与首个赛段参赛单位的关联。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void cancelCheckIn(Long playerId) {
        TPlayer player = baseMapper.selectById(playerId);
        if (player == null) {
            throw new RuntimeException("选手不存在");
        }
        if (player.getCompetitorId() == null) {
            throw new RuntimeException("该选手尚未签到");
        }
        TCompetitor competitor = competitorMapper.selectById(player.getCompetitorId());
        if (competitor == null) {
            throw new RuntimeException("该选手关联的参赛单位不存在");
        }
        TTournamentVo tournament = tournamentService.queryById(player.getTournamentId());
        if (tournament == null) {
            throw new RuntimeException("赛事不存在");
        }
        TStageVo firstStage = stageService.getFirstStageByTournamentId(player.getTournamentId());
        if (firstStage == null) {
            throw new RuntimeException("赛事没有设置赛段");
        }
        if (StageConstants.STAGE_SETTLED.equals(firstStage.getStatus())
            || StageConstants.STAGE_DISCARD.equals(firstStage.getStatus())) {
            throw new RuntimeException("赛段已结束,无法解除签到");
        }
        if (StageConstants.STAGE_GAMING.equals(firstStage.getStatus())) {
            throw new RuntimeException("赛段已开始,签到结果已锁定:开赛后仅支持新增签到,不能解除签到");
        }
        // 名下还有其他成员(多成员参赛方):仅解除该选手本人,参赛单位及其场次保留
        long memberCount = competitorMemberMapper.selectCount(Wrappers.<TCompetitorMember>lambdaQuery()
            .eq(TCompetitorMember::getCompetitorId, competitor.getId()));
        if (memberCount > 1) {
            competitorMemberMapper.delete(Wrappers.<TCompetitorMember>lambdaQuery()
                .eq(TCompetitorMember::getCompetitorId, competitor.getId())
                .eq(TCompetitorMember::getPlayerId, playerId));
            if (memberCount == 2) {
                TCompetitorMember last = competitorMemberMapper.selectOne(Wrappers.<TCompetitorMember>lambdaQuery()
                    .eq(TCompetitorMember::getCompetitorId, competitor.getId()));
                TPlayer remaining = baseMapper.selectById(last.getPlayerId());
                competitorMapper.update(null, Wrappers.<TCompetitor>lambdaUpdate()
                    .eq(TCompetitor::getId, competitor.getId()).set(TCompetitor::getType, 0L)
                    .set(TCompetitor::getName, remaining.getName()));
            }
        } else {
            // 最后一名成员:从圈场次移除并清理参赛单位(已有打分记录时由底层拦截)
            checkInService.removeCheckInCompetitor(firstStage.getId(), competitor.getId());
            competitorMemberMapper.delete(Wrappers.<TCompetitorMember>lambdaQuery()
                .eq(TCompetitorMember::getCompetitorId, competitor.getId()));
            competitorMapper.deleteById(competitor.getId());
        }
        // updateById 默认忽略 null 字段,必须显式 set 才能清空 competitor_id
        baseMapper.update(null, Wrappers.<TPlayer>lambdaUpdate()
            .eq(TPlayer::getId, playerId)
            .set(TPlayer::getCompetitorId, null)
            .set(TPlayer::getCheckInNumber, null));
        tournamentEventNotifier.notify(player.getTournamentId(), firstStage.getId(), null, "competitor");
        log.info("选手[{}]已解除签到(参赛单位[{}])", playerId, competitor.getId());
    }

    /**
     * 获取参赛单位当前成员数量
     *
     * @param competitorId 参赛单位ID
     * @return 成员数量
     */
    private Long getCompetitorMemberCount(Long competitorId) {
        LambdaQueryWrapper<TCompetitorMember> lqw = Wrappers.lambdaQuery();
        lqw.eq(TCompetitorMember::getCompetitorId, competitorId);
        return competitorMemberMapper.selectCount(lqw);
    }

    /**
     * 批量导入选手
     */
    @Override
    public int importPlayers(List<PlayerImportVo> list, Long tournamentId) {
        int count = 0;
        for (PlayerImportVo vo : list) {
            String name = vo.getName();
            if (name == null || name.trim().isEmpty()) {
                continue;
            }
            TPlayer player = new TPlayer();
            player.setTournamentId(tournamentId);
            player.setName(name.trim());
            player.setIdCard(vo.getIdCard());
            player.setTags(normalizeTags(vo.getTags()));
            player.setRemark(vo.getRemark());
            baseMapper.insert(player);
            count++;
        }
        return count;
    }

    /**
     * 规范化导入的「标签」列。
     *
     * <p>{@code t_player.tags} 在 MySQL 里是 json 列(存 {@code ["种子","GUEST"]}),而让填表人
     * 在 Excel 里手写 JSON 太别扭,所以两种写法都接受:</p>
     * <ul>
     *   <li>合法 JSON 数组 → 原样保留;</li>
     *   <li>否则按 {@code ,}、{@code ，}、{@code ;}、{@code ；} 拆开、去空白后序列化成 JSON 数组;</li>
     *   <li>拆不出任何标签(含 null/空白)→ {@code null},而不是空串(空串同样不是合法 JSON)。</li>
     * </ul>
     *
     * <p>判断「是合法 JSON」必须用严格解析:Hutool 的 {@code JSONUtil} 是宽松解析,
     * 会把 {@code [种子]} 也判定为合法数组,原样写库后 MySQL 依旧报 Invalid JSON text。</p>
     */
    static String normalizeTags(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String text = raw.trim();
        if (text.startsWith("[")) {
            try {
                if (TAG_MAPPER.readTree(text).isArray()) {
                    return text;
                }
            } catch (Exception ignored) {
                // 不是合法 JSON 数组(如 [种子]):退化为按分隔符拆,避免写库直接 500
            }
        }
        List<String> tags = new ArrayList<>();
        for (String part : text.split("[,，;；]")) {
            String tag = part.trim();
            if (!tag.isEmpty()) {
                tags.add(tag);
            }
        }
        if (tags.isEmpty()) {
            return null;
        }
        try {
            return TAG_MAPPER.writeValueAsString(tags);
        } catch (Exception e) {
            throw new ServiceException("标签序列化失败: {}", e.getMessage());
        }
    }
}

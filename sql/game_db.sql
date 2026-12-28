-- MySQL dump 10.13  Distrib 8.0.45, for macos26.2 (arm64)
--
-- Host: 127.0.0.1    Database: game_db
-- ------------------------------------------------------
-- Server version	8.0.45

/*!40101 SET @OLD_CHARACTER_SET_CLIENT=@@CHARACTER_SET_CLIENT */;
/*!40101 SET @OLD_CHARACTER_SET_RESULTS=@@CHARACTER_SET_RESULTS */;
/*!40101 SET @OLD_COLLATION_CONNECTION=@@COLLATION_CONNECTION */;
/*!50503 SET NAMES utf8mb4 */;
/*!40103 SET @OLD_TIME_ZONE=@@TIME_ZONE */;
/*!40103 SET TIME_ZONE='+00:00' */;
/*!40014 SET @OLD_UNIQUE_CHECKS=@@UNIQUE_CHECKS, UNIQUE_CHECKS=0 */;
/*!40014 SET @OLD_FOREIGN_KEY_CHECKS=@@FOREIGN_KEY_CHECKS, FOREIGN_KEY_CHECKS=0 */;
/*!40101 SET @OLD_SQL_MODE=@@SQL_MODE, SQL_MODE='NO_AUTO_VALUE_ON_ZERO' */;
/*!40111 SET @OLD_SQL_NOTES=@@SQL_NOTES, SQL_NOTES=0 */;

--
-- Table structure for table `gen_table`
--

DROP TABLE IF EXISTS `t_competitor`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `t_competitor` (
  `id` bigint NOT NULL,
  `tenant_id` bigint NOT NULL,
  `tournament_id` bigint NOT NULL,
  `stage_id` bigint NOT NULL,
  `source_competitor_id` bigint DEFAULT NULL COMMENT '上一阶段的CompetitorID',
  `source_stage_id` bigint DEFAULT NULL COMMENT '直接来源赛段ID(apply写入时取池.source_stage_id)',
  `from_roster` tinyint NOT NULL DEFAULT '0' COMMENT '名单快照写入行标记(S2双写:apply置1;签到/手工行为0)',
  `entry_tag` varchar(20) DEFAULT NULL COMMENT '入场性质:ADVANCE/REVIVE/GUEST/MANUAL/CHECKIN',
  `type` tinyint DEFAULT '0' COMMENT '0:个人, 1:队伍',
  `name` varchar(50) DEFAULT NULL COMMENT '展示名称',
  `number` varchar(20) DEFAULT NULL COMMENT '参赛号',
  `seed_rank` int DEFAULT NULL COMMENT '本赛段初始种子顺位',
  `final_rank` int DEFAULT NULL COMMENT '本赛段最终排名',
  `outcome_status` varchar(20) DEFAULT NULL COMMENT '本赛段结果: ADVANCE/ELIMINATED/PENDING/WITHDRAWN',
  `create_by` bigint DEFAULT NULL COMMENT '创建者',
  `create_time` datetime DEFAULT NULL COMMENT '创建时间',
  `update_by` bigint DEFAULT NULL COMMENT '更新者',
  `update_time` datetime DEFAULT NULL COMMENT '更新时间',
  `remark` varchar(500) DEFAULT NULL COMMENT '备注',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_competitor_stage_source` (`stage_id`, `source_competitor_id`),
  UNIQUE KEY `uk_competitor_stage_number` (`stage_id`, `number`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='参赛单位表';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Table structure for table `t_competitor_member`
--

DROP TABLE IF EXISTS `t_competitor_member`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `t_competitor_member` (
  `id` bigint NOT NULL,
  `tenant_id` bigint NOT NULL,
  `tournament_id` bigint NOT NULL,
  `competitor_id` bigint NOT NULL,
  `player_id` bigint NOT NULL,
  `role` varchar(20) DEFAULT 'MEMBER' COMMENT 'CAPTAIN, MEMBER',
  `create_by` bigint DEFAULT NULL COMMENT '创建者',
  `create_time` datetime DEFAULT NULL COMMENT '创建时间',
  `update_by` bigint DEFAULT NULL COMMENT '更新者',
  `update_time` datetime DEFAULT NULL COMMENT '更新时间',
  `remark` varchar(500) DEFAULT NULL COMMENT '备注',
  PRIMARY KEY (`id`),
  KEY `idx_comp` (`competitor_id`),
  KEY `idx_player` (`player_id`),
  UNIQUE KEY `uk_competitor_member` (`competitor_id`, `player_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='参赛成员关联表';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Table structure for table `t_match`
--

DROP TABLE IF EXISTS `t_match`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `t_match` (
  `id` bigint NOT NULL,
  `tenant_id` bigint NOT NULL,
  `tournament_id` bigint NOT NULL,
  `stage_id` bigint NOT NULL,
  `name` varchar(100) DEFAULT NULL,
  `display_zone` varchar(10) DEFAULT NULL COMMENT '显示分区: LEFT/RIGHT(淘汰赛)、CENTER(季军赛/排名赛)、ZONE-n(海选圈)',
  `display_row` int DEFAULT NULL COMMENT 'Y轴排序',
  `display_col` int DEFAULT NULL,
  `status` enum('PENDING','GAMING','SETTLED') NOT NULL DEFAULT 'PENDING',
  `match_mode` varchar(20) DEFAULT 'STANDARD' COMMENT 'STANDARD, VOTING, RANKING',
  `match_type` varchar(20) DEFAULT 'NORMAL' COMMENT 'NORMAL=正常场次, TIEBREAKER=同分加赛, ARENA_FORFEIT=擂台弃权胜(不计分)',
  `parent_match_id` bigint DEFAULT NULL COMMENT '加赛场次的来源场次(仅 TIEBREAKER 有值)',
  `promotion_rule` json DEFAULT NULL,
  `result_json` varchar(1000) DEFAULT NULL COMMENT '手动公布模式待公布结果(competitorId->WIN/LOSS/DRAW)',
  `format` varchar(10) DEFAULT NULL COMMENT '本场实际局数:BO1/BO3/BO5,空=尚未开赛、继承赛段默认',
  `create_by` bigint DEFAULT NULL COMMENT '创建者',
  `create_time` datetime DEFAULT NULL COMMENT '创建时间',
  `update_by` bigint DEFAULT NULL COMMENT '更新者',
  `update_time` datetime DEFAULT NULL COMMENT '更新时间',
  `remark` varchar(500) DEFAULT NULL COMMENT '备注',
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='比赛场次';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Table structure for table `t_match_participant`
--

DROP TABLE IF EXISTS `t_match_participant`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `t_match_participant` (
  `id` bigint NOT NULL,
  `tenant_id` bigint NOT NULL,
  `tournament_id` bigint NOT NULL,
  `match_id` bigint NOT NULL,
  `competitor_id` bigint DEFAULT NULL COMMENT '参赛方ID,轮空/待定占位行为 NULL',
  `display_slot_index` int DEFAULT NULL,
  `slot_kind` varchar(10) NOT NULL DEFAULT 'PLAYER' COMMENT '座位类型:PLAYER=真人/BYE=轮空/PENDING=待上游填入',
  `score_value` decimal(10,2) DEFAULT NULL COMMENT '总分/票数',
  `rank_in_match` int DEFAULT NULL COMMENT '本场排名',
  `outcome_status` varchar(20) DEFAULT NULL COMMENT '选手结果: WIN/LOSS/DRAW/PENDING',
  `create_by` bigint DEFAULT NULL COMMENT '创建者',
  `create_time` datetime DEFAULT NULL COMMENT '创建时间',
  `update_by` bigint DEFAULT NULL COMMENT '更新者',
  `update_time` datetime DEFAULT NULL COMMENT '更新时间',
  `remark` varchar(500) DEFAULT NULL COMMENT '备注',
  PRIMARY KEY (`id`),
  KEY `idx_match_score` (`match_id`,`score_value` DESC)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='场次参赛人员记录';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Table structure for table `t_match_round`
--

DROP TABLE IF EXISTS `t_match_round`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `t_match_round` (
  `id` bigint NOT NULL,
  `tenant_id` bigint NOT NULL,
  `tournament_id` bigint NOT NULL,
  `match_id` bigint NOT NULL,
  `round_sequence` int NOT NULL,
  `status` enum('PENDING','GAMING','SETTLED') NOT NULL DEFAULT 'PENDING',
  `create_by` bigint DEFAULT NULL COMMENT '创建者',
  `create_time` datetime DEFAULT NULL COMMENT '创建时间',
  `update_by` bigint DEFAULT NULL COMMENT '更新者',
  `update_time` datetime DEFAULT NULL COMMENT '更新时间',
  `remark` varchar(500) DEFAULT NULL COMMENT '备注',
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='比赛轮次';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Table structure for table `t_player`
--

DROP TABLE IF EXISTS `t_player`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `t_player` (
  `id` bigint NOT NULL,
  `tenant_id` bigint NOT NULL,
  `tournament_id` bigint NOT NULL,
  `name` varchar(50) NOT NULL,
  `avatar` varchar(255) DEFAULT NULL,
  `id_card` varchar(50) DEFAULT NULL COMMENT '身份唯一标识',
  `competitor_id` bigint DEFAULT NULL COMMENT '首赛段参赛者',
  `check_in_number` int DEFAULT NULL COMMENT '首赛段签到号(同队成员相同,不做唯一约束)',
  `tags` json DEFAULT NULL COMMENT '标签: ["种子", "GUEST"]',
  `create_by` bigint DEFAULT NULL COMMENT '创建者',
  `create_time` datetime DEFAULT NULL COMMENT '创建时间',
  `update_by` bigint DEFAULT NULL COMMENT '更新者',
  `update_time` datetime DEFAULT NULL COMMENT '更新时间',
  `remark` varchar(500) DEFAULT NULL COMMENT '备注',
  PRIMARY KEY (`id`),
  KEY `idx_player_check_in_number` (`tournament_id`, `check_in_number`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='选手自然人表';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Table structure for table `t_referee`
--

DROP TABLE IF EXISTS `t_referee`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `t_referee` (
  `id` bigint NOT NULL,
  `tenant_id` bigint NOT NULL,
  `tournament_id` bigint NOT NULL,
  `name` varchar(50) NOT NULL,
  `avatar` varchar(255) DEFAULT NULL COMMENT '头像URL',
  `auth_key` varchar(128) DEFAULT NULL COMMENT '登录凭证',
  `permissions` json DEFAULT NULL COMMENT '权限: ["STAGE_1_GROUP_A"]',
  `create_by` bigint DEFAULT NULL COMMENT '创建者',
  `create_time` datetime DEFAULT NULL COMMENT '创建时间',
  `update_by` bigint DEFAULT NULL COMMENT '更新者',
  `update_time` datetime DEFAULT NULL COMMENT '更新时间',
  `remark` varchar(500) DEFAULT NULL COMMENT '备注',
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='裁判表';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Table structure for table `t_referee_stage`
--

DROP TABLE IF EXISTS `t_referee_stage`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `t_referee_stage` (
  `id` bigint NOT NULL COMMENT '主键ID',
  `tenant_id` bigint NOT NULL COMMENT '租户ID',
  `referee_id` bigint NOT NULL COMMENT '裁判ID',
  `tournament_id` bigint NOT NULL COMMENT '赛事ID(冗余,方便查询)',
  `stage_id` bigint NOT NULL COMMENT '赛段ID',
  `create_by` bigint DEFAULT NULL COMMENT '创建者',
  `create_time` datetime DEFAULT NULL COMMENT '创建时间',
  `update_by` bigint DEFAULT NULL COMMENT '更新者',
  `update_time` datetime DEFAULT NULL COMMENT '更新时间',
  `remark` varchar(500) DEFAULT NULL COMMENT '备注',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_referee_stage` (`referee_id`,`stage_id`),
  KEY `idx_referee_id` (`referee_id`),
  KEY `idx_stage_id` (`stage_id`),
  KEY `idx_tournament_id` (`tournament_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='裁判-赛段关联表';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Table structure for table `t_match_referee`
--

DROP TABLE IF EXISTS `t_match_referee`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `t_match_referee` (
  `id` bigint NOT NULL COMMENT '主键ID',
  `tenant_id` bigint NOT NULL COMMENT '租户ID',
  `match_id` bigint NOT NULL COMMENT '场次ID(海选一圈一场)',
  `referee_id` bigint NOT NULL COMMENT '裁判ID',
  `tournament_id` bigint NOT NULL COMMENT '赛事ID(冗余,方便查询)',
  `create_by` bigint DEFAULT NULL COMMENT '创建者',
  `create_time` datetime DEFAULT NULL COMMENT '创建时间',
  `update_by` bigint DEFAULT NULL COMMENT '更新者',
  `update_time` datetime DEFAULT NULL COMMENT '更新时间',
  `remark` varchar(500) DEFAULT NULL COMMENT '备注',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_match_referee` (`match_id`,`referee_id`),
  KEY `idx_match_referee_match_id` (`match_id`),
  KEY `idx_match_referee_referee_id` (`referee_id`),
  KEY `idx_match_referee_tournament_id` (`tournament_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='裁判-场次(圈)关联表';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Table structure for table `t_round_score`
--

DROP TABLE IF EXISTS `t_round_score`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `t_round_score` (
  `id` bigint NOT NULL,
  `tenant_id` bigint NOT NULL,
  `tournament_id` bigint NOT NULL,
  `round_id` bigint NOT NULL,
  `competitor_id` bigint NOT NULL,
  `action` enum('SCORE','VOTE') DEFAULT NULL,
  `referee_id` bigint DEFAULT NULL,
  `score` decimal(10,2) DEFAULT NULL,
  `dimension` varchar(20) DEFAULT 'MAIN',
  `create_by` bigint DEFAULT NULL COMMENT '创建者',
  `create_time` datetime DEFAULT NULL COMMENT '创建时间',
  `update_by` bigint DEFAULT NULL COMMENT '更新者',
  `update_time` datetime DEFAULT NULL COMMENT '更新时间',
  `remark` varchar(500) DEFAULT NULL COMMENT '备注',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_round_score` (`round_id`, `referee_id`, `competitor_id`, `dimension`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='轮次打分结果';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Table structure for table `t_stage`
--

DROP TABLE IF EXISTS `t_stage`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `t_stage` (
  `id` bigint NOT NULL,
  `tenant_id` bigint NOT NULL,
  `tournament_id` bigint NOT NULL,
  `next_stage_id` bigint DEFAULT NULL COMMENT '下一赛段ID (可修改以实现途中变轨)',
  `parent_stage_id` bigint DEFAULT NULL COMMENT '父ID (用于同分加赛)',
  `name` varchar(50) DEFAULT NULL COMMENT '32进16 / 复活赛',
  `stage_mode` varchar(20) NOT NULL COMMENT 'AUDITION, KNOCKOUT, ARENA, RANK, FREE_MATCH',
  `members` int DEFAULT '1' COMMENT '每队选手数量',
  `visual_col_index` int DEFAULT NULL COMMENT '在大图中处于第几列 (X轴)',
  `rule_config` json DEFAULT NULL,
  -- 名单来源组已搬到独立边表 t_stage_roster_group(赛段间依赖的边+取人规则)
  `roster_applied` tinyint DEFAULT '0' COMMENT '名单快照已物化(apply成功置1)',
  `roster_skipped` tinyint DEFAULT '0' COMMENT '名单显式跳过(不带人)',
  `status` enum('DRAFT','GAMING','SETTLED','DISCARD') DEFAULT 'DRAFT' COMMENT '状态',
  `team_count_start` int DEFAULT '0' COMMENT '起始队伍数量',
  `team_count_end` int DEFAULT '0' COMMENT '晋级队伍数量',
  `is_initialized` tinyint DEFAULT '0' COMMENT '是否完成初始化配置：0-否 1-是',
  `visual_config` json DEFAULT NULL COMMENT '视觉配置：{"color": "#f59e0b", "icon": "trophy"}',
  `create_by` bigint DEFAULT NULL COMMENT '创建者',
  `create_time` datetime DEFAULT NULL COMMENT '创建时间',
  `update_by` bigint DEFAULT NULL COMMENT '更新者',
  `update_time` datetime DEFAULT NULL COMMENT '更新时间',
  `remark` varchar(500) DEFAULT NULL COMMENT '备注',
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='赛段流程';

--
-- Table structure for table `t_stage_roster_group`
-- 赛段名单来源组:赛段间依赖的"边 + 取人规则"。一条行 = 一条出口/入边
-- (source→target),图上的分叉=同 source 多行、汇合=同 target 多行、
-- 平行边=同一对节点之间按圈/名次段切分的多行。
-- auto_generated=1 表示"建段时系统自动补的链式衔接"(删掉即永久生效,不再补回)。
-- 列名不叫 generated:MySQL 8 把 GENERATED 当保留字,裸列名会语法报错。
--

DROP TABLE IF EXISTS `t_stage_roster_group`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `t_stage_roster_group` (
  `id` bigint NOT NULL COMMENT '主键ID',
  `tenant_id` bigint NOT NULL COMMENT '租户ID',
  `tournament_id` bigint NOT NULL COMMENT '赛事ID(冗余,方便按赛事查询)',
  `target_stage_id` bigint NOT NULL COMMENT '入边:这条规则把谁带进哪个赛段',
  `source_stage_id` bigint DEFAULT NULL COMMENT '来源赛段;NULL=外部签到/报名',
  `result_filter` varchar(16) DEFAULT NULL COMMENT 'ADVANCE/ELIMINATED/ANY/WITHDRAWN/PENDING',
  `zone` varchar(32) DEFAULT NULL COMMENT '圈过滤,如 ZONE-1',
  `round_no` int DEFAULT NULL COMMENT '淘汰赛第几轮(display_row)',
  `rank_start` int DEFAULT NULL COMMENT '名次起',
  `rank_end` int DEFAULT NULL COMMENT '名次止',
  `rank_by_zone` tinyint NOT NULL DEFAULT '0' COMMENT '1=名次取圈内名次(rank_in_match),0=赛段全局名次(final_rank)',
  `score_min` decimal(10,2) DEFAULT NULL COMMENT '分数起',
  `score_max` decimal(10,2) DEFAULT NULL COMMENT '分数止',
  `fill_mode` varchar(16) NOT NULL DEFAULT 'AUTO' COMMENT 'AUTO/MANUAL/STREAM',
  `quota` int NOT NULL DEFAULT '0' COMMENT '本组取人上限,0=不限',
  `order_by` varchar(24) DEFAULT NULL COMMENT '组内排序键(空=海选源自动按圈名次轮转)',
  `sort_order` int NOT NULL DEFAULT '1' COMMENT '取人顺序(小者先取)',
  `auto_generated` tinyint NOT NULL DEFAULT '0' COMMENT '1=建段时系统自动补的链式衔接',
  `create_by` bigint DEFAULT NULL COMMENT '创建者',
  `create_time` datetime DEFAULT NULL COMMENT '创建时间',
  `update_by` bigint DEFAULT NULL COMMENT '更新者',
  `update_time` datetime DEFAULT NULL COMMENT '更新时间',
  `remark` varchar(500) DEFAULT NULL COMMENT '备注',
  PRIMARY KEY (`id`),
  KEY `idx_roster_group_target` (`target_stage_id`,`sort_order`),
  KEY `idx_roster_group_source` (`source_stage_id`),
  KEY `idx_roster_group_tournament` (`tournament_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='赛段名单来源组(依赖边+取人规则)';
/*!40101 SET character_set_client = @saved_cs_client */;
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Table structure for table `t_tournament`
--

DROP TABLE IF EXISTS `t_tournament`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `t_tournament` (
  `id` bigint NOT NULL,
  `tenant_id` bigint NOT NULL,
  `name` varchar(100) NOT NULL COMMENT '赛事名称',
  `auth_key` varchar(128) DEFAULT NULL,
  `cover_image` varchar(500) DEFAULT NULL COMMENT '封面图片URL',
  `description` varchar(500) DEFAULT NULL COMMENT '详情',
  `status` tinyint DEFAULT '0' COMMENT '0:筹备 1:进行中 2:结束',
  `deleted` tinyint DEFAULT '0' COMMENT '逻辑删除:0 未删除 1 已删除',
  `logical_width` int DEFAULT '1920' COMMENT '设计稿宽度',
  `logical_height` int DEFAULT '1080' COMMENT '设计稿高度',
  `theme_config` json DEFAULT NULL COMMENT '{"bgColor": "#000", "fontFamily": "Roboto"}',
  `create_by` bigint DEFAULT NULL COMMENT '创建者',
  `create_time` datetime DEFAULT NULL COMMENT '创建时间',
  `update_by` bigint DEFAULT NULL COMMENT '更新者',
  `update_time` datetime DEFAULT NULL COMMENT '更新时间',
  `remark` varchar(500) DEFAULT NULL COMMENT '备注',
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='赛事主表';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Table structure for table `t_vis_scene`
--

DROP TABLE IF EXISTS `t_vis_scene`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `t_vis_scene` (
  `id` bigint NOT NULL,
  `tenant_id` bigint NOT NULL,
  `tournament_id` bigint NOT NULL,
  `name` varchar(50) NOT NULL COMMENT '场景名: 总决赛KV / 竖屏比分',
  `design_width` int DEFAULT '1920',
  `design_height` int DEFAULT '1080',
  `format` varchar(20) DEFAULT 'DEFAULT' COMMENT '场景格式：DEFAULT / VERTICAL / CUSTOM',
  `bg_color` varchar(20) DEFAULT '#000000' COMMENT '背景颜色',
  `sort_order` int DEFAULT '0' COMMENT '场景排序',
  `create_by` bigint DEFAULT NULL COMMENT '创建者',
  `create_time` datetime DEFAULT NULL COMMENT '创建时间',
  `update_by` bigint DEFAULT NULL COMMENT '更新者',
  `update_time` datetime DEFAULT NULL COMMENT '更新时间',
  `remark` varchar(500) DEFAULT NULL COMMENT '备注',
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='可视化场景配置';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Table structure for table `t_vis_widget`
--

DROP TABLE IF EXISTS `t_vis_widget`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `t_vis_widget` (
  `id` bigint NOT NULL,
  `tenant_id` bigint NOT NULL,
  `tournament_id` bigint NOT NULL,
  `scene_id` bigint NOT NULL,
  `name` varchar(50) DEFAULT NULL COMMENT '控件备注',
  `type` varchar(20) NOT NULL COMMENT 'BRACKET, SCOREBOARD, PLAYER_CARD, IMAGE',
  `layout_config` json NOT NULL,
  `x` int DEFAULT '0' COMMENT 'X坐标',
  `y` int DEFAULT '0' COMMENT 'Y坐标',
  `w` int DEFAULT '400' COMMENT '宽度',
  `h` int DEFAULT '200' COMMENT '高度',
  `z_index` int DEFAULT '1' COMMENT 'Z轴层级',
  `visible` tinyint DEFAULT '1' COMMENT '是否可见：0-隐藏 1-显示',
  `locked` tinyint DEFAULT '0' COMMENT '是否锁定：0-否 1-是（锁定后不可编辑）',
  `data_config` json DEFAULT NULL,
  `render_config` json DEFAULT NULL,
  `create_by` bigint DEFAULT NULL COMMENT '创建者',
  `create_time` datetime DEFAULT NULL COMMENT '创建时间',
  `update_by` bigint DEFAULT NULL COMMENT '更新者',
  `update_time` datetime DEFAULT NULL COMMENT '更新时间',
  `remark` varchar(500) DEFAULT NULL COMMENT '备注',
  PRIMARY KEY (`id`),
  KEY `idx_scene` (`scene_id`),
  KEY `idx_type` (`type`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='场景控件元素表';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Table structure for table `t_vis_screen`
--

DROP TABLE IF EXISTS `t_vis_screen`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `t_vis_screen` (
  `id` bigint NOT NULL,
  `tenant_id` bigint NOT NULL,
  `tournament_id` bigint NOT NULL,
  `name` varchar(50) DEFAULT NULL COMMENT '屏幕名',
  `sort_order` int DEFAULT '0' COMMENT '屏幕排序',
  `current_scene_id` bigint DEFAULT NULL COMMENT '当前投射的场景ID(多控制端共用)',
  `create_by` bigint DEFAULT NULL COMMENT '创建者',
  `create_time` datetime DEFAULT NULL COMMENT '创建时间',
  `update_by` bigint DEFAULT NULL COMMENT '更新者',
  `update_time` datetime DEFAULT NULL COMMENT '更新时间',
  `remark` varchar(500) DEFAULT NULL COMMENT '备注',
  PRIMARY KEY (`id`),
  KEY `idx_vis_screen_tournament` (`tournament_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='大屏屏幕配置';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Table structure for table `t_login_account`
--

DROP TABLE IF EXISTS `t_login_account`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `t_login_account` (
  `id` bigint NOT NULL,
  `username` varchar(50) NOT NULL COMMENT '登录账号',
  `password` varchar(100) NOT NULL COMMENT 'BCrypt 加密后的登录密码',
  `create_time` datetime DEFAULT NULL COMMENT '创建时间',
  `update_time` datetime DEFAULT NULL COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_username` (`username`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='系统登录账号表(修改密码后持久化)';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Table structure for table `test_demo`
/*!40101 SET CHARACTER_SET_RESULTS=@OLD_CHARACTER_SET_RESULTS */;
/*!40101 SET COLLATION_CONNECTION=@OLD_COLLATION_CONNECTION */;
/*!40111 SET SQL_NOTES=@OLD_SQL_NOTES */;

-- ----------------------------
-- Table structure for table `t_stage_roster_entry`
-- 赛段中间层名单:一行 = 一个座位(有人=PLAYER / 空位=BYE / 等上游=PENDING),1..N 连续不压紧
-- ----------------------------
DROP TABLE IF EXISTS `t_stage_roster_entry`;
CREATE TABLE `t_stage_roster_entry` (
  `id` bigint NOT NULL COMMENT '雪花ID',
  `tenant_id` bigint NOT NULL COMMENT '租户',
  `tournament_id` bigint NOT NULL COMMENT '赛事ID',
  `target_stage_id` bigint NOT NULL COMMENT '中间层归属:这条入边指向的赛段',
  `slot` bigint DEFAULT NULL COMMENT '座位号 1..N;NULL=待落位(多入口汇合时由导播拖到座位上)',
  `source_slot` bigint DEFAULT NULL COMMENT '来源赛段给出的原座号(备份);实时对账据此判断来源是否改了这个人的座号',
  `slot_kind` varchar(10) NOT NULL COMMENT 'PLAYER=有人 / BYE=轮空空位 / PENDING=等上游填入',
  `ref_type` varchar(10) DEFAULT NULL COMMENT 'SOURCE=来自来源赛段 / GUEST=外卡;空位为 NULL',
  `source_competitor_id` bigint DEFAULT NULL COMMENT 'SOURCE 时指向来源赛段参赛方',
  `source_stage_id` bigint DEFAULT NULL COMMENT '直接来源赛段',
  `source_group_id` bigint DEFAULT NULL COMMENT '入边ID(t_stage_roster_group.id);同一来源多条平行边时区分',
  `player_id` bigint DEFAULT NULL COMMENT 'GUEST 关联选手',
  `guest_name` varchar(100) DEFAULT NULL COMMENT 'GUEST 展示名',
  `guest_type` tinyint NOT NULL DEFAULT '0' COMMENT '0:个人 1:队伍',
  `guest_number` varchar(20) DEFAULT NULL COMMENT '外卡号码',
  `entry_tag` varchar(20) DEFAULT NULL COMMENT 'ADVANCE/REVIVE/GUEST/MANUAL/CHECKIN;空位行为空',
  `origin` varchar(10) NOT NULL COMMENT 'RULE=规则生成 / MANUAL=人工调整(仅提示与显示)',
  `status` varchar(16) NOT NULL COMMENT 'READY=可用 / PENDING=来源未结算',
  `competitor_id` bigint DEFAULT NULL COMMENT '物化到目标层后回填',
  `create_by` bigint DEFAULT NULL COMMENT '创建者',
  `create_time` datetime DEFAULT NULL COMMENT '创建时间',
  `update_by` bigint DEFAULT NULL COMMENT '更新者',
  `update_time` datetime DEFAULT NULL COMMENT '更新时间',
  `remark` varchar(500) DEFAULT NULL COMMENT '备注',
  PRIMARY KEY (`id`),
  KEY `idx_roster_entry_target` (`target_stage_id`),
  KEY `idx_roster_entry_tournament` (`tournament_id`),
  KEY `idx_roster_entry_source` (`source_competitor_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='赛段中间层名单(一条入边=一份名单)';

-- Dump completed on 2026-08-10 10:16:42

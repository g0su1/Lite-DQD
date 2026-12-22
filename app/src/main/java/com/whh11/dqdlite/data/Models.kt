package com.whh11.dqdlite.data

data class FeedTab(val id: Int, val label: String)

data class News(
    val id: Long,
    val title: String,
    val thumb: String?,
    val category: String,
    val subCategory: String,
    val comments: Int,
    val showTime: Long,
    val sortTimestamp: Long = showTime,
    val isVideo: Boolean,
    val isTop: Boolean,
    val author: String,
    val url: String = ""
) {
    val webUrl: String
        get() = if (id > 0) "https://m.dongqiudi.com/article/$id.html" else url.ifBlank { "https://m.dongqiudi.com" }
}

data class NewsPage(
    val items: List<News>,
    val nextUrl: String?
)

/** 关联新闻分页游标：每个频道的下一页 URL（null 表示该频道已无更多） */
data class RelatedNewsCursor(
    val tabCursors: Map<Int, String?> = emptyMap(),
    /** 官方 v3 实体动态接口的下一页 URL；directMode=true 时分页只走它 */
    val directNext: String? = null,
    val directMode: Boolean = false
) {
    /** 空游标表示尚未加载过；非空时任一频道还有下一页即可继续 */
    val hasMore: Boolean
        get() = if (directMode) {
            tabCursors.isEmpty() || tabCursors.values.any { it != null } || directNext != null
        } else {
            tabCursors.isEmpty() || tabCursors.values.any { it != null }
        }
}

/** 关联新闻分页结果 */
data class RelatedNewsPage(
    val items: List<News>,
    val cursor: RelatedNewsCursor
)

/** 圈子帖子图片：thumb 用于列表缩略，large 用于详情/全屏查看 */
data class CircleImage(
    val thumb: String,
    val large: String
) {
    val displayUrl: String get() = thumb.ifBlank { large }
    val fullUrl: String get() = large.ifBlank { thumb }
}

/** 圈子（官方 group）用户发帖——不是资讯，字段对齐 /groups/topic/all/{groupId} */
data class CirclePost(
    val id: Long,
    val content: String,
    val author: String,
    val avatar: String,
    val createdAt: Long,
    val likes: Int,
    val replies: Int,
    val imageUrl: String,
    val images: List<CircleImage> = emptyList()
) {
    val allImages: List<CircleImage>
        get() = images.ifEmpty {
            if (imageUrl.isBlank()) emptyList() else listOf(CircleImage(imageUrl, imageUrl))
        }
}

data class CirclePostPage(
    val items: List<CirclePost>,
    val hasMore: Boolean
)

/** 圈子帖子详情（/topics/{id}?from=m） */
data class CirclePostDetail(
    val id: String,
    val content: String,
    val author: String,
    val avatar: String,
    val createdAt: Long,
    val likes: Int,
    val replies: Int,
    val groupName: String,
    val images: List<CircleImage>
)

/** 圈子回帖（主楼或楼中楼） */
data class CircleReply(
    val id: String,
    val content: String,
    val author: String,
    val avatar: String,
    val createdAt: Long,
    val likes: Int,
    val replyCount: Int,
    val isSubReply: Boolean = false
)

data class CircleReplyPage(
    val replies: List<CircleReply>,
    val total: Int
)

sealed class ContentBlock {
    data class Heading(val text: String) : ContentBlock()
    data class Paragraph(val text: String) : ContentBlock()
    data class Quote(val text: String) : ContentBlock()
    /**
     * @param url     正文内联展示用的地址（官方 200x/720x 缩略图，体积小）
     * @param caption 图注
     * @param fullUrl 点击查看时加载的高清原图（官方 orig-src / data-gif-src）
     */
    data class Image(
        val url: String,
        val caption: String = "",
        val fullUrl: String = url
    ) : ContentBlock()
}

data class ArticleDetail(
    val id: Long,
    val title: String,
    val writer: String,
    val time: String,
    val thumb: String?,
    val blocks: List<ContentBlock>,
    val imageUrls: List<String>,
    val videoUrl: String? = null,
    val webUrl: String = "https://m.dongqiudi.com/article/$id.html",
    /** 帖子涉及的球队 / 球员（来自官方 infos.channels，按相关度排序） */
    val entities: List<ArticleEntity> = emptyList()
)

/** 文章关联实体：kind = "team" / "player"，id 为球队或球员 ID（可直接跳转原生主页） */
data class ArticleEntity(
    val kind: String,
    val id: String,
    val name: String,
    val logo: String?
) {
    val isTeam: Boolean get() = kind == "team"
}

data class CommentItem(
    val id: String,
    val userName: String,
    val userAvatar: String?,
    val content: String,
    val time: String,
    val upCount: Int,
    val replyCount: Int,
    val isHot: Boolean = false,
    val quoteUser: String = "",
    val quoteContent: String = ""
)

data class CommentPage(
    val hotComments: List<CommentItem>,
    val comments: List<CommentItem>,
    val total: Int,
    val nextUrl: String?
)

/** 单条评论下的回复分页（接口 /v2/comment/{id}/reply） */
data class ReplyPage(
    val replies: List<CommentItem>,
    val nextUrl: String?
)

enum class SportCategory(val label: String, val apiPath: String, val cmpType: String = "") {
    ALL("全部", "", ""),
    SOCCER("足球", "soccer", "soccer"),
    BASKETBALL("篮球", "basketball", "basketball"),
    ESPORTS("电竞", "esport"),
    TENNIS("网球", "tennis"),
    SPORTS("体坛", "sport")
}

data class Match(
    val id: String,
    val teamAId: String = "",
    val teamBId: String = "",
    val teamA: String,
    val teamB: String,
    val logoA: String?,
    val logoB: String?,
    val scoreA: String,
    val scoreB: String,
    val halfScoreA: String = "",
    val halfScoreB: String = "",
    val status: String,
    val period: String,
    val competition: String,
    val competitionColor: String?,
    val startPlay: String,
    val timeUtc: String,
    val category: String = "足球"
) {
    val isPlayed: Boolean
        get() = status.equals("Played", ignoreCase = true) || status.contains("完")
    val isLive: Boolean
        get() = status.equals("Playing", ignoreCase = true) ||
            status.equals("Live", ignoreCase = true) ||
            period.contains("分") || period.contains("节") ||
            (period.isNotBlank() && period != "FT" && !isPlayed && hasScore)
    val hasScore: Boolean get() = scoreA.isNotBlank() && scoreB.isNotBlank()

    val scoreAInt: Int? get() = scoreA.trim().toIntOrNull()
    val scoreBInt: Int? get() = scoreB.trim().toIntOrNull()
    val teamAWon: Boolean get() = hasScore && (scoreAInt ?: -1) > (scoreBInt ?: -1)
    val teamBWon: Boolean get() = hasScore && (scoreBInt ?: -1) > (scoreAInt ?: -1)

    val dateGroup: String
        get() = if (startPlay.length >= 10) startPlay.substring(0, 10) else "近期赛程"

    val timeLabel: String
        get() = when {
            startPlay.length >= 16 -> startPlay.substring(11, 16)
            timeUtc.length >= 5 -> timeUtc.take(5)
            else -> ""
        }

    /** 关注页等无日期分组头场景使用：MM-dd HH:mm */
    val dateTimeLabel: String
        get() = when {
            dateGroup.length == 10 && timeLabel.isNotBlank() -> "${dateGroup.substring(5)} $timeLabel"
            else -> timeLabel
        }

    val centreLabel: String
        get() = when {
            hasScore -> "$scoreA - $scoreB"
            // 未开赛统一显示 VS，开球时间已在上方赛事行给出，避免同一个时间重复两次
            else -> "VS"
        }

    val stateLabel: String
        get() = when {
            isLive -> period.ifBlank { "进行中" }
            isPlayed -> if (halfScoreA.isNotBlank() && halfScoreB.isNotBlank()) "完场 ($halfScoreA-$halfScoreB)" else "完场"
            else -> "未开赛"
        }

    val webUrl: String get() = "https://m.dongqiudi.com/match/$id"
}

data class MatchEvent(
    val minute: String,
    val isTeamA: Boolean,
    val playerName: String,
    val iconUrl: String?,
    val typeText: String
)

/** 比赛列表概要事件：时间 + 球员 + 类型（进球/点球/黄牌/红牌等） */
data class MatchBriefEvent(
    val minute: String,
    val playerName: String,
    val kind: String,   // G / PG / YC / RC / AS / OG
    val isTeamA: Boolean
)

data class MatchStat(
    val label: String,
    val valueA: String,
    val valueB: String,
    val ratioA: Float
)

data class LineupPlayer(
    val id: String,
    val name: String,
    val number: String,
    val position: String,
    val avatar: String?,
    val isCaptain: Boolean = false
)

data class MatchDetail(
    val matchId: String,
    val competition: String,
    val status: String,
    val period: String,
    val startTime: String,
    val teamA: String,
    val teamB: String,
    val teamAId: String = "",
    val teamBId: String = "",
    val logoA: String?,
    val logoB: String?,
    val scoreA: String,
    val scoreB: String,
    val venue: String = "",
    val weather: String = "",
    val referee: String = "",
    val formationA: String = "",
    val formationB: String = "",
    val events: List<MatchEvent> = emptyList(),
    val stats: List<MatchStat> = emptyList(),
    val lineupA: List<LineupPlayer> = emptyList(),
    val lineupB: List<LineupPlayer> = emptyList(),
    val subsA: List<LineupPlayer> = emptyList(),
    val subsB: List<LineupPlayer> = emptyList(),
    val analysis: MatchAnalysis? = null,
    val reportArticleId: String = ""
)

data class AnalysisRecordItem(
    val date: String,
    val competition: String,
    val teamA: String,
    val teamB: String,
    val scoreA: String,
    val scoreB: String
)

data class AnalysisTableSide(
    val rank: String,
    val played: String,
    val win: String,
    val draw: String,
    val loss: String,
    val points: String,
    val winRate: String = ""
)

data class SidelinePlayer(
    val name: String,
    val reason: String,
    val logo: String? = null
)

data class MatchAnalysis(
    val battleSummary: String = "",
    val battleHistory: List<AnalysisRecordItem> = emptyList(),
    val recentA: List<AnalysisRecordItem> = emptyList(),
    val recentB: List<AnalysisRecordItem> = emptyList(),
    val tableA: AnalysisTableSide? = null,
    val tableB: AnalysisTableSide? = null,
    val sidelineA: List<SidelinePlayer> = emptyList(),
    val sidelineB: List<SidelinePlayer> = emptyList()
)

data class TeamFact(val label: String, val value: String)
data class TeamHonor(val name: String, val times: String, val logo: String? = null)

data class TeamMemberItem(
    val personId: String,
    val name: String,
    val number: String,
    val positionGroup: String,
    val avatar: String?,
    val goals: String = "",
    val appearances: String = "",
    /** 官方细分类：教练 / 助理教练 / 体能教练 / 队医 …… */
    val memberType: String = "",
    /** 教练与工作人员没有球员主页，列表里不响应跳转 */
    val isStaff: Boolean = false
)

/** 球员某场比赛的关键事件（进球/助攻/点球/红黄牌），minute 为官方倒计时分钟 */
data class PlayerMatchEvent(
    val minute: String,
    val kind: String
)

/**
 * 球员某场比赛的官方评分。
 * rating=懂球帝编辑评分，dqdRating=官方数据评分（均来自 person/matches 接口）。
 */
data class PlayerMatchRating(
    val rating: String = "",
    val dqdRating: String = ""
) {
    val hasRating: Boolean get() = rating.isNotBlank() || dqdRating.isNotBlank()
}

data class TeamDetail(
    val teamId: String,
    val name: String,
    val enName: String,
    val logo: String?,
    val facts: List<TeamFact>,
    val honors: List<TeamHonor>,
    val members: List<TeamMemberItem>,
    val schedule: List<Match>
)

/** 球队当前所在联赛与排名（由赛程主赛事 + 该赛事积分榜反查得出） */
data class TeamLeagueRank(
    val leagueName: String,
    val rank: Int,
    val leagueId: String = ""
)

data class PlayerCareerItem(
    val teamId: String,
    val teamName: String,
    val teamLogo: String?,
    val startDate: String,
    val endDate: String
)

data class PlayerTransferItem(
    val date: String,
    val fromClub: String,
    val toClub: String,
    val fee: String
)

/** 身价历史点：日期 + 身价（欧元数值）+ 展示文本 */
data class MarketValuePoint(
    val date: String,
    val value: Long,
    val valueText: String
)

data class PlayerInjuryItem(
    val injury: String,
    val dateFrom: String,
    val dateUntil: String,
    val days: String,
    val isCurrent: Boolean = false,
    val gamesMissed: String = "",
    val teams: String = ""
)

/** 教练执教履历：球队 + 任期 + 战绩 */
data class CoachCareerItem(
    val teamId: String,
    val teamName: String,
    val teamLogo: String?,
    val startDate: String,
    val endDate: String,
    val role: String,
    val win: String,
    val draw: String,
    val loss: String,
    val winRate: String
)

/** 教练/工作人员详情：档案 + 执教履历 + 球员时期履历 + 教练荣誉 */
data class StaffDetail(
    val personId: String,
    val name: String,
    val enName: String,
    val avatar: String?,
    val staffType: String,
    val facts: List<TeamFact>,
    val coachCareers: List<CoachCareerItem>,
    val playerCareers: List<PlayerCareerItem>,
    val trainerHonors: List<TeamHonor>
)

data class PlayerDetail(
    val personId: String,
    val name: String,
    val enName: String,
    val avatar: String?,
    val teamId: String = "",
    val teamName: String = "",
    val facts: List<TeamFact>,
    val styles: List<String>,
    val strengths: List<String>,
    val honors: List<TeamHonor>,
    val careers: List<PlayerCareerItem>,
    val transfers: List<PlayerTransferItem>,
    val injuries: List<PlayerInjuryItem>,
    val currentInjuries: List<PlayerInjuryItem> = emptyList(),
    val marketValues: List<MarketValuePoint> = emptyList()
)

data class MenuLeague(
    val id: String,
    val label: String,
    val logo: String?,
    val competitionId: String,
    val seasonId: String,
    val seasonTitle: String,
    val standingUrl: String,
    val personRankUrl: String,
    val teamRankUrl: String,
    val scheduleUrl: String
)

data class DataMenuGroup(
    val title: String,
    val leagues: List<MenuLeague>
)

data class StandingRow(
    val rank: Int,
    val teamId: String,
    val teamName: String,
    val teamLogo: String?,
    val played: String,
    val win: String,
    val draw: String,
    val loss: String,
    val goalsFor: String,
    val goalsAgainst: String,
    val points: String,
    val groupTitle: String = "",
    val zoneColor: String? = null,
    val zoneText: String = "",
    val rankDelta: Int? = null
)

/** 积分榜分区（欧冠区/亚冠区/降级区…），from/to 为 0 基行下标，含两端 */
data class StandingZone(
    val text: String,
    val color: String,
    val from: Int,
    val to: Int,
    val group: String = ""
)

/** 积分榜 = 行数据 + 分区图例 */
data class StandingTable(
    val rows: List<StandingRow> = emptyList(),
    val zones: List<StandingZone> = emptyList(),
    val note: String = ""
)

data class RankSubTab(
    val name: String,
    val type: String,
    val url: String
)

data class PlayerRankRow(
    val rank: Int,
    val playerId: String,
    val playerName: String,
    val playerLogo: String?,
    val teamId: String,
    val teamName: String,
    val teamLogo: String?,
    val count: String
)

data class SearchTeam(
    val teamId: String,
    val name: String,
    val enName: String,
    val logo: String?
)

data class SearchPlayer(
    val playerId: String,
    val name: String,
    val teamName: String,
    val logo: String?
)

data class SearchResult(
    val teams: List<SearchTeam>,
    val players: List<SearchPlayer>,
    val news: List<News>
)

data class FollowedTeam(
    val teamId: String,
    val name: String,
    val logo: String? = null,
    val leagueHint: String = "",
    val flag: String = ""
) {
    /** 首页图标显示内容：队徽优先，其次国旗 emoji */
    val emblem: String? get() = logo.takeIf { !it.isNullOrBlank() }
        ?: flag.takeIf { it.isNotBlank() }
}

data class SavedArticle(
    val id: Long,
    val title: String,
    val thumb: String?,
    val author: String = "",
    val savedAt: Long = System.currentTimeMillis()
)

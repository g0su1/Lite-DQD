package com.whh11.dqdlite.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.whh11.dqdlite.data.DqdApi
import com.whh11.dqdlite.data.FollowedTeam
import com.whh11.dqdlite.data.LocalStore
import com.whh11.dqdlite.data.Match
import com.whh11.dqdlite.data.MatchBriefEvent
import com.whh11.dqdlite.data.MatchTime
import com.whh11.dqdlite.data.News
import com.whh11.dqdlite.data.SportCategory
import kotlinx.coroutines.async

/**
 * 全赛季赛程 → 「近期赛程」列表（顺序与赛事页一致：由早到晚正序）：
 * 先放最近 3 场已结束的比赛（时间正序），再接未开始的比赛（时间正序）。
 */
private fun arrangeSchedule(raw: List<Match>): List<Match> {
    if (raw.isEmpty()) return emptyList()
    // startPlay 已成为北京时间，当前时刻也必须按北京时间取，否则会把未开赛误判为已结束
    val now = MatchTime.nowText()
    val valid = raw.filter { it.startPlay.isNotBlank() }
    if (valid.isEmpty()) return raw
    val past = valid.filter { it.startPlay <= now }.sortedBy { it.startPlay }.takeLast(3)
    val future = valid.filter { it.startPlay > now }.sortedBy { it.startPlay }
    return (past + future).distinctBy { it.id }
}

/**
 * 主队与关注中心：
 * 赛程走球队维度全赛季接口（data/tab/new 只有 2~3 天赛程，主队常常一场都匹配不到），
 * 资讯走官方多频道标题匹配 + 队名别名（官方搜索接口的 news 段已失效，恒为空）。
 */
@Composable
fun FollowTab(
    scrollToTopTrigger: Int,
    onOpenArticle: (News) -> Unit,
    onOpenMatch: (String) -> Unit,
    onOpenSearch: () -> Unit
) {
    val followed by LocalStore.followedTeams.collectAsState()
    val primaryId by LocalStore.primaryTeamId.collectAsState()
    val primaryIds by LocalStore.primaryTeamIds.collectAsState()
    val pureMode by LocalStore.pureMode.collectAsState()

    // 排序：第一主队 → 其他主队 → 普通关注（先按球队 ID 去重，避免同名重复标签）
    val sortedTeams = remember(followed, primaryId, primaryIds) {
        followed
            .distinctBy { it.teamId.ifBlank { it.name } }
            .sortedWith(
                compareBy<FollowedTeam> { when {
                    it.teamId == primaryId -> 0
                    it.teamId in primaryIds -> 1
                    else -> 2
                } }
            )
    }
    var selectedIdx by remember { mutableIntStateOf(0) }
    val currentTeam = sortedTeams.getOrNull(selectedIdx.coerceIn(0, (sortedTeams.size - 1).coerceAtLeast(0)))

    var teamMatches by remember { mutableStateOf<List<Match>>(emptyList()) }
    var teamNews by remember { mutableStateOf<List<News>>(emptyList()) }
    // 比赛概要（进球/点球/红黄牌），按 matchId 索引，与比赛页保持一致
    var briefEvents by remember { mutableStateOf<Map<String, List<MatchBriefEvent>>>(emptyMap()) }
    var loadedBriefIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var loading by remember { mutableStateOf(true) }
    var matchVisibleCount by remember { mutableIntStateOf(5) } // 近期赛程默认展示 5 场，点「更多」再展开 5 场

    LaunchedEffect(currentTeam?.teamId, currentTeam?.name, scrollToTopTrigger, pureMode) {
        val t = currentTeam ?: return@LaunchedEffect
        loading = true
        matchVisibleCount = 5
        val keywords = DqdApi.teamKeywords(t.name)
        // 赛程与资讯互不依赖，并发拉取
        val scheduleDeferred = async {
            runCatching { DqdApi.teamSchedule(t.teamId) }.getOrElse { emptyList() }
        }
        val newsDeferred = async {
            runCatching { DqdApi.relatedNews(keywords, pagesPerTab = 1) }.getOrElse { emptyList() }
        }

        val schedule = scheduleDeferred.await()
        teamMatches = if (schedule.isNotEmpty()) {
            arrangeSchedule(schedule)
        } else {
            // 兜底：球队 ID 缺失或赛程接口异常时，退回当日赛程里的同名/同 ID 比赛
            val matchCategory = if (pureMode) SportCategory.SOCCER else SportCategory.ALL
            val all = runCatching { DqdApi.matches(matchCategory) }.getOrElse { emptyList() }
            all.filter { m ->
                (t.teamId.isNotBlank() && (m.teamAId == t.teamId || m.teamBId == t.teamId)) ||
                    m.teamA == t.name || m.teamB == t.name
            }
        }

        val news = newsDeferred.await()
        val filtered = if (pureMode) DqdApi.onlySoccerNews(news) else news
        teamNews = filtered
            .distinctBy { if (it.id > 0) it.id.toString() else it.title }
            .sortedByDescending { it.showTime }
        loading = false
    }

    // 关注页近期比赛同样展示比赛概要：仅拉已完赛/进行中的场次，分批并发避免阻塞首屏
    LaunchedEffect(teamMatches) {
        val candidates = teamMatches.filter { it.isPlayed || it.isLive }.map { it.id }.distinct().take(30)
        val todo = candidates - loadedBriefIds
        if (todo.isEmpty()) return@LaunchedEffect
        for (chunk in todo.chunked(6)) {
            val part = runCatching { DqdApi.matchesBriefEvents(chunk) }.getOrDefault(emptyMap())
            briefEvents = briefEvents + part
            loadedBriefIds = loadedBriefIds + chunk.toSet()
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(DqdColors.Bg)
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .background(DqdColors.Card)
                .statusBarsPadding()
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 6.dp, top = 8.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("关注与主队", color = DqdColors.TextPrimary, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.weight(1f))
                IconButton(onClick = onOpenSearch) {
                    Icon(Icons.Outlined.Add, contentDescription = "搜索添加球队", tint = DqdColors.TextPrimary)
                }
            }

            if (sortedTeams.isNotEmpty()) {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    itemsIndexed(sortedTeams) { idx, team ->
                        val active = team.teamId == currentTeam?.teamId && team.name == currentTeam.name
                        val isFirst = team.teamId == primaryId
                        val isPrimaryTeam = team.teamId in primaryIds
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clip(RoundedCornerShape(18.dp))
                                .background(if (active) DqdColors.Primary else DqdColors.SurfaceHigh)
                                .clickable { selectedIdx = idx }
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            if (isFirst || isPrimaryTeam) {
                                Icon(
                                    Icons.Rounded.Star,
                                    contentDescription = if (isFirst) "第一主队" else "主队",
                                    tint = when {
                                        isFirst -> Color(0xFFFFE066)
                                        isPrimaryTeam -> DqdColors.Amber
                                        else -> Color.White
                                    },
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                            }
                            Text(
                                team.name,
                                color = if (active) Color.White else DqdColors.TextPrimary,
                                fontSize = 13.sp,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Normal
                            )
                        }
                    }
                }
            }
            HorizontalDivider(thickness = 0.5.dp, color = DqdColors.Divider)
        }

        if (currentTeam == null) {
            EmptyBox("点击右上角 + 搜索并关注你的主队")
            return
        }

        val listState = rememberLazyListState()
        // 与赛事页一致：正序列表中默认把最新一场完赛的比赛置顶显示
        LaunchedEffect(currentTeam?.teamId, teamMatches, loading) {
            if (loading) return@LaunchedEffect
            val latestPlayed = teamMatches.indexOfLast { it.isPlayed }
            if (latestPlayed >= 0 && latestPlayed < matchVisibleCount) {
                // 2 = 球队卡（index 0）+ "近期赛程"标题（index 1）
                listState.scrollToItem(2 + latestPlayed)
            }
        }

        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 92.dp)
        ) {
            // 主队卡片操作条
            item(key = "team_header") {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(14.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(DqdColors.Card)
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TeamCrest(currentTeam.logo, 38)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(currentTeam.name, color = DqdColors.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        if (currentTeam.leagueHint.isNotBlank()) {
                            Text(currentTeam.leagueHint, color = DqdColors.TextTertiary, fontSize = 12.sp)
                        }
                    }
                    val isFirst = currentTeam.teamId == primaryId
                    val isPrimaryTeam = currentTeam.teamId in primaryIds
                    Column(horizontalAlignment = Alignment.End) {
                        // 设为主队 / 取消主队
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (isPrimaryTeam) DqdColors.PrimaryContainer else DqdColors.SurfaceHigh)
                                .clickable { LocalStore.togglePrimaryTeam(currentTeam.teamId) }
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                        ) {
                            Text(
                                if (isPrimaryTeam) "★ 已设主队" else "☆ 设为主队",
                                color = if (isPrimaryTeam) DqdColors.Primary else DqdColors.TextSecondary,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        // 主队且非第一主队时，提供「设为第一主队」入口
                        if (isPrimaryTeam && !isFirst) {
                            Spacer(Modifier.height(6.dp))
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(DqdColors.SurfaceHigh)
                                    .clickable { LocalStore.setPrimaryTeam(currentTeam.teamId) }
                                    .padding(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                Text(
                                    "设为第一主队",
                                    color = DqdColors.Amber,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            }

            // 近期比赛
            if (teamMatches.isNotEmpty()) {
                item(key = "m_title") {
                    Text(
                        "近期赛程",
                        color = DqdColors.TextSecondary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                    )
                }
                val visibleMatches = teamMatches.take(matchVisibleCount)
                itemsIndexed(visibleMatches, key = { i, m -> "tm_${m.id}_$i" }) { _, m ->
                    DqdMatchRow(
                        match = m,
                        brief = briefEvents[m.id].orEmpty(),
                        showDate = true,
                        onClick = { onOpenMatch(m.id) }
                    )
                    HorizontalDivider(
                        Modifier
                            .background(DqdColors.Card)
                            .padding(horizontal = 16.dp),
                        thickness = 0.5.dp,
                        color = DqdColors.Divider
                    )
                }
                if (matchVisibleCount < teamMatches.size) {
                    item(key = "m_more") {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(DqdColors.SurfaceHigh)
                                .clickable { matchVisibleCount = (matchVisibleCount + 5).coerceAtMost(teamMatches.size) }
                                .padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                "更多赛程（还有 ${teamMatches.size - matchVisibleCount} 场）",
                                color = DqdColors.Primary,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }

            // 相关资讯
            item(key = "n_title") {
                Text(
                    "${currentTeam.name} 相关资讯",
                    color = DqdColors.TextSecondary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 6.dp)
                )
            }

            when {
                loading && teamNews.isEmpty() -> item(key = "ld") { Box(Modifier.height(160.dp)) { LoadingBox() } }
                teamNews.isEmpty() -> item(key = "em") {
                    Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                        Text("暂无 ${currentTeam.name} 最新关联资讯", color = DqdColors.TextTertiary, fontSize = 13.sp)
                    }
                }
                else -> itemsIndexed(teamNews, key = { i, n -> "tn_${n.id}_$i" }) { i, n ->
                    NewsRowItem(news = n, onClick = { onOpenArticle(n) })
                    if (i != teamNews.lastIndex) {
                        HorizontalDivider(
                            Modifier
                                .background(DqdColors.Card)
                                .padding(horizontal = 16.dp),
                            thickness = 0.5.dp,
                            color = DqdColors.Divider
                        )
                    }
                }
            }
        }
    }
}

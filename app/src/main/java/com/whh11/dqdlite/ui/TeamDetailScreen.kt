package com.whh11.dqdlite.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarBorder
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.whh11.dqdlite.data.DqdApi
import com.whh11.dqdlite.data.FollowedTeam
import com.whh11.dqdlite.data.LocalStore
import com.whh11.dqdlite.data.Match
import com.whh11.dqdlite.data.MatchTime
import com.whh11.dqdlite.data.News
import com.whh11.dqdlite.data.RelatedNewsCursor
import com.whh11.dqdlite.data.TeamDetail
import com.whh11.dqdlite.data.TeamLeagueRank
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * 懂球帝全原生球队主页（赛程战绩 + 关联新闻 + 一线队名单 + 资料荣誉）。
 */
@Composable
fun TeamDetailScreen(
    teamId: String,
    fallbackName: String,
    onBack: () -> Unit,
    onOpenMatch: (String) -> Unit,
    onOpenArticle: (News) -> Unit,
    onOpenPlayer: (personId: String, playerName: String) -> Unit,
    onOpenStaff: (personId: String, staffName: String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var detail by remember { mutableStateOf<TeamDetail?>(null) }
    var leagueRank by remember { mutableStateOf<TeamLeagueRank?>(null) }
    var relatedNews by remember { mutableStateOf<List<News>>(emptyList()) }
    var newsCursor by remember { mutableStateOf(RelatedNewsCursor()) }
    var newsLoading by remember { mutableStateOf(true) }
    var newsMoreLoading by remember { mutableStateOf(false) }
    var newsKeywords by remember { mutableStateOf<List<String>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var subTab by rememberSaveable { mutableIntStateOf(0) } // 0=赛程, 1=新闻, 2=大名单, 3=资料荣誉
    // 从大名单点进球员详情后返回：记住该球员 ID，回到大名单时自动滚动定位到他
    var focusPlayerId by rememberSaveable { mutableStateOf<String?>(null) }
    // 大名单成员的当前伤病（personId -> 伤病文本），增量并发拉取，不阻塞首屏
    var memberInjuries by remember { mutableStateOf<Map<String, String>>(emptyMap()) }

    val followed by LocalStore.followedTeams.collectAsState()
    val isFollowed = remember(followed, teamId, fallbackName) {
        followed.any { (teamId.isNotBlank() && it.teamId == teamId) || it.name == fallbackName }
    }

    suspend fun load() {
        loading = true
        error = null
        runCatching { DqdApi.teamDetail(teamId) }
            .onSuccess { td ->
                detail = td
                loading = false
                newsLoading = true
                // 用别名（巴塞罗那→巴萨、皇马…）召回，避免全名匹配不到简称新闻而一片空白
                newsKeywords = listOf(td.name, fallbackName).distinct()
                val page = runCatching { DqdApi.relatedNewsForEntity(td.name, fallbackName) }.getOrNull()
                relatedNews = page?.items.orEmpty()
                newsCursor = page?.cursor ?: RelatedNewsCursor()
                newsLoading = false
                // 联赛 + 排名：走赛程主赛事反查积分榜，失败就只显示队名（不影响其它内容）
                leagueRank = runCatching {
                    DqdApi.teamLeagueRank(teamId, td.name.ifBlank { fallbackName }, td.schedule)
                }.getOrNull()
            }
            .onFailure {
                error = it.message ?: "球队主页加载失败"
                loading = false
                newsLoading = false
            }
    }

    LaunchedEffect(teamId) { load() }

    // 大名单就绪后增量拉取当前伤病（只拉球员，跳过教练/工作人员）
    LaunchedEffect(detail) {
        val ids = detail?.members?.filter { !it.isStaff }?.map { it.personId }.orEmpty()
        if (ids.isEmpty()) return@LaunchedEffect
        val part = runCatching { DqdApi.teamMemberInjuries(ids) }.getOrDefault(emptyMap())
        memberInjuries = part.filterValues { it.isNotBlank() }
    }

    // 加载更多关联新闻：用上一次的游标继续往后翻，把新条目并入列表（按 id/标题去重）
    suspend fun loadMoreNews() {
        if (newsMoreLoading || !newsCursor.hasMore || newsKeywords.isEmpty()) return
        newsMoreLoading = true
        val page = runCatching {
            DqdApi.relatedNewsForEntity(newsKeywords.firstOrNull().orEmpty(), newsKeywords.drop(1).firstOrNull().orEmpty(), newsCursor)
        }.getOrNull()
        if (page != null) {
            val existing = relatedNews.map { if (it.id > 0) it.id.toString() else it.title }.toSet()
            val added = page.items.filter {
                val key = if (it.id > 0) it.id.toString() else it.title
                key !in existing
            }
            if (added.isNotEmpty()) relatedNews = (relatedNews + added).sortedByDescending { it.showTime }
            newsCursor = page.cursor
        }
        newsMoreLoading = false
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(DqdColors.Bg)
    ) {
        // 顶部栏
        Row(
            Modifier
                .fillMaxWidth()
                .background(DqdColors.Card)
                .statusBarsPadding()
                .padding(horizontal = 4.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回", tint = DqdColors.TextPrimary)
            }
            val td = detail
            TeamCrest(td?.logo, 28)
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    td?.name?.ifBlank { fallbackName } ?: fallbackName,
                    color = DqdColors.TextPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!td?.enName.isNullOrBlank()) {
                    Text(td!!.enName, color = DqdColors.TextTertiary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                // 当前联赛 + 排名（例：西甲 · 第 1 名）
                leagueRank?.let { lr ->
                    Spacer(Modifier.height(1.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            lr.leagueName,
                            color = DqdColors.TextSecondary,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(" · ", color = DqdColors.TextTertiary, fontSize = 11.sp)
                        Text(
                            "第 ${lr.rank} 名",
                            color = DqdColors.Primary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
            IconButton(onClick = {
                val tName = td?.name?.ifBlank { fallbackName } ?: fallbackName
                LocalStore.toggleFollowTeam(FollowedTeam(teamId, tName, td?.logo))
            }) {
                Icon(
                    if (isFollowed) Icons.Filled.Star else Icons.Outlined.StarBorder,
                    contentDescription = "关注",
                    tint = if (isFollowed) DqdColors.Amber else DqdColors.TextSecondary
                )
            }
        }

        // 子 Tab
        Row(
            Modifier
                .fillMaxWidth()
                .background(DqdColors.Card)
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(22.dp)
        ) {
            listOf("赛程", "新闻", "大名单", "资料", "圈子").forEachIndexed { idx, label ->
                val active = subTab == idx
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .clickable { subTab = idx }
                        .padding(top = 8.dp, bottom = 6.dp)
                ) {
                    Text(
                        label,
                        color = if (active) DqdColors.Primary else DqdColors.TextSecondary,
                        fontSize = 14.sp,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal
                    )
                    Spacer(Modifier.height(5.dp))
                    Box(
                        Modifier
                            .width(if (active) 20.dp else 0.dp)
                            .height(2.5.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(DqdColors.Primary)
                    )
                }
            }
        }
        HorizontalDivider(thickness = 0.5.dp, color = DqdColors.Divider)

        Box(
            Modifier
                .fillMaxSize()
                // 左右滑动切换「赛程 / 新闻 / 大名单 / 资料 / 圈子」
                .then(
                    swipeToSwitchTab(
                        canPrev = subTab > 0,
                        canNext = subTab < 4,
                        onPrev = { subTab = (subTab - 1).coerceAtLeast(0) },
                        onNext = { subTab = (subTab + 1).coerceAtMost(4) }
                    )
                )
        ) {
            when {
                loading -> LoadingBox()
                error != null && detail == null -> ErrorRetryBox(error!!, onRetry = { scope.launch { load() } })
                else -> {
                    val td = detail!!
                    when (subTab) {
                        0 -> TeamScheduleTab(td.schedule, onOpenMatch)
                        1 -> TeamNewsTab(
                            newsLoading, relatedNews, td.name, onOpenArticle,
                            newsMoreLoading, newsCursor.hasMore
                        ) { scope.launch { loadMoreNews() } }
                        2 -> TeamMembersTab(
                            td.members,
                            focusPlayerId,
                            memberInjuries,
                            onOpenPlayer = { pid, pname ->
                                focusPlayerId = pid
                                onOpenPlayer(pid, pname)
                            },
                            onOpenStaff = onOpenStaff,
                            onFocusConsumed = { focusPlayerId = null }
                        )
                        3 -> TeamFactsTab(td)
                        else -> CircleFeedTab(
                            entityId = teamId,
                            type = "team",
                            title = td.name.ifBlank { fallbackName },
                            onOpenArticle = onOpenArticle
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TeamScheduleTab(schedule: List<Match>, onOpenMatch: (String) -> Unit) {
    if (schedule.isEmpty()) {
        EmptyBox("暂无本赛季赛程数据")
        return
    }
    // 与比赛页一致：由早到晚正序，进入时把「最近一场已结束」滚到屏幕中间
    val ordered = remember(schedule) { MatchTime.orderAscending(schedule) }
    val anchorIndex = remember(ordered) { MatchTime.anchorIndexOf(ordered) }
    val listState = rememberLazyListState()
    LaunchedEffect(anchorIndex, ordered.size) {
        if (ordered.isEmpty()) return@LaunchedEffect
        listState.scrollToItem(anchorIndex)
        val viewport = snapshotFlow { listState.layoutInfo.viewportSize.height }.first { it > 0 }
        listState.scrollBy(-viewport / 2f)
    }
    LazyColumn(
        Modifier
            .fillMaxSize()
            .navigationBarsPadding(),
        state = listState,
        contentPadding = PaddingValues(vertical = 8.dp)
    ) {
        items(ordered, key = { it.id }) { m ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(DqdColors.Card)
                    .clickable { onOpenMatch(m.id) }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.width(74.dp)) {
                    Text(m.dateGroup, color = DqdColors.TextSecondary, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
                    Text(m.competition, color = DqdColors.TextTertiary, fontSize = 10.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(
                    m.teamA,
                    color = DqdColors.TextPrimary,
                    fontSize = 13.sp,
                    fontWeight = if (m.teamAWon) FontWeight.Bold else FontWeight.Normal,
                    textAlign = TextAlign.End,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Box(
                    Modifier
                        .width(64.dp)
                        .padding(horizontal = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        if (m.hasScore) "${m.scoreA} - ${m.scoreB}" else m.timeLabel.ifBlank { "VS" },
                        color = if (m.isLive) DqdColors.Primary else if (m.hasScore) DqdColors.TextPrimary else DqdColors.TextSecondary,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                Text(
                    m.teamB,
                    color = DqdColors.TextPrimary,
                    fontSize = 13.sp,
                    fontWeight = if (m.teamBWon) FontWeight.Bold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
            HorizontalDivider(thickness = 0.5.dp, color = DqdColors.Divider)
        }
    }
}

@Composable
private fun TeamNewsTab(
    loading: Boolean,
    list: List<News>,
    teamName: String,
    onOpenArticle: (News) -> Unit,
    moreLoading: Boolean = false,
    hasMore: Boolean = false,
    onLoadMore: () -> Unit = {}
) {
    when {
        loading -> LoadingBox()
        list.isEmpty() -> EmptyBox("近期频道中暂无「$teamName」相关新闻")
        else -> LazyColumn(
            Modifier
                .fillMaxSize()
                .navigationBarsPadding(),
            contentPadding = PaddingValues(bottom = 20.dp)
        ) {
            items(list, key = { "${it.id}_${it.title}" }) { item ->
                NewsRowItem(item, onClick = { onOpenArticle(item) })
                HorizontalDivider(thickness = 0.5.dp, color = DqdColors.Divider)
            }
            item(key = "load_more") {
                NewsLoadMoreRow(moreLoading, hasMore, onLoadMore)
            }
        }
    }
}

/** 关联新闻列表底部的「加载更多」按钮：无更多时给出尽头提示 */
@Composable
fun NewsLoadMoreRow(loading: Boolean, hasMore: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = !loading && hasMore) { onClick() }
            .padding(vertical = 16.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            when {
                loading -> "加载中…"
                hasMore -> "加载更多相关资讯"
                else -> "— 没有更多了 —"
            },
            color = if (hasMore && !loading) DqdColors.Primary else DqdColors.TextTertiary,
            fontSize = 12.5.sp,
            fontWeight = if (hasMore && !loading) FontWeight.Medium else FontWeight.Normal
        )
    }
}

@Composable
private fun TeamMembersTab(
    members: List<com.whh11.dqdlite.data.TeamMemberItem>,
    focusPlayerId: String?,
    injuries: Map<String, String>,
    onOpenPlayer: (String, String) -> Unit,
    onOpenStaff: (String, String) -> Unit,
    onFocusConsumed: () -> Unit
) {
    if (members.isEmpty()) {
        EmptyBox("暂无一线队大名单")
        return
    }
    val grouped = remember(members) {
        val byPos = members.groupBy { it.positionGroup }
        val preferred = listOf("教练组", "工作人员", "前锋", "中场", "后卫", "门将")
        preferred.mapNotNull { title -> byPos[title]?.let { title to it } } +
            byPos.filterKeys { it !in preferred }.toList()
    }
    val listState = rememberLazyListState()
    // 从球员详情返回时把刚才点进去的球员滚到屏幕中部；定位一次后清除标记，避免反复跳转
    LaunchedEffect(focusPlayerId, grouped) {
        if (focusPlayerId.isNullOrBlank()) return@LaunchedEffect
        val index = grouped.indexOfFirst { (_, list) -> list.any { it.personId == focusPlayerId } }
        if (index < 0) return@LaunchedEffect
        // 每个分组标题占一项，该球员前面还有若干球员项 —— 算出 LazyColumn 里的真实下标
        var itemIndex = 0
        for ((pos, list) in grouped.take(index)) {
            itemIndex += 1 + list.size // 分组标题 + 组内球员
        }
        itemIndex += 1 // 目标球员所在分组的标题
        itemIndex += grouped[index].second.indexOfFirst { it.personId == focusPlayerId }
        listState.scrollToItem(itemIndex.coerceAtLeast(0))
        val viewport = snapshotFlow { listState.layoutInfo.viewportSize.height }.first { it > 0 }
        listState.scrollBy(-viewport / 2f)
        onFocusConsumed()
    }
    LazyColumn(
        Modifier
            .fillMaxSize()
            .navigationBarsPadding(),
        state = listState,
        contentPadding = PaddingValues(bottom = 24.dp)
    ) {
        grouped.forEach { (pos, list) ->
            if (pos.isNotBlank()) {
                item(key = "pos_$pos") {
                    Text(
                        pos,
                        color = DqdColors.Primary,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                    )
                }
            }
            items(list, key = { "${pos}_${it.personId}" }) { p ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(DqdColors.Card)
                        // 教练/工作人员走独立的教练详情页，球员走球员主页
                        .clickable {
                            if (p.isStaff) onOpenStaff(p.personId, p.name)
                            else onOpenPlayer(p.personId, p.name)
                        }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (!p.avatar.isNullOrBlank()) {
                        AsyncImage(
                            model = p.avatar,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(DqdColors.SurfaceHigh)
                        )
                    } else {
                        Box(
                            Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(DqdColors.SurfaceHigh),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(p.name.take(1), color = DqdColors.TextSecondary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(p.name, color = DqdColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        val sub = listOfNotNull(
                            p.memberType.takeIf { it.isNotBlank() && p.isStaff },
                            p.number.takeIf { it.isNotBlank() }?.let { "${it}号" },
                            p.appearances.takeIf { it.isNotBlank() && it != "0" }?.let { "出场 $it" },
                            p.goals.takeIf { it.isNotBlank() && it != "0" }?.let { "进球 $it" }
                        ).joinToString(" · ")
                        if (sub.isNotBlank()) {
                            Text(
                                sub,
                                color = DqdColors.TextTertiary,
                                fontSize = 11.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        // 当前伤病单独一行，避免与出场/进球挤在一起被截断
                        injuries[p.personId]?.takeIf { it.isNotBlank() }?.let { injury ->
                            Text(
                                "⚠ $injury",
                                color = DqdColors.TextTertiary,
                                fontSize = 11.5.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                HorizontalDivider(thickness = 0.5.dp, color = DqdColors.Divider)
            }
        }
    }
}

@Composable
private fun TeamFactsTab(td: TeamDetail) {
    LazyColumn(
        Modifier
            .fillMaxSize()
            .navigationBarsPadding(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (td.facts.isNotEmpty()) {
            item {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(DqdColors.Card)
                        .padding(14.dp)
                ) {
                    Text("俱乐部档案", color = DqdColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(10.dp))
                    td.facts.forEach { f ->
                        Row(Modifier.padding(vertical = 4.dp)) {
                            Text(f.label, color = DqdColors.TextTertiary, fontSize = 13.sp, modifier = Modifier.width(84.dp))
                            Text(f.value, color = DqdColors.TextPrimary, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
        if (td.honors.isNotEmpty()) {
            item {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(DqdColors.Card)
                        .padding(14.dp)
                ) {
                    Text("主要荣誉", color = DqdColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(10.dp))
                    td.honors.forEach { h ->
                        Row(Modifier.padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                            TeamCrest(h.logo, 22)
                            Spacer(Modifier.width(10.dp))
                            Text(h.name, color = DqdColors.TextPrimary, fontSize = 13.5.sp, modifier = Modifier.weight(1f))
                            Text("${h.times}次", color = DqdColors.Primary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

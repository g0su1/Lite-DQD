package com.whh11.dqdlite.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlin.math.roundToInt
import coil.compose.AsyncImage
import com.whh11.dqdlite.data.DqdApi
import com.whh11.dqdlite.data.Match
import com.whh11.dqdlite.data.MatchTime
import com.whh11.dqdlite.data.News
import com.whh11.dqdlite.data.PlayerDetail
import com.whh11.dqdlite.data.PlayerMatchEvent
import com.whh11.dqdlite.data.PlayerMatchRating
import com.whh11.dqdlite.data.RelatedNewsCursor
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * 懂球帝全原生球员主页（资料特点 + 相关新闻 + 所属球队赛程 + 生涯/转会/伤病）。
 */
@Composable
fun PlayerDetailScreen(
    personId: String,
    fallbackName: String,
    onBack: () -> Unit,
    onOpenArticle: (News) -> Unit,
    onOpenMatch: (String) -> Unit,
    onOpenTeam: (teamId: String, teamName: String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var detail by remember { mutableStateOf<PlayerDetail?>(null) }
    var relatedNews by remember { mutableStateOf<List<News>>(emptyList()) }
    var newsCursor by remember { mutableStateOf(RelatedNewsCursor()) }
    var teamSchedule by remember { mutableStateOf<List<Match>>(emptyList()) }
    var matchEvents by remember { mutableStateOf<Map<String, List<PlayerMatchEvent>>>(emptyMap()) }
    var matchRatings by remember { mutableStateOf<Map<String, PlayerMatchRating>>(emptyMap()) }
    var eventsLoading by remember { mutableStateOf(false) }
    var newsLoading by remember { mutableStateOf(true) }
    var newsMoreLoading by remember { mutableStateOf(false) }
    var newsKeywords by remember { mutableStateOf<List<String>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    // 用 rememberSaveable：从比赛详情返回后仍停留在进入前的子标签
    var subTab by rememberSaveable { mutableIntStateOf(0) } // 0=资料特点, 1=新闻, 2=赛程, 3=履历转会
    // 赛程列表滚动位置：返回后恢复到原比赛处，而不是被锚点居中逻辑重置
    var scheduleScrollIndex by rememberSaveable { mutableIntStateOf(-1) }
    var scheduleScrollOffset by rememberSaveable { mutableIntStateOf(0) }

    suspend fun load() {
        loading = true
        error = null
        runCatching { DqdApi.playerDetail(personId) }
            .onSuccess { pd ->
                detail = pd
                loading = false
                newsLoading = true
                newsKeywords = listOf(pd.name, fallbackName, pd.teamName).distinct()
                // 主源：官方 App 同款动态接口，按 personId 精准拉取；空结果降级到关键词+球队召回
                val official = runCatching { DqdApi.entityFeeds(personId, "person") }.getOrNull()
                val page = if (official != null && official.items.isNotEmpty()) {
                    official
                } else {
                    runCatching { DqdApi.relatedNewsForPlayer(pd.name, fallbackName, pd.teamName) }.getOrNull()
                }
                relatedNews = page?.items.orEmpty()
                newsCursor = page?.cursor ?: RelatedNewsCursor()
                newsLoading = false
                if (pd.teamId.isNotBlank()) {
                    val sched = runCatching { DqdApi.teamDetail(pd.teamId).schedule }.getOrDefault(emptyList())
                    teamSchedule = sched
                    // 关键事件逐场拉取（每场一次 lineup，6 场一批并发）
                    eventsLoading = true
                    matchEvents = runCatching {
                        DqdApi.playerMatchEvents(personId, sched.filter { it.isPlayed }.map { it.id })
                    }.getOrDefault(emptyMap())
                    // 官方评分走 person/matches，一次请求拿全赛季（含赛程里没有的场次）
                    matchRatings = runCatching { DqdApi.playerMatchRatings(personId) }.getOrDefault(emptyMap())
                    eventsLoading = false
                }
            }
            .onFailure {
                error = it.message ?: "球员主页加载失败"
                loading = false
                newsLoading = false
            }
    }

    LaunchedEffect(personId) { load() }

    // 加载更多球员关联新闻
    suspend fun loadMoreNews() {
        if (newsMoreLoading || !newsCursor.hasMore || newsKeywords.isEmpty()) return
        newsMoreLoading = true
        val page = if (newsCursor.directMode) {
            // 官方动态接口分页：直接走 data.next
            runCatching { DqdApi.entityFeeds(personId, "person", newsCursor.directNext) }.getOrNull()
        } else {
            runCatching {
                DqdApi.relatedNewsForPlayer(
                    playerName = newsKeywords.getOrNull(0).orEmpty(),
                    fallback = newsKeywords.getOrNull(1).orEmpty(),
                    teamName = newsKeywords.getOrNull(2).orEmpty(),
                    cursor = newsCursor
                )
            }.getOrNull()
        }
        if (page != null) {
            val existing = relatedNews.map { if (it.id > 0) it.id.toString() else it.title }.toSet()
            val added = page.items.filter {
                val key = if (it.id > 0) it.id.toString() else it.title
                key !in existing
            }
            if (added.isNotEmpty()) relatedNews = relatedNews + added
            newsCursor = page.cursor
        }
        newsMoreLoading = false
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(DqdColors.Bg)
    ) {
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
            val pd = detail
            if (!pd?.avatar.isNullOrBlank()) {
                AsyncImage(
                    model = pd!!.avatar,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(DqdColors.SurfaceHigh)
                )
                Spacer(Modifier.width(8.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(
                    pd?.name?.ifBlank { fallbackName } ?: fallbackName,
                    color = DqdColors.TextPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!pd?.teamName.isNullOrBlank()) {
                    Text(
                        pd!!.teamName,
                        color = DqdColors.Primary,
                        fontSize = 11.5.sp,
                        modifier = Modifier.clickable(enabled = pd.teamId.isNotBlank()) {
                            onOpenTeam(pd.teamId, pd.teamName)
                        }
                    )
                }
            }
        }

        Row(
            Modifier
                .fillMaxWidth()
                .background(DqdColors.Card)
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(22.dp)
        ) {
            listOf("资料特点", "新闻", "赛程", "履历", "圈子").forEachIndexed { idx, label ->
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
                // 资料特点 / 新闻 / 赛程 / 履历 / 圈子，左右滑动切换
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
                    val pd = detail!!
                    when (subTab) {
                        0 -> PlayerProfileTab(pd)
                        1 -> PlayerNewsTab(
                            newsLoading, relatedNews, pd.name, onOpenArticle,
                            newsMoreLoading, newsCursor.hasMore
                        ) { scope.launch { loadMoreNews() } }
                        2 -> PlayerScheduleTab(
                            teamSchedule, matchEvents, matchRatings, eventsLoading, pd.teamName, onOpenMatch,
                            savedScrollIndex = scheduleScrollIndex,
                            savedScrollOffset = scheduleScrollOffset,
                            onScroll = { idx, off ->
                                scheduleScrollIndex = idx
                                scheduleScrollOffset = off
                            }
                        )
                        3 -> PlayerCareerTab(pd, onOpenTeam)
                        else -> CircleFeedTab(
                            entityId = personId,
                            type = "person",
                            title = pd.name,
                            onOpenArticle = onOpenArticle
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlayerProfileTab(pd: PlayerDetail) {
    LazyColumn(
        Modifier
            .fillMaxSize()
            .navigationBarsPadding(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (pd.facts.isNotEmpty()) {
            item {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(DqdColors.Card)
                        .padding(14.dp)
                ) {
                    Text("基本档案", color = DqdColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(10.dp))
                    pd.facts.forEach { f ->
                        Row(Modifier.padding(vertical = 4.dp)) {
                            Text(f.label, color = DqdColors.TextTertiary, fontSize = 13.sp, modifier = Modifier.width(84.dp))
                            Text(f.value, color = DqdColors.TextPrimary, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
        if (pd.strengths.isNotEmpty() || pd.styles.isNotEmpty()) {
            item {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(DqdColors.Card)
                        .padding(14.dp)
                ) {
                    Text("技术特点", color = DqdColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    if (pd.strengths.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            pd.strengths.forEach { s ->
                                Box(
                                    Modifier
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(DqdColors.PrimaryContainer)
                                        .padding(horizontal = 10.dp, vertical = 4.dp)
                                ) {
                                    Text(s, color = DqdColors.Primary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                }
                            }
                        }
                    }
                    if (pd.styles.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            pd.styles.forEach { s ->
                                Box(
                                    Modifier
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(DqdColors.SurfaceHigh)
                                        .padding(horizontal = 10.dp, vertical = 4.dp)
                                ) {
                                    Text(s, color = DqdColors.TextSecondary, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
        if (pd.honors.isNotEmpty()) {
            item {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(DqdColors.Card)
                        .padding(14.dp)
                ) {
                    Text("所获荣誉", color = DqdColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(10.dp))
                    pd.honors.forEach { h ->
                        Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            TeamCrest(h.logo, 20)
                            Spacer(Modifier.width(8.dp))
                            Text(h.name, color = DqdColors.TextPrimary, fontSize = 13.sp, modifier = Modifier.weight(1f))
                            Text("${h.times}次", color = DqdColors.Primary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlayerNewsTab(
    loading: Boolean,
    list: List<News>,
    playerName: String,
    onOpenArticle: (News) -> Unit,
    moreLoading: Boolean = false,
    hasMore: Boolean = false,
    onLoadMore: () -> Unit = {}
) {
    when {
        loading -> LoadingBox()
        list.isEmpty() -> EmptyBox("近期频道中暂无「$playerName」相关新闻")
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlayerScheduleTab(
    schedule: List<Match>,
    matchEvents: Map<String, List<PlayerMatchEvent>>,
    matchRatings: Map<String, PlayerMatchRating>,
    eventsLoading: Boolean,
    teamName: String,
    onOpenMatch: (String) -> Unit,
    savedScrollIndex: Int = -1,
    savedScrollOffset: Int = 0,
    onScroll: (Int, Int) -> Unit = { _, _ -> }
) {
    if (schedule.isEmpty()) {
        EmptyBox(if (teamName.isBlank()) "暂无所属球队赛程" else "暂无 $teamName 的本赛季赛程")
        return
    }
    // 与比赛页/球队页一致：由早到晚正序，最近完赛一场默认落在屏幕中部
    val ordered = remember(schedule) { MatchTime.orderAscending(schedule) }
    val anchorIndex = remember(ordered) { MatchTime.anchorIndexOf(ordered) }
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = savedScrollIndex.coerceAtLeast(0),
        initialFirstVisibleItemScrollOffset = savedScrollOffset.coerceAtLeast(0)
    )
    LaunchedEffect(anchorIndex, ordered.size) {
        if (ordered.isEmpty()) return@LaunchedEffect
        // 从比赛详情返回：已有有效滚动位置就恢复，不再强制锚点居中
        if (savedScrollIndex in 0 until ordered.size) {
            listState.scrollToItem(savedScrollIndex, savedScrollOffset)
            return@LaunchedEffect
        }
        listState.scrollToItem(anchorIndex)
        val viewport = snapshotFlow { listState.layoutInfo.viewportSize.height }.first { it > 0 }
        listState.scrollBy(-viewport / 2f)
    }
    // 滚动时保存位置，返回后据此恢复
    LaunchedEffect(listState) {
        snapshotFlow { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
            .collect { (idx, off) -> onScroll(idx, off) }
    }
    LazyColumn(
        Modifier
            .fillMaxSize()
            .navigationBarsPadding(),
        state = listState,
        contentPadding = PaddingValues(vertical = 8.dp)
    ) {
        if (eventsLoading) {
            item(key = "events_loading") {
                Text(
                    "关键事件载入中…",
                    color = DqdColors.TextTertiary,
                    fontSize = 11.sp,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                )
            }
        }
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
                    Text(m.dateGroup, color = DqdColors.TextSecondary, fontSize = 11.5.sp)
                    Text(m.competition, color = DqdColors.TextTertiary, fontSize = 10.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(m.teamA, color = DqdColors.TextPrimary, fontSize = 13.sp, textAlign = TextAlign.End, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Text(
                    if (m.hasScore) "${m.scoreA} - ${m.scoreB}" else m.timeLabel.ifBlank { "VS" },
                    color = DqdColors.Primary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.width(62.dp)
                )
                Text(m.teamB, color = DqdColors.TextPrimary, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            }
            // 本场官方评分 + 关键事件：评分来自 person/matches，事件来自 lineup 按 person_id 精确匹配
            val events = matchEvents[m.id].orEmpty()
            val rating = matchRatings[m.id]
            if (events.isNotEmpty() || (rating != null && rating.hasRating)) {
                FlowRow(
                    Modifier
                        .fillMaxWidth()
                        .background(DqdColors.Card)
                        .padding(start = 14.dp, end = 14.dp, bottom = 9.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (rating != null && rating.hasRating) {
                        // 评分：官方数据分（dqd_rating）为主，懂球帝编辑分（rating）为辅
                        listOfNotNull(
                            rating.dqdRating.takeIf { it.isNotBlank() }?.let { "评分 $it" to DqdColors.Primary },
                            rating.rating.takeIf { it.isNotBlank() }?.let { "编辑 $it" to DqdColors.Amber }
                        ).forEach { (label, color) ->
                            Text(
                                label,
                                color = color,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(color.copy(alpha = 0.12f))
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                    events.forEach { e ->
                        val (label, color) = eventVisual(e)
                        Text(
                            "${e.minute}' $label",
                            color = color,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(color.copy(alpha = 0.12f))
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }
            HorizontalDivider(thickness = 0.5.dp, color = DqdColors.Divider)
        }
    }
}

/** 官方事件代码 → 中文标签与配色 */
@Composable
private fun eventVisual(e: PlayerMatchEvent): Pair<String, androidx.compose.ui.graphics.Color> = when (e.kind) {
    "G" -> "进球" to DqdColors.Primary
    "PG" -> "点球" to DqdColors.Primary
    "AS" -> "助攻" to DqdColors.Amber
    "YC" -> "黄牌" to DqdColors.Amber
    "RC" -> "红牌" to DqdColors.Red
    "PM" -> "罚失点球" to DqdColors.TextTertiary
    "OG" -> "乌龙" to DqdColors.Red
    else -> e.kind to DqdColors.TextTertiary
}

@Composable
private fun PlayerCareerTab(pd: PlayerDetail, onOpenTeam: (String, String) -> Unit) {
    LazyColumn(
        Modifier
            .fillMaxSize()
            .navigationBarsPadding(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (pd.marketValues.size >= 2) {
            item {
                MarketValueChart(pd.marketValues)
            }
        }
        if (pd.careers.isNotEmpty()) {
            item {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(DqdColors.Card)
                        .padding(14.dp)
                ) {
                    Text("俱乐部履历", color = DqdColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(10.dp))
                    pd.careers.forEach { c ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable(enabled = c.teamId.isNotBlank()) { onOpenTeam(c.teamId, c.teamName) }
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TeamCrest(c.teamLogo, 22)
                            Spacer(Modifier.width(10.dp))
                            Text(c.teamName, color = DqdColors.TextPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                            Text("${c.startDate} ~ ${c.endDate}", color = DqdColors.TextTertiary, fontSize = 11.5.sp)
                        }
                    }
                }
            }
        }
        if (pd.transfers.isNotEmpty()) {
            item {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(DqdColors.Card)
                        .padding(14.dp)
                ) {
                    Text("转会记录", color = DqdColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(10.dp))
                    pd.transfers.forEach { t ->
                        Row(Modifier.padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(t.date, color = DqdColors.TextTertiary, fontSize = 11.5.sp, modifier = Modifier.width(78.dp))
                            Text("${t.fromClub} → ${t.toClub}", color = DqdColors.TextPrimary, fontSize = 13.sp, modifier = Modifier.weight(1f))
                            if (t.fee.isNotBlank()) {
                                Text(t.fee, color = DqdColors.Primary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
        }
        if (pd.currentInjuries.isNotEmpty()) {
            item {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(DqdColors.Card)
                        .padding(14.dp)
                ) {
                    Text("当前伤病", color = DqdColors.Red, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(10.dp))
                    pd.currentInjuries.forEach { inj ->
                        Row(Modifier.padding(vertical = 4.dp)) {
                            Text(
                                if (inj.dateUntil.isNotBlank()) "${inj.dateFrom}~${inj.dateUntil}" else inj.dateFrom,
                                color = DqdColors.TextTertiary,
                                fontSize = 11.5.sp,
                                modifier = Modifier.width(126.dp)
                            )
                            Text(inj.injury, color = DqdColors.TextPrimary, fontSize = 12.5.sp, modifier = Modifier.weight(1f))
                            if (inj.days.isNotBlank()) {
                                Text("${inj.days}天", color = DqdColors.Red, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }
        if (pd.injuries.isNotEmpty()) {
            item {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(DqdColors.Card)
                        .padding(14.dp)
                ) {
                    Text("伤病历史", color = DqdColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(10.dp))
                    pd.injuries.take(10).forEach { inj ->
                        Row(Modifier.padding(vertical = 4.dp)) {
                            Text("${inj.dateFrom}~${inj.dateUntil}", color = DqdColors.TextTertiary, fontSize = 11.5.sp, modifier = Modifier.width(126.dp))
                            Text(inj.injury, color = DqdColors.TextPrimary, fontSize = 12.5.sp, modifier = Modifier.weight(1f))
                            if (inj.days.isNotBlank()) {
                                Text("${inj.days}天", color = DqdColors.Red, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 身价变化折线图：横轴时间、竖轴身价。
 * 数据来自官方 person/detail 的 history_market_values（含德转身价）。
 */
@Composable
private fun MarketValueChart(points: List<com.whh11.dqdlite.data.MarketValuePoint>) {
    val maxLong = points.maxOf { it.value }
    val minLong = points.minOf { it.value }
    val maxV = maxLong.toFloat()
    val minV = minLong.toFloat()
    val span = (maxV - minV).coerceAtLeast(1f)
    val chartColor = DqdColors.Primary
    val gridColor = DqdColors.TextTertiary.copy(alpha = 0.3f)
    val labelColor = DqdColors.TextTertiary
    val textMeasurer = rememberTextMeasurer()
    val axisStyle = TextStyle(color = labelColor, fontSize = 10.sp)
    val axisLabels = listOf(
        formatAxisValue(maxLong),
        formatAxisValue(maxLong / 2 + minLong / 2),
        formatAxisValue(minLong)
    )
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(DqdColors.Card)
            .padding(14.dp)
    ) {
        Text("身价变化", color = DqdColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(4.dp))
        Text(
            "单位：欧元 · 数据来源：转会市场 · ${points.first().valueText} → ${points.last().valueText}",
            color = labelColor,
            fontSize = 11.sp
        )
        Spacer(Modifier.height(10.dp))
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(150.dp)
        ) {
            val w = size.width
            val h = size.height
            val padTop = 28f
            val padBottom = 24f
            val padLeft = 48f
            val padRight = 8f
            val drawH = h - padTop - padBottom
            val xAt = { i: Int -> padLeft + (w - padLeft - padRight) * i / (points.size - 1).coerceAtLeast(1) }
            val yAt = { v: Long -> padTop + drawH * (1f - (v.toFloat() - minV) / span) }

            // 横向网格线 + 纵轴数值（最高 / 中间 / 最低）
            for (r in 0..2) {
                val y = padTop + drawH * r / 2f
                drawLine(gridColor, Offset(padLeft, y), Offset(w - padRight, y), strokeWidth = 1f)
                val label = axisLabels[r]
                val measured = textMeasurer.measure(label, axisStyle)
                drawText(
                    textMeasurer,
                    label,
                    topLeft = Offset(0f, y - measured.size.height / 2f),
                    style = axisStyle
                )
            }
            // 折线
            val path = Path().apply {
                points.forEachIndexed { i, p ->
                    val x = xAt(i)
                    val y = yAt(p.value)
                    if (i == 0) moveTo(x, y) else lineTo(x, y)
                }
            }
            drawPath(path, chartColor, style = Stroke(width = 2.5f))
            // 数据点
            points.forEachIndexed { i, p ->
                val x = xAt(i)
                val y = yAt(p.value)
                drawCircle(Color(0xFFFFFFFF), radius = 4f, center = Offset(x, y))
                drawCircle(chartColor, radius = 3f, center = Offset(x, y))
            }
        }
        // 日期标签（最多显示 5 个，均匀分布）
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 48.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            val step = (points.size - 1).coerceAtLeast(1)
            val idxs = if (points.size <= 5) points.indices.toList()
                       else (0..4).map { (it * step / 4).coerceIn(0, points.size - 1) }
            idxs.forEach { i ->
                Text(points[i].date.take(7), color = labelColor, fontSize = 9.sp)
            }
        }
    }
}

/** 身价轴标签：100000 -> 10万，120000000 -> 1.2亿 */
private fun formatAxisValue(value: Long): String {
    if (value >= 100_000_000L) return "${formatAxisNumber(value / 100_000_000f)}亿"
    if (value >= 10_000L) return "${formatAxisNumber(value / 10_000f)}万"
    return value.toString()
}

private fun formatAxisNumber(value: Float): String {
    if (value >= 10f) return value.roundToInt().toString()
    return String.format(Locale.CHINA, "%.1f", value).trimEnd('0', '.')
}

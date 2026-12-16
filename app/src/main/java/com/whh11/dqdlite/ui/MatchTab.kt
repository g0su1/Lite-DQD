package com.whh11.dqdlite.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.SportsSoccer
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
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
import com.whh11.dqdlite.data.LeagueTier
import com.whh11.dqdlite.data.LocalStore
import com.whh11.dqdlite.data.Match
import com.whh11.dqdlite.data.SportCategory
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun MatchTab(
    scrollToTopTrigger: Int,
    onOpenMatch: (String) -> Unit
) {
    val pureMode by LocalStore.pureMode.collectAsState()
    // 纯粹模式只保留足球分类，隐藏其他项目切换入口
    val categories = if (pureMode) listOf(SportCategory.SOCCER) else SportCategory.entries
    var selectedCatIndex by rememberSaveable { mutableIntStateOf(0) }
    val safeCatIndex = selectedCatIndex.coerceIn(0, (categories.size - 1).coerceAtLeast(0))
    val currentCat = categories[safeCatIndex]

    var matches by remember { mutableStateOf<List<Match>>(emptyList()) }
    // 每场比赛的关键事件概要（进球/点球/黄牌/红牌），按 matchId 索引
    var briefEvents by remember { mutableStateOf<Map<String, List<com.whh11.dqdlite.data.MatchBriefEvent>>>(emptyMap()) }
    var loadedBriefIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var loading by remember { mutableStateOf(true) }
    var refreshing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    // 只有「主队」加星；普通关注球队不加星。
    // 匹配键同时收 teamId 与队名：部分赛事源的 teamId 编码与客户端搜索不一致，单靠 id 会漏。
    val followed by LocalStore.followedTeams.collectAsState()
    val primaryIds by LocalStore.primaryTeamIds.collectAsState()
    val primaryKeySet = remember(primaryIds, followed) {
        val ids = primaryIds.filter { it.isNotBlank() }.toSet()
        val names = followed
            .filter { it.teamId in ids || it.name in ids }
            .map { it.name.trim() }
            .filter { it.isNotBlank() }
        ids + names
    }

    // 联赛筛选：被隐藏的赛事名（低级别/冷门）
    val hiddenLeagues by LocalStore.hiddenLeagues.collectAsState()
    var showFilter by remember { mutableStateOf(false) }

    // 当前数据里出现过的赛事（按级别、场次排序），供筛选面板展示
    val leagueStats = remember(matches) {
        matches.groupBy { it.competition.ifBlank { "其他" } }
            .map { (name, list) -> name to list.size }
            .sortedWith(compareBy({ LeagueTier.tierOf(it.first) }, { -it.second }))
    }

    // 正序（由早到晚）：上方是已结束的历史，下方是即将进行的比赛；
    // 未来只展示到今天之后 7 天（超过一周的赛程暂不铺开）
    val orderedMatches = remember(matches, hiddenLeagues) {
        matches
            .filter { m -> (dayOffsetOf(m.dateGroup) ?: 0L) <= 7L }
            .filter { m -> m.competition.isBlank() || m.competition !in hiddenLeagues }
            .sortedWith(compareBy({ it.startPlay }, { it.id }))
    }
    val rows = remember(orderedMatches) { buildMatchRows(orderedMatches) }
    val anchorIndex = remember(rows) { findAnchorIndex(rows) }

    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    suspend fun load(isRefresh: Boolean = false) {
        if (isRefresh) refreshing = true else loading = true
        error = null
        val base = runCatching { DqdApi.matches(currentCat) }.getOrDefault(emptyList())
        // 官方焦点流（data/tab/new）只收录豪门场次，关注球队的杯赛/低级别场次（如
        // 比利亚雷亚尔的国王杯）会被漏掉。补拉关注球队的全赛季赛程，按时间窗口
        // 取「最近完赛 + 未来一周」并入，保证关注队的每一场都能在比赛页看到。
        val extra = if (currentCat == SportCategory.SOCCER || currentCat == SportCategory.ALL) {
            val teamIds = followed.map { it.teamId }.filter { it.isNotBlank() }.distinct().take(20)
            // 并发拉取关注球队赛程，避免串行 6 次请求拖慢首屏
            kotlinx.coroutines.coroutineScope {
                teamIds.map { id ->
                    async(kotlinx.coroutines.Dispatchers.IO) {
                        runCatching { DqdApi.teamSchedule(id) }.getOrDefault(emptyList<Match>())
                    }
                }.awaitAll().flatten()
            }
        } else emptyList()
        val now = System.currentTimeMillis()
        val windowStart = now - 14L * 86_400_000L
        val windowEnd = now + 8L * 86_400_000L
        val extraInWindow = extra.filter { m ->
            val ts = runCatching {
                java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).parse(m.startPlay)?.time
            }.getOrNull()
            ts != null && ts in windowStart..windowEnd
        }
        val merged = (base + extraInWindow).distinctBy { it.id }
        if (merged.isNotEmpty()) {
            matches = merged
        } else {
            error = "赛程加载失败"
        }
        loading = false
        refreshing = false
    }

    // 异步增量拉取比赛概要（进球/红黄牌），不阻塞首屏；只拉已完赛/进行中的比赛
    LaunchedEffect(matches) {
        val candidates = matches.filter { it.isPlayed || it.isLive }.map { it.id }.distinct().take(30)
        val todo = candidates - loadedBriefIds
        if (todo.isEmpty()) return@LaunchedEffect
        for (chunk in todo.chunked(6)) {
            val part = runCatching { DqdApi.matchesBriefEvents(chunk) }.getOrDefault(emptyMap())
            briefEvents = briefEvents + part
            loadedBriefIds = loadedBriefIds + chunk.toSet()
        }
    }

    LaunchedEffect(pureMode) { selectedCatIndex = 0 }
    // 关注球队变化时也重拉：新关注的球队赛程要及时并入赛事页
    val followedKey = followed.map { it.teamId }.distinct().joinToString(",")
    LaunchedEffect(safeCatIndex, pureMode, followedKey) { load() }

    // 首次进入/切换分类后，把「最新完赛」定位到屏幕中部：往上刷是之前的比赛，往下刷是即将进行的比赛
    LaunchedEffect(anchorIndex, rows.size, safeCatIndex) {
        if (rows.isEmpty() || anchorIndex < 0) return@LaunchedEffect
        listState.scrollToItem(anchorIndex)
        val viewport = snapshotFlow { listState.layoutInfo.viewportSize.height }.first { it > 0 }
        listState.scrollBy(-viewport / 2f)
    }

    LaunchedEffect(scrollToTopTrigger) {
        if (scrollToTopTrigger > 0) {
            load(isRefresh = true)
            if (anchorIndex >= 0) {
                listState.scrollToItem(anchorIndex)
                val viewport = snapshotFlow { listState.layoutInfo.viewportSize.height }.first { it > 0 }
                listState.scrollBy(-viewport / 2f)
            }
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(DqdColors.Bg)
    ) {
        // 顶栏 + 项目切换
        Column(
            Modifier
                .fillMaxWidth()
                .background(DqdColors.Card)
                .statusBarsPadding()
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 6.dp, top = 10.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "比赛",
                    color = DqdColors.TextPrimary,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.ExtraBold,
                    modifier = Modifier.weight(1f)
                )
                if (hiddenLeagues.isNotEmpty()) {
                    Text(
                        "已隐藏 ${hiddenLeagues.size}",
                        color = DqdColors.TextTertiary,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(end = 2.dp)
                    )
                }
                IconButton(onClick = { showFilter = true }) {
                    Icon(
                        Icons.Rounded.Tune,
                        contentDescription = "联赛筛选",
                        tint = if (hiddenLeagues.isEmpty()) DqdColors.TextSecondary else DqdColors.Primary
                    )
                }
            }
            if (!pureMode) {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(18.dp)
                ) {
                    itemsIndexed(categories) { idx, cat ->
                        val active = idx == safeCatIndex
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.clickable { selectedCatIndex = idx }
                        ) {
                            Text(
                                cat.label,
                                color = if (active) DqdColors.Primary else DqdColors.TextSecondary,
                                fontSize = 14.5.sp,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Normal
                            )
                            Spacer(Modifier.height(4.dp))
                            Box(
                                Modifier
                                    .width(if (active) 16.dp else 0.dp)
                                    .height(2.5.dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(DqdColors.Primary)
                            )
                        }
                    }
                }
            }
            HorizontalDivider(thickness = 0.5.dp, color = DqdColors.Divider)
        }

        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = { scope.launch { load(isRefresh = true) } },
            modifier = Modifier.fillMaxSize()
        ) {
            when {
                loading && matches.isEmpty() -> LoadingBox()
                error != null && matches.isEmpty() -> ErrorRetryBox(error!!, onRetry = { scope.launch { load() } })
                rows.isEmpty() -> EmptyBox("${currentCat.label} 近期没有比赛")
                else -> {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 92.dp)
                    ) {
                        rows.forEachIndexed { index, row ->
                            when (row) {
                                is MatchRowItem.Header -> stickyHeader(key = "date_${row.date}_$index") {
                                    MatchDateHeader(row.date, row.count)
                                }
                                is MatchRowItem.Row -> item(key = "match_${row.match.id}") {
                                    DqdMatchRow(
                                        match = row.match,
                                        starA = starLevel(row.match.teamAId, row.match.teamA, primaryKeySet),
                                        starB = starLevel(row.match.teamBId, row.match.teamB, primaryKeySet),
                                        brief = briefEvents[row.match.id].orEmpty(),
                                        onClick = { onOpenMatch(row.match.id) }
                                    )
                                    HorizontalDivider(
                                        modifier = Modifier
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
        }
    }

    if (showFilter) {
        LeagueFilterSheet(
            leagues = leagueStats,
            hidden = hiddenLeagues,
            onToggle = { LocalStore.toggleLeague(it) },
            onApplyPreset = { mode ->
                val all = leagueStats.map { it.first }
                when (mode) {
                    0 -> LocalStore.setHiddenLeagues(emptySet())
                    1 -> LocalStore.setHiddenLeagues(all.filter { LeagueTier.tierOf(it) > 0 }.toSet())
                    else -> LocalStore.setHiddenLeagues(all.filter { LeagueTier.tierOf(it) >= 2 }.toSet())
                }
            },
            onDismiss = { showFilter = false }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DqdMatchRow(
    match: Match,
    starA: TeamStar = TeamStar.NONE,
    starB: TeamStar = TeamStar.NONE,
    brief: List<com.whh11.dqdlite.data.MatchBriefEvent> = emptyList(),
    onClick: () -> Unit
) {
    val compColor = remember(match.competitionColor) {
        match.competitionColor?.let { runCatching { Color(android.graphics.Color.parseColor(it)) }.getOrNull() }
    }
    Column(
        Modifier
            .fillMaxWidth()
            .background(DqdColors.Card)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 11.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(width = 3.dp, height = 11.dp)
                    .clip(RoundedCornerShape(1.5.dp))
                    .background(compColor ?: DqdColors.Primary)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                match.competition,
                color = DqdColors.TextSecondary,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                match.timeLabel,
                color = DqdColors.TextTertiary,
                fontSize = 11.sp
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // 主队
            Row(
                Modifier.weight(1f),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    match.teamA,
                    color = DqdColors.TextPrimary,
                    fontSize = 14.sp,
                    fontWeight = if (match.teamAWon) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.End
                )
                if (starA != TeamStar.NONE) {
                    Spacer(Modifier.width(3.dp))
                    TeamStarMark(starA)
                }
                Spacer(Modifier.width(8.dp))
                TeamCrest(match.logoA, 22)
            }

            // 中间比分与状态（已修复数字比较）
            Column(
                Modifier.width(86.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    match.centreLabel,
                    color = when {
                        match.isLive -> DqdColors.Red
                        match.hasScore -> DqdColors.TextPrimary
                        else -> DqdColors.TextSecondary
                    },
                    fontSize = if (match.hasScore) 17.sp else 13.5.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    match.stateLabel,
                    color = if (match.isLive) DqdColors.Red else DqdColors.TextTertiary,
                    fontSize = 10.sp,
                    maxLines = 1
                )
            }

            // 客队
            Row(
                Modifier.weight(1f),
                horizontalArrangement = Arrangement.Start,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TeamCrest(match.logoB, 22)
                Spacer(Modifier.width(8.dp))
                Text(
                    match.teamB,
                    color = DqdColors.TextPrimary,
                    fontSize = 14.sp,
                    fontWeight = if (match.teamBWon) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (starB != TeamStar.NONE) {
                    Spacer(Modifier.width(3.dp))
                    TeamStarMark(starB)
                }
            }
        }
        // 进球/红黄牌概要：左右分列贴各自球队，中间留白对齐比分列。
        // 每个事件是紧凑 chip 而非全宽行，多个事件在同一 FlowRow 内流式排布，
        // 一场比赛最多多占一两行，不再因事件数量线性撑高。
        if (brief.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Row(Modifier.fillMaxWidth()) {
                FlowRow(
                    Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.End),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    brief.filter { it.isTeamA && it.kind in setOf("G", "PG", "PM", "RC", "OG") }
                        .forEach { BriefEventChip(it) }
                }
                Spacer(Modifier.width(86.dp))
                FlowRow(
                    Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.Start),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    brief.filter { !it.isTeamA && it.kind in setOf("G", "PG", "PM", "RC", "OG") }
                        .forEach { BriefEventChip(it) }
                }
            }
        }
    }
}

/** 概要事件 chip：分钟 + 球员 + 事件图标，宽度按内容自适应，不再占满整行 */
@Composable
private fun BriefEventChip(e: com.whh11.dqdlite.data.MatchBriefEvent) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("${e.minute}'", color = DqdColors.TextTertiary, fontSize = 9.5.sp)
        Spacer(Modifier.width(2.dp))
        Text(
            e.playerName,
            color = DqdColors.TextSecondary,
            fontSize = 9.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 72.dp)
        )
        Spacer(Modifier.width(2.dp))
        BriefEventMark(e.kind)
    }
}

/** 概要事件图标：进球 ⚽ / 点球进 绿足球 / 点球失 绿足球叠红叉 / 红牌 红牌卡 / 乌龙 文字 */
@Composable
private fun BriefEventMark(kind: String) {
    when (kind) {
        "G" -> Text("⚽", fontSize = 10.sp)
        "PG", "PM" -> {
            // 绿色足球；罚失时在右下角叠一个红色叉
            Box(Modifier.size(13.dp)) {
                Icon(
                    Icons.Rounded.SportsSoccer,
                    contentDescription = if (kind == "PG") "点球命中" else "点球罚失",
                    tint = DqdColors.BrandGreen,
                    modifier = Modifier.size(13.dp)
                )
                if (kind == "PM") {
                    Icon(
                        Icons.Rounded.Close,
                        contentDescription = null,
                        tint = DqdColors.Red,
                        modifier = Modifier
                            .size(8.dp)
                            .align(Alignment.BottomEnd)
                            .background(DqdColors.Card, CircleShape)
                    )
                }
            }
        }
        "RC" -> Box(
            Modifier
                .size(width = 9.dp, height = 13.dp)
                .clip(RoundedCornerShape(1.5.dp))
                .background(DqdColors.Red)
        )
        "OG" -> Text("乌龙", color = DqdColors.TextSecondary, fontSize = 9.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        else -> {}
    }
}

@Composable
fun TeamCrest(url: String?, sizeDp: Int) {
    if (url.isNullOrBlank()) {
        Box(
            Modifier
                .size(sizeDp.dp)
                .clip(CircleShape)
                .background(DqdColors.SurfaceHigh)
        )
    } else {
        AsyncImage(
            model = url,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier.size(sizeDp.dp)
        )
    }
}

/** 比赛行在列表中的两种形态：日期分组头 / 单场比赛 */
private sealed interface MatchRowItem {
    data class Header(val date: String, val count: Int) : MatchRowItem
    data class Row(val match: Match) : MatchRowItem
}

/** 球队星标级别：仅「主队」加星，普通关注不加 */
enum class TeamStar { NONE, PRIMARY }

private fun starLevel(
    teamId: String,
    teamName: String,
    primaryKeys: Set<String>
): TeamStar = when {
    teamId.isNotBlank() && teamId in primaryKeys -> TeamStar.PRIMARY
    teamName.isNotBlank() && teamName.trim() in primaryKeys -> TeamStar.PRIMARY
    else -> TeamStar.NONE
}

/** 按日期分组展开成扁平列表（保持传入顺序，即时间正序） */
private fun buildMatchRows(list: List<Match>): List<MatchRowItem> =
    list.groupBy { it.dateGroup }.flatMap { (date, items) ->
        listOf(MatchRowItem.Header(date, items.size)) + items.map { MatchRowItem.Row(it) }
    }

/**
 * 初始定位锚点：最后一场已结束的比赛（即最新完赛）。
 * 一场都没结束时退回第一场。
 */
private fun findAnchorIndex(rows: List<MatchRowItem>): Int {
    val lastPlayed = rows.indexOfLast { it is MatchRowItem.Row && it.match.isPlayed }
    if (lastPlayed >= 0) return lastPlayed
    return rows.indexOfFirst { it is MatchRowItem.Row }
}

/** 日期相对今天的天数差（解析失败返回 null） */
private fun dayOffsetOf(date: String): Long? {
    val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.CHINA)
    val target = runCatching { fmt.parse(date) }.getOrNull() ?: return null
    val today = runCatching { fmt.parse(fmt.format(Date())) }.getOrNull() ?: return null
    return Math.round((target.time - today.time).toDouble() / 86_400_000.0)
}

@Composable
private fun MatchDateHeader(date: String, count: Int) {
    val relative = when (dayOffsetOf(date)) {
        -1L -> "昨天"
        0L -> "今天"
        1L -> "明天"
        else -> null
    }
    Row(
        Modifier
            .fillMaxWidth()
            .background(DqdColors.Bg)
            .padding(horizontal = 16.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (relative != null) {
            Text(
                relative,
                color = DqdColors.Primary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.width(6.dp))
        }
        Text(
            date,
            color = DqdColors.TextSecondary,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(Modifier.width(8.dp))
        Text("$count 场", color = DqdColors.TextTertiary, fontSize = 11.sp)
    }
}

@Composable
private fun TeamStarMark(level: TeamStar) {
    Icon(
        Icons.Rounded.Star,
        contentDescription = "主队",
        tint = Color(0xFFFFC53D),
        modifier = Modifier.size(13.dp)
    )
}

/** 联赛筛选面板：勾选要显示的赛事，并提供「全部/只看主流/隐藏冷门」三个预设 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LeagueFilterSheet(
    leagues: List<Pair<String, Int>>,
    hidden: Set<String>,
    onToggle: (String) -> Unit,
    onApplyPreset: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = DqdColors.Card,
        contentColor = DqdColors.TextPrimary
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "联赛筛选",
                    color = DqdColors.TextPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                Text("${leagues.size} 个赛事", color = DqdColors.TextTertiary, fontSize = 11.sp)
            }
            Text(
                "取消勾选即隐藏该赛事；「只看主流」保留五大联赛、欧战、中超亚冠与国家队大赛",
                color = DqdColors.TextTertiary,
                fontSize = 11.sp,
                lineHeight = 15.sp,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 5.dp)
            )
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterPresetChip("全部显示") { onApplyPreset(0) }
                FilterPresetChip("只看主流") { onApplyPreset(1) }
                FilterPresetChip("隐藏冷门") { onApplyPreset(2) }
            }
            HorizontalDivider(thickness = 0.5.dp, color = DqdColors.Divider)
            LazyColumn(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 430.dp)
            ) {
                items(leagues, key = { it.first }) { entry ->
                    val name = entry.first
                    val count = entry.second
                    val visible = name !in hidden
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { onToggle(name) }
                            .padding(end = 16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = visible,
                            onCheckedChange = { onToggle(name) },
                            colors = CheckboxDefaults.colors(checkedColor = DqdColors.Primary)
                        )
                        Text(
                            name,
                            color = if (visible) DqdColors.TextPrimary else DqdColors.TextTertiary,
                            fontSize = 13.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        LeagueTierTag(LeagueTier.tierOf(name))
                        Spacer(Modifier.width(8.dp))
                        Text("$count 场", color = DqdColors.TextTertiary, fontSize = 11.sp)
                    }
                }
                item { Spacer(Modifier.height(16.dp)) }
            }
        }
    }
}

@Composable
private fun FilterPresetChip(text: String, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(14.dp))
            .background(DqdColors.Bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Text(text, color = DqdColors.Primary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun LeagueTierTag(tier: Int) {
    val color = when (tier) {
        0 -> DqdColors.Primary
        1 -> Color(0xFFE0A93B)
        else -> DqdColors.TextTertiary
    }
    Text(
        LeagueTier.label(tier),
        color = color,
        fontSize = 9.5.sp,
        modifier = Modifier
            .clip(RoundedCornerShape(3.dp))
            .background(color.copy(alpha = 0.14f))
            .padding(horizontal = 4.dp, vertical = 1.dp)
    )
}

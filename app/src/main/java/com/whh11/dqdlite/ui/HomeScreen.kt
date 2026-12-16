package com.whh11.dqdlite.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import org.json.JSONObject
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.whh11.dqdlite.R
import com.whh11.dqdlite.data.DqdApi
import com.whh11.dqdlite.data.LeagueTier
import com.whh11.dqdlite.data.LocalStore
import com.whh11.dqdlite.data.Match
import com.whh11.dqdlite.data.MatchTime
import com.whh11.dqdlite.data.FollowedTeam
import com.whh11.dqdlite.data.News
import com.whh11.dqdlite.data.SportCategory
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 资讯列表 / 焦点赛事的持久化 Saver。
 *
 * 进入文章详情时 NavHost 会销毁首页组合，LazyListState 自身是 rememberSaveable 能记住滚动下标，
 * 但列表数据若用 remember 则会清空重建 → 返回时滚动下标还在、内容却只剩第一页，位置就会错乱。
 * 因此把列表数据一并 save 进 Bundle，做到「位置与内容」同步恢复。
 */
private val NewsListSaver = listSaver<List<News>, String>(
    save = { list -> list.map { n ->
        JSONObject().apply {
            put("id", n.id); put("title", n.title); put("thumb", n.thumb)
            put("category", n.category); put("subCategory", n.subCategory)
            put("comments", n.comments); put("showTime", n.showTime)
            put("sortTimestamp", n.sortTimestamp); put("isVideo", n.isVideo)
            put("isTop", n.isTop); put("author", n.author); put("url", n.url)
        }.toString()
    } },
    restore = { list -> list.mapNotNull { s ->
        runCatching {
            val o = JSONObject(s)
            News(
                id = o.optLong("id"), title = o.optString("title"),
                thumb = o.optString("thumb").takeIf { it.isNotBlank() },
                category = o.optString("category"), subCategory = o.optString("subCategory"),
                comments = o.optInt("comments"), showTime = o.optLong("showTime"),
                sortTimestamp = o.optLong("sortTimestamp"), isVideo = o.optBoolean("isVideo"),
                isTop = o.optBoolean("isTop"), author = o.optString("author"), url = o.optString("url")
            )
        }.getOrNull()
    } }
)

private val MatchListSaver = listSaver<List<Match>, String>(
    save = { list -> list.map { m ->
        JSONObject().apply {
            put("id", m.id); put("teamAId", m.teamAId); put("teamBId", m.teamBId)
            put("teamA", m.teamA); put("teamB", m.teamB); put("logoA", m.logoA); put("logoB", m.logoB)
            put("scoreA", m.scoreA); put("scoreB", m.scoreB)
            put("halfScoreA", m.halfScoreA); put("halfScoreB", m.halfScoreB)
            put("status", m.status); put("period", m.period)
            put("competition", m.competition); put("competitionColor", m.competitionColor)
            put("startPlay", m.startPlay); put("timeUtc", m.timeUtc); put("category", m.category)
        }.toString()
    } },
    restore = { list -> list.mapNotNull { s ->
        runCatching {
            val o = JSONObject(s)
            Match(
                id = o.optString("id"), teamAId = o.optString("teamAId"), teamBId = o.optString("teamBId"),
                teamA = o.optString("teamA"), teamB = o.optString("teamB"),
                logoA = o.optString("logoA").takeIf { it.isNotBlank() },
                logoB = o.optString("logoB").takeIf { it.isNotBlank() },
                scoreA = o.optString("scoreA"), scoreB = o.optString("scoreB"),
                halfScoreA = o.optString("halfScoreA"), halfScoreB = o.optString("halfScoreB"),
                status = o.optString("status"), period = o.optString("period"),
                competition = o.optString("competition"),
                competitionColor = o.optString("competitionColor").takeIf { it.isNotBlank() },
                startPlay = o.optString("startPlay"), timeUtc = o.optString("timeUtc"),
                category = o.optString("category")
            )
        }.getOrNull()
    } }
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewsHomeTab(
    scrollToTopTrigger: Int,
    onOpenArticle: (News) -> Unit,
    onOpenMatch: (String) -> Unit,
    onOpenMatchTab: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val pureMode by LocalStore.pureMode.collectAsState()
    val showFocusMatches by LocalStore.showFocusMatches.collectAsState()
    val primaryId by LocalStore.primaryTeamId.collectAsState()
    val followedTeams by LocalStore.followedTeams.collectAsState()
    val hiddenLeagues by LocalStore.hiddenLeagues.collectAsState()
    val primaryTeam by remember(primaryId, followedTeams) {
        derivedStateOf { followedTeams.firstOrNull { it.teamId == primaryId } }
    }
    val tabs = remember(pureMode) {
        if (pureMode) DqdApi.TABS.filter { it.id in DqdApi.PURE_TAB_IDS } else DqdApi.TABS
    }
    var tabIndex by rememberSaveable { mutableIntStateOf(0) }
    // 纯粹模式会移除篮球/体坛/电竞栏目，防止保存的旧索引越界
    val safeTabIndex = tabIndex.coerceIn(0, (tabs.size - 1).coerceAtLeast(0))
    val itemsState = rememberSaveable(stateSaver = NewsListSaver) { mutableStateOf<List<News>>(emptyList()) }
    var items by itemsState
    var nextUrl by rememberSaveable { mutableStateOf<String?>(null) }
    val focusMatchesState = rememberSaveable(stateSaver = MatchListSaver) { mutableStateOf<List<Match>>(emptyList()) }
    var focusMatches by focusMatchesState
    // 记录「当前列表数据属于哪个 tab + 模式」。从文章详情返回时若仍一致且已有数据，跳过重新加载以保住滚动位置。
    var loadedStateKey by rememberSaveable { mutableStateOf("") }
    val currentStateKey = "$safeTabIndex|$pureMode"
    var loading by remember { mutableStateOf(items.isEmpty()) }
    var refreshing by remember { mutableStateOf(false) }
    var loadingMore by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    val listState = rememberLazyListState()
    val tabRowState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    // 左右滑动切换栏目后，把标签栏同步滚到选中项，避免选中项在屏幕外
    LaunchedEffect(safeTabIndex, tabs.size) {
        runCatching { tabRowState.animateScrollToItem(safeTabIndex) }
    }

    // 「距开赛」是相对时间：每 30 秒推进一次，避免长时间停留后显示过期倒计时
    var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            nowMillis = System.currentTimeMillis()
            delay(30_000)
        }
    }

    val headerVisible by remember {
        derivedStateOf {
            listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset < 120
        }
    }

    suspend fun loadInitial(isRefresh: Boolean = false) {
        if (isRefresh) refreshing = true else loading = true
        error = null
        runCatching { DqdApi.news(tabs[safeTabIndex].id) }
            .onSuccess { page ->
                items = if (pureMode) DqdApi.onlySoccerNews(page.items) else page.items
                nextUrl = page.nextUrl
            }
            .onFailure { error = it.message ?: "网络连接异常" }
        if (safeTabIndex == 0 && (focusMatches.isEmpty() || isRefresh)) {
            // 预告口径只含足球，直接取 SOCCER，省掉篮球那次分页请求
            runCatching { DqdApi.matches(SportCategory.SOCCER) }
                .onSuccess { list ->
                    // 与「比赛」页同口径：补拉关注球队的全赛季赛程，避免焦点流漏掉
                    // 关注队的杯赛/低级别场次（如比利亚雷亚尔的国王杯）。
                    val teamIds = followedTeams.map { it.teamId }.filter { it.isNotBlank() }.distinct().take(20)
                    val extra = kotlinx.coroutines.coroutineScope {
                        teamIds.map { id ->
                            async(kotlinx.coroutines.Dispatchers.IO) {
                                runCatching { DqdApi.teamSchedule(id) }.getOrDefault(emptyList<Match>())
                            }
                        }.awaitAll().flatten()
                    }
                    val now = System.currentTimeMillis()
                    val all = (list + extra).distinctBy { it.id }.filter { m ->
                        val ts = MatchTime.startMillis(m)
                        ts != null && ts in (now - 14L * 86_400_000L)..(now + 8L * 86_400_000L)
                    }
                    // 与「比赛」页口径一致：展示最近已完赛的比赛（不限五大联赛，含杯赛），
                    // 尊重赛事页的联赛勾选。按开球时间倒序取最近 5 场，横滑末尾可进比赛页看更多。
                    focusMatches = all
                        .filter { m ->
                            (m.competition.isBlank() || m.competition !in hiddenLeagues) && m.isPlayed
                        }
                        .sortedByDescending { MatchTime.startMillis(it) ?: 0L }
                        .take(5)
                }
        }
        loading = false
        refreshing = false
    }

    suspend fun loadMore() {
        val next = nextUrl ?: return
        if (loadingMore) return
        loadingMore = true
        try {
            runCatching { DqdApi.news(tabs[safeTabIndex].id, nextUrl = next) }
                .onSuccess { page ->
                    val seen = items.map { it.id }.toHashSet()
                    val incoming = if (pureMode) DqdApi.onlySoccerNews(page.items) else page.items
                    val appended = incoming.filter { it.id == 0L || it.id !in seen }
                    if (appended.isNotEmpty()) items = items + appended
                    // 即使本页全是重复/被过滤内容，也推进到下一页，避免误判「到底」；
                    // 仅当接口不再给出 next 时才真正停止。
                    nextUrl = page.nextUrl
                }
                .onFailure {
                    // 网络抖动不应永久掐断分页：保留 nextUrl，下次触底可重试
                }
        } finally {
            loadingMore = false
        }
    }

    LaunchedEffect(pureMode) {
        // 切换模式可能移除当前栏目，归零索引并清空焦点赛事以避免残留非足球数据
        if (tabIndex >= tabs.size) tabIndex = 0
        focusMatches = emptyList()
    }

    // 赛事页联赛勾选变化后，首页预告即时按新口径过滤已加载的比赛（无需重新联网）
    LaunchedEffect(hiddenLeagues) {
        if (focusMatches.isNotEmpty()) {
            focusMatches = focusMatches.filter { m ->
                m.competition.isBlank() || m.competition !in hiddenLeagues
            }
        }
    }

    LaunchedEffect(currentStateKey) {
        // 从文章/比赛详情返回：tab 与模式都没变且列表数据已随组合恢复 → 直接复用，
        // 保住 LazyListState 记住的滚动下标，避免「加载第一页 + 滚到旧位置」造成跳位。
        if (loadedStateKey == currentStateKey && items.isNotEmpty()) {
            loading = false
            return@LaunchedEffect
        }
        items = emptyList()
        nextUrl = null
        loadedStateKey = currentStateKey
        loadInitial(isRefresh = false)
    }

    LaunchedEffect(scrollToTopTrigger) {
        if (scrollToTopTrigger > 0) {
            listState.animateScrollToItem(0)
            loadInitial(isRefresh = true)
        }
    }

    // 触底自动加载下一页。
    // 注意：不要在 derivedStateOf 里读 loadingMore —— loadMore 会修改它，
    // 导致 shouldLoadMore 反转、LaunchedEffect 被取消、加载协程中断在 loadingMore=true，
    // 表现为「底部菊花一直转却刷不出」。防重入交给 loadMore 内部的 if (loadingMore) return。
    val shouldLoadMore by remember {
        derivedStateOf {
            val total = listState.layoutInfo.totalItemsCount
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            total > 2 && lastVisible >= total - 3 && nextUrl != null
        }
    }
    LaunchedEffect(shouldLoadMore) {
        if (shouldLoadMore) {
            // 用独立协程：即使后续重组使 shouldLoadMore 失效，也不取消进行中的加载
            scope.launch { loadMore() }
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(DqdColors.Bg)
    ) {
        // 顶部品牌栏：随列表下滑平滑收起，释放垂直空间
        AnimatedVisibility(
            visible = headerVisible,
            enter = expandVertically(),
            exit = shrinkVertically()
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(DqdColors.Card)
                    .statusBarsPadding()
                    .padding(start = 16.dp, end = 6.dp, top = 8.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // 第一主队标识：队徽优先，其次国旗，无主队回退官方图标
                val teamLogo = primaryTeam?.logo?.takeIf { it.isNotBlank() }
                val teamFlag = primaryTeam?.flag?.takeIf { it.isNotBlank() }
                Box(
                    Modifier
                        .size(28.dp)
                        .clip(RoundedCornerShape(7.dp))
                        .background(DqdColors.SurfaceHigh),
                    contentAlignment = Alignment.Center
                ) {
                    when {
                        teamLogo != null -> AsyncImage(
                            model = teamLogo,
                            contentDescription = "第一主队队徽",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize()
                        )
                        teamFlag != null -> Text(
                            teamFlag,
                            fontSize = 20.sp,
                            textAlign = TextAlign.Center
                        )
                        else -> Image(
                            painter = painterResource(R.drawable.ic_brand),
                            contentDescription = "懂球帝",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
                Spacer(Modifier.width(9.dp))
                Text(
                    primaryTeam?.name ?: "懂球帝",
                    color = DqdColors.TextPrimary,
                    fontSize = if (primaryTeam != null) 17.sp else 20.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    letterSpacing = (-0.3).sp
                )
                Spacer(Modifier.weight(1f))
                IconButton(onClick = onOpenSearch) {
                    Icon(Icons.Outlined.Search, contentDescription = "搜索", tint = DqdColors.TextPrimary)
                }
                IconButton(onClick = onOpenSettings) {
                    Icon(Icons.Outlined.Person, contentDescription = "我的与设置", tint = DqdColors.TextPrimary)
                }
            }
        }

        // 频道下划线 Tab 栏（白底 + 绿色短横杠，回归懂球帝原版清爽感）
        Column(
            Modifier
                .fillMaxWidth()
                .background(DqdColors.Card)
                .then(if (!headerVisible) Modifier.statusBarsPadding() else Modifier)
        ) {
            LazyRow(
                state = tabRowState,
                contentPadding = PaddingValues(horizontal = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                itemsIndexed(tabs) { idx, t ->
                    val active = idx == safeTabIndex
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .clickable { tabIndex = idx }
                            .padding(top = 8.dp, bottom = 6.dp)
                    ) {
                        Text(
                            t.label,
                            color = if (active) DqdColors.Primary else DqdColors.TextSecondary,
                            fontSize = if (active) 15.5.sp else 14.5.sp,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal
                        )
                        Spacer(Modifier.height(5.dp))
                        Box(
                            Modifier
                                .width(if (active) 18.dp else 0.dp)
                                .height(2.5.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(DqdColors.Primary)
                        )
                    }
                }
            }
            HorizontalDivider(thickness = 0.5.dp, color = DqdColors.Divider)
        }

        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = { scope.launch { loadInitial(isRefresh = true) } },
            modifier = Modifier
                .fillMaxSize()
                .then(
                    // 内容区左右滑动切栏目（横幅轮播/预告横条会先吃掉自己的横向拖动）
                    // 用相对位移而不是 tabIndex = safeTabIndex ± 1，避免闭包里捕获到旧下标
                    swipeToSwitchTab(
                        canPrev = safeTabIndex > 0,
                        canNext = safeTabIndex < tabs.lastIndex,
                        onPrev = { tabIndex = (tabIndex - 1).coerceAtLeast(0) },
                        onNext = { tabIndex = (tabIndex + 1).coerceAtMost(tabs.lastIndex) }
                    )
                )
        ) {
            when {
                loading && items.isEmpty() -> LoadingBox()
                error != null && items.isEmpty() -> ErrorRetryBox(error!!, onRetry = { scope.launch { loadInitial() } })
                items.isEmpty() -> EmptyBox("该栏目暂无资讯")
                else -> {
                    val bannerItems = remember(items, safeTabIndex) {
                        if (safeTabIndex == 0) items.filter { !it.thumb.isNullOrBlank() }.take(4) else emptyList()
                    }
                    val bannerIds = remember(bannerItems) { bannerItems.map { it.id }.toHashSet() }
                    val feedItems = remember(items, bannerIds) {
                        if (bannerIds.isEmpty()) items else items.filter { it.id !in bannerIds }
                    }

                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 92.dp)
                    ) {
                        // 1. 头条焦点大图轮播
                        if (bannerItems.isNotEmpty()) {
                            item(key = "hero_banner") {
                                HeroBannerCarousel(bannerItems, onOpenArticle)
                            }
                        }

                        // 2. 焦点赛事：最近完赛赛果（与比赛页口径一致），横滑末尾可进比赛页
                        if (safeTabIndex == 0 && showFocusMatches && focusMatches.isNotEmpty()) {
                            item(key = "score_strip") {
                                FocusMatchStrip(focusMatches, nowMillis, onOpenMatch, onOpenMatchTab)
                            }
                        }

                        // 3. 高密度懂球帝原生资讯流
                        itemsIndexed(feedItems, key = { i, n -> "${n.id}_$i" }) { i, n ->
                            NewsRowItem(news = n, onClick = { onOpenArticle(n) })
                            if (i != feedItems.lastIndex) {
                                HorizontalDivider(
                                    modifier = Modifier
                                        .background(DqdColors.Card)
                                        .padding(horizontal = 16.dp),
                                    thickness = 0.5.dp,
                                    color = DqdColors.Divider
                                )
                            }
                        }

                        // 4. 分页加载底部指示器
                        item(key = "footer") {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 16.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                when {
                                    loadingMore -> CircularProgressIndicator(
                                        color = DqdColors.Primary,
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    nextUrl == null -> Text("已经到底了", color = DqdColors.TextTertiary, fontSize = 12.sp)
                                    else -> Text("上滑加载更多", color = DqdColors.TextTertiary, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HeroBannerCarousel(
    banners: List<News>,
    onOpenArticle: (News) -> Unit
) {
    val pagerState = rememberPagerState(pageCount = { banners.size })
    Box(
        Modifier
            .fillMaxWidth()
            .background(DqdColors.Card)
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        HorizontalPager(
            state = pagerState,
            modifier = Modifier
                .fillMaxWidth()
                .height(190.dp)
                .clip(RoundedCornerShape(12.dp))
        ) { page ->
            val item = banners[page]
            Box(
                Modifier
                    .fillMaxSize()
                    .clickable { onOpenArticle(item) }
            ) {
                AsyncImage(
                    model = item.thumb,
                    contentDescription = item.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.78f)),
                                startY = 120f
                            )
                        )
                )
                Column(
                    Modifier
                        .align(Alignment.BottomStart)
                        .padding(start = 12.dp, end = 12.dp, bottom = 12.dp)
                ) {
                    Text(
                        item.title,
                        color = Color.White,
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        lineHeight = 21.sp
                    )
                }
            }
        }

        // 右下角指示点
        Row(
            Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 12.dp, bottom = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            repeat(banners.size) { idx ->
                Box(
                    Modifier
                        .size(width = if (idx == pagerState.currentPage) 14.dp else 5.dp, height = 5.dp)
                        .clip(CircleShape)
                        .background(if (idx == pagerState.currentPage) DqdColors.BrandGreen else Color.White.copy(alpha = 0.5f))
                )
            }
        }
    }
}

@Composable
private fun FocusMatchStrip(
    matches: List<Match>,
    now: Long,
    onOpenMatch: (String) -> Unit,
    onOpenMore: () -> Unit
) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(DqdColors.Bg)
            .padding(top = 9.dp, bottom = 7.dp)
    ) {
        // 极简小标题：一行说明预告范围，不额外占用纵向空间
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "焦点赛事",
                color = DqdColors.TextPrimary,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.width(6.dp))
            Text(
                "最近完赛 · 左右滑动查看更多",
                color = DqdColors.TextTertiary,
                fontSize = 9.5.sp,
                maxLines = 1
            )
            Spacer(Modifier.weight(1f))
            Text(
                "${matches.size} 场",
                color = DqdColors.TextTertiary,
                fontSize = 9.5.sp
            )
        }
        Spacer(Modifier.height(7.dp))
        LazyRow(
            contentPadding = PaddingValues(horizontal = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            items(matches, key = { it.id }) { m ->
                FocusMatchCard(m, now, onOpenMatch)
            }
            // 末尾「更多」卡片：左滑到底点击进比赛页查看全部赛程/赛果
            item(key = "focus_more") {
                Column(
                    Modifier
                        .width(96.dp)
                        .height(88.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(DqdColors.SurfaceHigh)
                        .clickable(onClick = onOpenMore)
                        .padding(10.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text("›", color = DqdColors.Primary, fontSize = 34.sp, lineHeight = 34.sp)
                    Spacer(Modifier.height(2.dp))
                    Text("更多", color = DqdColors.TextSecondary, fontSize = 11.sp)
                }
            }
        }
    }
}

/**
 * 单场预告卡：赛事名 / 队名比分 / 日期 + 开球时间 + 距开赛。
 * 宽高刻意压到 172×84dp 左右，一屏能横向露出两张多，纵向只占一行卡片。
 */
@Composable
private fun FocusMatchCard(
    m: Match,
    now: Long,
    onOpenMatch: (String) -> Unit
) {
    val start = remember(m.id, m.startPlay) { MatchTime.startMillis(m) }
    val live = m.isLive
    val statusText = when {
        live -> m.period.ifBlank { "进行中" }
        m.isPlayed -> "完场"
        start != null -> MatchTime.countdownLabel(start, now)
        else -> m.timeLabel
    }
    val statusColor = when {
        live -> DqdColors.Red
        m.isPlayed -> DqdColors.TextTertiary
        else -> DqdColors.Primary
    }
    val kickoffText = if (start != null) {
        "${MatchTime.dayLabel(start, now)} ${MatchTime.clockLabel(start)}"
    } else {
        m.timeLabel
    }

    Column(
        Modifier
            .width(172.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(DqdColors.Card)
            .clickable { onOpenMatch(m.id) }
            .padding(horizontal = 10.dp, vertical = 7.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                m.competition,
                color = DqdColors.TextTertiary,
                fontSize = 10.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                statusText,
                color = statusColor,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
        }
        Spacer(Modifier.height(5.dp))
        MiniTeamScoreLine(m.logoA, m.teamA, if (m.hasScore) m.scoreA else "-", m.teamAWon)
        Spacer(Modifier.height(3.dp))
        MiniTeamScoreLine(m.logoB, m.teamB, if (m.hasScore) m.scoreB else "-", m.teamBWon)
        Spacer(Modifier.height(4.dp))
        Text(kickoffText, color = DqdColors.TextTertiary, fontSize = 9.5.sp, maxLines = 1)
    }
}

@Composable
private fun MiniTeamScoreLine(logo: String?, name: String, score: String, bold: Boolean) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (!logo.isNullOrBlank()) {
            AsyncImage(
                model = logo,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.size(15.dp)
            )
            Spacer(Modifier.width(5.dp))
        }
        Text(
            name,
            color = DqdColors.TextPrimary,
            fontSize = 12.sp,
            fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Spacer(Modifier.width(4.dp))
        Text(
            score,
            color = if (bold) DqdColors.TextPrimary else DqdColors.TextSecondary,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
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
import com.whh11.dqdlite.data.DataMenuGroup
import com.whh11.dqdlite.data.DqdApi
import com.whh11.dqdlite.data.LocalStore
import com.whh11.dqdlite.data.MenuLeague
import com.whh11.dqdlite.data.PlayerRankRow
import com.whh11.dqdlite.data.RankSubTab
import com.whh11.dqdlite.data.StandingRow
import com.whh11.dqdlite.data.StandingTable
import com.whh11.dqdlite.data.StandingZone
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

/**
 * 懂球帝全官方数据中台（动态加载 data_menu，彻底淘汰 qiumibao 混血与五层叠罗汉胶囊）。
 * 支持全球联赛积分榜（含欧冠/降级区色带）与全维度球员榜（射手榜、助攻榜、黄牌、传球等）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DataTab(
    scrollToTopTrigger: Int,
    onOpenTeam: (teamId: String, teamName: String) -> Unit,
    onOpenPlayer: (personId: String, playerName: String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var menuGroups by remember { mutableStateOf<List<DataMenuGroup>>(emptyList()) }
    var menuLoading by remember { mutableStateOf(true) }
    var menuError by remember { mutableStateOf<String?>(null) }

    var selectedGroupIdx by rememberSaveable { mutableIntStateOf(0) }
    var selectedLeague by remember { mutableStateOf<MenuLeague?>(null) }
    // 联赛 id 用 rememberSaveable 持久化：NavHost 进入球队详情会销毁本页组合，
    // 返回后按 id 恢复原来的联赛，而不是回到默认第一项（数据页首页）
    var savedLeagueId by rememberSaveable { mutableStateOf("") }
    var showLeaguePicker by remember { mutableStateOf(false) }

    // 0 = 积分榜, 1 = 球员榜
    var mainDimension by rememberSaveable { mutableIntStateOf(0) }
    var standings by remember { mutableStateOf(StandingTable()) }
    var rankSubTabs by remember { mutableStateOf<List<RankSubTab>>(emptyList()) }
    var selectedRankSubIdx by rememberSaveable { mutableIntStateOf(0) }
    var playerRows by remember { mutableStateOf<List<PlayerRankRow>>(emptyList()) }

    var contentLoading by remember { mutableStateOf(false) }
    var contentError by remember { mutableStateOf<String?>(null) }

    // 列表滚动位置：返回后定位到离开前该联赛的当前球队位置
    var standingsScrollIndex by rememberSaveable { mutableIntStateOf(0) }
    var standingsScrollOffset by rememberSaveable { mutableIntStateOf(0) }
    var rankingScrollIndex by rememberSaveable { mutableIntStateOf(0) }
    var rankingScrollOffset by rememberSaveable { mutableIntStateOf(0) }

    suspend fun loadMenu() {
        menuLoading = true
        menuError = null
        runCatching { DqdApi.dataMenu() }
            .onSuccess { groups ->
                menuGroups = groups
                if (selectedLeague == null) {
                    // 从球队详情返回时按保存的 id 恢复原联赛；否则展示标签栏第一项
                    val all = groups.firstOrNull()?.leagues.orEmpty()
                    val tabs = tabLeaguesOf(all, LocalStore.leagueOrder.value)
                    selectedLeague = if (savedLeagueId.isNotBlank())
                        all.firstOrNull { it.id == savedLeagueId } ?: tabs.firstOrNull()
                    else tabs.firstOrNull()
                }
            }
            .onFailure { menuError = it.message ?: "无法加载赛事目录" }
        menuLoading = false
    }

    LaunchedEffect(Unit) { loadMenu() }
    LaunchedEffect(scrollToTopTrigger) {
        if (scrollToTopTrigger > 0 && menuGroups.isEmpty()) loadMenu()
    }

    // 切换联赛或维度时加载数据
    LaunchedEffect(selectedLeague, mainDimension) {
        val lg = selectedLeague ?: return@LaunchedEffect
        contentLoading = true
        contentError = null
        if (mainDimension == 0) {
            runCatching { DqdApi.standings(lg.standingUrl) }
                .onSuccess { standings = it }
                .onFailure { contentError = it.message ?: "加载积分榜失败" }
        } else {
            runCatching { DqdApi.rankingSubTabs(lg.personRankUrl) }
                .onSuccess { tabs ->
                    rankSubTabs = tabs
                    selectedRankSubIdx = 0
                    val first = tabs.firstOrNull()
                    playerRows = if (first != null) {
                        runCatching { DqdApi.personRanking(first.url) }.getOrDefault(emptyList())
                    } else emptyList()
                }
                .onFailure { contentError = it.message ?: "加载球员榜失败" }
        }
        contentLoading = false
    }

    // 切换球员榜子维度（射手/助攻/黄牌...）
    LaunchedEffect(selectedRankSubIdx, rankSubTabs) {
        if (mainDimension != 1) return@LaunchedEffect
        val tab = rankSubTabs.getOrNull(selectedRankSubIdx) ?: return@LaunchedEffect
        contentLoading = true
        runCatching { DqdApi.personRanking(tab.url) }
            .onSuccess { playerRows = it }
            .onFailure { contentError = it.message ?: "加载榜单失败" }
        contentLoading = false
    }

    val leagueOrder by LocalStore.leagueOrder.collectAsState()
    var reorderMode by remember { mutableStateOf(false) }

    // 标签栏 = 用户自定义的全部赛事（不限个数）；未自定义时回退官方前 12
    val allLeagues = remember(menuGroups) { menuGroups.firstOrNull()?.leagues.orEmpty() }
    val tabLeagues = remember(allLeagues, leagueOrder) { tabLeaguesOf(allLeagues, leagueOrder) }
    val tabIds = remember(tabLeagues) { tabLeagues.map { it.id } }

    // 当前选中赛事在标签栏中的位置（左右滑动切换用）
    val selectedIdx = remember(tabLeagues, selectedLeague) {
        tabLeagues.indexOfFirst { it.id == selectedLeague?.id }
    }
    val leagueRowState = rememberLazyListState()
    LaunchedEffect(selectedIdx) {
        if (selectedIdx >= 0) runCatching { leagueRowState.animateScrollToItem(selectedIdx) }
    }

    // 积分榜/球员榜列表状态提升到这里：页面重建后用保存的 index/offset 恢复离开前的位置
    val standingsListState = rememberLazyListState(
        initialFirstVisibleItemIndex = standingsScrollIndex,
        initialFirstVisibleItemScrollOffset = standingsScrollOffset
    )
    val rankingListState = rememberLazyListState(
        initialFirstVisibleItemIndex = rankingScrollIndex,
        initialFirstVisibleItemScrollOffset = rankingScrollOffset
    )
    val standingsRestored = remember { mutableStateOf(false) }
    val rankingRestored = remember { mutableStateOf(false) }
    var lastObservedLeagueId by remember { mutableStateOf<String?>(null) }

    // 滚动时记录位置
    LaunchedEffect(standingsListState) {
        snapshotFlow { standingsListState.firstVisibleItemIndex to standingsListState.firstVisibleItemScrollOffset }
            .collect { (i, o) -> standingsScrollIndex = i; standingsScrollOffset = o }
    }
    LaunchedEffect(rankingListState) {
        snapshotFlow { rankingListState.firstVisibleItemIndex to rankingListState.firstVisibleItemScrollOffset }
            .collect { (i, o) -> rankingScrollIndex = i; rankingScrollOffset = o }
    }
    // 数据就绪后一次性恢复离开前的滚动位置（页面重建时 restored 为 false）
    LaunchedEffect(standings, standingsScrollIndex) {
        if (!standingsRestored.value && standings.rows.isNotEmpty() && standingsScrollIndex > 0) {
            standingsRestored.value = true
            runCatching { standingsListState.scrollToItem(standingsScrollIndex, standingsScrollOffset) }
        }
    }
    LaunchedEffect(playerRows, rankingScrollIndex) {
        if (!rankingRestored.value && playerRows.isNotEmpty() && rankingScrollIndex > 0) {
            rankingRestored.value = true
            runCatching { rankingListState.scrollToItem(rankingScrollIndex, rankingScrollOffset) }
        }
    }

    // 联赛切换/返回时同步记住联赛 id；用户主动切换联赛时归零滚动位置
    LaunchedEffect(selectedLeague?.id) {
        val id = selectedLeague?.id
        if (id != null) savedLeagueId = id
        if (lastObservedLeagueId == null) {
            // 首次组合（含从详情返回恢复）：不归零，让数据加载后恢复保存位置
            lastObservedLeagueId = id
        } else if (lastObservedLeagueId != id) {
            // 同一页面内用户主动切换联赛：从头展示
            lastObservedLeagueId = id
            standingsScrollIndex = 0; standingsScrollOffset = 0
            rankingScrollIndex = 0; rankingScrollOffset = 0
            standingsRestored.value = true
            rankingRestored.value = true
            runCatching { standingsListState.scrollToItem(0) }
            runCatching { rankingListState.scrollToItem(0) }
        }
    }


    // 把某个赛事在标签栏里前后移动一格
    fun moveLeague(id: String, delta: Int) {
        val ids = tabIds.toMutableList()
        val from = ids.indexOf(id)
        val to = from + delta
        if (from < 0 || to < 0 || to >= ids.size) return
        val tmp = ids[from]
        ids[from] = ids[to]
        ids[to] = tmp
        LocalStore.setLeagueOrder(ids)
    }

    // 从标签栏移除 / 加入（加入后排在最后，可在排序模式里前移）
    fun removeLeagueTab(id: String) {
        if (tabIds.size <= 1) return
        LocalStore.setLeagueOrder(tabIds - id)
    }

    fun toggleLeagueTab(id: String) {
        if (id in tabIds) removeLeagueTab(id) else LocalStore.setLeagueOrder(tabIds + id)
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(DqdColors.Bg)
    ) {
        // 顶栏 + 单行联赛快捷条 + 右侧「全部赛事」图标
        Column(
            Modifier
                .fillMaxWidth()
                .background(DqdColors.Card)
                .statusBarsPadding()
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 6.dp, top = 8.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    selectedLeague?.let { "${it.label} ${it.seasonTitle}".trim() } ?: "数据",
                    color = DqdColors.TextPrimary,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.ExtraBold,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (reorderMode) {
                    Text(
                        "完成",
                        color = DqdColors.Primary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { reorderMode = false }
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                } else {
                    IconButton(onClick = { reorderMode = true }) {
                        Icon(
                            Icons.Outlined.SwapHoriz,
                            contentDescription = "调整标签顺序",
                            tint = DqdColors.TextSecondary
                        )
                    }
                }
                IconButton(onClick = { showLeaguePicker = true }) {
                    Icon(Icons.Outlined.GridView, contentDescription = "全部赛事", tint = DqdColors.TextPrimary)
                }
            }

            if (tabLeagues.isNotEmpty()) {
                if (reorderMode) {
                    Text(
                        "‹ › 调整顺序，× 移出标签栏，末尾 + 添加其它赛事；排第一的即默认展示",
                        color = DqdColors.TextTertiary,
                        fontSize = 10.5.sp,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 2.dp)
                    )
                }
                LazyRow(
                    state = leagueRowState,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    itemsIndexed(tabLeagues, key = { _, lg -> "tab_${lg.id}" }) { idx, lg ->
                        val active = lg.id == selectedLeague?.id
                        if (reorderMode) {
                            Row(
                                Modifier
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(if (active) DqdColors.PrimaryContainer else DqdColors.Bg)
                                    .padding(horizontal = 2.dp, vertical = 1.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                ReorderArrow(Icons.Rounded.KeyboardArrowLeft, idx > 0) { moveLeague(lg.id, -1) }
                                Text(
                                    lg.label,
                                    color = if (active) DqdColors.Primary else DqdColors.TextPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                    maxLines = 1
                                )
                                ReorderArrow(Icons.Rounded.KeyboardArrowRight, idx < tabLeagues.lastIndex) {
                                    moveLeague(lg.id, 1)
                                }
                                if (tabLeagues.size > 1) {
                                    Icon(
                                        Icons.Rounded.Close,
                                        contentDescription = "移出标签栏",
                                        tint = DqdColors.TextTertiary,
                                        modifier = Modifier
                                            .size(20.dp)
                                            .clip(RoundedCornerShape(50))
                                            .clickable { removeLeagueTab(lg.id) }
                                            .padding(3.dp)
                                    )
                                }
                            }
                        } else {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.clickable {
                                    selectedLeague = lg
                                    mainDimension = 0
                                }
                            ) {
                                Text(
                                    lg.label,
                                    color = if (active) DqdColors.Primary else DqdColors.TextSecondary,
                                    fontSize = 14.sp,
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
                    if (reorderMode) {
                        item(key = "add_league") {
                            Row(
                                Modifier
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(DqdColors.Bg)
                                    .clickable { showLeaguePicker = true }
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    Icons.Rounded.Add,
                                    contentDescription = "添加赛事",
                                    tint = DqdColors.Primary,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(Modifier.width(3.dp))
                                Text("添加赛事", color = DqdColors.Primary, fontSize = 12.5.sp)
                            }
                        }
                    }
                }
            }
            HorizontalDivider(thickness = 0.5.dp, color = DqdColors.Divider)
        }

        // 维度切换条（积分榜 / 球员榜） + 球员榜子维度（射手/助攻/传球...）
        if (selectedLeague != null) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(DqdColors.Bg)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val hasPerson = selectedLeague!!.personRankUrl.isNotBlank()
                listOf("积分榜" to true, "球员榜（射手/助攻）" to hasPerson).forEachIndexed { idx, (label, visible) ->
                    if (visible) {
                        val active = mainDimension == idx
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(16.dp))
                                .background(if (active) DqdColors.Primary else DqdColors.Card)
                                .clickable { mainDimension = idx }
                                .padding(horizontal = 14.dp, vertical = 6.dp)
                        ) {
                            Text(
                                label,
                                color = if (active) Color.White else DqdColors.TextSecondary,
                                fontSize = 12.5.sp,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal
                            )
                        }
                    }
                }
            }

            if (mainDimension == 1 && rankSubTabs.isNotEmpty()) {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    itemsIndexed(rankSubTabs) { idx, sub ->
                        val active = idx == selectedRankSubIdx
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (active) DqdColors.PrimaryContainer else DqdColors.Card)
                                .clickable { selectedRankSubIdx = idx }
                                .padding(horizontal = 11.dp, vertical = 5.dp)
                        ) {
                            Text(
                                sub.name,
                                color = if (active) DqdColors.Primary else DqdColors.TextSecondary,
                                fontSize = 12.sp,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Normal
                            )
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
            }
        }

        // 主体数据列表
        Box(
            Modifier
                .fillMaxSize()
                .then(
                    // 左右滑动切换赛事标签；表格本身只做纵向滚动，不冲突
                    // 下标在回调触发时现算，避免闭包捕获到旧的 selectedIdx
                    swipeToSwitchTab(
                        canPrev = selectedIdx > 0,
                        canNext = selectedIdx in 0 until tabLeagues.lastIndex,
                        onPrev = {
                            val i = tabLeagues.indexOfFirst { it.id == selectedLeague?.id }
                            tabLeagues.getOrNull(i - 1)?.let {
                                selectedLeague = it
                                mainDimension = 0
                            }
                        },
                        onNext = {
                            val i = tabLeagues.indexOfFirst { it.id == selectedLeague?.id }
                            tabLeagues.getOrNull(i + 1)?.let {
                                selectedLeague = it
                                mainDimension = 0
                            }
                        }
                    )
                )
        ) {
            when {
                menuLoading -> LoadingBox()
                menuError != null && menuGroups.isEmpty() -> ErrorRetryBox(menuError!!, onRetry = { scope.launch { loadMenu() } })
                contentLoading -> LoadingBox()
                contentError != null -> ErrorRetryBox(contentError!!, onRetry = {
                    val lg = selectedLeague
                    selectedLeague = null
                    selectedLeague = lg
                })
                mainDimension == 0 -> StandingsTable(
                    table = standings,
                    listState = standingsListState,
                    onClickTeam = { tid, tname ->
                        // 记录点开球队时的滚动位置，返回后可精确回到该球队所在处
                        standingsScrollIndex = standingsListState.firstVisibleItemIndex
                        standingsScrollOffset = standingsListState.firstVisibleItemScrollOffset
                        onOpenTeam(tid, tname)
                    }
                )
                else -> PlayerRankingTable(
                    rows = playerRows,
                    statHeader = rankSubTabs.getOrNull(selectedRankSubIdx)?.name ?: "数据",
                    listState = rankingListState,
                    onClickPlayer = { p ->
                        rankingScrollIndex = rankingListState.firstVisibleItemIndex
                        rankingScrollOffset = rankingListState.firstVisibleItemScrollOffset
                        if (p.playerId.isNotBlank()) onOpenPlayer(p.playerId, p.playerName)
                        else if (p.teamId.isNotBlank()) onOpenTeam(p.teamId, p.teamName)
                    }
                )
            }
        }
    }

    // 全部赛事网格选择弹窗（替代五层横向滚动栏）
    if (showLeaguePicker && menuGroups.isNotEmpty()) {
        ModalBottomSheet(
            onDismissRequest = { showLeaguePicker = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = DqdColors.Card
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(bottom = 24.dp)
            ) {
                Text(
                    "全部赛事",
                    color = DqdColors.TextPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp)
                )
                Text(
                    "点名称直接查看；点右上角 ★ 加入/移出标签栏（标签栏顺序即数据页展示顺序）",
                    color = DqdColors.TextTertiary,
                    fontSize = 10.5.sp,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 3.dp)
                )
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    itemsIndexed(menuGroups) { idx, g ->
                        val active = idx == selectedGroupIdx
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (active) DqdColors.Primary else DqdColors.SurfaceHigh)
                                .clickable { selectedGroupIdx = idx }
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text(
                                g.title,
                                color = if (active) Color.White else DqdColors.TextSecondary,
                                fontSize = 12.5.sp,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Normal
                            )
                        }
                    }
                }
                val leagues = menuGroups.getOrNull(selectedGroupIdx)?.leagues.orEmpty()
                LazyVerticalGrid(
                    columns = GridCells.Fixed(4),
                    contentPadding = PaddingValues(14.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.height(360.dp)
                ) {
                    items(leagues, key = { "${selectedGroupIdx}_${it.id}_${it.label}" }) { lg ->
                        val active = lg.id == selectedLeague?.id
                        val inTabs = lg.id in tabIds
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (active) DqdColors.PrimaryContainer else DqdColors.SurfaceHigh)
                                .clickable {
                                    selectedLeague = lg
                                    mainDimension = 0
                                    showLeaguePicker = false
                                }
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 10.dp, horizontal = 4.dp)
                            ) {
                                if (!lg.logo.isNullOrBlank()) {
                                    AsyncImage(
                                        model = lg.logo,
                                        contentDescription = null,
                                        contentScale = ContentScale.Fit,
                                        modifier = Modifier.size(28.dp)
                                    )
                                    Spacer(Modifier.height(5.dp))
                                }
                                Text(
                                    lg.label,
                                    color = if (active) DqdColors.Primary else DqdColors.TextPrimary,
                                    fontSize = 11.5.sp,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center
                                )
                            }
                            // 右上角星标：切换该赛事是否出现在顶部标签栏
                            Icon(
                                if (inTabs) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                                contentDescription = if (inTabs) "移出标签栏" else "加入标签栏",
                                tint = if (inTabs) Color(0xFFFFC53D) else DqdColors.TextTertiary,
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(2.dp)
                                    .size(17.dp)
                                    .clip(RoundedCornerShape(50))
                                    .clickable { toggleLeagueTab(lg.id) }
                                    .padding(2.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StandingsTable(
    table: StandingTable,
    listState: LazyListState,
    onClickTeam: (teamId: String, teamName: String) -> Unit
) {
    val rows = table.rows
    if (rows.isEmpty()) {
        EmptyBox("该赛事暂无积分榜数据")
        return
    }
    val grouped = remember(rows) { rows.groupBy { it.groupTitle } }
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 92.dp)
    ) {
        grouped.forEach { (group, list) ->
            if (group.isNotBlank()) {
                item(key = "grp_$group") {
                    Text(
                        group,
                        color = DqdColors.Primary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                    )
                }
            }
            item(key = "hdr_$group") {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(DqdColors.Card)
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("#", color = DqdColors.TextTertiary, fontSize = 11.sp, modifier = Modifier.width(28.dp), textAlign = TextAlign.Center)
                    Text("球队", color = DqdColors.TextTertiary, fontSize = 11.sp, modifier = Modifier.weight(1f))
                    Text("赛", color = DqdColors.TextTertiary, fontSize = 11.sp, modifier = Modifier.width(28.dp), textAlign = TextAlign.Center)
                    Text("胜/平/负", color = DqdColors.TextTertiary, fontSize = 11.sp, modifier = Modifier.width(62.dp), textAlign = TextAlign.Center)
                    Text("进/失", color = DqdColors.TextTertiary, fontSize = 11.sp, modifier = Modifier.width(44.dp), textAlign = TextAlign.Center)
                    Text("积分", color = DqdColors.TextTertiary, fontSize = 11.sp, modifier = Modifier.width(34.dp), textAlign = TextAlign.End)
                }
                HorizontalDivider(thickness = 0.5.dp, color = DqdColors.Divider)
            }
            itemsIndexed(list, key = { idx, r -> "${group}_${r.teamId}_${r.rank}_$idx" }) { _, row ->
                val zoneColor = remember(row.zoneColor) {
                    row.zoneColor?.let { runCatching { Color(android.graphics.Color.parseColor(it)) }.getOrNull() }
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(DqdColors.Card)
                        .clickable { onClickTeam(row.teamId, row.teamName) }
                        .padding(end = 14.dp, top = 9.dp, bottom = 9.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        Modifier
                            .width(3.dp)
                            .height(22.dp)
                            .background(zoneColor ?: Color.Transparent, RoundedCornerShape(topEnd = 2.dp, bottomEnd = 2.dp))
                    )
                    Spacer(Modifier.width(11.dp))
                    Column(
                        Modifier.width(28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            row.rank.toString(),
                            color = zoneColor ?: DqdColors.TextSecondary,
                            fontSize = 12.5.sp,
                            fontWeight = if (row.rank <= 4) FontWeight.Bold else FontWeight.Normal
                        )
                        row.rankDelta?.let { d ->
                            if (d != 0) {
                                Text(
                                    if (d > 0) "▲$d" else "▼${-d}",
                                    color = if (d > 0) DqdColors.Primary else DqdColors.Red,
                                    fontSize = 7.5.sp,
                                    lineHeight = 9.sp
                                )
                            }
                        }
                    }
                    Row(
                        Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TeamCrest(row.teamLogo, 20)
                        Spacer(Modifier.width(7.dp))
                        Text(
                            row.teamName,
                            color = DqdColors.TextPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Text(row.played, color = DqdColors.TextSecondary, fontSize = 11.5.sp, modifier = Modifier.width(28.dp), textAlign = TextAlign.Center)
                    Text("${row.win}/${row.draw}/${row.loss}", color = DqdColors.TextSecondary, fontSize = 11.5.sp, modifier = Modifier.width(62.dp), textAlign = TextAlign.Center)
                    Text("${row.goalsFor}/${row.goalsAgainst}", color = DqdColors.TextSecondary, fontSize = 11.5.sp, modifier = Modifier.width(44.dp), textAlign = TextAlign.Center)
                    Text(row.points, color = DqdColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(34.dp), textAlign = TextAlign.End)
                }
                HorizontalDivider(
                    Modifier
                        .background(DqdColors.Card)
                        .padding(horizontal = 14.dp),
                    thickness = 0.5.dp,
                    color = DqdColors.Divider
                )
            }
        }
        if (table.zones.isNotEmpty()) {
            item(key = "zone_legend") {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                ) {
                    table.zones.forEach { zone ->
                        val color = runCatching { Color(android.graphics.Color.parseColor(zone.color)) }
                            .getOrNull() ?: DqdColors.TextTertiary
                        Row(
                            Modifier.padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                Modifier
                                    .width(3.dp)
                                    .height(11.dp)
                                    .background(color, RoundedCornerShape(2.dp))
                            )
                            Spacer(Modifier.width(7.dp))
                            Text(
                                "${zone.text}  ${zone.from + 1}-${zone.to + 1} 名",
                                color = DqdColors.TextSecondary,
                                fontSize = 11.sp
                            )
                        }
                    }
                    if (table.note.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            table.note,
                            color = DqdColors.TextTertiary,
                            fontSize = 10.5.sp,
                            lineHeight = 15.sp,
                            maxLines = 6,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PlayerRankingTable(
    rows: List<PlayerRankRow>,
    statHeader: String,
    listState: LazyListState,
    onClickPlayer: (PlayerRankRow) -> Unit
) {
    if (rows.isEmpty()) {
        EmptyBox("暂无该维度球员榜数据")
        return
    }
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 92.dp)
    ) {
        item(key = "p_hdr") {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(DqdColors.Card)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("#", color = DqdColors.TextTertiary, fontSize = 11.sp, modifier = Modifier.width(26.dp), textAlign = TextAlign.Center)
                Text("球员", color = DqdColors.TextTertiary, fontSize = 11.sp, modifier = Modifier.weight(1f))
                Text("球队", color = DqdColors.TextTertiary, fontSize = 11.sp, modifier = Modifier.width(92.dp))
                Text(statHeader, color = DqdColors.TextTertiary, fontSize = 11.sp, modifier = Modifier.width(46.dp), textAlign = TextAlign.End)
            }
            HorizontalDivider(thickness = 0.5.dp, color = DqdColors.Divider)
        }
        itemsIndexed(rows, key = { idx, p -> "${p.playerId}_${p.rank}_$idx" }) { _, p ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(DqdColors.Card)
                    .clickable { onClickPlayer(p) }
                    .padding(horizontal = 14.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    p.rank.toString(),
                    color = if (p.rank <= 3) DqdColors.Primary else DqdColors.TextSecondary,
                    fontSize = 12.5.sp,
                    fontWeight = if (p.rank <= 3) FontWeight.Bold else FontWeight.Normal,
                    modifier = Modifier.width(26.dp),
                    textAlign = TextAlign.Center
                )
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    if (!p.playerLogo.isNullOrBlank()) {
                        AsyncImage(
                            model = p.playerLogo,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(DqdColors.SurfaceHigh)
                        )
                        Spacer(Modifier.width(7.dp))
                    }
                    Text(
                        p.playerName,
                        color = DqdColors.TextPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    p.teamName,
                    color = DqdColors.TextSecondary,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.width(92.dp)
                )
                Text(
                    p.count,
                    color = DqdColors.Primary,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.width(46.dp),
                    textAlign = TextAlign.End
                )
            }
            HorizontalDivider(
                Modifier
                    .background(DqdColors.Card)
                    .padding(horizontal = 14.dp),
                thickness = 0.5.dp,
                color = DqdColors.Divider
            )
        }
    }
}

/** 标签栏赛事：自定义过则按其顺序返回全部自定义项；未自定义（或自定义项全部失效）时回退官方前 12 */
private fun tabLeaguesOf(all: List<MenuLeague>, order: List<String>): List<MenuLeague> {
    if (all.isEmpty()) return emptyList()
    if (order.isEmpty()) return all.take(DEFAULT_TAB_COUNT)
    val byId = all.associateBy { it.id }
    return order.mapNotNull { byId[it] }.ifEmpty { all.take(DEFAULT_TAB_COUNT) }
}

private const val DEFAULT_TAB_COUNT = 12

/** 排序模式下的左右移动箭头 */
@Composable
private fun ReorderArrow(icon: androidx.compose.ui.graphics.vector.ImageVector, enabled: Boolean, onClick: () -> Unit) {
    Icon(
        icon,
        contentDescription = null,
        tint = if (enabled) DqdColors.TextSecondary else DqdColors.Divider,
        modifier = Modifier
            .size(24.dp)
            .clip(RoundedCornerShape(50))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(2.dp)
    )
}

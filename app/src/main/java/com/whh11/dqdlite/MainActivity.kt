package com.whh11.dqdlite

import android.app.Activity
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.whh11.dqdlite.data.LocalStore
import com.whh11.dqdlite.ui.ArticleDetailScreen
import com.whh11.dqdlite.ui.DataTab
import com.whh11.dqdlite.ui.DetailScreen
import com.whh11.dqdlite.ui.DqdBottomBar
import com.whh11.dqdlite.ui.DqdColors
import com.whh11.dqdlite.ui.DqdTheme
import com.whh11.dqdlite.ui.FollowTab
import com.whh11.dqdlite.ui.MatchDetailScreen
import com.whh11.dqdlite.ui.MatchTab
import com.whh11.dqdlite.ui.NewsHomeTab
import com.whh11.dqdlite.ui.PlayerDetailScreen
import com.whh11.dqdlite.ui.ProfileSettingsScreen
import com.whh11.dqdlite.ui.SearchScreen
import com.whh11.dqdlite.ui.StaffDetailScreen
import com.whh11.dqdlite.ui.TeamDetailScreen
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.net.URLDecoder
import java.net.URLEncoder

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        LocalStore.init(this)
        // 注意：不要用 sport-data 的 team/detail 刷新队徽——那套 teamId 与客户端
        // api.dongqiudi.com 的 id 不是同一编码（50001750 在 sport-data 是斯洛文尼亚，
        // 客户端里却是巴塞罗那），会把正确队徽覆盖成别的队。默认队徽已内置正确 URL。
        setContent {
            DqdTheme {
                DqdAppRoot()
            }
        }
    }
}

private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")
private fun dec(s: String?): String = runCatching { URLDecoder.decode(s.orEmpty(), "UTF-8") }.getOrDefault(s.orEmpty())

@Composable
private fun DqdAppRoot() {
    val navController = rememberNavController()
    val context = LocalContext.current

    var currentTab by rememberSaveable { mutableIntStateOf(0) }
    var homeScrollTrigger by remember { mutableIntStateOf(0) }
    var matchScrollTrigger by remember { mutableIntStateOf(0) }
    var followScrollTrigger by remember { mutableIntStateOf(0) }
    var dataScrollTrigger by remember { mutableIntStateOf(0) }

    var backPressedOnce by remember { mutableStateOf(false) }
    LaunchedEffect(backPressedOnce) {
        if (backPressedOnce) {
            delay(2000)
            backPressedOnce = false
        }
    }

    // 底栏随列表滑动收起/弹回：手指上滑（往后翻内容）缩回底边，下滑（回看）弹回原位
    var barHidden by remember { mutableStateOf(false) }
    val barShift by animateFloatAsState(
        targetValue = if (barHidden) 1f else 0f,
        animationSpec = tween(durationMillis = 240),
        label = "bottomBarShift"
    )
    val barHideDistancePx = with(LocalDensity.current) { 130.dp.toPx() }
    // 切换页面时让底栏回到原位，避免在别的页面里「消失」
    LaunchedEffect(currentTab) { barHidden = false }

    val bottomBarScrollConnection = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (available.y < -6f) barHidden = true
                else if (available.y > 6f) barHidden = false
                return Offset.Zero
            }
        }
    }

    NavHost(navController = navController, startDestination = "main") {
        composable("main") {
            BackHandler {
                if (currentTab != 0) {
                    currentTab = 0
                } else if (backPressedOnce) {
                    (context as? Activity)?.finish()
                } else {
                    backPressedOnce = true
                    Toast.makeText(context, "再按一次退出懂球帝 Lite", Toast.LENGTH_SHORT).show()
                }
            }

            Scaffold(
                containerColor = DqdColors.Bg,
                contentWindowInsets = WindowInsets(0)
            ) { _ ->
                // 底栏不再占位，改为叠在内容之上：列表可以滚到胶囊下方透出来
                Box(
                    Modifier
                        .fillMaxSize()
                        .nestedScroll(bottomBarScrollConnection)
                ) {
                    when (currentTab) {
                        0 -> NewsHomeTab(
                            scrollToTopTrigger = homeScrollTrigger,
                            onOpenArticle = { news ->
                                if (news.id > 0L) {
                                    navController.navigate("article/${news.id}?title=${enc(news.title)}")
                                } else {
                                    navController.navigate("web?url=${enc(news.webUrl)}&title=${enc(news.title)}")
                                }
                            },
                            onOpenMatch = { mid -> navController.navigate("match/$mid") },
                            onOpenMatchTab = { currentTab = 1 },
                            onOpenSearch = { navController.navigate("search?q=") },
                            onOpenSettings = { navController.navigate("settings") }
                        )
                        1 -> MatchTab(
                            scrollToTopTrigger = matchScrollTrigger,
                            onOpenMatch = { mid -> navController.navigate("match/$mid") }
                        )
                        2 -> FollowTab(
                            scrollToTopTrigger = followScrollTrigger,
                            onOpenArticle = { news ->
                                if (news.id > 0L) {
                                    navController.navigate("article/${news.id}?title=${enc(news.title)}")
                                } else {
                                    navController.navigate("web?url=${enc(news.webUrl)}&title=${enc(news.title)}")
                                }
                            },
                            onOpenMatch = { mid -> navController.navigate("match/$mid") },
                            onOpenSearch = { navController.navigate("search?q=") }
                        )
                        else -> DataTab(
                            scrollToTopTrigger = dataScrollTrigger,
                            onOpenTeam = { tid, name ->
                                if (tid.isNotBlank()) navController.navigate("team/$tid?name=${enc(name)}")
                                else navController.navigate("search?q=${enc(name)}")
                            },
                            onOpenPlayer = { pid, name ->
                                if (pid.isNotBlank()) navController.navigate("player/$pid?name=${enc(name)}")
                                else navController.navigate("search?q=${enc(name)}")
                            }
                        )
                    }

                    DqdBottomBar(
                        selectedIndex = currentTab,
                        onSelect = { currentTab = it },
                        onReselect = { idx ->
                            when (idx) {
                                0 -> homeScrollTrigger++
                                1 -> matchScrollTrigger++
                                2 -> followScrollTrigger++
                                else -> dataScrollTrigger++
                            }
                        },
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .graphicsLayer { translationY = barShift * barHideDistancePx }
                    )
                }
            }
        }

        composable(
            route = "article/{id}?title={title}",
            arguments = listOf(
                navArgument("id") { type = NavType.LongType },
                navArgument("title") { type = NavType.StringType; defaultValue = "" }
            )
        ) { entry ->
            val id = entry.arguments?.getLong("id") ?: 0L
            val title = dec(entry.arguments?.getString("title"))
            ArticleDetailScreen(
                articleId = id,
                fallbackTitle = title,
                onBack = { navController.popBackStack() },
                onOpenWeb = { url, t -> navController.navigate("web?url=${enc(url)}&title=${enc(t)}") },
                onOpenTeam = { tid, name -> navController.navigate("team/$tid?name=${enc(name)}") },
                onOpenPlayer = { pid, name -> navController.navigate("player/$pid?name=${enc(name)}") }
            )
        }

        composable(
            route = "match/{id}",
            arguments = listOf(navArgument("id") { type = NavType.StringType })
        ) { entry ->
            val id = entry.arguments?.getString("id").orEmpty()
            MatchDetailScreen(
                matchId = id,
                onBack = { navController.popBackStack() },
                onOpenWeb = { url, t -> navController.navigate("web?url=${enc(url)}&title=${enc(t)}") },
                onOpenArticle = { aid, title -> navController.navigate("article/$aid?title=${enc(title)}") },
                onOpenTeam = { tid, name -> navController.navigate("team/$tid?name=${enc(name)}") },
                onOpenPlayer = { pid, name -> navController.navigate("player/$pid?name=${enc(name)}") }
            )
        }

        composable(
            route = "team/{id}?name={name}",
            arguments = listOf(
                navArgument("id") { type = NavType.StringType },
                navArgument("name") { type = NavType.StringType; defaultValue = "球队" }
            )
        ) { entry ->
            val id = entry.arguments?.getString("id").orEmpty()
            val name = dec(entry.arguments?.getString("name")).ifBlank { "球队" }
            TeamDetailScreen(
                teamId = id,
                fallbackName = name,
                onBack = { navController.popBackStack() },
                onOpenMatch = { mid -> navController.navigate("match/$mid") },
                onOpenArticle = { news ->
                    if (news.id > 0L) navController.navigate("article/${news.id}?title=${enc(news.title)}")
                    else navController.navigate("web?url=${enc(news.webUrl)}&title=${enc(news.title)}")
                },
                onOpenPlayer = { pid, pname -> navController.navigate("player/$pid?name=${enc(pname)}") },
                onOpenStaff = { pid, sname -> navController.navigate("staff/$pid?name=${enc(sname)}") }
            )
        }

        composable(
            route = "staff/{id}?name={name}",
            arguments = listOf(
                navArgument("id") { type = NavType.StringType },
                navArgument("name") { type = NavType.StringType; defaultValue = "教练" }
            )
        ) { entry ->
            val id = entry.arguments?.getString("id").orEmpty()
            val name = dec(entry.arguments?.getString("name")).ifBlank { "教练" }
            StaffDetailScreen(
                personId = id,
                fallbackName = name,
                onBack = { navController.popBackStack() }
            )
        }

        composable(
            route = "player/{id}?name={name}",
            arguments = listOf(
                navArgument("id") { type = NavType.StringType },
                navArgument("name") { type = NavType.StringType; defaultValue = "球员" }
            )
        ) { entry ->
            val id = entry.arguments?.getString("id").orEmpty()
            val name = dec(entry.arguments?.getString("name")).ifBlank { "球员" }
            PlayerDetailScreen(
                personId = id,
                fallbackName = name,
                onBack = { navController.popBackStack() },
                onOpenArticle = { news ->
                    if (news.id > 0L) navController.navigate("article/${news.id}?title=${enc(news.title)}")
                    else navController.navigate("web?url=${enc(news.webUrl)}&title=${enc(news.title)}")
                },
                onOpenMatch = { mid -> navController.navigate("match/$mid") },
                onOpenTeam = { tid, tname -> navController.navigate("team/$tid?name=${enc(tname)}") }
            )
        }

        composable(
            route = "search?q={q}",
            arguments = listOf(navArgument("q") { type = NavType.StringType; defaultValue = "" })
        ) { entry ->
            val q = dec(entry.arguments?.getString("q"))
            SearchScreen(
                initialQuery = q,
                onBack = { navController.popBackStack() },
                onOpenArticle = { news ->
                    if (news.id > 0L) {
                        navController.navigate("article/${news.id}?title=${enc(news.title)}")
                    } else {
                        navController.navigate("web?url=${enc(news.webUrl)}&title=${enc(news.title)}")
                    }
                },
                onOpenTeam = { tid, name ->
                    if (tid.isNotBlank()) navController.navigate("team/$tid?name=${enc(name)}")
                },
                onOpenPlayer = { pid, name ->
                    if (pid.isNotBlank()) navController.navigate("player/$pid?name=${enc(name)}")
                }
            )
        }

        composable("settings") {
            ProfileSettingsScreen(
                onBack = { navController.popBackStack() },
                onOpenArticle = { id, title ->
                    navController.navigate("article/$id?title=${enc(title)}")
                }
            )
        }

        composable(
            route = "web?url={url}&title={title}",
            arguments = listOf(
                navArgument("url") { type = NavType.StringType; defaultValue = "" },
                navArgument("title") { type = NavType.StringType; defaultValue = "" }
            )
        ) { entry ->
            DetailScreen(
                url = dec(entry.arguments?.getString("url")),
                title = dec(entry.arguments?.getString("title")),
                onBack = { navController.popBackStack() }
            )
        }
    }
}

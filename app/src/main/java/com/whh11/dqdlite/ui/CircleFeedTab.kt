package com.whh11.dqdlite.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.whh11.dqdlite.data.CirclePost
import com.whh11.dqdlite.data.DqdApi
import com.whh11.dqdlite.data.News
import com.whh11.dqdlite.data.relTime
import kotlinx.coroutines.launch

/**
 * 球队 / 球员主页「圈子」标签。
 *
 * 官方圈子是用户发帖（用户名 + 正文 + 回帖数），不是资讯流。
 * 数据源：搜索官方 group id → /groups/topic/all/{groupId}?order=reply&page=N。
 */
@Composable
fun CircleFeedTab(
    entityId: String,
    type: String,
    title: String,
    onOpenArticle: (News) -> Unit
) {
    val scope = rememberCoroutineScope()
    var groupId by remember { mutableStateOf<String?>(null) }
    var posts by remember { mutableStateOf<List<CirclePost>>(emptyList()) }
    var page by remember { mutableStateOf(0) }
    var hasMore by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var moreLoading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()

    LaunchedEffect(entityId, type, title) {
        loading = true
        error = null
        posts = emptyList()
        page = 0
        hasMore = false
        val gid = runCatching { DqdApi.circleGroupId(title) }.getOrNull()
        if (gid.isNullOrBlank()) {
            groupId = null
            error = "未找到「$title」的官方圈子"
            loading = false
        } else {
            groupId = gid
            val result = runCatching { DqdApi.circlePosts(gid, 1) }.getOrNull()
            if (result == null) {
                error = "圈子加载失败"
            } else {
                posts = result.items
                page = 1
                hasMore = result.hasMore
            }
            loading = false
        }
    }

    suspend fun loadMore() {
        val gid = groupId ?: return
        if (moreLoading || !hasMore) return
        moreLoading = true
        val nextPage = page + 1
        val result = runCatching { DqdApi.circlePosts(gid, nextPage) }.getOrNull()
        if (result != null) {
            val existing = posts.map { it.id }.toSet()
            val added = result.items.filter { it.id !in existing }
            if (added.isNotEmpty()) posts = posts + added
            page = nextPage
            hasMore = result.hasMore
        }
        moreLoading = false
    }

    LaunchedEffect(listState, hasMore) {
        snapshotFlow {
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            last >= info.totalItemsCount - 3
        }.collect { atEnd ->
            if (atEnd && hasMore && !moreLoading && !loading) {
                scope.launch { loadMore() }
            }
        }
    }

    when {
        loading -> LoadingBox()
        error != null -> EmptyBox(error!!)
        posts.isEmpty() -> EmptyBox("「$title」圈子暂无发帖")
        else -> LazyColumn(
            Modifier
                .fillMaxSize()
                .navigationBarsPadding(),
            state = listState,
            contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 20.dp)
        ) {
            items(posts, key = { it.id }) { post ->
                CirclePostRow(post)
                HorizontalDivider(thickness = 0.5.dp, color = DqdColors.Divider)
            }
            item(key = "circle_load_more") {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clickable(enabled = !moreLoading && hasMore) { scope.launch { loadMore() } }
                        .padding(vertical = 16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        when {
                            moreLoading -> "加载中…"
                            hasMore -> "上滑加载更多圈子帖子"
                            else -> "— 没有更多了 —"
                        },
                        color = if (hasMore && !moreLoading) DqdColors.Primary else DqdColors.TextTertiary,
                        fontSize = 12.5.sp
                    )
                }
            }
        }
    }
}

@Composable
private fun CirclePostRow(post: CirclePost) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        if (post.avatar.isNotBlank()) {
            AsyncImage(
                model = post.avatar,
                contentDescription = null,
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(DqdColors.SurfaceHigh),
                contentScale = ContentScale.Crop
            )
        } else {
            Box(
                Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(DqdColors.SurfaceHigh)
            )
        }
        Spacer(Modifier.width(9.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    post.author,
                    color = DqdColors.Primary,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    relTime(post.createdAt),
                    color = DqdColors.TextTertiary,
                    fontSize = 11.5.sp
                )
            }
            if (post.content.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    post.content,
                    color = DqdColors.TextPrimary,
                    fontSize = 15.sp,
                    lineHeight = 21.sp
                )
            }
            if (post.imageUrl.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                AsyncImage(
                    model = post.imageUrl,
                    contentDescription = null,
                    modifier = Modifier
                        .width(110.dp)
                        .heightIn(max = 150.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(DqdColors.SurfaceHigh),
                    contentScale = ContentScale.Crop
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "${post.replies}回帖",
                color = DqdColors.TextTertiary,
                fontSize = 12.sp,
                modifier = Modifier.align(Alignment.End)
            )
        }
    }
}

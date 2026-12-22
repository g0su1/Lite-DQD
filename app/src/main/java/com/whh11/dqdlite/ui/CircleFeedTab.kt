package com.whh11.dqdlite.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.whh11.dqdlite.data.CircleImage
import com.whh11.dqdlite.data.CirclePost
import com.whh11.dqdlite.data.CirclePostDetail
import com.whh11.dqdlite.data.CircleReply
import com.whh11.dqdlite.data.DqdApi
import com.whh11.dqdlite.data.News
import com.whh11.dqdlite.data.relTime
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

/**
 * 球队 / 球员主页「圈子」标签。
 *
 * 官方圈子是用户发帖（用户名 + 正文 + 回帖数），不是资讯流。
 * 数据源：搜索官方 group id → /groups/topic/all/{groupId}?order=reply&page=N。
 * v3.9.5：支持多图预览、点开原图，以及原生帖子详情 + 回帖/楼中楼查看。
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
    var viewerUrl by remember { mutableStateOf<String?>(null) }
    var detailPost by remember { mutableStateOf<CirclePost?>(null) }
    val listState = rememberLazyListState()

    // 返回键 / 侧滑返回：只关闭当前打开的帖子详情或原图预览，消费掉本次返回，
    // 避免穿透到 NavHost 把球队/球员页一起弹出（甚至再触发主界面「回到首页」）。
    BackHandler(enabled = viewerUrl != null || detailPost != null) {
        when {
            viewerUrl != null -> viewerUrl = null
            else -> detailPost = null
        }
    }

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

    Box(Modifier.fillMaxSize()) {
        when {
            loading -> LoadingBox()
            error != null -> EmptyBox(error!!)
            posts.isEmpty() -> EmptyBox("「$title」圈子暂无发帖")
            else -> LazyColumn(
                Modifier
                    .fillMaxSize()
                    .navigationBarsPadding(),
                state = listState,
                contentPadding = PaddingValues(bottom = 20.dp)
            ) {
                items(posts, key = { it.id }) { post ->
                    CirclePostRow(
                        post = post,
                        onOpenImage = { viewerUrl = it },
                        onOpenDetail = { detailPost = post }
                    )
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

        detailPost?.let { post ->
            CirclePostDetailDialog(
                postId = post.id.toString(),
                initialPost = post,
                onDismiss = { detailPost = null },
                onOpenImage = { viewerUrl = it }
            )
        }

        viewerUrl?.let { url ->
            ImageViewerDialog(url = url, onDismiss = { viewerUrl = null })
        }
    }
}

@Composable
private fun CirclePostRow(
    post: CirclePost,
    onOpenImage: (String) -> Unit,
    onOpenDetail: () -> Unit
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpenDetail)
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        CircleAvatar(post.avatar, 34)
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
                    lineHeight = 21.sp,
                    maxLines = 6,
                    overflow = TextOverflow.Ellipsis
                )
            }
            val images = post.allImages
            if (images.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                CircleImageGrid(images = images, onOpenImage = onOpenImage)
            }
            Spacer(Modifier.height(6.dp))
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (post.likes > 0) {
                    Text("赞 ${post.likes}", color = DqdColors.TextTertiary, fontSize = 12.sp)
                }
                Spacer(Modifier.weight(1f))
                Text(
                    "查看回帖 (${post.replies})",
                    color = if (post.replies > 0) DqdColors.Primary else DqdColors.TextTertiary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
private fun CircleAvatar(url: String, sizeDp: Int) {
    if (url.isNotBlank()) {
        AsyncImage(
            model = url,
            contentDescription = null,
            modifier = Modifier
                .size(sizeDp.dp)
                .clip(CircleShape)
                .background(DqdColors.SurfaceHigh),
            contentScale = ContentScale.Crop
        )
    } else {
        Box(
            Modifier
                .size(sizeDp.dp)
                .clip(CircleShape)
                .background(DqdColors.SurfaceHigh)
        )
    }
}

@Composable
private fun CircleImageGrid(
    images: List<CircleImage>,
    onOpenImage: (String) -> Unit,
    maxCount: Int = 3
) {
    if (images.size == 1) {
        val image = images.first()
        Box(
            Modifier
                .size(168.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(DqdColors.SurfaceHigh)
                .clickable { onOpenImage(image.fullUrl) }
        ) {
            AsyncImage(
                model = image.displayUrl,
                contentDescription = "查看图片",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
        return
    }
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        val shown = images.take(maxCount)
        shown.forEachIndexed { index, image ->
            Box(
                Modifier
                    .weight(1f)
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(6.dp))
                    .background(DqdColors.SurfaceHigh)
                    .clickable { onOpenImage(image.fullUrl) }
            ) {
                AsyncImage(
                    model = image.displayUrl,
                    contentDescription = "查看图片",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                if (index == shown.lastIndex && images.size > maxCount) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.45f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            "+${images.size - maxCount}",
                            color = Color.White,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
        repeat((maxCount - shown.size).coerceAtLeast(0)) {
            Spacer(Modifier.weight(1f))
        }
    }
}

@Composable
private fun CirclePostDetailDialog(
    postId: String,
    initialPost: CirclePost?,
    onDismiss: () -> Unit,
    onOpenImage: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var detail by remember { mutableStateOf<CirclePostDetail?>(null) }
    var replies by remember { mutableStateOf<List<CircleReply>>(emptyList()) }
    var replyTotal by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var expandedReplies by remember { mutableStateOf<Map<String, List<CircleReply>>>(emptyMap()) }
    var openReplies by remember { mutableStateOf<Set<String>>(emptySet()) }
    var loadingReplyId by remember { mutableStateOf<String?>(null) }

    fun load() {
        loading = true
        error = null
        scope.launch {
            val detailDeferred = async { runCatching { DqdApi.circlePostDetail(postId) }.getOrNull() }
            val repliesDeferred = async { runCatching { DqdApi.circleReplies(postId) }.getOrNull() }
            val d = detailDeferred.await()
            val r = repliesDeferred.await()
            detail = d
            replies = r?.replies.orEmpty()
            replyTotal = r?.total ?: replies.size
            loading = false
            if (d == null && r == null) error = "帖子详情加载失败，请检查网络"
        }
    }

    LaunchedEffect(postId) {
        expandedReplies = emptyMap()
        openReplies = emptySet()
        loadingReplyId = null
        load()
    }

    fun toggleReply(reply: CircleReply) {
        if (reply.id in openReplies) {
            openReplies = openReplies - reply.id
            return
        }
        if (expandedReplies.containsKey(reply.id)) {
            openReplies = openReplies + reply.id
            return
        }
        if (loadingReplyId != null) return
        loadingReplyId = reply.id
        scope.launch {
            val page = runCatching { DqdApi.circleSubReplies(reply.id) }.getOrNull()
            if (page != null) {
                expandedReplies = expandedReplies + (reply.id to page.replies)
                openReplies = openReplies + reply.id
            }
            loadingReplyId = null
        }
    }

    val displayDetail = detail ?: initialPost?.let { p ->
        CirclePostDetail(
            id = p.id.toString(),
            content = p.content,
            author = p.author,
            avatar = p.avatar,
            createdAt = p.createdAt,
            likes = p.likes,
            replies = p.replies,
            groupName = "",
            images = p.allImages
        )
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        // Dialog 是独立窗口，自带返回分发器；这里再显式拦截一次，
        // 确保侧滑返回只关帖子详情、回到圈子列表当前页
        BackHandler(enabled = true, onBack = onDismiss)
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
                    .padding(start = 4.dp, end = 16.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onDismiss) {
                    Icon(
                        Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "返回",
                        tint = DqdColors.TextPrimary
                    )
                }
                Text(
                    "帖子详情",
                    color = DqdColors.TextPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                val headerGroup = displayDetail?.groupName.orEmpty()
                if (headerGroup.isNotBlank()) {
                    Text(
                        headerGroup,
                        color = DqdColors.TextTertiary,
                        fontSize = 12.sp
                    )
                }
            }
            HorizontalDivider(thickness = 0.5.dp, color = DqdColors.Divider)

            when (val d = displayDetail) {
                null -> if (loading) {
                    LoadingBox()
                } else {
                    ErrorRetryBox(error ?: "帖子详情加载失败", onRetry = { load() })
                }
                else -> {
                    LazyColumn(
                        Modifier
                            .fillMaxSize()
                            .navigationBarsPadding(),
                        contentPadding = PaddingValues(bottom = 24.dp)
                    ) {
                        item(key = "post_header") {
                            CirclePostDetailHeader(d, onOpenImage = onOpenImage)
                        }
                        item(key = "reply_header") {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .background(DqdColors.Bg)
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    "全部回帖",
                                    color = DqdColors.TextPrimary,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    "共 ${maxOf(replyTotal, replies.size)} 条",
                                    color = DqdColors.TextTertiary,
                                    fontSize = 12.sp
                                )
                            }
                        }
                        if (loading && replies.isEmpty()) {
                            item(key = "replies_loading") {
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 28.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    CircularProgressIndicator(
                                        color = DqdColors.Primary,
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(24.dp)
                                    )
                                }
                            }
                        } else if (replies.isEmpty()) {
                            item(key = "replies_empty") {
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 28.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        "还没有回帖",
                                        color = DqdColors.TextTertiary,
                                        fontSize = 13.sp
                                    )
                                }
                            }
                        } else {
                            items(replies, key = { "reply_${it.id}" }) { reply ->
                                CircleReplyItem(
                                    reply = reply,
                                    isSub = false,
                                    expanded = reply.id in openReplies,
                                    loadingSub = loadingReplyId == reply.id,
                                    onToggle = { toggleReply(reply) }
                                )
                                HorizontalDivider(
                                    modifier = Modifier.padding(start = 58.dp),
                                    thickness = 0.5.dp,
                                    color = DqdColors.Divider
                                )
                                if (reply.id in openReplies) {
                                    expandedReplies[reply.id].orEmpty().forEach { sub ->
                                        CircleReplyItem(
                                            reply = sub,
                                            isSub = true,
                                            expanded = false,
                                            loadingSub = false,
                                            onToggle = null
                                        )
                                        HorizontalDivider(
                                            modifier = Modifier.padding(start = 42.dp),
                                            thickness = 0.5.dp,
                                            color = DqdColors.Divider
                                        )
                                    }
                                }
                            }
                            if (replies.size < replyTotal) {
                                item(key = "replies_partial") {
                                    Box(
                                        Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 16.dp, vertical = 12.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            "已展示 ${replies.size} 条热门回帖（共 $replyTotal 条）",
                                            color = DqdColors.TextTertiary,
                                            fontSize = 12.sp
                                        )
                                    }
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
private fun CirclePostDetailHeader(
    detail: CirclePostDetail,
    onOpenImage: (String) -> Unit
) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(DqdColors.Card)
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CircleAvatar(detail.avatar, 38)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    detail.author,
                    color = DqdColors.Primary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    relTime(detail.createdAt),
                    color = DqdColors.TextTertiary,
                    fontSize = 11.5.sp
                )
            }
        }
        if (detail.content.isNotBlank()) {
            Spacer(Modifier.height(10.dp))
            Text(
                detail.content,
                color = DqdColors.TextPrimary,
                fontSize = 15.5.sp,
                lineHeight = 23.sp
            )
        }
        if (detail.images.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                detail.images.chunked(3).forEach { rowImages ->
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        rowImages.forEach { image ->
                            Box(
                                Modifier
                                    .weight(1f)
                                    .aspectRatio(1f)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(DqdColors.SurfaceHigh)
                                    .clickable { onOpenImage(image.fullUrl) }
                            ) {
                                AsyncImage(
                                    model = image.displayUrl,
                                    contentDescription = "查看图片",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }
                        repeat(3 - rowImages.size) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (detail.likes > 0) {
                Text("赞 ${detail.likes}", color = DqdColors.TextTertiary, fontSize = 12.sp)
            }
            Spacer(Modifier.weight(1f))
            Text(
                "回帖 ${detail.replies}",
                color = DqdColors.TextTertiary,
                fontSize = 12.sp
            )
        }
    }
    HorizontalDivider(thickness = 0.5.dp, color = DqdColors.Divider)
}

@Composable
private fun CircleReplyItem(
    reply: CircleReply,
    isSub: Boolean,
    expanded: Boolean,
    loadingSub: Boolean,
    onToggle: (() -> Unit)?
) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(if (isSub) DqdColors.Bg else DqdColors.Card)
            .padding(
                start = if (isSub) 32.dp else 16.dp,
                end = 16.dp,
                top = 10.dp,
                bottom = 10.dp
            )
    ) {
        CircleAvatar(reply.avatar, if (isSub) 26 else 32)
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    reply.author,
                    color = DqdColors.Primary,
                    fontSize = if (isSub) 12.5.sp else 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    relTime(reply.createdAt),
                    color = DqdColors.TextTertiary,
                    fontSize = 11.sp
                )
                Spacer(Modifier.weight(1f))
                if (reply.likes > 0) {
                    Text("赞 ${reply.likes}", color = DqdColors.TextTertiary, fontSize = 11.sp)
                }
            }
            if (reply.content.isNotBlank()) {
                Spacer(Modifier.height(3.dp))
                Text(
                    reply.content,
                    color = DqdColors.TextPrimary,
                    fontSize = if (isSub) 13.5.sp else 14.5.sp,
                    lineHeight = if (isSub) 19.sp else 21.sp
                )
            }
            if (!isSub && reply.replyCount > 0 && onToggle != null) {
                Spacer(Modifier.height(4.dp))
                Text(
                    when {
                        loadingSub -> "加载回复中…"
                        expanded -> "收起 ${reply.replyCount} 条回复"
                        else -> "查看 ${reply.replyCount} 条回复"
                    },
                    color = DqdColors.Primary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .clickable(enabled = !loadingSub, onClick = onToggle)
                        .padding(vertical = 2.dp)
                )
            }
        }
    }
}

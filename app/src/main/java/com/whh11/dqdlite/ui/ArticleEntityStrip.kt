package com.whh11.dqdlite.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.whh11.dqdlite.data.ArticleEntity

/**
 * 帖子关联实体条：官方 infos.channels 里带出的球队 / 球员，
 * 点一下直接进原生球队页 / 球员页，省掉「返回搜索再找」的来回。
 * 放在正文下方、评论区上方。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ArticleEntityStrip(
    entities: List<ArticleEntity>,
    onOpenTeam: (String, String) -> Unit,
    onOpenPlayer: (String, String) -> Unit
) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(DqdColors.Card)
            .padding(top = 10.dp, bottom = 10.dp)
    ) {
        Row(
            Modifier.padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "相关球队 · 球员",
                color = DqdColors.TextPrimary,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.weight(1f))
            Text("点按查看主页", color = DqdColors.TextTertiary, fontSize = 10.sp)
        }
        Spacer(Modifier.height(7.dp))
        // 多行自适应换行：实体多时长按单行横向滚动会漏看后面几个，改为 FlowRow 全部展开
        FlowRow(
            modifier = Modifier.padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            entities.forEach { e ->
                Row(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(DqdColors.Bg)
                        .clickable {
                            if (e.isTeam) onOpenTeam(e.id, e.name) else onOpenPlayer(e.id, e.name)
                        }
                        .padding(start = 4.dp, end = 10.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (!e.logo.isNullOrBlank()) {
                        AsyncImage(
                            model = e.logo,
                            contentDescription = e.name,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(20.dp)
                                .clip(CircleShape)
                        )
                    } else {
                        Box(
                            Modifier
                                .size(20.dp)
                                .clip(CircleShape)
                                .background(DqdColors.SurfaceHigh),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(e.name.take(1), color = DqdColors.TextSecondary, fontSize = 10.sp)
                        }
                    }
                    Spacer(Modifier.width(6.dp))
                    Text(
                        e.name,
                        color = DqdColors.TextPrimary,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

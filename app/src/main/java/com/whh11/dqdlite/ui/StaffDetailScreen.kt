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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.whh11.dqdlite.data.CoachCareerItem
import com.whh11.dqdlite.data.DqdApi
import com.whh11.dqdlite.data.StaffDetail
import com.whh11.dqdlite.data.TeamFact
import com.whh11.dqdlite.data.TeamHonor
import com.whh11.dqdlite.data.PlayerCareerItem

/**
 * 教练 / 工作人员详情：档案 + 执教履历 / 球员时期履历 / 教练荣誉 切换。
 * 数据源与球员主页同为 person/detail，教练同时具备 career_info 与 player_career_info。
 */
@Composable
fun StaffDetailScreen(
    personId: String,
    fallbackName: String,
    onBack: () -> Unit
) {
    var detail by remember { mutableStateOf<StaffDetail?>(null) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var tab by remember { mutableIntStateOf(0) } // 0=执教履历, 1=球员时期, 2=荣誉

    LaunchedEffect(personId) {
        loading = true
        error = null
        runCatching { DqdApi.staffDetail(personId) }
            .onSuccess { detail = it }
            .onFailure { error = it.message ?: "加载失败" }
        loading = false
    }

    val sd = detail
    // 无执教履历时默认落到「球员时期」，避免首屏空白
    val tabs = remember(sd) {
        val list = mutableListOf("执教履历", "球员时期")
        if (!sd?.trainerHonors.isNullOrEmpty()) list.add("荣誉")
        list
    }
    LaunchedEffect(sd) {
        if (sd != null && sd.coachCareers.isEmpty() && sd.playerCareers.isNotEmpty()) tab = 1
    }

    Column(Modifier.fillMaxSize().background(DqdColors.Bg)) {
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
            if (!sd?.avatar.isNullOrBlank()) {
                AsyncImage(
                    model = sd!!.avatar,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(30.dp).clip(CircleShape).background(DqdColors.SurfaceHigh)
                )
                Spacer(Modifier.width(8.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(
                    sd?.name?.ifBlank { fallbackName } ?: fallbackName,
                    color = DqdColors.TextPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!sd?.enName.isNullOrBlank()) {
                    Text(sd!!.enName, color = DqdColors.TextTertiary, fontSize = 11.sp, maxLines = 1)
                }
            }
        }

        when {
            loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("加载中…", color = DqdColors.TextSecondary, fontSize = 13.sp)
            }
            error != null || sd == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(error ?: "暂无信息", color = DqdColors.TextSecondary, fontSize = 13.sp)
            }
            else -> {
                // Tab 行
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(DqdColors.Card)
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    tabs.forEachIndexed { idx, label ->
                        val selected = idx == tab.coerceIn(0, tabs.lastIndex)
                        Text(
                            label,
                            color = if (selected) DqdColors.Primary else DqdColors.TextSecondary,
                            fontSize = 14.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            modifier = Modifier
                                .clickable { tab = idx }
                                .padding(horizontal = 12.dp, vertical = 12.dp)
                        )
                    }
                }

                LazyColumn(
                    Modifier.fillMaxSize().navigationBarsPadding(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp)
                ) {
                    // 档案卡片（所有 tab 共用）
                    item {
                        ProfileCard(sd)
                        Spacer(Modifier.height(14.dp))
                    }

                    val safeTab = tab.coerceIn(0, tabs.lastIndex)
                    when (tabs.getOrNull(safeTab)) {
                        "执教履历" -> {
                            if (sd.coachCareers.isEmpty()) {
                                item { EmptyHint("暂无执教履历") }
                            } else {
                                items(sd.coachCareers, key = { "c_${it.teamId}_${it.startDate}" }) { CoachCareerRow(it) }
                            }
                        }
                        "球员时期" -> {
                            if (sd.playerCareers.isEmpty()) {
                                item { EmptyHint("暂无球员时期履历") }
                            } else {
                                items(sd.playerCareers, key = { "p_${it.teamId}_${it.startDate}" }) { PlayerCareerRow(it) }
                            }
                        }
                        "荣誉" -> {
                            if (sd.trainerHonors.isEmpty()) {
                                item { EmptyHint("暂无教练荣誉") }
                            } else {
                                items(sd.trainerHonors, key = { "h_${it.name}_${it.times}" }) { HonorRow(it) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProfileCard(sd: StaffDetail) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(DqdColors.Card)
            .padding(14.dp)
    ) {
        Text(
            sd.name,
            color = DqdColors.TextPrimary,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold
        )
        val typeLabel = when (sd.staffType) {
            "coach" -> "教练"
            "retired" -> "退役"
            else -> sd.staffType
        }
        val sub = listOfNotNull(
            typeLabel.takeIf { it.isNotBlank() },
            sd.facts.firstOrNull { it.label.contains("国籍") || it.label.contains("国家") }?.value
        ).joinToString(" · ")
        if (sub.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(sub, color = DqdColors.TextSecondary, fontSize = 12.5.sp)
        }
        if (sd.facts.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            sd.facts.forEach { FactLine(it) }
        }
    }
}

@Composable
private fun FactLine(f: TeamFact) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(f.label, color = DqdColors.TextTertiary, fontSize = 12.sp, modifier = Modifier.width(72.dp))
        Text(f.value, color = DqdColors.TextPrimary, fontSize = 12.5.sp, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun CoachCareerRow(c: CoachCareerItem) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(DqdColors.Card)
            .padding(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(c.teamName, color = DqdColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            if (c.role.isNotBlank()) {
                Spacer(Modifier.width(8.dp))
                Text(c.role, color = DqdColors.TextTertiary, fontSize = 11.sp)
            }
            Spacer(Modifier.weight(1f))
            Text(
                "${c.startDate} - ${c.endDate.ifBlank { "至今" }}",
                color = DqdColors.TextTertiary,
                fontSize = 11.sp
            )
        }
        val record = listOfNotNull(
            c.win.takeIf { it.isNotBlank() }?.let { "胜 $it" },
            c.draw.takeIf { it.isNotBlank() }?.let { "平 $it" },
            c.loss.takeIf { it.isNotBlank() }?.let { "负 $it" },
            c.winRate.takeIf { it.isNotBlank() && it != "0" }?.let { "胜率 $it%" }
        ).joinToString("  ")
        if (record.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(record, color = DqdColors.TextSecondary, fontSize = 12.sp)
        }
    }
    Spacer(Modifier.height(8.dp))
}

@Composable
private fun PlayerCareerRow(c: PlayerCareerItem) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(DqdColors.Card)
            .padding(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(c.teamName, color = DqdColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            Text(
                "${c.startDate} - ${c.endDate.ifBlank { "至今" }}",
                color = DqdColors.TextTertiary,
                fontSize = 11.sp
            )
        }
    }
    Spacer(Modifier.height(8.dp))
}

@Composable
private fun HonorRow(h: TeamHonor) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(DqdColors.Card)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(h.name, color = DqdColors.TextPrimary, fontSize = 13.5.sp, modifier = Modifier.weight(1f))
        if (h.times.isNotBlank()) {
            Text("×${h.times}", color = DqdColors.Primary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
    }
    Spacer(Modifier.height(8.dp))
}

@Composable
private fun EmptyHint(text: String) {
    Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
        Text(text, color = DqdColors.TextTertiary, fontSize = 13.sp)
    }
}

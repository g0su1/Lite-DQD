package com.whh11.dqdlite.data

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/**
 * 赛事时间展示工具：首页「赛事预告」需要「日期 + 时间 + 距开赛」三段信息，
 * 但一行只能放很少的字，因此日期用「今天/明天/后天」压缩，倒计时按小时/分钟取整。
 */
object MatchTime {

    private fun formatter() = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA)

    /** startPlay 形如 "2026-12-15 04:00:00"；解析失败回退 timeUtc，再失败返回 null */
    fun startMillis(match: Match): Long? {
        val s = match.startPlay.trim()
        val text = when {
            s.length >= 19 -> s.substring(0, 19)
            s.length == 16 -> "$s:00"
            s.length == 10 -> "$s 00:00:00"
            else -> return null
        }
        val parsed = runCatching { formatter().parse(text)?.time }.getOrNull()
        if (parsed != null) return parsed
        val utc = match.timeUtc.trim()
        if (utc.isEmpty()) return null
        return runCatching {
            SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).parse(utc)?.time
        }.getOrNull()
    }

    private fun dayDiff(startMillis: Long, now: Long): Int {
        val a = Calendar.getInstance().apply {
            timeInMillis = startMillis
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        val b = Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        return ((a.timeInMillis - b.timeInMillis) / 86_400_000L).toInt()
    }

    /** "今天" / "明天" / "后天" / "12-17" */
    fun dayLabel(startMillis: Long, now: Long): String = when (dayDiff(startMillis, now)) {
        0 -> "今天"
        1 -> "明天"
        2 -> "后天"
        else -> SimpleDateFormat("MM-dd", Locale.CHINA).format(startMillis)
    }

    /** "04:00" */
    fun clockLabel(startMillis: Long): String =
        SimpleDateFormat("HH:mm", Locale.CHINA).format(startMillis)

    /** 距开赛："45分钟后" / "3小时20分后" / "2天5小时后"；已到点则「即将开赛」 */
    fun countdownLabel(startMillis: Long, now: Long): String {
        val diff = startMillis - now
        if (diff <= 0L) return "即将开赛"
        val minutes = diff / 60_000L
        if (minutes < 1L) return "1分钟内"
        if (minutes < 60L) return "${minutes}分钟后"
        val hours = minutes / 60L
        if (hours < 24L) {
            val m = minutes % 60L
            return if (m == 0L) "${hours}小时后" else "${hours}小时${m}分后"
        }
        val days = hours / 24L
        val h = hours % 24L
        return if (h == 0L) "${days}天后" else "${days}天${h}小时后"
    }
}

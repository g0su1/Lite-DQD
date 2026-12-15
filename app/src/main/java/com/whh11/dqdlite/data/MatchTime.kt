package com.whh11.dqdlite.data

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/**
 * 赛事时间工具。
 *
 * 重要：官方接口的 `start_play` / `date_utc` / `time_utc` / `end_play` 全是 **UTC 裸字符串**
 * （不带时区后缀），而官方 App 展示的是北京时间——同一场欧协联比赛
 * `start_play = 2026-12-17 20:00:00` 对应官方 `show_time_day / show_time_min = 12-18 / 04:00`。
 * 因此解析时统一 +8 换成北京时间（[toBeijing]），展示层才与懂球帝 App 一致。
 */
object MatchTime {

    /**
     * 赛程统一正序：上方是历史、下方是未来（比赛页同款）。
     * startPlay 已换成北京时间墙钟，字典序即时间序；id 只用于同时间的稳定排序。
     */
    fun orderAscending(matches: List<Match>): List<Match> =
        matches.sortedWith(compareBy({ it.startPlay }, { it.id }))

    /**
     * 默认锚点：最后一场已结束的比赛。整页滚动到它附近，
     * 这样打开赛程时「刚踢完的那场」就在屏幕中间，上翻历史、下翻未来。
     */
    fun anchorIndexOf(ordered: List<Match>): Int {
        val lastPlayed = ordered.indexOfLast { it.isPlayed }
        if (lastPlayed >= 0) return lastPlayed
        return ordered.indexOfFirst { !it.isPlayed }.takeIf { it >= 0 } ?: 0
    }

    private const val TZ_BJ = "Asia/Shanghai"
    private const val TZ_UTC = "UTC"

    private fun fmt(pattern: String, tz: String) =
        SimpleDateFormat(pattern, Locale.CHINA).apply { timeZone = TimeZone.getTimeZone(tz) }

    /**
     * UTC 裸字符串 → 北京时间字符串（保持原格式粒度）。
     * 支持 "yyyy-MM-dd HH:mm:ss" / "yyyy-MM-dd HH:mm" / "HH:mm:ss" / "HH:mm"；
     * 纯日期 "yyyy-MM-dd" 不会跨天（UTC 00:00 的 +8 仍是同日），原样返回。
     */
    fun toBeijing(raw: String): String {
        val s = raw.trim()
        if (s.isEmpty()) return raw
        return when {
            s.length >= 19 -> {
                val ms = runCatching { fmt("yyyy-MM-dd HH:mm:ss", TZ_UTC).parse(s.substring(0, 19))?.time }
                    .getOrNull() ?: return raw
                fmt("yyyy-MM-dd HH:mm:ss", TZ_BJ).format(ms)
            }
            s.length == 16 -> {
                val ms = runCatching { fmt("yyyy-MM-dd HH:mm", TZ_UTC).parse(s)?.time }.getOrNull() ?: return raw
                fmt("yyyy-MM-dd HH:mm", TZ_BJ).format(ms)
            }
            s.length == 10 && s[4] == '-' -> raw
            s.length in 5..8 && s.contains(':') -> {
                val pattern = if (s.length <= 5) "HH:mm" else "HH:mm:ss"
                val ms = runCatching { fmt(pattern, TZ_UTC).parse(s)?.time }.getOrNull() ?: return raw
                fmt(pattern, TZ_BJ).format(ms)
            }
            else -> raw
        }
    }

    /**
     * startPlay 已是北京时间墙钟，按 GMT+8 解析成真实时间戳。
     * 固定时区而不用设备默认时区——改系统时区或出国都不该让倒计时跑偏。
     */
    fun startMillis(match: Match): Long? {
        val s = match.startPlay.trim()
        val text = when {
            s.length >= 19 -> s.substring(0, 19)
            s.length == 16 -> "$s:00"
            s.length == 10 -> "$s 00:00:00"
            else -> return null
        }
        val parsed = runCatching { fmt("yyyy-MM-dd HH:mm:ss", TZ_BJ).parse(text)?.time }.getOrNull()
        if (parsed != null) return parsed
        val clock = match.timeUtc.trim()
        if (clock.isEmpty()) return null
        return runCatching {
            val pattern = if (clock.length <= 5) "HH:mm" else "HH:mm:ss"
            fmt(pattern, TZ_BJ).parse(clock)?.time
        }.getOrNull()
    }

    private fun dayDiff(startMillis: Long, now: Long): Int {
        val a = Calendar.getInstance(TimeZone.getTimeZone(TZ_BJ)).apply {
            timeInMillis = startMillis
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        val b = Calendar.getInstance(TimeZone.getTimeZone(TZ_BJ)).apply {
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
        else -> fmt("MM-dd", TZ_BJ).format(startMillis)
    }

    /** "04:00" */
    fun clockLabel(startMillis: Long): String = fmt("HH:mm", TZ_BJ).format(startMillis)

    /** 当前北京时间的 "yyyy-MM-dd HH:mm:ss"，用于与 startPlay 做字符串比较 */
    fun nowText(): String = fmt("yyyy-MM-dd HH:mm:ss", TZ_BJ).format(System.currentTimeMillis())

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

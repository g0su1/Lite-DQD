package com.whh11.dqdlite.data

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors

enum class ThemeMode(val label: String) {
    SYSTEM("跟随系统"),
    LIGHT("浅色白底"),
    DARK("深色护眼")
}

object LocalStore {
    private const val PREF_NAME = "dqd_lite_v3"
    private const val BACKUP_TIME_KEY = "backup_time"
    private var sp: SharedPreferences? = null
    private var appContext: Context? = null

    // 配置变更后延迟合并写入本地备份文件，避免拖动滑杆时每帧都写盘
    private val backupHandler by lazy { Handler(Looper.getMainLooper()) }
    private val backupExecutor by lazy { Executors.newSingleThreadExecutor() }
    private val backupTask = Runnable {
        val ctx = appContext ?: return@Runnable
        val json = buildSnapshot() ?: return@Runnable
        backupExecutor.execute {
            val ok = ConfigBackup.write(ctx, json)
            if (ok) {
                val now = System.currentTimeMillis()
                sp?.edit()?.putLong(BACKUP_TIME_KEY, now)?.apply()
                backupHandler.post { _backupTime.value = now }
            }
        }
    }

    private val _backupTime = MutableStateFlow(0L)
    val backupTime: StateFlow<Long> = _backupTime.asStateFlow()

    private val _themeMode = MutableStateFlow(ThemeMode.SYSTEM)
    val themeMode: StateFlow<ThemeMode> = _themeMode.asStateFlow()

    private val _amoled = MutableStateFlow(false)
    val amoled: StateFlow<Boolean> = _amoled.asStateFlow()

    // 纯粹模式：只关注足球（首页/比赛/关注三页生效，数据页不受影响）
    private val _pureMode = MutableStateFlow(false)
    val pureMode: StateFlow<Boolean> = _pureMode.asStateFlow()

    // 首页焦点赛事横滑条：可关闭（关闭后首页只显示资讯流）
    private val _showFocusMatches = MutableStateFlow(true)
    val showFocusMatches: StateFlow<Boolean> = _showFocusMatches.asStateFlow()

    private val _fontScale = MutableStateFlow(1.0f)
    val fontScale: StateFlow<Float> = _fontScale.asStateFlow()

    // 悬浮底栏胶囊的不透明度（0.35 = 很透，1.0 = 完全不透明）
    private val _bottomBarAlpha = MutableStateFlow(0.82f)
    val bottomBarAlpha: StateFlow<Float> = _bottomBarAlpha.asStateFlow()

    // 比赛页联赛筛选：被隐藏的赛事名（低级别/冷门）
    private val _hiddenLeagues = MutableStateFlow<Set<String>>(emptySet())
    val hiddenLeagues: StateFlow<Set<String>> = _hiddenLeagues.asStateFlow()

    // 数据页联赛快捷栏自定义顺序（赛事 id），首位即默认展示的赛事
    private val _leagueOrder = MutableStateFlow<List<String>>(emptyList())
    val leagueOrder: StateFlow<List<String>> = _leagueOrder.asStateFlow()

    private val _primaryTeamId = MutableStateFlow("50001755")
    val primaryTeamId: StateFlow<String> = _primaryTeamId.asStateFlow()

    // 多主队：有序列表，第一项即「第一主队」，首页图标跟随它
    private val _primaryTeamIds = MutableStateFlow<List<String>>(listOf("50001755"))
    val primaryTeamIds: StateFlow<List<String>> = _primaryTeamIds.asStateFlow()

    private val _followedTeams = MutableStateFlow<List<FollowedTeam>>(defaultTeams())
    val followedTeams: StateFlow<List<FollowedTeam>> = _followedTeams.asStateFlow()

    private val _favorites = MutableStateFlow<List<SavedArticle>>(emptyList())
    val favorites: StateFlow<List<SavedArticle>> = _favorites.asStateFlow()

    private val _history = MutableStateFlow<List<SavedArticle>>(emptyList())
    val history: StateFlow<List<SavedArticle>> = _history.asStateFlow()

    fun init(context: Context) {
        appContext = context.applicationContext
        val prefs = context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        sp = prefs
        // 全新安装（卸载后重装 / 清数据后首次启动）：本地配置为空，尝试从公共下载目录的备份恢复
        if (prefs.all.isEmpty()) {
            val raw = runCatching { ConfigBackup.read(context) }.getOrNull()
            restoreSnapshotInto(prefs, raw)
        }
        loadAll(prefs)
    }

    private fun loadAll(prefs: SharedPreferences) {
        _themeMode.value = runCatching {
            ThemeMode.valueOf(prefs.getString("theme_mode", ThemeMode.SYSTEM.name) ?: ThemeMode.SYSTEM.name)
        }.getOrDefault(ThemeMode.SYSTEM)
        _amoled.value = prefs.getBoolean("amoled", false)
        _pureMode.value = prefs.getBoolean("pure_mode", false)
        _showFocusMatches.value = prefs.getBoolean("show_focus_matches", true)
        _fontScale.value = prefs.getFloat("font_scale", 1.0f).coerceIn(0.85f, 1.3f)
        _bottomBarAlpha.value = prefs.getFloat("bottom_bar_alpha", 0.82f).coerceIn(0.35f, 1.0f)
        _hiddenLeagues.value = runCatching {
            val raw = prefs.getString("hidden_leagues", null) ?: return@runCatching emptySet<String>()
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { n -> n.isNotBlank() } }.toSet()
        }.getOrDefault(emptySet())
        _leagueOrder.value = runCatching {
            val raw = prefs.getString("league_order", null) ?: return@runCatching emptyList<String>()
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { id -> id.isNotBlank() } }
        }.getOrDefault(emptyList())
        _primaryTeamIds.value = loadPrimaryIds(prefs.getString("primary_team_ids", null))
        _primaryTeamId.value = _primaryTeamIds.value.firstOrNull().orEmpty()
        _followedTeams.value = loadTeams(prefs.getString("followed_teams", null))
        _favorites.value = loadArticles(prefs.getString("favorites", null))
        _history.value = loadArticles(prefs.getString("history", null))
        _backupTime.value = prefs.getLong(BACKUP_TIME_KEY, 0L)
    }

    /**
     * 把所有会改动配置的入口统一走这里：写入 SharedPreferences 后延迟刷新本地备份文件。
     */
    private fun scheduleBackup() {
        backupHandler.removeCallbacks(backupTask)
        backupHandler.postDelayed(backupTask, 600L)
    }

    private fun buildSnapshot(): String? {
        val prefs = sp ?: return null
        return runCatching {
            val values = JSONObject()
            prefs.all.forEach { (key, value) ->
                if (key.startsWith("team_members_") || key.startsWith("backup_")) return@forEach
                val o = JSONObject()
                when (value) {
                    is String -> { o.put("t", "s"); o.put("v", value) }
                    is Boolean -> { o.put("t", "b"); o.put("v", value) }
                    is Float -> { o.put("t", "f"); o.put("v", value.toDouble()) }
                    is Int -> { o.put("t", "i"); o.put("v", value) }
                    is Long -> { o.put("t", "l"); o.put("v", value) }
                    is Set<*> -> {
                        o.put("t", "set")
                        o.put("v", JSONArray(value.filterIsInstance<String>()))
                    }
                    else -> return@forEach
                }
                values.put(key, o)
            }
            JSONObject()
                .put("schema", 1)
                .put("saved_at", System.currentTimeMillis())
                .put("values", values)
                .toString()
        }.getOrNull()
    }

    private fun restoreSnapshotInto(prefs: SharedPreferences, raw: String?): Boolean {
        if (raw.isNullOrBlank()) return false
        val root = runCatching { JSONObject(raw) }.getOrNull() ?: return false
        val values = root.optJSONObject("values") ?: return false
        val editor = prefs.edit()
        values.keys().forEach { key ->
            if (key.startsWith("team_members_") || key.startsWith("backup_")) return@forEach
            val o = values.optJSONObject(key) ?: return@forEach
            when (o.optString("t")) {
                "s" -> editor.putString(key, o.optString("v"))
                "b" -> editor.putBoolean(key, o.optBoolean("v"))
                "f" -> editor.putFloat(key, o.optDouble("v").toFloat())
                "i" -> editor.putInt(key, o.optInt("v"))
                "l" -> editor.putLong(key, o.optLong("v"))
                "set" -> {
                    val arr = o.optJSONArray("v")
                    val set = (0 until (arr?.length() ?: 0))
                        .mapNotNull { arr?.optString(it) }
                        .toSet()
                    editor.putStringSet(key, set)
                }
            }
        }
        editor.apply()
        return true
    }

    /** 设置页「立即备份」：同步写一次备份文件，返回是否成功 */
    fun backupNow(): Boolean {
        val ctx = appContext ?: return false
        val json = buildSnapshot() ?: return false
        val ok = ConfigBackup.write(ctx, json)
        if (ok) {
            val now = System.currentTimeMillis()
            sp?.edit()?.putLong(BACKUP_TIME_KEY, now)?.apply()
            _backupTime.value = now
        }
        return ok
    }

    /** 设置页「从备份恢复」：读取公共下载目录备份，回填配置并刷新所有内存状态 */
    fun restoreFromBackup(): Boolean {
        val prefs = sp ?: return false
        val ctx = appContext ?: return false
        val raw = runCatching { ConfigBackup.read(ctx) }.getOrNull() ?: return false
        return applyRestoredJson(prefs, raw)
    }

    /** 设置页通过系统文件选择器选中的备份文件恢复（重装后 MediaStore 归属失效时的兜底） */
    fun restoreFromBackupUri(uri: android.net.Uri): Boolean {
        val prefs = sp ?: return false
        val ctx = appContext ?: return false
        val raw = runCatching {
            ctx.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
        }.getOrNull() ?: return false
        return applyRestoredJson(prefs, raw)
    }

    private fun applyRestoredJson(prefs: SharedPreferences, raw: String): Boolean {
        if (!restoreSnapshotInto(prefs, raw)) return false
        prefs.edit().remove(BACKUP_TIME_KEY).apply()
        loadAll(prefs)
        scheduleBackup()
        return true
    }

    fun setThemeMode(mode: ThemeMode) {
        _themeMode.value = mode
        sp?.edit()?.putString("theme_mode", mode.name)?.apply()
        scheduleBackup()
    }

    fun setAmoled(enabled: Boolean) {
        _amoled.value = enabled
        sp?.edit()?.putBoolean("amoled", enabled)?.apply()
        scheduleBackup()
    }

    fun setPureMode(enabled: Boolean) {
        _pureMode.value = enabled
        sp?.edit()?.putBoolean("pure_mode", enabled)?.apply()
        scheduleBackup()
    }

    fun setShowFocusMatches(enabled: Boolean) {
        _showFocusMatches.value = enabled
        sp?.edit()?.putBoolean("show_focus_matches", enabled)?.apply()
        scheduleBackup()
    }

    fun setFontScale(scale: Float) {
        val clamped = scale.coerceIn(0.85f, 1.3f)
        _fontScale.value = clamped
        sp?.edit()?.putFloat("font_scale", clamped)?.apply()
        scheduleBackup()
    }

    /** 底栏胶囊不透明度：0.35 很透，1.0 完全不透明 */
    fun setBottomBarAlpha(alpha: Float) {
        val clamped = alpha.coerceIn(0.35f, 1.0f)
        _bottomBarAlpha.value = clamped
        sp?.edit()?.putFloat("bottom_bar_alpha", clamped)?.apply()
        scheduleBackup()
    }

    /** 缓存球队大名单原始 JSON：官方 team/member 分组返回不稳定，拿到教练组后持久补全 */
    fun getCachedTeamMembers(teamId: String): String? = sp?.getString("team_members_$teamId", null)

    fun cacheTeamMembers(teamId: String, rawJson: String) {
        sp?.edit()?.putString("team_members_$teamId", rawJson)?.apply()
    }

    /** 覆盖式设置被隐藏的赛事 */
    fun setHiddenLeagues(names: Set<String>) {
        val clean = names.filter { it.isNotBlank() }.toSet()
        _hiddenLeagues.value = clean
        sp?.edit()?.putString("hidden_leagues", JSONArray(clean.toList()).toString())?.apply()
        scheduleBackup()
    }

    /** 单个赛事显示/隐藏切换 */
    fun toggleLeague(name: String) {
        if (name.isBlank()) return
        val cur = _hiddenLeagues.value
        setHiddenLeagues(if (name in cur) cur - name else cur + name)
    }

    /** 保存数据页联赛快捷栏顺序（赛事 id 列表，首位为默认展示） */
    fun setLeagueOrder(ids: List<String>) {
        val clean = ids.filter { it.isNotBlank() }.distinct()
        _leagueOrder.value = clean
        sp?.edit()?.putString("league_order", JSONArray(clean).toString())?.apply()
        scheduleBackup()
    }

    /** 设为第一主队：已存在则移到首位，否则加入首位 */
    fun setPrimaryTeam(teamId: String) {
        if (teamId.isBlank()) return
        val ids = _primaryTeamIds.value.toMutableList()
        ids.remove(teamId)
        ids.add(0, teamId)
        commitPrimaryIds(ids)
    }

    /** 添加/移除主队（不影响第一主队位置，除非移除的就是第一主队） */
    fun togglePrimaryTeam(teamId: String) {
        if (teamId.isBlank()) return
        val ids = _primaryTeamIds.value.toMutableList()
        if (teamId in ids) ids.remove(teamId) else ids.add(teamId)
        commitPrimaryIds(ids)
    }

    fun isPrimaryTeam(teamId: String): Boolean = teamId.isNotBlank() && teamId in _primaryTeamIds.value

    private fun commitPrimaryIds(ids: List<String>) {
        _primaryTeamIds.value = ids
        _primaryTeamId.value = ids.firstOrNull().orEmpty()
        sp?.edit()?.putString("primary_team_ids", JSONArray(ids).toString())?.apply()
        scheduleBackup()
    }

    private fun loadPrimaryIds(raw: String?): List<String> {
        if (!raw.isNullOrBlank()) {
            val arr = runCatching { JSONArray(raw) }.getOrNull()
            if (arr != null) {
                val ids = (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }.distinct()
                if (ids.isNotEmpty()) return ids
            }
        }
        // 兼容旧版本单主队配置
        val legacy = sp?.getString("primary_team_id", "")
        return listOfNotNull(legacy?.takeIf { it.isNotBlank() }).ifEmpty { listOf("50001755") }
    }

    fun toggleFollowTeam(team: FollowedTeam) {
        val current = _followedTeams.value.toMutableList()
        // 优先按球队 ID 匹配（同名不同队如「中国」与「中国U23」不会被误删）；
        // 旧数据可能没有 ID，此时才退化为按名称匹配
        val key = team.teamId.ifBlank { team.name }
        val existingIdx = current.indexOfFirst { it.teamId.ifBlank { it.name } == key }
        if (existingIdx >= 0) {
            val removed = current.removeAt(existingIdx)
            // 取消关注时同步移出主队列表（可能是第一主队）
            if (removed.teamId in _primaryTeamIds.value) {
                commitPrimaryIds(_primaryTeamIds.value.filter { it != removed.teamId })
            }
        } else {
            current.add(0, team)
            if (_primaryTeamId.value.isBlank()) setPrimaryTeam(team.teamId)
        }
        // 兜底去重：历史数据里「中国男足」与「中国」被纠偏成同一支球队时会留下两条同名同 ID 记录
        val deduped = current.distinctBy { it.teamId.ifBlank { it.name } }
        _followedTeams.value = deduped
        saveTeams(deduped)
    }

    /** 用官方接口返回的队徽更新关注列表并持久化（失效旧链接自动替换） */
    fun applyTeamLogos(logos: Map<String, String>) {
        if (logos.isEmpty()) return
        val updated = _followedTeams.value.map { team ->
            logos[team.teamId]?.let { url -> team.copy(logo = url) } ?: team
        }
        _followedTeams.value = updated
        saveTeams(updated)
    }

    fun isTeamFollowed(teamId: String, name: String): Boolean {
        return _followedTeams.value.any { (teamId.isNotBlank() && it.teamId == teamId) || it.name == name }
    }

    fun toggleFavorite(article: SavedArticle): Boolean {
        val current = _favorites.value.toMutableList()
        val idx = current.indexOfFirst { it.id == article.id }
        val nowSaved = if (idx >= 0) {
            current.removeAt(idx)
            false
        } else {
            current.add(0, article.copy(savedAt = System.currentTimeMillis()))
            true
        }
        _favorites.value = current
        saveArticles("favorites", current)
        return nowSaved
    }

    fun isFavorite(articleId: Long): Boolean = _favorites.value.any { it.id == articleId }

    fun recordHistory(article: SavedArticle) {
        if (article.id <= 0L) return
        val current = _history.value.toMutableList()
        current.removeAll { it.id == article.id }
        current.add(0, article.copy(savedAt = System.currentTimeMillis()))
        val trimmed = current.take(100)
        _history.value = trimmed
        saveArticles("history", trimmed)
    }

    fun clearHistory() {
        _history.value = emptyList()
        sp?.edit()?.remove("history")?.apply()
        scheduleBackup()
    }

    /**
     * 默认关注球队。id 与 logo 均来自 api.dongqiudi.com/search 的精确匹配结果，
     * 切勿用 sport-data 接口的 team/detail 覆盖——那套 id 与客户端 id 不是同一编码
     * （如 50001750 在 sport-data 里是斯洛文尼亚，在客户端里应是巴塞罗那 50001756）。
     */
    private fun defaultTeams(): List<FollowedTeam> = listOf(
        FollowedTeam("50001756", "巴塞罗那", "https://sd.qunliao.info/fastdfs7/M00/66/E2/rBUBsmYmBYWAHCF1AABF6P632AI376.png", "西甲"),
        FollowedTeam("50001755", "皇家马德里", "https://sd.qunliao.info/fastdfs3/M00/B5/7E/ChOxM1xC2RyAN-6QAAB1jvar4XU631.png", "西甲"),
        FollowedTeam("50000529", "曼城", "https://sd.qunliao.info/fastdfs3/M00/B5/75/ChOxM1xC2FiABKB2AADAlIaOOOU133.png", "英超"),
        FollowedTeam("50000513", "阿森纳", "https://sd.qunliao.info/fastdfs5/M00/04/C8/rB8BO15q_yaAdgetAABZZa53gBI322.png", "英超"),
        FollowedTeam("50000516", "利物浦", "https://sd.qunliao.info/fastdfs7/M00/DF/8B/rBUBsmdpGWWAfTZRAAAfpfKIpW0737.png", "英超"),
        FollowedTeam("50000344", "中国", "https://sd.qunliao.info/fastdfs3/M00/B5/74/ChOxM1xC2DyASaamAAAEq1PV5Sc240.png", "国家队")
    )

    private fun saveTeams(list: List<FollowedTeam>) {
        val arr = JSONArray()
        list.forEach { t ->
            arr.put(JSONObject().apply {
                put("teamId", t.teamId)
                put("name", t.name)
                put("logo", t.logo ?: "")
                put("leagueHint", t.leagueHint)
                put("flag", t.flag)
            })
        }
        sp?.edit()?.putString("followed_teams", arr.toString())?.apply()
        scheduleBackup()
    }

    /** 旧版本内置了几支 id/logo 错误的球队（巴萨=斯洛文尼亚等），按名称纠偏。 */
    private fun canonicalTeam(name: String): FollowedTeam? {
        val alias = when (name) {
            "中国男足", "国足" -> "中国"
            else -> name
        }
        return defaultTeams().firstOrNull { it.name == alias }
    }

    private fun loadTeams(raw: String?): List<FollowedTeam> {
        if (raw.isNullOrBlank()) return defaultTeams()
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return defaultTeams()
        val out = ArrayList<FollowedTeam>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val name = DqdApi.cleanText(o.optString("name"))
            if (name.isBlank()) continue
            val saved = FollowedTeam(
                teamId = o.optString("teamId"),
                name = name,
                logo = o.optString("logo").takeIf { it.isNotBlank() },
                leagueHint = o.optString("leagueHint"),
                flag = o.optString("flag")
            )
            // 名称命中内置球队时，用正确的 id/logo 覆盖旧的错误数据
            out.add(canonicalTeam(name)?.copy(flag = saved.flag.takeIf { it.isNotBlank() } ?: "") ?: saved)
        }
        // 去重：历史数据里「中国男足」「国足」会被纠偏成同一条「中国」，导致关注页出现两个同名标签
        return out.distinctBy { it.teamId.ifBlank { it.name } }.ifEmpty { defaultTeams() }
    }

    private fun saveArticles(key: String, list: List<SavedArticle>) {
        val arr = JSONArray()
        list.forEach { a ->
            arr.put(JSONObject().apply {
                put("id", a.id)
                put("title", a.title)
                put("thumb", a.thumb ?: "")
                put("author", a.author)
                put("savedAt", a.savedAt)
            })
        }
        sp?.edit()?.putString(key, arr.toString())?.apply()
        scheduleBackup()
    }

    private fun loadArticles(raw: String?): List<SavedArticle> {
        if (raw.isNullOrBlank()) return emptyList()
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        val out = ArrayList<SavedArticle>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optLong("id", 0L)
            val title = o.optString("title")
            if (id <= 0L || title.isBlank()) continue
            out.add(
                SavedArticle(
                    id = id,
                    title = title,
                    thumb = o.optString("thumb").takeIf { it.isNotBlank() },
                    author = o.optString("author"),
                    savedAt = o.optLong("savedAt", 0L)
                )
            )
        }
        return out
    }
}

package com.whh11.dqdlite.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * 懂球帝全原生数据层（v3.0 全官方免鉴权 JSON 接口，彻底移除第三方混血接口）。
 */
object DqdApi {

    private const val UA_IOS =
        "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Mobile/15E148"

    private const val UA_ANDROID =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    // 精简并剔除已停更的 tab 11 集锦与彩票/竖屏短视频栏目
    val TABS = listOf(
        FeedTab(1, "头条"),
        FeedTab(253, "足球"),
        FeedTab(56, "中超"),
        FeedTab(3, "英超"),
        FeedTab(5, "西甲"),
        FeedTab(4, "意甲"),
        FeedTab(6, "德甲"),
        FeedTab(12, "法甲"),
        FeedTab(57, "五洲"),
        FeedTab(55, "深度"),
        FeedTab(284, "快讯"),
        FeedTab(247, "篮球"),
        FeedTab(248, "体坛"),
        FeedTab(249, "电竞")
    )

    /** 纯粹模式专属：仅保留足球栏目（头条保留，因头条本身以足球为主且客户端会二次过滤） */
    val PURE_TAB_IDS = setOf(1, 253, 56, 3, 5, 4, 6, 12, 57, 55, 284)

    /** 清理接口返回的 HTML 标签（如 <font color=#16ac3a>中国</font> → 中国） */
    internal fun cleanText(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        return raw.replace(Regex("<[^>]+>"), "").trim()
    }

    /**
     * 资讯分类归一：接口 category 通常为字符串（足球/篮球/体坛/电竞），
     * 偶发布尔 false（置顶项），统一视为「未知」而非把它当分类名。
     */
    internal fun newsCategoryOf(o: JSONObject): String = when (val v = o.opt("category")) {
        is String -> if (v == "false" || v == "null") "" else v
        is JSONArray -> (0 until v.length())
            .mapNotNull { v.optString(it).takeIf { s -> s.isNotBlank() && s != "false" } }
            .firstOrNull() ?: ""
        else -> ""
    }

    /**
     * 圈子动态（用户发布的帖子）识别 —— 首页资讯流会把「圈子」的用户帖混进 articles。
     *
     * 实测特征（抓 6 个标签 × 2 页共 167 条统计）：
     * - 真资讯：category 为字符串（足球/…），url 一律是 `https://n.dongqiudi.com/webapp/news.html?...`
     * - 视频/图集：url 为 `dongqiudi:///feed/xxx`、`dongqiudi://v1/videoFullscreen/...`，category 仍是「足球」
     * - 圈子帖：category 是布尔 false、secondary_category 为空数组、url 为 `dongqiudi:///article/37xxxxx`、带 topic
     *
     * 帖子与文章是两个 id 空间（37xx 万 vs 675xx 万），详情页结构也不同，
     * 直接点开只会落到帖子页或空白，因此在这里整条剔除。
     */
    internal fun isCirclePost(o: JSONObject): Boolean {
        if (o.optString("url").startsWith("dongqiudi:///article/")) return true
        return o.opt("category") !is String && o.optString("topic").isNotBlank()
    }

    /** 纯粹模式：仅保留足球与未标注分类（置顶/未知）的资讯，剔除篮球/体坛/电竞 */
    fun onlySoccerNews(items: List<News>): List<News> =
        items.filter { it.category.isBlank() || it.category == "足球" }

    /** 正文广告/推广插播行特征（战报类文章会反复插入赞助商口播句） */
    private val AD_LINE_PATTERNS = listOf(
        Regex("""^上?咪咕"""),
        Regex("""咪咕(视频|体育|直播)"""),
        Regex("""独家(看|播|转播)"""),
        Regex("""^(下载|打开|安装)懂球帝"""),
        Regex("""懂球帝\s*(APP|App|app|客户端|手机版)"""),
        Regex("""扫码(下载|关注|看球)"""),
        Regex("""^(广告|推广|赞助商?)\s*[:：]?\s*$"""),
        Regex("""^赞助[:：]"""),
        Regex("""^(点击|戳|马上)(下载|安装|领取)"""),
        Regex("""(关注|添加).{0,4}(公众号|微信号)""")
    )

    internal fun isAdLine(text: String): Boolean =
        text.isNotBlank() && AD_LINE_PATTERNS.any { it.containsMatchIn(text) }

    /** 取 img 的最佳地址：官方 orig-src（原图）优先，其次 GIF 原图、data-original、data-src、src */
    private fun imageSrcOf(img: org.jsoup.nodes.Element): String? = normalizeUrl(
        img.attr("orig-src")
            .ifBlank { img.attr("data-gif-src") }
            .ifBlank { img.attr("data-original") }
            .ifBlank { img.attr("data-src") }
            .ifBlank { img.attr("src") }
    )

    /**
     * 超宽矮图＝官方插播的广告横幅。
     * 实测战报里的「剑南春 中国名酒 销售前三」是 1080×120（9:1），
     * 而正常配图最宽的比分海报约 1:1、技术统计长图约 1:5（竖向），都不会命中。
     * 注意：不能靠 URL 里的 watermark 参数判断——那是官方给所有出图打的队徽/Logo 水印。
     */
    private fun isBannerAdImage(img: org.jsoup.nodes.Element): Boolean {
        val w = img.attr("data-width").toIntOrNull() ?: return false
        val h = img.attr("data-height").toIntOrNull() ?: return false
        if (h !in 1..240) return false
        return w >= 600 && w.toFloat() / h >= 5f
    }

    /**
     * 仅含 dongqiudi:// 客户端深链的短句（如「点击查看本场比赛详细数据>>」）。
     * 原生正文不支持 scheme 跳转，保留只会变成无法点击的死链接。
     */
    private fun isDeepLinkOnly(el: org.jsoup.nodes.Element, text: String): Boolean {
        if (text.length > 30 || el.select("img").isNotEmpty()) return false
        val anchors = el.select("a[href]")
        if (anchors.isEmpty()) return false
        return anchors.all { it.attr("href").startsWith("dongqiudi://") }
    }

    /** 去掉标题上的冠名商前缀，如「剑南春丨皇马5-0奥萨苏纳」→「皇马5-0奥萨苏纳」 */
    private val SPONSOR_PREFIX = Regex(
        """^(剑南春|咪咕|东风日产|蒙牛|海信|中国人寿|洋河|泸州老窖|雪花|青岛啤酒|特步|红牛|百威|喜力|沃尔沃|比亚迪)\s*[丨｜|]\s*"""
    )

    internal fun stripSponsorPrefix(title: String): String {
        val stripped = SPONSOR_PREFIX.replace(title, "").trim()
        return if (stripped.length >= 6) stripped else title
    }

    @Volatile
    private var cachedMenu: List<DataMenuGroup>? = null

    private fun get(url: String, ua: String = UA_IOS, referer: String = "https://m.dongqiudi.com/"): String {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", ua)
            .header("Referer", referer)
            .build()
        return client.newCall(req).execute().use { res ->
            if (!res.isSuccessful) throw IllegalStateException("HTTP ${res.code}")
            res.body?.string().orEmpty()
        }
    }

    /** 1. 资讯流（支持无限上滑分页 nextUrl） */
    suspend fun news(tabId: Int, nextUrl: String? = null): NewsPage = withContext(Dispatchers.IO) {
        val url = nextUrl?.takeIf { it.startsWith("http") }
            ?: "https://api.dongqiudi.com/app/tabs/iphone/$tabId.json?mark=gif&version=714"
        val body = get(url)
        parseNewsPage(body)
    }

    internal fun parseNewsPage(json: String): NewsPage {
        val out = ArrayList<News>()
        if (json.isBlank()) return NewsPage(out, null)
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return NewsPage(out, null)
        val list = root.optJSONArray("articles") ?: root.optJSONArray("data") ?: return NewsPage(out, null)
        val nextUrl = root.optString("next").takeIf { it.startsWith("http") }

        for (i in 0 until list.length()) {
            val o = list.optJSONObject(i) ?: continue
            val title = o.optString("title").ifBlank { o.optString("share_title") }.trim()
            if (title.isBlank()) continue
            // 首页只留资讯：圈子动态（用户帖）整条跳过
            if (isCirclePost(o)) continue

            val isVideo = o.optBoolean("is_video") ||
                o.optString("showtype") == "video" ||
                o.optInt("has_video") == 1

            val authorObj = o.optJSONObject("author")
            val author = listOf(
                o.optString("author_name"),
                authorObj?.optString("username").orEmpty(),
                authorObj?.optString("name").orEmpty(),
                o.optString("writer")
            ).firstOrNull { it.isNotBlank() }.orEmpty()

            val rawUrl = o.optString("url")
            val schemeId = Regex("""article/(\d+)""").find(rawUrl)?.groupValues?.getOrNull(1)?.toLongOrNull()
                ?: Regex("""articleId=(\d+)""").find(rawUrl)?.groupValues?.getOrNull(1)?.toLongOrNull()
            val rawId = o.optLong("id", 0L)
            val resolvedId = if (schemeId != null && schemeId > 0L) schemeId else rawId

            val showTime = o.optLong("show_time", o.optLong("published_at", 0L))
            out.add(
                News(
                    id = resolvedId,
                    title = title,
                    thumb = normalizeUrl(o.optString("thumb")),
                    category = newsCategoryOf(o),
                    subCategory = o.optString("secondary_category"),
                    comments = o.optInt("comments_total", 0),
                    showTime = showTime,
                    sortTimestamp = o.optLong("sort_timestamp", showTime),
                    isVideo = isVideo,
                    isTop = o.optInt("top", 0) == 1,
                    author = author.trim(),
                    url = rawUrl
                )
            )
        }
        return NewsPage(out, nextUrl)
    }

    /** 2. 原生文章详情（免 WebView 折叠破甲，直接解析官方 JSON 正文） */
    suspend fun articleDetail(articleId: Long): ArticleDetail = withContext(Dispatchers.IO) {
        val url = "https://api.dongqiudi.com/v2/article/detail/$articleId"
        val body = get(url)
        parseArticleDetail(articleId, body)
    }

    internal fun parseArticleDetail(articleId: Long, json: String): ArticleDetail {
        val root = JSONObject(json)
        val d = root.optJSONObject("data") ?: throw IllegalStateException("文章数据为空")
        val title = stripSponsorPrefix(d.optString("title").trim())
        val writer = d.optString("writer").ifBlank { d.optString("source") }.trim()
        val time = d.optString("time").trim()
        val thumb = normalizeUrl(d.optString("thumb"))
        val htmlBody = d.optString("body")

        val blocks = ArrayList<ContentBlock>()
        val images = LinkedHashSet<String>()

        if (htmlBody.isNotBlank()) {
            val doc = Jsoup.parseBodyFragment(htmlBody)
            // 剔除正文内嵌的官方互动挂件（比分条/投票/广告位容器），它们在原生正文里只会留下空白占位
            doc.select("div.playscoretop, script, iframe, div[class^=ad-], div[id^=ad_]").remove()

            // 广告图预扫描：战报会在正文里反复插入同一张超宽横幅（如「剑南春 中国名酒」1080×120，单篇 4 次）
            val imgRepeat = HashMap<String, Int>()
            for (img in doc.select("img")) {
                val key = imageSrcOf(img) ?: continue
                imgRepeat[key] = (imgRepeat[key] ?: 0) + 1
            }

            for (el in doc.body().children()) {
                val tag = el.tagName().lowercase()
                val imgs = el.select("img")
                if (imgs.isNotEmpty()) {
                    for (img in imgs) {
                        // 内联用官方缩略图（200x/720x，加载快）；点击查看用 orig-src 高清原图
                        val thumbUrl = normalizeUrl(
                            img.attr("data-original")
                                .ifBlank { img.attr("data-src") }
                                .ifBlank { img.attr("src") }
                        )
                        val fullUrl = normalizeUrl(
                            img.attr("orig-src")
                                .ifBlank { img.attr("data-gif-src") }
                                .ifBlank { img.attr("data-original") }
                                .ifBlank { img.attr("data-src") }
                                .ifBlank { img.attr("src") }
                        )
                        val src = fullUrl ?: thumbUrl
                        if (src.isNullOrBlank()) continue
                        // 广告横幅：超宽矮图，或同一张图在正文里重复 3 次以上
                        if (isBannerAdImage(img) || (imgRepeat[src] ?: 0) >= 3) continue
                        // 同一张图只保留首次出现（战报「关键事件」与「精彩瞬间」会重复贴同一段 GIF）
                        if (!images.add(src)) continue
                        blocks.add(
                            ContentBlock.Image(
                                url = thumbUrl ?: src,
                                caption = img.attr("alt").trim(),
                                fullUrl = src
                            )
                        )
                    }
                }
                val text = el.text().trim()
                if (text.isBlank()) continue
                // 广告/推广插播行（如战报中反复出现的「上咪咕独家看西甲」）
                if (isAdLine(text)) continue
                // 仅含 dongqiudi:// 客户端深链的导流句，原生页面无法跳转，直接丢弃
                if (isDeepLinkOnly(el, text)) continue
                when (tag) {
                    "h1", "h2", "h3", "h4" -> blocks.add(ContentBlock.Heading(text))
                    "blockquote" -> blocks.add(ContentBlock.Quote(text))
                    else -> blocks.add(ContentBlock.Paragraph(text))
                }
            }
            if (blocks.isEmpty()) {
                val plain = doc.text().trim()
                if (plain.isNotBlank()) blocks.add(ContentBlock.Paragraph(plain))
            }
        }

        // 补充 img_list
        val imgList = d.optJSONArray("img_list")
        if (imgList != null && images.isEmpty()) {
            for (i in 0 until imgList.length()) {
                val u = normalizeUrl(imgList.optString(i))
                if (!u.isNullOrBlank()) {
                    images.add(u)
                    blocks.add(ContentBlock.Image(u))
                }
            }
        }

        val videoObj = d.optJSONObject("new_video_detail")
        val videoUrl = normalizeUrl(
            videoObj?.optString("video_src").orEmpty()
                .ifBlank { videoObj?.optString("src").orEmpty() }
        )

        // 关联实体：官方 infos.channels 给出本贴涉及的球队/球员，href 里带真实 ID
        // 形如 dongqiudi:///team/50000516 / dongqiudi:///player/50208586
        val entities = ArrayList<ArticleEntity>()
        val channels = d.optJSONObject("infos")?.optJSONArray("channels")
        if (channels != null) {
            for (i in 0 until channels.length()) {
                val c = channels.optJSONObject(i) ?: continue
                val name = cleanText(c.optString("tag"))
                val href = c.optString("href").trim()
                if (name.isBlank() || href.isBlank()) continue
                val kind = when {
                    href.contains("/team/") -> "team"
                    href.contains("/player/") -> "player"
                    else -> continue
                }
                val id = href.substringAfterLast('/')
                if (id.isBlank()) continue
                entities.add(
                    ArticleEntity(
                        kind = kind,
                        id = id,
                        name = name,
                        logo = normalizeUrl(c.optString("thumb"))
                    )
                )
            }
        }

        return ArticleDetail(
            id = articleId,
            title = title,
            writer = writer,
            time = time,
            thumb = thumb,
            blocks = blocks,
            imageUrls = images.toList(),
            videoUrl = videoUrl,
            entities = entities
        )
    }

    /** 3. 文章热评与全量评论（支持游标分页） */
    suspend fun comments(articleId: Long, nextUrl: String? = null): CommentPage = withContext(Dispatchers.IO) {
        val url = nextUrl?.takeIf { it.startsWith("http") }
            ?: "https://api.dongqiudi.com/v2/article/$articleId/comment?size=25"
        val body = get(url)
        parseCommentPage(body)
    }

    internal fun parseCommentPage(json: String): CommentPage {
        val root = runCatching { JSONObject(json) }.getOrNull()
            ?: return CommentPage(emptyList(), emptyList(), 0, null)
        val data = root.optJSONObject("data")
            ?: return CommentPage(emptyList(), emptyList(), 0, null)

        val users = HashMap<String, Pair<String, String?>>()
        val userArr = data.optJSONArray("user_list")
        if (userArr != null) {
            for (i in 0 until userArr.length()) {
                val u = userArr.optJSONObject(i) ?: continue
                val uid = u.optString("id")
                val name = u.optString("username").ifBlank { "热心球迷" }
                val avatar = normalizeUrl(u.optString("avatar"))
                if (uid.isNotBlank()) users[uid] = name to avatar
            }
        }

        fun parseList(arr: JSONArray?, isHot: Boolean): List<CommentItem> {
            if (arr == null) return emptyList()
            val list = ArrayList<CommentItem>(arr.length())
            for (i in 0 until arr.length()) {
                val c = arr.optJSONObject(i) ?: continue
                val content = c.optString("content").ifBlank { c.optString("content_old") }.trim()
                if (content.isBlank()) continue
                val uid = c.optString("user_id")
                val userPair = users[uid]
                val quoteObj = c.optJSONObject("quote")
                val qUid = quoteObj?.optString("user_id").orEmpty()
                val quoteUser = users[qUid]?.first ?: quoteObj?.optString("username").orEmpty()
                val quoteContent = quoteObj?.optString("content").orEmpty().trim()
                val up = c.optInt("up_count", c.optString("up").toIntOrNull() ?: 0)
                list.add(
                    CommentItem(
                        id = c.optString("id", "$isHot-$i"),
                        userName = userPair?.first ?: "热心球迷",
                        userAvatar = userPair?.second,
                        content = content,
                        time = c.optString("created_at"),
                        upCount = up,
                        replyCount = c.optString("reply_total").toIntOrNull() ?: c.optInt("reply_total", 0),
                        isHot = isHot,
                        quoteUser = quoteUser,
                        quoteContent = quoteContent
                    )
                )
            }
            return list
        }

        val hotList = parseList(data.optJSONArray("recommend_list"), isHot = true)
        val normalList = parseList(data.optJSONArray("comment_list"), isHot = false)
        val total = data.optInt("comment_total", normalList.size)
        val next = data.optString("next").takeIf { it.startsWith("http") }
        return CommentPage(hotList, normalList, total, next)
    }

    /** 3b. 单条评论下的回复列表（官方 /v2/comment/{id}/reply），支持 next 游标续翻 */
    suspend fun commentReplies(commentId: String, nextUrl: String? = null): ReplyPage = withContext(Dispatchers.IO) {
        val url = nextUrl?.takeIf { it.startsWith("http") }
            ?: "https://api.dongqiudi.com/v2/comment/$commentId/reply?size=20"
        val body = get(url)
        parseReplyPage(body)
    }

    internal fun parseReplyPage(json: String): ReplyPage {
        val root = runCatching { JSONObject(json) }.getOrNull()
            ?: return ReplyPage(emptyList(), null)
        val data = root.optJSONObject("data") ?: return ReplyPage(emptyList(), null)

        val users = HashMap<String, Pair<String, String?>>()
        data.optJSONArray("user_list")?.let { arr ->
            for (i in 0 until arr.length()) {
                val u = arr.optJSONObject(i) ?: continue
                val uid = u.optString("id")
                if (uid.isNotBlank()) {
                    users[uid] = (u.optString("username").ifBlank { "热心球迷" }) to normalizeUrl(u.optString("avatar"))
                }
            }
        }
        val replies = ArrayList<CommentItem>()
        data.optJSONArray("reply_list")?.let { arr ->
            for (i in 0 until arr.length()) {
                val c = arr.optJSONObject(i) ?: continue
                val content = c.optString("content").ifBlank { c.optString("content_old") }.trim()
                if (content.isBlank()) continue
                val uid = c.optString("user_id")
                val pair = users[uid]
                replies.add(
                    CommentItem(
                        id = c.optString("id", "reply-$i"),
                        userName = pair?.first ?: "热心球迷",
                        userAvatar = pair?.second,
                        content = content,
                        time = c.optString("created_at"),
                        upCount = c.optInt("up_count", c.optString("up").toIntOrNull() ?: 0),
                        replyCount = 0,
                        isHot = false
                    )
                )
            }
        }
        val next = data.optString("next").takeIf { it.startsWith("http") }
        return ReplyPage(replies, next)
    }

    /**
     * 4. 赛程获取（支持全品类）。
     * 数据源以官方移动端赛程页内嵌数据为主：它覆盖「前天～明天」（实测 113 场、含当日与次日未开始赛事），
     * 而 `data/tab/new` 接口只到昨天（12-11~12-13），比赛页因此永远刷不到「即将进行」的比赛。
     * 电竞/网球/体坛 网页端没有，仍走接口；两者合并去重。
     */
    suspend fun matches(category: SportCategory = SportCategory.ALL): List<Match> = withContext(Dispatchers.IO) {
        val webHtml = runCatching { get("https://m.dongqiudi.com/match", ua = UA_ANDROID) }.getOrDefault("")
        val fromWeb = runCatching {
            parseMatchesFromHtml(
                webHtml,
                onlyCmpType = category.cmpType.ifBlank { null },
                categoryName = category.label
            )
        }.getOrDefault(emptyList())
        val fromApi = runCatching {
            val body = get("https://api.dongqiudi.com/data/tab/new/${category.apiPath.ifBlank { "soccer" }}")
            parseMatchesFromJson(body, category.label)
        }.getOrDefault(emptyList())
        // 网页/默认接口只覆盖 3~4 天，未来一周的赛程要靠 start 参数分页补全
        val aheadCats = if (category == SportCategory.ALL) listOf("soccer", "basketball") else listOf(category.apiPath.ifBlank { "soccer" })
        val ahead = aheadCats.flatMap { path ->
            runCatching { upcomingWeek(path, category.label) }.getOrDefault(emptyList())
        }
        (fromWeb + fromApi + ahead).distinctBy { it.id }.sortedByDescending { it.startPlay }
    }

    /**
     * 拉取「明天起未来一周」的赛程。
     * 官方 `data/tab/new/{sport}` 支持 `start=YYYY-MM-DD 00:00:00`（必须带时间，只给日期会被忽略），
     * 单次返回约 4 天窗口；用返回的最晚日期继续推进，最多 3 次即可覆盖一周。
     */
    private suspend fun upcomingWeek(apiPath: String, categoryName: String, days: Int = 7): List<Match> {
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.CHINA)
        val out = ArrayList<Match>()
        val cursor = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, 1) }
        val limit = System.currentTimeMillis() + days * 86_400_000L
        var guard = 0
        while (cursor.timeInMillis <= limit && guard < 3) {
            val start = fmt.format(cursor.time)
            val body = runCatching {
                get("https://api.dongqiudi.com/data/tab/new/$apiPath?start=${start}%2000:00:00")
            }.getOrNull() ?: break
            val parsed = parseMatchesFromJson(body, categoryName)
            if (parsed.isEmpty()) break
            out.addAll(parsed)
            val maxDay = parsed.mapNotNull { m ->
                runCatching { fmt.parse(m.dateGroup) }.getOrNull()
            }.maxOrNull() ?: break
            val next = Calendar.getInstance().apply {
                timeInMillis = maxDay.time
                add(Calendar.DAY_OF_YEAR, 1)
            }
            if (next.timeInMillis <= cursor.timeInMillis) break
            cursor.timeInMillis = next.timeInMillis
            guard++
        }
        return out
    }

    internal fun parseMatchesFromJson(json: String, categoryName: String): List<Match> {
        val out = ArrayList<Match>()
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return out
        val list = root.optJSONArray("list") ?: return out
        for (i in 0 until list.length()) {
            val o = list.optJSONObject(i) ?: continue
            parseMatchObject(o, categoryName)?.let { out.add(it) }
        }
        return out
    }

    /**
     * @param onlyCmpType 只保留该品类（soccer/basketball）；null 表示全部
     */
    internal fun parseMatchesFromHtml(
        html: String,
        onlyCmpType: String? = null,
        categoryName: String = "赛事"
    ): List<Match> {
        val out = ArrayList<Match>()
        val key = "\"matchListStore\":{\"matchList\":["
        val startIdx = html.indexOf(key)
        if (startIdx < 0) return out
        val arrayStart = startIdx + key.length - 1
        val jsonArrayStr = extractJsonArray(html, arrayStart) ?: return out
        val arr = runCatching { JSONArray(jsonArrayStr) }.getOrNull() ?: return out
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (onlyCmpType != null) {
                val ct = o.optString("cmp_type")
                if (ct.isNotBlank() && ct != onlyCmpType) continue
            }
            parseMatchObject(o, categoryName)?.let { out.add(it) }
        }
        return out
    }

    private fun parseMatchObject(o: JSONObject, fallbackCat: String): Match? {
        val teamA = o.optString("team_A_name").trim()
        val teamB = o.optString("team_B_name").trim()
        if (teamA.isBlank() || teamB.isBlank()) return null
        val matchId = o.optString("match_id").ifBlank { o.optString("relate_id") }
        if (matchId.isBlank()) return null
        val statusRaw = o.optString("status")
        return Match(
            id = matchId,
            teamAId = o.optString("team_A_id"),
            teamBId = o.optString("team_B_id"),
            teamA = teamA,
            teamB = teamB,
            logoA = normalizeUrl(o.optString("team_A_logo")),
            logoB = normalizeUrl(o.optString("team_B_logo")),
            scoreA = o.optString("fs_A"),
            scoreB = o.optString("fs_B"),
            halfScoreA = o.optString("hts_A"),
            halfScoreB = o.optString("hts_B"),
            status = statusRaw,
            // 进行中：把 "1H/2H" 换成具体分钟（67' / 45+2'）；篮球节次显示 "第二节 07:47"
            period = livePeriodLabel(
                statusRaw,
                o.optString("minute"),
                o.optString("minute_period"),
                o.optString("minute_extra")
            ),
            competition = o.optString("competition_name").ifBlank { o.optString("competition").ifBlank { fallbackCat } },
            competitionColor = o.optString("competition_color").takeIf { it.startsWith("#") },
            // 官方时间字段是 UTC 裸字符串，统一 +8 换成北京时间再往上层传
            startPlay = MatchTime.toBeijing(
                o.optString("start_play").ifBlank { o.optString("date_utc") }
            ),
            timeUtc = MatchTime.toBeijing(o.optString("time_utc")),
            category = fallbackCat
        )
    }

    /**
     * 进行中比赛的显示文案。
     *
     * 官方接口的 `minute_period` 对足球返回 "1H"/"2H"（上下半场缩写，难懂），
     * 这里改用 `minute`（已进行分钟）+ `minute_extra` 显示到分钟，如 "67'" / "45+2'"；
     * 中场显示 "中场"，篮球等按节次显示 "第二节 07:47"。非进行中保持原 minute_period。
     */
    internal fun livePeriodLabel(
        status: String,
        minute: String,
        minutePeriod: String,
        minuteExtra: String = ""
    ): String {
        val playing = status.equals("Playing", ignoreCase = true) || status.equals("Live", ignoreCase = true)
        val p = minutePeriod.trim()
        if (!playing) return p
        val m = minute.trim()
        val extra = minuteExtra.trim().trimStart('+')
        // 篮球/其他按节计时：minute 是 mm:ss 倒计时，整段保留
        if (p.contains("节")) return if (m.isNotBlank()) "$p $m" else p
        if (p.equals("HT", ignoreCase = true) || p == "中场") return "中场"
        // 足球：minute 为已进行分钟（"67" / "67'" / "45+2"）
        val found = Regex("""^(\d+)(?:\+(\d+))?'?$""").find(m)
        if (found != null) {
            val base = found.groupValues[1]
            val plus = found.groupValues[2].ifBlank { extra }
            val label = if (plus.isNotBlank()) "$base+$plus'" else "$base'"
            return when {
                p.isBlank() || p.equals("FT", true) || p.equals("1H", true) || p.equals("2H", true) -> label
                else -> "$p $label"
            }
        }
        if (p.isNotBlank() && !p.equals("FT", true)) return p
        return if (m.isNotBlank()) m else "进行中"
    }

    /** 5. 原生比赛详情（并发拉取赛况/技术统计 + 首发阵型/替补 + 赛前前瞻） */
    suspend fun matchDetail(matchId: String): MatchDetail = coroutineScope {
        val sitDeferred = async(Dispatchers.IO) {
            runCatching { get("https://api.dongqiudi.com/mobile/match/situation/$matchId") }.getOrNull()
        }
        val linDeferred = async(Dispatchers.IO) {
            runCatching { get("https://api.dongqiudi.com/mobile/match/lineup/$matchId") }.getOrNull()
        }
        val anaDeferred = async(Dispatchers.IO) {
            runCatching { get("https://api.dongqiudi.com/mobile/match/analysis/$matchId") }.getOrNull()
        }
        parseMatchDetail(matchId, sitDeferred.await(), linDeferred.await(), anaDeferred.await())
    }

    internal fun parseMatchDetail(
        matchId: String,
        sitJson: String?,
        linJson: String?,
        anaJson: String? = null
    ): MatchDetail {
        val sitRoot = sitJson?.let { runCatching { JSONObject(it) }.getOrNull() }
        val linRoot = linJson?.let { runCatching { JSONObject(it) }.getOrNull() }
        val anaRoot = anaJson?.let { runCatching { JSONObject(it) }.getOrNull() }
        val matchObj = sitRoot?.optJSONObject("match")
            ?: linRoot?.optJSONObject("match")
            ?: anaRoot?.optJSONObject("match")
            ?: throw IllegalStateException("未获取到比赛详情数据")

        val comp = matchObj.optJSONObject("competition")?.optString("name").orEmpty().ifBlank { "赛事" }
        val teamAObj = matchObj.optJSONObject("team_A")
        val teamBObj = matchObj.optJSONObject("team_B")
        val anaInfo = anaRoot?.optJSONObject("info")
        val teamA = teamAObj?.optString("name").orEmpty()
            .ifBlank { matchObj.optString("new_Team_A_Name") }
            .ifBlank { anaInfo?.optString("team_A").orEmpty() }
        val teamB = teamBObj?.optString("name").orEmpty()
            .ifBlank { matchObj.optString("new_Team_B_Name") }
            .ifBlank { anaInfo?.optString("team_B").orEmpty() }
        val teamAId = teamAObj?.optString("id").orEmpty()
            .ifBlank { anaInfo?.optString("team_A_href").orEmpty().substringAfterLast("/") }
        val teamBId = teamBObj?.optString("id").orEmpty()
            .ifBlank { anaInfo?.optString("team_B_href").orEmpty().substringAfterLast("/") }
        val logoA = normalizeUrl(teamAObj?.optString("logo").orEmpty().ifBlank { anaInfo?.optString("team_A_logo").orEmpty() })
        val logoB = normalizeUrl(teamBObj?.optString("logo").orEmpty().ifBlank { anaInfo?.optString("team_B_logo").orEmpty() })
        val scoreA = teamAObj?.optString("score").orEmpty()
        val scoreB = teamBObj?.optString("score").orEmpty()
        val status = matchObj.optString("status")
        val period = matchObj.optString("minute").ifBlank { matchObj.optString("period") }
        // UTC 裸字符串 → 北京时间（详情页只取末 5 位的开球时刻，必须换算）
        val startTime = MatchTime.toBeijing(matchObj.optString("start_play"))
        // 官方战报文章 ID：situation 接口 match.live.match_article_id 对应网页版「懂球帝报道」
        val reportArticleId = matchObj.optJSONObject("live")?.optString("match_article_id").orEmpty()

        // 解析事件时间轴
        val events = ArrayList<MatchEvent>()
        val sitInfo = sitRoot?.optJSONObject("info")
        val eventsObj = sitInfo?.optJSONObject("events")
        if (eventsObj != null) {
            val keys = eventsObj.keys().asSequence().toList()
                .sortedBy { it.filter { ch -> ch.isDigit() }.toIntOrNull() ?: 999 }
            for (k in keys) {
                val bucket = eventsObj.optJSONObject(k) ?: continue
                val min = bucket.optString("minute", k)
                fun addSide(arr: JSONArray?, isA: Boolean) {
                    if (arr == null) return
                    for (i in 0 until arr.length()) {
                        val e = arr.optJSONObject(i) ?: continue
                        val person = e.optString("person").trim()
                        if (person.isBlank()) continue
                        events.add(
                            MatchEvent(
                                minute = "${min}'",
                                isTeamA = isA,
                                playerName = person,
                                iconUrl = normalizeUrl(e.optString("event_pic")),
                                typeText = e.optString("type").ifBlank { e.optString("event_name") }
                            )
                        )
                    }
                }
                addSide(bucket.optJSONArray("teamAEvents"), true)
                addSide(bucket.optJSONArray("teamBEvents"), false)
            }
        }

        // 解析技术统计（修复：team_A/team_B 在官方接口中为 {"value": 70, "per": 70} 嵌套对象）
        val stats = ArrayList<MatchStat>()
        val statObj = sitInfo?.optJSONObject("statistics")
        val statList = statObj?.optJSONArray("list")
        if (statList != null) {
            for (i in 0 until statList.length()) {
                val s = statList.optJSONObject(i) ?: continue
                val type = s.optString("type").trim()
                if (type.isBlank()) continue
                val objA = s.optJSONObject("team_A")
                val objB = s.optJSONObject("team_B")
                val vA = objA?.optString("value")?.trim() ?: s.optString("team_A").trim()
                val vB = objB?.optString("value")?.trim() ?: s.optString("team_B").trim()
                val pA = objA?.optDouble("per", Double.NaN) ?: Double.NaN
                val pB = objB?.optDouble("per", Double.NaN) ?: Double.NaN
                val nA = if (!pA.isNaN()) pA.toFloat() else (vA.replace("%", "").toFloatOrNull() ?: 0f)
                val nB = if (!pB.isNaN()) pB.toFloat() else (vB.replace("%", "").toFloatOrNull() ?: 0f)
                val ratio = if (nA + nB > 0f) (nA / (nA + nB)).coerceIn(0.05f, 0.95f) else 0.5f
                val dispA = if (type.contains("率") && !vA.contains("%")) "$vA%" else vA
                val dispB = if (type.contains("率") && !vB.contains("%")) "$vB%" else vB
                stats.add(MatchStat(type, dispA, dispB, ratio))
            }
        }

        // 解析阵容与场地天气
        val linInfo = linRoot?.optJSONObject("info")
        val baseObj = linInfo?.optJSONObject("base")
        val venue = baseObj?.optString("field").orEmpty().ifBlank { matchObj.optJSONObject("venue")?.optString("name").orEmpty() }
        val weather = listOf(baseObj?.optString("weather").orEmpty(), baseObj?.optString("temperature").orEmpty())
            .filter { it.isNotBlank() }.joinToString(" ")
        val referee = baseObj?.optString("referee").orEmpty().trim()
        val formationA = statObj?.optJSONObject("team_A")?.optString("formation").orEmpty()
        val formationB = statObj?.optJSONObject("team_B")?.optString("formation").orEmpty()

        val lineupA = ArrayList<LineupPlayer>()
        val lineupB = ArrayList<LineupPlayer>()
        val subsA = ArrayList<LineupPlayer>()
        val subsB = ArrayList<LineupPlayer>()

        fun parsePlayer(p: JSONObject?): LineupPlayer? {
            if (p == null) return null
            val name = p.optString("person").trim()
            if (name.isBlank()) return null
            return LineupPlayer(
                id = p.optString("person_id"),
                name = name,
                number = p.optString("shirtnumber"),
                position = p.optString("position_x"),
                avatar = normalizeUrl(p.optString("person_logo")),
                isCaptain = p.optInt("captain", 0) == 1
            )
        }

        val linArr = linInfo?.optJSONArray("lineup")
        if (linArr != null) {
            for (i in 0 until linArr.length()) {
                val item = linArr.optJSONObject(i) ?: continue
                parsePlayer(item.optJSONObject("team_A"))?.let { lineupA.add(it) }
                parsePlayer(item.optJSONObject("team_B"))?.let { lineupB.add(it) }
            }
        }
        val subArr = linInfo?.optJSONArray("sub")
        if (subArr != null) {
            for (i in 0 until subArr.length()) {
                val item = subArr.optJSONObject(i) ?: continue
                parsePlayer(item.optJSONObject("team_A"))?.let { subsA.add(it) }
                parsePlayer(item.optJSONObject("team_B"))?.let { subsB.add(it) }
            }
        }

        val analysis = parseMatchAnalysis(anaInfo)

        return MatchDetail(
            matchId = matchId,
            competition = comp,
            status = status,
            period = period,
            startTime = startTime,
            teamA = teamA,
            teamB = teamB,
            teamAId = teamAId,
            teamBId = teamBId,
            logoA = logoA,
            logoB = logoB,
            scoreA = scoreA,
            scoreB = scoreB,
            venue = venue,
            weather = weather,
            referee = referee,
            formationA = formationA,
            formationB = formationB,
            events = events,
            stats = stats,
            lineupA = lineupA,
            lineupB = lineupB,
            subsA = subsA,
            subsB = subsB,
            analysis = analysis,
            reportArticleId = reportArticleId
        )
    }

    private fun parseMatchAnalysis(info: JSONObject?): MatchAnalysis? {
        if (info == null) return null
        fun parseRecords(arr: JSONArray?): List<AnalysisRecordItem> {
            if (arr == null) return emptyList()
            val out = ArrayList<AnalysisRecordItem>(arr.length())
            for (i in 0 until arr.length()) {
                val r = arr.optJSONObject(i) ?: continue
                val a = r.optString("team_A_name").trim()
                val b = r.optString("team_B_name").trim()
                if (a.isBlank() && b.isBlank()) continue
                out.add(
                    AnalysisRecordItem(
                        date = r.optString("date"),
                        competition = r.optString("competition"),
                        teamA = a,
                        teamB = b,
                        scoreA = r.optString("fs_A"),
                        scoreB = r.optString("fs_B")
                    )
                )
            }
            return out
        }

        val bh = info.optJSONObject("battle_history")
        val pct = bh?.optJSONObject("percent")
        val battleSummary = if (pct != null && (pct.optInt("win") + pct.optInt("draw") + pct.optInt("lose") > 0)) {
            "主队胜 ${pct.optInt("win")}% · 平 ${pct.optInt("draw")}% · 客队胜 ${pct.optInt("lose")}%"
        } else ""
        val battleList = parseRecords(bh?.optJSONArray("list"))

        val rr = info.optJSONObject("recent_record")
        val recentA = parseRecords(rr?.optJSONArray("team_A"))
        val recentB = parseRecords(rr?.optJSONArray("team_B"))

        val lt = info.optJSONObject("league_table")
        fun parseSide(o: JSONObject?): AnalysisTableSide? {
            val tot = o?.optJSONObject("total") ?: return null
            val rank = tot.optString("rank")
            if (rank.isBlank()) return null
            return AnalysisTableSide(
                rank = rank,
                played = tot.optString("matches_total"),
                win = tot.optString("matches_won"),
                draw = tot.optString("matches_draw"),
                loss = tot.optString("matches_lost"),
                points = tot.optString("points"),
                winRate = tot.optString("win_rate")
            )
        }
        val tableA = parseSide(lt?.optJSONObject("team_A"))
        val tableB = parseSide(lt?.optJSONObject("team_B"))

        val sl = info.optJSONObject("sideline")
        fun parseSideline(arr: JSONArray?): List<SidelinePlayer> {
            if (arr == null) return emptyList()
            val out = ArrayList<SidelinePlayer>(arr.length())
            for (i in 0 until arr.length()) {
                val p = arr.optJSONObject(i) ?: continue
                val n = p.optString("person_name").ifBlank { p.optString("name") }.trim()
                if (n.isBlank()) continue
                out.add(
                    SidelinePlayer(
                        name = n,
                        reason = p.optString("reason").ifBlank { p.optString("type") },
                        logo = normalizeUrl(p.optString("person_logo"))
                    )
                )
            }
            return out
        }
        val sideA = parseSideline(sl?.optJSONArray("team_A"))
        val sideB = parseSideline(sl?.optJSONArray("team_B"))

        if (battleList.isEmpty() && recentA.isEmpty() && recentB.isEmpty() && tableA == null && tableB == null && sideA.isEmpty() && sideB.isEmpty()) {
            return null
        }
        return MatchAnalysis(
            battleSummary = battleSummary,
            battleHistory = battleList.take(8),
            recentA = recentA.take(6),
            recentB = recentB.take(6),
            tableA = tableA,
            tableB = tableB,
            sidelineA = sideA,
            sidelineB = sideB
        )
    }

    /** 6. 动态全赛事配置菜单（覆盖全球足球/女足/全民足球/电竞等全部官方数据中台） */
    suspend fun dataMenu(forceRefresh: Boolean = false): List<DataMenuGroup> = withContext(Dispatchers.IO) {
        if (!forceRefresh) cachedMenu?.let { return@withContext it }
        val body = get("https://api.dongqiudi.com/v2/config/data_menu?mark=gif&platform=iphone&version=714")
        val parsed = parseDataMenu(body)
        if (parsed.isNotEmpty()) cachedMenu = parsed
        parsed
    }

    internal fun parseDataMenu(json: String): List<DataMenuGroup> {
        val out = ArrayList<DataMenuGroup>()
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return out
        val list = root.optJSONObject("data")?.optJSONArray("list") ?: return out

        for (i in 0 until list.length()) {
            val grp = list.optJSONObject(i) ?: continue
            val title = grp.optString("title").trim()
            if (title.isBlank() || title == "热榜") continue
            val arr = grp.optJSONArray("data") ?: continue
            val leagues = ArrayList<MenuLeague>()
            for (j in 0 until arr.length()) {
                val o = arr.optJSONObject(j) ?: continue
                val label = o.optString("label").trim()
                if (label.isBlank()) continue
                val subTabs = o.optJSONArray("sub_tabs")
                var standingUrl = ""
                var personUrl = ""
                var teamUrl = ""
                var scheduleUrl = ""
                if (subTabs != null) {
                    for (k in 0 until subTabs.length()) {
                        val st = subTabs.optJSONObject(k) ?: continue
                        val t = st.optString("title")
                        val u = st.optString("url")
                        when {
                            t.contains("积分") || t.contains("排名") -> if (standingUrl.isBlank()) standingUrl = u
                            t.contains("球员") -> if (personUrl.isBlank()) personUrl = u
                            t.contains("球队") -> if (teamUrl.isBlank()) teamUrl = u
                            t.contains("赛程") -> if (scheduleUrl.isBlank()) scheduleUrl = u
                        }
                    }
                }
                if (standingUrl.isBlank() && personUrl.isBlank() && scheduleUrl.isBlank()) continue
                leagues.add(
                    MenuLeague(
                        id = o.optString("id", "$i-$j"),
                        label = label,
                        logo = normalizeUrl(o.optString("logo")),
                        competitionId = o.optString("competition_id"),
                        seasonId = o.optString("season_id"),
                        seasonTitle = o.optJSONObject("season")?.optString("title").orEmpty(),
                        standingUrl = standingUrl,
                        personRankUrl = personUrl,
                        teamRankUrl = teamUrl,
                        scheduleUrl = scheduleUrl
                    )
                )
            }
            if (leagues.isNotEmpty()) out.add(DataMenuGroup(title, leagues))
        }
        return out
    }

    /** 7. 官方积分榜（含欧冠区/亚冠区/降级区等分区） */
    suspend fun standings(url: String): StandingTable = withContext(Dispatchers.IO) {
        if (url.isBlank()) return@withContext StandingTable()
        val body = get(url)
        parseStandings(body)
    }

    internal fun parseStandings(json: String): StandingTable {
        val out = ArrayList<StandingRow>()
        val zones = LinkedHashMap<String, StandingZone>()
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return StandingTable()
        val content = root.optJSONObject("content") ?: return StandingTable()
        val note = content.optString("description").trim()
        val rounds = content.optJSONArray("rounds") ?: return StandingTable()
        for (ri in 0 until rounds.length()) {
            val round = rounds.optJSONObject(ri) ?: continue
            val rc = round.optJSONObject("content") ?: continue
            val groupName = if (rounds.length() > 1) rc.optString("name") else ""

            // 分区描述：desc[].from/to 是 0 基行下标（含两端），颜色为官方色带色
            val zoneList = ArrayList<StandingZone>()
            rc.optJSONArray("desc")?.let { arr ->
                for (k in 0 until arr.length()) {
                    val z = arr.optJSONObject(k) ?: continue
                    val text = z.optString("text").trim()
                    val color = z.optString("color").trim()
                    val from = z.optInt("from", -1)
                    val to = z.optInt("to", -1)
                    if (text.isBlank() || from < 0 || to < from) continue
                    val zone = StandingZone(text, color, from, to, groupName)
                    zoneList.add(zone)
                    zones[zone.text + "|" + zone.color] = zone
                }
            }

            val data = rc.optJSONArray("data") ?: continue
            for (i in 0 until data.length()) {
                val o = data.optJSONObject(i) ?: continue
                val name = o.optString("team_name").trim()
                if (name.isBlank()) continue
                val rank = o.optInt("rank", i + 1).let { if (it <= 0) i + 1 else it }
                val lastRank = o.optInt("last_rank", 0)
                val zone = zoneList.firstOrNull { i >= it.from && i <= it.to }
                val rowColor = zone?.color?.takeIf { it.startsWith("#") }
                    ?: o.optString("color").takeIf { it.startsWith("#") }
                out.add(
                    StandingRow(
                        rank = rank,
                        teamId = o.optString("team_id"),
                        teamName = name,
                        teamLogo = normalizeUrl(o.optString("team_logo")),
                        played = o.optString("matches_total", "0"),
                        win = o.optString("matches_won", "0"),
                        draw = o.optString("matches_draw", "0"),
                        loss = o.optString("matches_lost", "0"),
                        goalsFor = o.optString("goals_pro", "0"),
                        goalsAgainst = o.optString("goals_against", "0"),
                        points = o.optString("points", "0"),
                        groupTitle = groupName,
                        zoneColor = rowColor,
                        zoneText = zone?.text.orEmpty(),
                        rankDelta = if (lastRank > 0) lastRank - rank else null
                    )
                )
            }
        }
        return StandingTable(out, zones.values.toList(), note)
    }

    /** 8. 官方球员榜子维度（射手榜、助攻榜、黄牌、传球等动态拉取） */
    suspend fun rankingSubTabs(url: String): List<RankSubTab> = withContext(Dispatchers.IO) {
        if (url.isBlank()) return@withContext emptyList()
        val body = get(url)
        val root = runCatching { JSONObject(body) }.getOrNull() ?: return@withContext emptyList()
        val arr = root.optJSONObject("content")?.optJSONArray("data") ?: return@withContext emptyList()
        val out = ArrayList<RankSubTab>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val name = o.optString("name").trim()
            val u = o.optString("url").trim()
            if (name.isNotBlank() && u.startsWith("http")) {
                out.add(RankSubTab(name, o.optString("type"), u))
            }
        }
        out
    }

    /** 9. 官方球员榜明细（射手/助攻等） */
    suspend fun personRanking(url: String): List<PlayerRankRow> = withContext(Dispatchers.IO) {
        if (url.isBlank()) return@withContext emptyList()
        val body = get(url)
        parsePersonRanking(body)
    }

    internal fun parsePersonRanking(json: String): List<PlayerRankRow> {
        val out = ArrayList<PlayerRankRow>()
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return out
        val arr = root.optJSONObject("content")?.optJSONArray("data") ?: return out
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val name = o.optString("person_name").ifBlank { o.optString("name") }.trim()
            if (name.isBlank()) continue
            out.add(
                PlayerRankRow(
                    rank = o.optString("rank").toIntOrNull() ?: (i + 1),
                    playerId = o.optString("person_id"),
                    playerName = name,
                    playerLogo = normalizeUrl(o.optString("person_logo")),
                    teamId = o.optString("team_id"),
                    teamName = o.optString("team_name").trim(),
                    teamLogo = normalizeUrl(o.optString("team_logo")),
                    count = o.optString("count").ifBlank { o.optString("score") }
                )
            )
        }
        return out
    }

    /**
     * 球队当前联赛与排名。
     * 官方 team/detail 接口的 base_info.league_id / rank 实测为空，因此反查：
     * 1) 全赛季赛程里出现次数最多的「联赛」（排除杯赛/资格赛/友谊）；
     * 2) 数据页目录里找到同名联赛，拿它的积分榜地址；
     * 3) 积分榜里用 teamId（回退队名）定位本队名次。
     */
    suspend fun teamLeagueRank(
        teamId: String,
        teamName: String,
        schedule: List<Match>
    ): TeamLeagueRank? = withContext(Dispatchers.IO) {
        val isLeague = { n: String ->
            val x = n.trim()
            x.isNotBlank() && !x.contains("杯") && !x.contains("资格") &&
                !x.contains("友谊") && !x.contains("附加") && !x.contains("热身")
        }
        val candidates = schedule.map { it.competition.trim() }.filter(isLeague)
        val leagueName = candidates.groupingBy { it }.eachCount()
            .maxByOrNull { it.value }?.key
            ?: return@withContext null

        val leagues = runCatching { dataMenu() }.getOrDefault(emptyList())
            .flatMap { it.leagues }
        val league = leagues.firstOrNull { it.label == leagueName }
            ?: leagues.firstOrNull { it.label.contains(leagueName) || leagueName.contains(it.label) }
            ?: return@withContext null

        val table = runCatching { standings(league.standingUrl) }.getOrNull()
            ?: return@withContext null
        val row = table.rows.firstOrNull { it.teamId.isNotBlank() && it.teamId == teamId }
            ?: table.rows.firstOrNull { it.teamName.trim() == teamName.trim() }
            ?: return@withContext null
        TeamLeagueRank(leagueName = league.label, rank = row.rank, leagueId = league.id)
    }

    /** 10. 官方球队主页（档案/荣誉 + 全赛季赛程 + 一线队大名单） */
    suspend fun teamDetail(teamId: String): TeamDetail = coroutineScope {
        val detailDeferred = async(Dispatchers.IO) {
            runCatching { get("https://sport-data.dongqiudi.com/soccer/biz/dqd/team/detail/$teamId") }.getOrNull()
        }
        val scheduleDeferred = async(Dispatchers.IO) {
            runCatching { get("https://sport-data.dongqiudi.com/soccer/biz/dqd/team/schedule/$teamId?app=dqd&version=0") }.getOrNull()
        }
        // 官方 team/member 分组返回极不稳定：同一支球队不同请求可能只给 coach 组或只给 manager 组。
        // 并发请求 2 次并合并分组，尽量同时拿到教练组（含助理教练）与工作人员。
        val memberUrl = "https://sport-data.dongqiudi.com/soccer/biz/dqd/team/member/$teamId"
        val memberDeferred = async(Dispatchers.IO) {
            val a = runCatching { get(memberUrl) }.getOrNull()
            val b = runCatching { get(memberUrl) }.getOrNull()
            val fresh = mergeMemberJson(a, b)
            // 与本地缓存合并：某次拿到 coach 组后持久化，后续接口只给 manager 组时补全
            val cached = LocalStore.getCachedTeamMembers(teamId)
            val merged = mergeMemberJson(fresh, cached)
            // 缓存含 coach 组的结果，供后续补全
            if (!merged.isNullOrBlank() && hasCoachGroup(merged)) {
                LocalStore.cacheTeamMembers(teamId, merged)
            }
            merged
        }
        val detailJson = detailDeferred.await()
        val td = parseTeamDetail(teamId, detailJson, scheduleDeferred.await(), memberDeferred.await())
        // 官方 team/member 接口不稳定：巴萨等队有时只返回 manager（高层、type 空），不含教练组。
        // 用 team/detail 的 history_coach 里 end_date 为空的现任主帅兜底，并按姓名去重。
        if (td.members.none { it.positionGroup == "教练组" }) {
            val headCoach = parseCurrentHeadCoach(detailJson)
            if (headCoach != null && td.members.none { it.name == headCoach.name }) {
                return@coroutineScope td.copy(members = td.members + headCoach)
            }
        }
        td
    }

    /** 大名单 JSON 是否含教练组（coach 组或标题含「教练」） */
    internal fun hasCoachGroup(json: String?): Boolean {
        if (json.isNullOrBlank()) return false
        val groups = runCatching { JSONObject(json).optJSONObject("data")?.optJSONArray("list") }.getOrNull() ?: return false
        for (i in 0 until groups.length()) {
            val g = groups.optJSONObject(i) ?: continue
            if (g.optString("type").trim() == "coach" || g.optString("title").trim().contains("教练")) return true
        }
        return false
    }

    /**
     * 合并两次 team/member 请求：官方接口不稳定，同一球队不同请求可能只返回 coach 组或 manager 组。
     * 按分组 type 合并，组内按 person_id 去重，保证教练组与工作人员都齐全。
     */
    internal fun mergeMemberJson(a: String?, b: String?): String? {
        val mergedGroups = LinkedHashMap<String, org.json.JSONObject>()
        val seenPersons = HashMap<String, HashSet<String>>()
        for (json in listOf(a, b)) {
            if (json.isNullOrBlank()) continue
            val root = runCatching { JSONObject(json) }.getOrNull() ?: continue
            val groups = root.optJSONObject("data")?.optJSONArray("list") ?: continue
            for (gi in 0 until groups.length()) {
                val grp = groups.optJSONObject(gi) ?: continue
                val type = grp.optString("type").trim()
                val arr = grp.optJSONArray("data") ?: continue
                val key = type.ifBlank { grp.optString("title").trim() }
                if (key.isBlank()) continue
                val out = mergedGroups.getOrPut(key) {
                    org.json.JSONObject().apply {
                        put("type", type)
                        put("title", grp.optString("title"))
                        put("data", org.json.JSONArray())
                    }
                }
                val outArr = out.optJSONArray("data") ?: continue
                val seen = seenPersons.getOrPut(key) { HashSet() }
                for (pi in 0 until arr.length()) {
                    val p = arr.optJSONObject(pi) ?: continue
                    val pid = p.optString("person_id").trim()
                    if (pid.isNotBlank() && !seen.add(pid)) continue
                    outArr.put(p)
                }
            }
        }
        if (mergedGroups.isEmpty()) return a ?: b
        val result = org.json.JSONObject()
        val data = org.json.JSONObject()
        val list = org.json.JSONArray()
        mergedGroups.values.forEach { list.put(it) }
        data.put("list", list)
        result.put("data", data)
        return result.toString()
    }

    /**
     * 从 team/detail 的 history_coach 中提取现任主帅（end_date 为空）。
     * 历史教练带明确离任日期，现任那条 end_date 恒为空字符串。
     */
    internal fun parseCurrentHeadCoach(detailJson: String?): TeamMemberItem? {
        if (detailJson.isNullOrBlank()) return null
        val root = runCatching { JSONObject(detailJson) }.getOrNull() ?: return null
        val arr = root.optJSONArray("history_coach") ?: return null
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if ((o.optString("end_date").orEmpty()).isNotBlank()) continue
            val p = o.optJSONObject("person") ?: continue
            val name = p.optString("name").trim()
            if (name.isBlank()) continue
            val id = p.optString("id").trim().ifBlank { p.optString("person_id").trim() }
            return TeamMemberItem(
                personId = id,
                name = name,
                number = "",
                positionGroup = "教练组",
                avatar = normalizeUrl(p.optString("logo")),
                memberType = "主教练",
                isStaff = true
            )
        }
        return null
    }

    internal fun parseTeamDetail(
        teamId: String,
        detailJson: String?,
        scheduleJson: String?,
        memberJson: String?
    ): TeamDetail {
        val dRoot = detailJson?.let { runCatching { JSONObject(it) }.getOrNull() }
        val base = dRoot?.optJSONObject("base_info")
        val name = base?.optString("team_name").orEmpty().trim()
        val enName = base?.optString("team_en_name").orEmpty().trim()
        val logo = normalizeUrl(base?.optString("team_logo"))

        val facts = ArrayList<TeamFact>()
        val factArr = dRoot?.optJSONArray("base_info_v_1")
        if (factArr != null) {
            for (i in 0 until factArr.length()) {
                val f = factArr.optJSONObject(i) ?: continue
                val k = f.optString("type").trim()
                val v = f.optString("value").trim()
                if (k.isNotBlank() && v.isNotBlank()) facts.add(TeamFact(k, v))
            }
        }

        val honors = ArrayList<TeamHonor>()
        val honorArr = dRoot?.optJSONArray("honor_info")
        if (honorArr != null) {
            for (i in 0 until honorArr.length()) {
                val h = honorArr.optJSONObject(i) ?: continue
                val hn = h.optString("name").trim()
                if (hn.isBlank()) continue
                honors.add(TeamHonor(hn, h.optString("times", "1"), normalizeUrl(h.optString("logo"))))
            }
        }

        val members = ArrayList<TeamMemberItem>()
        val mRoot = memberJson?.let { runCatching { JSONObject(it) }.getOrNull() }
        val mGroups = mRoot?.optJSONObject("data")?.optJSONArray("list")
        if (mGroups != null) {
            for (gi in 0 until mGroups.length()) {
                val grp = mGroups.optJSONObject(gi) ?: continue
                val posTitle = grp.optString("title").trim()
                val groupType = grp.optString("type").trim()
                val arr = grp.optJSONArray("data") ?: continue
                for (pi in 0 until arr.length()) {
                    val p = arr.optJSONObject(pi) ?: continue
                    val pn = p.optString("person_name").trim()
                    val pid = p.optString("person_id")
                    if (pn.isBlank() || pid.isBlank()) continue
                    // 官方把教练和工作人员（队医/理疗/装备/分析师…）混在 coach/manager 组里，
                    // 且返回不稳定：有的队给 coach 组，有的只给 manager 组（含高层、type 空）。
                    // 分组优先级：组标题本身含「教练」→ 全组教练；否则按成员 type 含「教练」判定。
                    val memberType = p.optString("type").trim()
                    val isCoachTitle = posTitle.contains("教练")
                    val isStaffGroup = isCoachTitle || groupType == "coach" || groupType == "staff" ||
                        groupType == "manager" || posTitle.contains("工作人员") || posTitle.contains("职员")
                    val section = when {
                        isCoachTitle -> "教练组"
                        !isStaffGroup -> posTitle
                        memberType.contains("教练") -> "教练组"
                        else -> "工作人员"
                    }
                    members.add(
                        TeamMemberItem(
                            personId = pid,
                            name = pn,
                            number = p.optString("shirtnumber"),
                            positionGroup = section.ifBlank { "其他" },
                            avatar = normalizeUrl(p.optString("person_logo")),
                            goals = p.optString("goals"),
                            appearances = p.optString("appearances"),
                            memberType = memberType,
                            isStaff = isStaffGroup
                        )
                    )
                }
            }
        }

        val schedule = ArrayList<Match>()
        val sRoot = scheduleJson?.let { runCatching { JSONObject(it) }.getOrNull() }
        val sArr = sRoot?.optJSONArray("data") ?: sRoot?.optJSONArray("list")
        if (sArr != null) {
            for (i in 0 until sArr.length()) {
                val o = sArr.optJSONObject(i) ?: continue
                parseMatchObject(o, o.optString("competition_name", "赛事"))?.let { schedule.add(it) }
            }
        }

        return TeamDetail(
            teamId = teamId,
            name = name.ifBlank { "球队" },
            enName = enName,
            logo = logo,
            facts = facts,
            honors = honors,
            members = members,
            schedule = schedule
        )
    }

    /** 11. 官方球员主页（档案 + 技术特点 + 生涯履历 + 转会 + 伤病史） */
    suspend fun playerDetail(personId: String): PlayerDetail = withContext(Dispatchers.IO) {
        val body = get("https://sport-data.dongqiudi.com/soccer/biz/dqd/person/detail/$personId")
        parsePlayerDetail(personId, body)
    }

    internal fun parsePlayerDetail(personId: String, json: String): PlayerDetail {
        val root = JSONObject(json)
        val base = root.optJSONObject("base_info") ?: JSONObject()
        val name = base.optString("person_name").trim().ifBlank { "球员" }
        val enName = base.optString("person_en_name").trim()
        val avatar = normalizeUrl(base.optString("person_logo"))

        val facts = ArrayList<TeamFact>()
        val factArr = root.optJSONArray("base_info_v_1")
        if (factArr != null) {
            for (i in 0 until factArr.length()) {
                val f = factArr.optJSONObject(i) ?: continue
                val k = f.optString("type").trim()
                val v = f.optString("value").trim()
                if (k.isNotBlank() && v.isNotBlank()) facts.add(TeamFact(k, v))
            }
        }

        val charObj = root.optJSONObject("character_info")
        val styles = ArrayList<String>()
        val stArr = charObj?.optJSONArray("styles")
        if (stArr != null) {
            for (i in 0 until stArr.length()) {
                stArr.optString(i).trim().takeIf { it.isNotBlank() }?.let { styles.add(it) }
            }
        }
        val strengths = ArrayList<String>()
        val strObj = charObj?.optJSONObject("strength")
        listOf("very_strong", "strong").forEach { key ->
            val arr = strObj?.optJSONArray(key)
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    arr.optString(i).trim().takeIf { it.isNotBlank() }?.let { strengths.add(it) }
                }
            }
        }

        val honors = ArrayList<TeamHonor>()
        val honorArr = root.optJSONArray("honor_info")
        if (honorArr != null) {
            for (i in 0 until honorArr.length()) {
                val h = honorArr.optJSONObject(i) ?: continue
                val hn = h.optString("name").trim()
                if (hn.isNotBlank()) honors.add(TeamHonor(hn, h.optString("times", "1"), normalizeUrl(h.optString("logo"))))
            }
        }

        val careers = ArrayList<PlayerCareerItem>()
        val cArr = root.optJSONArray("player_career_info")
        if (cArr != null) {
            for (i in 0 until cArr.length()) {
                val c = cArr.optJSONObject(i) ?: continue
                val tn = c.optString("team_name").trim()
                if (tn.isBlank()) continue
                careers.add(
                    PlayerCareerItem(
                        teamId = c.optString("team_id"),
                        teamName = tn,
                        teamLogo = normalizeUrl(c.optString("team_logo")),
                        startDate = c.optString("start_date"),
                        endDate = c.optString("end_date")
                    )
                )
            }
        }

        val transfers = ArrayList<PlayerTransferItem>()
        val tArr = root.optJSONArray("transfer_info")
        if (tArr != null) {
            for (i in 0 until tArr.length()) {
                val t = tArr.optJSONObject(i) ?: continue
                transfers.add(
                    PlayerTransferItem(
                        date = t.optString("announced_date"),
                        fromClub = t.optString("from_club_name").ifBlank { "未知" },
                        toClub = t.optString("to_club_name").ifBlank { t.optString("club_name") },
                        fee = t.optString("money")
                    )
                )
            }
        }

        val injuries = ArrayList<PlayerInjuryItem>()
        val iArr = root.optJSONObject("injury_records")?.optJSONArray("history")
        if (iArr != null) {
            for (i in 0 until iArr.length()) {
                val inj = iArr.optJSONObject(i) ?: continue
                val reason = inj.optString("injury").trim()
                if (reason.isBlank()) continue
                injuries.add(parseInjuryItem(inj, isCurrent = false))
            }
        }
        // 官方 app 的「当前伤病」来自独立的 current 数组（history 里没有这条）
        val currentInjuries = ArrayList<PlayerInjuryItem>()
        val curInjArr = root.optJSONObject("injury_records")?.optJSONArray("current")
        if (curInjArr != null) {
            for (i in 0 until curInjArr.length()) {
                val inj = curInjArr.optJSONObject(i) ?: continue
                val reason = inj.optString("injury").trim()
                if (reason.isBlank()) continue
                currentInjuries.add(parseInjuryItem(inj, isCurrent = true))
            }
        }

        // 身价历史：官方 history_market_values 按年份分组，展平后按日期排序
        val marketValues = ArrayList<MarketValuePoint>()
        val mvObj = root.optJSONObject("history_market_values")
        if (mvObj != null) {
            val years = mvObj.keys()
            while (years.hasNext()) {
                val arr = mvObj.optJSONArray(years.next()) ?: continue
                for (i in 0 until arr.length()) {
                    val r = arr.optJSONObject(i) ?: continue
                    val v = r.optLong("market_value", 0L)
                    if (v <= 0L) continue
                    marketValues.add(
                        MarketValuePoint(
                            date = r.optString("record_date").trim(),
                            value = v,
                            valueText = r.optString("market_value_text").trim()
                        )
                    )
                }
            }
            marketValues.sortBy { it.date }
        }

        val currentClub = careers.firstOrNull()
        return PlayerDetail(
            personId = personId,
            name = name,
            enName = enName,
            avatar = avatar,
            teamId = base.optString("team_id").ifBlank { currentClub?.teamId.orEmpty() },
            teamName = base.optString("team_name").ifBlank { currentClub?.teamName.orEmpty() },
            facts = facts,
            styles = styles,
            strengths = strengths,
            honors = honors,
            careers = careers,
            transfers = transfers,
            injuries = injuries,
            currentInjuries = currentInjuries,
            marketValues = marketValues
        )
    }

    /** 伤病条目解析：current 与 history 共用，补充错过比赛数与涉及球队 */
    internal fun parseInjuryItem(inj: org.json.JSONObject, isCurrent: Boolean): PlayerInjuryItem {
        val missed = inj.optInt("games_missed", 0)
        val teamNames = StringBuilder()
        val teams = inj.optJSONArray("teams")
        if (teams != null) {
            for (i in 0 until teams.length()) {
                val t = teams.optJSONObject(i) ?: continue
                val n = t.optString("name").trim()
                if (n.isNotBlank()) {
                    if (teamNames.isNotEmpty()) teamNames.append("/")
                    teamNames.append(n)
                }
            }
        }
        return PlayerInjuryItem(
            injury = inj.optString("injury").trim(),
            dateFrom = inj.optString("date_from"),
            dateUntil = inj.optString("date_until"),
            days = inj.optString("days"),
            isCurrent = isCurrent || inj.optBoolean("is_current", false),
            gamesMissed = if (missed > 0) missed.toString() else "",
            teams = teamNames.toString()
        )
    }

    /**
     * 球员逐场关键事件。
     *
     * 官方 lineup 接口的 events 自带 person_id（与球员主页同一 ID 体系），
     * 一次请求即可拿到该球员本场的 进球(G)/点球(PG)/助攻(AS)/黄牌(YC)/红牌(RC) 与分钟数。
     * 一支球队一个赛季有 30+ 场，按 6 场一批并发，避免瞬间打满连接。
     */
    suspend fun playerMatchEvents(
        personId: String,
        matchIds: List<String>
    ): Map<String, List<PlayerMatchEvent>> = coroutineScope {
        if (personId.isBlank() || matchIds.isEmpty()) return@coroutineScope emptyMap()
        val result = HashMap<String, List<PlayerMatchEvent>>()
        for (chunk in matchIds.distinct().take(60).chunked(6)) {
            chunk.map { mid ->
                async(Dispatchers.IO) {
                    val body = runCatching { get("https://api.dongqiudi.com/mobile/match/lineup/$mid") }.getOrNull()
                        ?: return@async mid to emptyList<PlayerMatchEvent>()
                    mid to parsePlayerMatchEvents(body, personId)
                }
            }.forEach { result += it.await() }
        }
        result
    }

    /**
     * 比赛列表概要：批量拉取每场比赛的关键事件（进球/点球/黄牌/红牌/助攻/乌龙）。
     * 数据源用 lineup 接口（每个球员 events 带明确 type），比 situation 的图片图标可靠。
     * 按 6 场一批并发，避免瞬间打满连接。
     */
    suspend fun matchesBriefEvents(matchIds: List<String>): Map<String, List<MatchBriefEvent>> = coroutineScope {
        if (matchIds.isEmpty()) return@coroutineScope emptyMap()
        val result = HashMap<String, List<MatchBriefEvent>>()
        for (chunk in matchIds.distinct().take(60).chunked(6)) {
            chunk.map { mid ->
                async(Dispatchers.IO) {
                    val body = runCatching { get("https://api.dongqiudi.com/mobile/match/lineup/$mid") }.getOrNull()
                        ?: return@async mid to emptyList<MatchBriefEvent>()
                    mid to parseMatchBriefEvents(body)
                }
            }.forEach { result += it.await() }
        }
        result
    }

    /**
     * 大名单成员的当前伤病：person/detail 是唯一带 injury_records 的接口，
     * 无球队级批量端点，故按 6 人一批并发拉取，避免瞬间打满连接。
     * 返回 Map<personId, 伤病文本>，只保留最新一条且未过期的伤病（排除「轮休」）。
     */
    suspend fun teamMemberInjuries(personIds: List<String>): Map<String, String> = coroutineScope {
        if (personIds.isEmpty()) return@coroutineScope emptyMap()
        val result = HashMap<String, String>()
        for (chunk in personIds.distinct().take(40).chunked(6)) {
            chunk.map { pid ->
                async(Dispatchers.IO) {
                    val body = runCatching {
                        get("https://sport-data.dongqiudi.com/soccer/biz/dqd/person/detail/$pid")
                    }.getOrNull() ?: return@async pid to ""
                    pid to parseCurrentInjury(body)
                }
            }.forEach { result += it.await() }
        }
        result
    }

    /**
     * 当前伤病文本：优先读 injury_records.current（官方 app 的「当前伤病」源，
     * 带 is_current=true，date_until 可能是「预计2027.01上旬」这类非标准日期，
     * 不能做字符串比较）；current 为空时再退回 history 按日期判定。
     */
    internal fun parseCurrentInjury(json: String): String {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return ""
        val records = root.optJSONObject("injury_records") ?: return ""
        fun format(o: org.json.JSONObject): String {
            val reason = o.optString("injury").trim()
            if (reason.isBlank() || reason.contains("轮休") || reason.contains("停赛")) return ""
            val from = o.optString("date_from").trim()
            val until = o.optString("date_until").trim()
            return if (from.isNotBlank() && from != until) "$reason $from-$until" else reason
        }
        // 1) current 数组：官方明确标注的当前伤病，最可靠
        val cur = records.optJSONArray("current")
        if (cur != null) {
            for (i in 0 until cur.length()) {
                val o = cur.optJSONObject(i) ?: continue
                if (!o.optBoolean("is_current", true)) continue
                val text = format(o)
                if (text.isNotBlank()) return text
            }
        }
        // 2) 兜底：history 中结束日期为空或晚于今天的记录
        val arr = records.optJSONArray("history") ?: return ""
        val today = SimpleDateFormat("yyyy.MM.dd", Locale.CHINA).format(Date())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val until = o.optString("date_until").trim()
            if (until.isNotBlank() && until < today) continue
            val text = format(o)
            if (text.isNotBlank()) return text
        }
        return ""
    }

    /** 教练/工作人员详情：person/detail 同一接口，同时含执教履历与球员时期履历 */
    suspend fun staffDetail(personId: String): StaffDetail = withContext(Dispatchers.IO) {
        val body = get("https://sport-data.dongqiudi.com/soccer/biz/dqd/person/detail/$personId")
        parseStaffDetail(personId, body)
    }

    internal fun parseStaffDetail(personId: String, json: String): StaffDetail {
        val root = JSONObject(json)
        val base = root.optJSONObject("base_info") ?: JSONObject()
        val name = base.optString("person_name").trim().ifBlank { "未知" }
        val enName = base.optString("person_en_name").trim()
        val avatar = normalizeUrl(base.optString("person_logo"))
        val staffType = base.optString("type").trim().ifBlank { base.optString("position").trim() }

        val facts = ArrayList<TeamFact>()
        val factArr = root.optJSONArray("base_info_v_1")
        if (factArr != null) {
            for (i in 0 until factArr.length()) {
                val f = factArr.optJSONObject(i) ?: continue
                val k = f.optString("type").trim()
                val v = f.optString("value").trim()
                if (k.isNotBlank() && v.isNotBlank()) facts.add(TeamFact(k, v))
            }
        }

        // 执教履历：career_info（含胜平负/胜率）
        val coachCareers = ArrayList<CoachCareerItem>()
        val cArr = root.optJSONArray("career_info")
        if (cArr != null) {
            for (i in 0 until cArr.length()) {
                val c = cArr.optJSONObject(i) ?: continue
                val tn = c.optString("team_name").trim()
                if (tn.isBlank()) continue
                coachCareers.add(
                    CoachCareerItem(
                        teamId = c.optString("team_id"),
                        teamName = tn,
                        teamLogo = normalizeUrl(c.optString("team_logo")),
                        startDate = c.optString("start_date"),
                        endDate = c.optString("end_date"),
                        role = c.optString("role").trim(),
                        win = c.optString("win"),
                        draw = c.optString("draw"),
                        loss = c.optString("loss"),
                        winRate = c.optString("win_rate")
                    )
                )
            }
        }

        // 球员时期履历：player_career_info
        val playerCareers = ArrayList<PlayerCareerItem>()
        val pcArr = root.optJSONArray("player_career_info")
        if (pcArr != null) {
            for (i in 0 until pcArr.length()) {
                val c = pcArr.optJSONObject(i) ?: continue
                val tn = c.optString("team_name").trim()
                if (tn.isBlank()) continue
                playerCareers.add(
                    PlayerCareerItem(
                        teamId = c.optString("team_id"),
                        teamName = tn,
                        teamLogo = normalizeUrl(c.optString("team_logo")),
                        startDate = c.optString("start_date"),
                        endDate = c.optString("end_date")
                    )
                )
            }
        }

        // 教练荣誉
        val trainerHonors = ArrayList<TeamHonor>()
        val hArr = root.optJSONArray("trainer_honor_info")
        if (hArr != null) {
            for (i in 0 until hArr.length()) {
                val h = hArr.optJSONObject(i) ?: continue
                val hn = h.optString("name").trim()
                if (hn.isBlank()) continue
                trainerHonors.add(TeamHonor(hn, h.optString("times", "1"), normalizeUrl(h.optString("logo"))))
            }
        }

        return StaffDetail(
            personId = personId,
            name = name,
            enName = enName,
            avatar = avatar,
            staffType = staffType,
            facts = facts,
            coachCareers = coachCareers,
            playerCareers = playerCareers,
            trainerHonors = trainerHonors
        )
    }

    internal fun parseMatchBriefEvents(json: String): List<MatchBriefEvent> {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return emptyList()
        val info = root.optJSONObject("info") ?: return emptyList()
        val keep = setOf("G", "PG", "PM", "RC", "AS", "OG")
        val out = ArrayList<MatchBriefEvent>()
        fun scan(section: String) {
            val arr = info.optJSONArray(section) ?: return
            for (i in 0 until arr.length()) {
                val row = arr.optJSONObject(i) ?: continue
                for (side in arrayOf("team_A", "team_B")) {
                    val p = row.optJSONObject(side) ?: continue
                    val person = p.optString("person").trim()
                    val events = p.optJSONArray("events") ?: continue
                    for (j in 0 until events.length()) {
                        val e = events.optJSONObject(j) ?: continue
                        val kind = e.optString("type").uppercase(Locale.ROOT)
                        if (kind !in keep) continue
                        val minute = e.optString("minute").trim()
                        out.add(MatchBriefEvent(minute, person, kind, side == "team_A"))
                    }
                }
            }
        }
        scan("lineup")
        scan("sub")
        // 时间正序：普通事件在前，120' 点球大战在后
        return out.sortedWith(compareBy({ it.minute.toIntOrNull() ?: 999 }, { it.kind }))
    }

    internal fun parsePlayerMatchEvents(json: String, personId: String): List<PlayerMatchEvent> {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return emptyList()
        val info = root.optJSONObject("info") ?: return emptyList()
        val keep = setOf("G", "PG", "AS", "YC", "RC", "PM", "OG")
        val out = ArrayList<PlayerMatchEvent>()
        fun scan(section: String) {
            val arr = info.optJSONArray(section) ?: return
            for (i in 0 until arr.length()) {
                val row = arr.optJSONObject(i) ?: continue
                for (side in arrayOf("team_A", "team_B")) {
                    val p = row.optJSONObject(side) ?: continue
                    // 阵容里 person_id 是数字，球员主页是字符串，统一按字符串对齐
                    if (p.optString("person_id") != personId) continue
                    val events = p.optJSONArray("events") ?: continue
                    for (j in 0 until events.length()) {
                        val e = events.optJSONObject(j) ?: continue
                        val kind = e.optString("type").uppercase(Locale.ROOT)
                        if (kind !in keep) continue
                        out.add(PlayerMatchEvent(e.optString("minute").trim(), kind))
                    }
                }
            }
        }
        scan("lineup")
        scan("sub")
        return out.sortedBy { it.minute.filter { ch -> ch.isDigit() }.toIntOrNull() ?: 999 }
    }

    /**
     * 球员逐场官方评分：person/matches 接口同时给出 rating（懂球帝编辑评分）与
     * dqd_rating（官方数据评分）。person_id 在接口里是去掉前缀的数字（50253041→253041），
     * 但直接用完整 ID 请求也能命中；scheme 里的 game/54493506 与赛程 Match.id 完全一致。
     * 接口共有 6 页、每页 100 场，一个赛季 30~60 场第 1 页足够覆盖。
     */
    suspend fun playerMatchRatings(personId: String): Map<String, PlayerMatchRating> = withContext(Dispatchers.IO) {
        if (personId.isBlank()) return@withContext emptyMap()
        val body = runCatching {
            get("https://sport-data.dongqiudi.com/soccer/biz/dqd/person/matches/$personId")
        }.getOrNull() ?: return@withContext emptyMap()
        parsePlayerMatchRatings(body)
    }

    internal fun parsePlayerMatchRatings(json: String): Map<String, PlayerMatchRating> {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return emptyMap()
        val arr = root.optJSONArray("matches") ?: return emptyMap()
        val out = HashMap<String, PlayerMatchRating>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val scheme = o.optString("scheme")
            // scheme = dongqiudi:///game/54493506 → 用完整比赛 ID 作为 key，与赛程对齐
            val mid = Regex("""game/(\d+)""").find(scheme)?.groupValues?.getOrNull(1)
                ?: continue
            // match_id 字段是去掉首位 5 的短 ID，仅作兜底（如 4493506 → 54493506）
            val fallback = o.optString("match_id").takeIf { it.isNotBlank() }?.let { "5$it" }
            val key = if (mid.isNotBlank()) mid else fallback ?: continue
            val rating = o.optString("rating").trim()
            val dqd = o.optString("dqd_rating").trim()
            if (rating.isBlank() && dqd.isBlank()) continue
            out[key] = PlayerMatchRating(
                rating = if (rating == "0" || rating == "0.0") "" else rating,
                dqdRating = if (dqd == "0" || dqd == "0.0") "" else dqd
            )
        }
        return out
    }

    /**
     * 12. 球队/球员关联新闻精准聚合（并发拉取官方频道多页并按名称及常见别名匹配，按真实发布时间由新到旧排序）。
     * 保留旧签名供其它调用点使用；首次加载默认翻 3 页，尽量召回历史相关资讯。
     */
    suspend fun relatedNews(
        keywords: List<String>,
        extraTabIds: List<Int> = listOf(1, 253, 3, 5, 4, 6),
        pagesPerTab: Int = 3
    ): List<News> = relatedNewsPage(keywords, RelatedNewsCursor(), extraTabIds, pagesPerTab).items.take(30)

    /**
     * 关联新闻分页：按每个频道的独立 nextUrl 游标继续往后翻，支持「加载更多」持续拉历史资讯。
     *
     * 稳定性处理：
     * - 每个频道独立记录游标，某频道请求失败不影响其它频道；
     * - 单个频道的每一页都做 2 次重试（官方接口偶发 502/超时）；
     * - 首次加载若命中条目过少，自动把该频道多翻几页，避免「没有最新就一片空白」。
     *
     * @param cursor 上一页返回的游标；传空游标表示从头开始
     * @param pagesPerTab 每个频道本批最多翻几页
     */
    suspend fun relatedNewsPage(
        keywords: List<String>,
        cursor: RelatedNewsCursor = RelatedNewsCursor(),
        extraTabIds: List<Int> = listOf(1, 253, 3, 5, 4, 6),
        pagesPerTab: Int = 3
    ): RelatedNewsPage = coroutineScope {
        val cleanKeys = keywords.map { it.trim() }.filter { it.length >= 2 }.distinct()
        if (cleanKeys.isEmpty()) return@coroutineScope RelatedNewsPage(emptyList(), cursor)

        val tabs = extraTabIds.distinct().take(6)
        val pairs = tabs.map { tid ->
            async(Dispatchers.IO) {
                // 该频道上次留下的下一页 URL；空游标时从频道首页开始
                var next: String? = if (cursor.tabCursors.isEmpty()) null else cursor.tabCursors[tid]
                val collected = ArrayList<News>()
                val seen = HashSet<String>()
                var exhausted = false
                for (ignored in 0 until pagesPerTab) {
                    if (exhausted) break
                    // 单页 2 次重试，抵消官方偶发超时；两次都用同一个 URL
                    val pageUrl = next
                    var page: NewsPage? = null
                    for (attempt in 0 until 2) {
                        if (page != null) break
                        page = runCatching { news(tid, pageUrl) }.getOrNull()
                    }
                    if (page == null) {
                        // 两次都失败：保留当前游标，下次「加载更多」可从这里重试
                        exhausted = true
                        break
                    }
                    for (item in page.items) {
                        val key = if (item.id > 0) item.id.toString() else item.title
                        if (seen.add(key)) collected.add(item)
                    }
                    next = page.nextUrl
                    if (next.isNullOrBlank()) exhausted = true
                }
                tid to (collected to next)
            }
        }.awaitAll()

        val items = pairs.flatMap { it.second.first }
            .distinctBy { if (it.id > 0) it.id.toString() else it.title }
            .filter { item ->
                cleanKeys.any { kw ->
                    item.title.contains(kw, ignoreCase = true) || item.subCategory.contains(kw, ignoreCase = true)
                }
            }
            .sortedByDescending { it.showTime }
        val nextCursor = RelatedNewsCursor(pairs.associate { it.first to it.second.second })
        RelatedNewsPage(items, nextCursor)
    }

    /**
     * 官方 App 同款「动态」接口 —— 按实体 ID 精准拉取球队/球员资讯，替代关键词碰运气。
     *
     * GET https://api.dongqiudi.com/v3/archive/app/channel/feeds?id={实体ID}&type=team|person&...
     * 返回 data.articles（结构与资讯流一致）+ data.next（下一页完整 URL）。
     * 实测拉菲尼亚 personId=50253041 返回 20 条精准资讯（含「拉菲尼亚30岁生日领跑西甲射手榜」等），
     * 而关键词匹配在 624 条资讯流里命中 0 条 —— 这是官方动态准确、我们之前不准的根本原因。
     *
     * @param entityId 球队 ID 或球员 personId（官方 5000xxxx / 502xxxxx 体系）
     * @param type "person" 或 "team"
     * @param nextUrl 传 data.next 续拉下一页；首屏传 null
     */
    suspend fun entityFeeds(
        entityId: String,
        type: String,
        nextUrl: String? = null
    ): RelatedNewsPage = withContext(Dispatchers.IO) {
        if (entityId.isBlank()) return@withContext RelatedNewsPage(emptyList(), RelatedNewsCursor(directMode = true))
        val url = nextUrl?.takeIf { it.startsWith("http") }
            ?: buildEntityFeedsUrl(entityId, type)
        val body = runCatching { get(url) }.getOrNull()
            ?: return@withContext RelatedNewsPage(emptyList(), RelatedNewsCursor(directMode = true))
        parseEntityFeeds(body)
    }

    private fun buildEntityFeedsUrl(entityId: String, type: String): String =
        "https://api.dongqiudi.com/v3/archive/app/channel/feeds?id=$entityId&type=$type" +
            "&version=444&platform=android&isDarkMode=0&android-channel=website&isTeenager=0&device_glb_type=1"

    internal fun parseEntityFeeds(json: String): RelatedNewsPage {
        val root = runCatching { JSONObject(json) }.getOrNull()
            ?: return RelatedNewsPage(emptyList(), RelatedNewsCursor(directMode = true))
        if (root.optInt("code", -1) != 0) return RelatedNewsPage(emptyList(), RelatedNewsCursor(directMode = true))
        val data = root.optJSONObject("data")
            ?: return RelatedNewsPage(emptyList(), RelatedNewsCursor(directMode = true))
        // data.articles 结构与资讯流一致，直接把 data 对象喂给 parseNewsPage 复用解析（它读取 articles 数组）
        val page = parseNewsPage(data.toString())
        val next = data.optString("next").takeIf { it.startsWith("http") }
        return RelatedNewsPage(
            page.items.sortedByDescending { it.showTime },
            RelatedNewsCursor(directNext = next, directMode = true)
        )
    }

    /**
     * 官方圈子（group）ID。
     *
     * 球队 / 球员详情接口不直接给圈子 ID，但官方全局搜索 `type=group` 会返回对应圈子：
     * - 巴塞罗那 → 17（巴塞罗那圈）
     * - 雅各布-墨菲 → 6493
     * 名称完全相等优先；其次取搜索排序第一项（简称「巴萨」「莱万」也命中正确圈子）。
     */
    suspend fun circleGroupId(name: String): String? = withContext(Dispatchers.IO) {
        if (name.isBlank()) return@withContext null
        val keyword = URLEncoder.encode(name.trim(), "UTF-8")
        val body = runCatching {
            get("https://api.dongqiudi.com/search?keywords=$keyword&type=group")
        }.getOrNull() ?: return@withContext null
        parseCircleGroupId(body, name.trim())
    }

    internal fun parseCircleGroupId(json: String, name: String): String? {
        val groups = runCatching {
            JSONObject(json).optJSONArray("groups")
        }.getOrNull() ?: return null
        val normalized = name.replace(Regex("\\s+"), "")
        var first: String? = null
        for (i in 0 until groups.length()) {
            val g = groups.optJSONObject(i) ?: continue
            val id = g.optString("id").ifBlank { g.optInt("id", 0).toString() }
            if (id.isBlank() || id == "0") continue
            if (first == null) first = id
            val title = g.optString("title").replace(Regex("\\s+"), "")
            if (title.equals(normalized, ignoreCase = true)) return id
        }
        return first
    }

    /**
     * 官方圈子帖子列表：GET /groups/topic/all/{groupId}?order=reply&page={page}
     * 返回的是用户发帖（用户名、时间、正文、回帖数），不是资讯流。
     */
    suspend fun circlePosts(groupId: String, page: Int = 1): CirclePostPage = withContext(Dispatchers.IO) {
        if (groupId.isBlank()) return@withContext CirclePostPage(emptyList(), false)
        val body = runCatching {
            get("https://api.dongqiudi.com/groups/topic/all/$groupId?order=reply&page=$page")
        }.getOrNull() ?: return@withContext CirclePostPage(emptyList(), false)
        parseCirclePosts(body)
    }

    internal fun parseCirclePosts(json: String): CirclePostPage {
        val root = runCatching { JSONObject(json) }.getOrNull()
            ?: return CirclePostPage(emptyList(), false)
        val outer = root.optJSONObject("data") ?: return CirclePostPage(emptyList(), false)
        // 圈子不存在时官方会返回 code 200 + data.code 40401 + data.data 空数组
        if (outer.optInt("code", 0) != 0) return CirclePostPage(emptyList(), false)
        val items = ArrayList<CirclePost>()
        val arr = outer.optJSONArray("data") ?: return CirclePostPage(emptyList(), false)
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optLong("id", 0L)
            if (id <= 0L) continue
            val author = o.optJSONObject("author")?.optString("username").orEmpty().ifBlank { "匿名球迷" }
            val avatar = o.optJSONObject("author")?.optString("avatar").orEmpty()
            val images = parseCircleImages(o.optJSONArray("attachments"))
            val replies = o.optString("total_replies").toIntOrNull()
                ?: o.optInt("total_replies", 0)
            val likes = o.optString("up").toIntOrNull() ?: o.optInt("up", 0)
            items.add(
                CirclePost(
                    id = id,
                    content = cleanCircleContent(o.optString("content").ifBlank { o.optString("title") }),
                    author = author,
                    avatar = avatar,
                    createdAt = parseCircleTime(o.optString("created_at")),
                    likes = likes,
                    replies = replies,
                    imageUrl = images.firstOrNull()?.displayUrl.orEmpty(),
                    images = images
                )
            )
        }
        val current = outer.optString("current_page").toIntOrNull() ?: outer.optInt("current_page", 1)
        val last = outer.optString("last_page").toIntOrNull() ?: outer.optInt("last_page", 1)
        return CirclePostPage(items, current < last)
    }

    /** 圈子正文里的 {{p1}} 是图片占位符，列表里不展示 */
    private fun cleanCircleContent(raw: String?): String =
        (raw ?: "").replace(Regex("\\{\\{p\\d+\\}\\}"), "")
            .replace(Regex("[ \\t]+"), " ")
            .trim()

    /** 官方 created_at 为北京时间字符串，设备时区即 +8 时直接解析 */
    private fun parseCircleTime(raw: String?): Long {
        if (raw.isNullOrBlank()) return 0L
        return runCatching {
            SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).parse(raw)?.time?.div(1000L) ?: 0L
        }.getOrDefault(0L)
    }

    private fun jsonText(o: JSONObject, key: String): String =
        if (o.isNull(key)) "" else o.optString(key).trim()

    /** 圈子附件：仅保留图片，thumb 用于列表缩略，large/url 用于全屏查看 */
    private fun parseCircleImages(arr: JSONArray?): List<CircleImage> {
        if (arr == null) return emptyList()
        val out = ArrayList<CircleImage>()
        for (i in 0 until arr.length()) {
            val a = arr.optJSONObject(i) ?: continue
            val mime = jsonText(a, "mime")
            if (mime.isNotBlank() && !mime.startsWith("image/")) continue
            val url = jsonText(a, "url")
            val thumb = jsonText(a, "thumb")
            val large = jsonText(a, "large")
            val display = thumb.ifBlank { url }.ifBlank { large }
            val full = large.ifBlank { url }.ifBlank { thumb }
            if (display.isBlank() && full.isBlank()) continue
            out.add(CircleImage(thumb = display, large = full))
        }
        return out
    }

    /** 圈子帖子详情：GET /topics/{topicId}?from=m */
    suspend fun circlePostDetail(topicId: String): CirclePostDetail? = withContext(Dispatchers.IO) {
        if (topicId.isBlank()) return@withContext null
        val body = runCatching { get("https://api.dongqiudi.com/topics/$topicId?from=m") }.getOrNull()
            ?: return@withContext null
        parseCirclePostDetail(body)
    }

    internal fun parseCirclePostDetail(json: String): CirclePostDetail? {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return null
        val id = jsonText(root, "id")
        if (id.isBlank() || id == "0") return null
        val author = root.optJSONObject("author") ?: JSONObject()
        return CirclePostDetail(
            id = id,
            content = cleanCircleContent(jsonText(root, "content").ifBlank { jsonText(root, "title") }),
            author = jsonText(author, "username").ifBlank { "匿名球迷" },
            avatar = jsonText(author, "avatar"),
            createdAt = parseCircleTime(jsonText(root, "created_at")),
            likes = jsonText(root, "up").toIntOrNull() ?: root.optInt("up", 0),
            replies = jsonText(root, "total_replies").toIntOrNull() ?: root.optInt("total_replies", 0),
            groupName = root.optJSONObject("group")?.let { jsonText(it, "title") }.orEmpty(),
            images = parseCircleImages(root.optJSONArray("attachments"))
        )
    }

    /** 主楼回帖：GET /v3/group/reply/getMainList */
    suspend fun circleReplies(topicId: String): CircleReplyPage = withContext(Dispatchers.IO) {
        if (topicId.isBlank()) return@withContext CircleReplyPage(emptyList(), 0)
        val body = runCatching {
            get("https://api.dongqiudi.com/v3/group/reply/getMainList?topic_id=$topicId&sort=default&size=50&from=m")
        }.getOrNull() ?: return@withContext CircleReplyPage(emptyList(), 0)
        parseCircleReplies(body)
    }

    /** 楼中楼回复：GET /v3/group/reply/getDetail?reply_id= */
    suspend fun circleSubReplies(replyId: String): CircleReplyPage = withContext(Dispatchers.IO) {
        if (replyId.isBlank()) return@withContext CircleReplyPage(emptyList(), 0)
        val body = runCatching {
            get("https://api.dongqiudi.com/v3/group/reply/getDetail?reply_id=$replyId&from=m")
        }.getOrNull() ?: return@withContext CircleReplyPage(emptyList(), 0)
        parseCircleReplies(body)
    }

    internal fun parseCircleReplies(json: String): CircleReplyPage {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return CircleReplyPage(emptyList(), 0)
        if (root.optInt("code", 0) != 0) return CircleReplyPage(emptyList(), 0)
        val data = root.optJSONObject("data") ?: return CircleReplyPage(emptyList(), 0)
        val users = HashMap<String, Pair<String, String>>()
        val userArr = data.optJSONArray("user_list")
        if (userArr != null) {
            for (i in 0 until userArr.length()) {
                val u = userArr.optJSONObject(i) ?: continue
                val uid = jsonText(u, "id")
                if (uid.isBlank()) continue
                users[uid] = jsonText(u, "username").ifBlank { "匿名球迷" } to jsonText(u, "avatar")
            }
        }
        val arr = data.optJSONArray("reply_list") ?: return CircleReplyPage(emptyList(), 0)
        val out = ArrayList<CircleReply>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = jsonText(o, "id")
            if (id.isBlank()) continue
            val uid = jsonText(o, "user_id")
            val user = users[uid]
            val replyId = jsonText(o, "reply_id")
            out.add(
                CircleReply(
                    id = id,
                    content = cleanCircleContent(jsonText(o, "content")),
                    author = user?.first ?: "匿名球迷",
                    avatar = user?.second.orEmpty(),
                    createdAt = parseCircleTime(jsonText(o, "created_at")),
                    likes = jsonText(o, "up").toIntOrNull() ?: o.optInt("up", 0),
                    replyCount = jsonText(o, "reply_total").toIntOrNull() ?: o.optInt("reply_total", 0),
                    isSubReply = replyId.isNotBlank() && replyId != "0"
                )
            )
        }
        val total = jsonText(data, "comment_total").toIntOrNull()
            ?: jsonText(data, "reply_total").toIntOrNull()
            ?: out.size
        return CircleReplyPage(out, total)
    }

    /**
     * 球队 / 球员主页「新闻」标签的数据源。
     *
     * 只按频道标题关键词召回会因「巴塞罗那 vs 巴萨」「皇家马德里 vs 皇马」这类简称差异漏掉大量资讯。
     * 这里把 teamKeywords 展开的别名并入频道聚合，统一按发布时间倒序。
     * 注：官方搜索接口的 news 数组对任何关键词都返回空，已移除该无效补充源，减少无谓请求。
     * @param name 官方全称（如 巴塞罗那）
     * @param fallback 调用方传入的显示名（可能本身就是简称，如 巴萨）
     */
    suspend fun relatedNewsForEntity(
        name: String,
        fallback: String = "",
        cursor: RelatedNewsCursor = RelatedNewsCursor()
    ): RelatedNewsPage = coroutineScope {
        val kws = (teamKeywords(name) + teamKeywords(fallback)).distinct()
        val page = runCatching { relatedNewsPage(kws, cursor) }.getOrNull()
        val merged = page?.items.orEmpty()
            .distinctBy { if (it.id > 0) it.id.toString() else it.title }
            .sortedByDescending { it.showTime }
        RelatedNewsPage(merged, page?.cursor ?: cursor)
    }

    /**
     * 球员主页「新闻」数据源 —— 解决「拉菲尼亚等球员直接按名字召回恒为空」的问题。
     *
     * 官方没有按 personId 拉资讯的接口，资讯流的标题/描述也很少写球员全名（实测 624 条里拉菲尼亚 0 命中），
     * 因此改用「球员名 + 所属球队别名」一起召回：球员新闻必然涉及所属球队，至少能保证有稳定内容；
     * 排序上把直接命中球员名的排在最前，其余球队资讯按时间倒序填充，兼顾相关性与数量稳定。
     *
     * @param playerName 球员名（如 拉菲尼亚）
     * @param fallback 显示名兜底
     * @param teamName 所属球队（如 巴塞罗那），用于别名展开保底召回
     */
    suspend fun relatedNewsForPlayer(
        playerName: String,
        fallback: String = "",
        teamName: String = "",
        cursor: RelatedNewsCursor = RelatedNewsCursor()
    ): RelatedNewsPage = coroutineScope {
        val personKeys = (teamKeywords(playerName) + teamKeywords(fallback))
            .distinct().filter { it.length >= 2 }
        val teamKeys = teamKeywords(teamName).distinct().filter { it.length >= 2 }
        // 球员名 + 球队别名一起召回；去重后按「球员名精确命中优先、其次时间倒序」排列
        val allKeys = (personKeys + teamKeys).distinct()
        if (allKeys.isEmpty()) return@coroutineScope RelatedNewsPage(emptyList(), cursor)
        val page = runCatching { relatedNewsPage(allKeys, cursor) }.getOrNull()
        val personSet = personKeys.toSet()
        val merged = page?.items.orEmpty()
            .distinctBy { if (it.id > 0) it.id.toString() else it.title }
            .sortedWith(
                compareByDescending<News> { n ->
                    personSet.any { kw -> n.title.contains(kw, ignoreCase = true) }
                }.thenByDescending { it.showTime }
            )
        RelatedNewsPage(merged, page?.cursor ?: cursor)
    }

    /**
     * 队名 → 资讯检索关键词。
     * 官方正文普遍使用简称（「巴塞罗那」写成「巴萨」，「皇家马德里」写成「皇马」），
     * 只按全名匹配会大面积漏召回，因此补充常见别名。
     */
    private val TEAM_ALIASES: Map<String, List<String>> = mapOf(
        "巴塞罗那" to listOf("巴萨"),
        "皇家马德里" to listOf("皇马"),
        "马德里竞技" to listOf("马竞"),
        "曼彻斯特城" to listOf("曼城"),
        "曼彻斯特联" to listOf("曼联"),
        "托特纳姆热刺" to listOf("热刺"),
        "纽卡斯尔联" to listOf("纽卡", "纽卡斯尔"),
        "西汉姆联" to listOf("西汉姆"),
        "拜仁慕尼黑" to listOf("拜仁"),
        "多特蒙德" to listOf("多特"),
        "勒沃库森" to listOf("药厂"),
        "莱比锡红牛" to listOf("莱比锡"),
        "门兴格拉德巴赫" to listOf("门兴"),
        "尤文图斯" to listOf("尤文"),
        "国际米兰" to listOf("国米"),
        "AC米兰" to listOf("米兰"),
        "巴黎圣日耳曼" to listOf("巴黎", "大巴黎"),
        "阿森纳" to listOf("枪手"),
        "利物浦" to listOf("红军"),
        "中国" to listOf("国足", "中国队"),
        "上海申花" to listOf("申花"),
        "北京国安" to listOf("国安"),
        "山东泰山" to listOf("泰山"),
        "上海海港" to listOf("海港"),
        "成都蓉城" to listOf("蓉城"),
        "阿斯顿维拉" to listOf("维拉"),
        "皇家社会" to listOf("皇社"),
        "毕尔巴鄂竞技" to listOf("毕尔巴鄂"),
        "那不勒斯" to listOf("拿坡里")
    )

    /** 别名双向索引：全名和简称都能查到同一组关键词（默认主队里存的可能就是「曼城」这种简称） */
    private val TEAM_ALIAS_INDEX: Map<String, List<String>> = run {
        val idx = HashMap<String, List<String>>()
        for ((full, aliases) in TEAM_ALIASES) {
            val group = (listOf(full) + aliases).distinct()
            for (name in group) {
                idx[name] = group.filter { it != name }
            }
        }
        idx
    }

    /** 生成某支球队的资讯检索关键词集合（名称本身 + 别名 + 去后缀短名） */
    fun teamKeywords(name: String): List<String> {
        val n = cleanText(name)
        if (n.isBlank()) return emptyList()
        val out = LinkedHashSet<String>()
        out.add(n)
        TEAM_ALIAS_INDEX[n]?.let { out.addAll(it) }
        val short = n.replace("足球俱乐部", "").replace("俱乐部", "").removeSuffix("队").trim()
        if (short.length >= 2 && short != n) out.add(short)
        return out.filter { it.length >= 2 }.distinct()
    }

    /**
     * 官方球队全赛季赛程（关注页「近期赛程」数据源）。
     * data/tab/new 只返回 2~3 天的赛程，主队往往一场都匹配不到，必须走球队维度接口。
     */
    suspend fun teamSchedule(teamId: String): List<Match> = withContext(Dispatchers.IO) {
        if (teamId.isBlank()) return@withContext emptyList()
        val body = runCatching {
            get("https://sport-data.dongqiudi.com/soccer/biz/dqd/team/schedule/$teamId?app=dqd&version=0")
        }.getOrNull() ?: return@withContext emptyList()
        parseTeamSchedule(body)
    }

    internal fun parseTeamSchedule(json: String): List<Match> {
        val out = ArrayList<Match>()
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return out
        val arr = root.optJSONArray("data") ?: root.optJSONArray("list") ?: return out
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            parseMatchObject(o, o.optString("competition_name").ifBlank { "赛事" })?.let { out.add(it) }
        }
        return out.distinctBy { it.id }
    }

    /**
     * 用官方 sport-data 接口批量刷新球队队徽（旧 sd.qunliao.info 路径大量失效）。
     * 返回 teamId -> 有效 logo URL，仅供存在的球队更新。
     */
    suspend fun refreshTeamLogos(teamIds: List<String>): Map<String, String> = withContext(Dispatchers.IO) {
        if (teamIds.isEmpty()) return@withContext emptyMap()
        val out = HashMap<String, String>()
        for (id in teamIds.distinct().take(20)) {
            if (id.isBlank()) continue
            val body = runCatching { get("https://sport-data.dongqiudi.com/soccer/biz/dqd/team/detail/$id") }.getOrNull()
                ?: continue
            val logo = runCatching {
                JSONObject(body).optJSONObject("base_info")?.optString("team_logo").orEmpty()
            }.getOrDefault("")
            val normalized = normalizeUrl(logo)
            if (!normalized.isNullOrBlank()) out[id] = normalized
        }
        out
    }

    /** 13. 全局官方搜索（替代报错 567 的 PC 网页搜索） */
    suspend fun search(keyword: String): SearchResult = withContext(Dispatchers.IO) {
        val q = keyword.trim()
        if (q.isBlank()) return@withContext SearchResult(emptyList(), emptyList(), emptyList())
        val enc = URLEncoder.encode(q, "UTF-8")
        val body = get("https://api.dongqiudi.com/search?keywords=$enc&type=all&page=1")
        parseSearchResult(body)
    }

    internal fun parseSearchResult(json: String): SearchResult {
        val root = runCatching { JSONObject(json) }.getOrNull()
            ?: return SearchResult(emptyList(), emptyList(), emptyList())

        val teams = ArrayList<SearchTeam>()
        val tArr = root.optJSONArray("teams")
        if (tArr != null) {
            for (i in 0 until tArr.length()) {
                val o = tArr.optJSONObject(i) ?: continue
                val name = cleanText(o.optString("team_name"))
                if (name.isBlank()) continue
                teams.add(
                    SearchTeam(
                        teamId = o.optString("team_id"),
                        name = name,
                        enName = cleanText(o.optString("team_en_name")),
                        logo = normalizeUrl(o.optString("team_img"))
                    )
                )
            }
        }

        val players = ArrayList<SearchPlayer>()
        val pArr = root.optJSONArray("players")
        if (pArr != null) {
            for (i in 0 until pArr.length()) {
                val o = pArr.optJSONObject(i) ?: continue
                val name = cleanText(o.optString("person_name").ifBlank { o.optString("name") })
                if (name.isBlank()) continue
                players.add(
                    SearchPlayer(
                        playerId = o.optString("person_id"),
                        name = name,
                        teamName = cleanText(o.optString("team_name")),
                        logo = normalizeUrl(o.optString("person_img").ifBlank { o.optString("person_logo") })
                    )
                )
            }
        }

        val news = ArrayList<News>()
        val nArr = root.optJSONArray("news")
        if (nArr != null) {
            for (i in 0 until nArr.length()) {
                val o = nArr.optJSONObject(i) ?: continue
                val title = o.optString("title").replace(Regex("<[^>]+>"), "").trim()
                if (title.isBlank()) continue
                news.add(
                    News(
                        id = o.optLong("id", 0L),
                        title = title,
                        thumb = normalizeUrl(o.optString("thumb")),
                        category = newsCategoryOf(o),
                        subCategory = "",
                        comments = o.optInt("comments_total", 0),
                        showTime = o.optLong("show_time", 0L),
                        isVideo = o.optBoolean("is_video"),
                        isTop = false,
                        author = o.optString("writer"),
                        url = o.optString("url")
                    )
                )
            }
        }
        return SearchResult(teams, players, news)
    }

    private fun extractJsonArray(s: String, startIdx: Int): String? {
        if (startIdx >= s.length || s[startIdx] != '[') return null
        var depth = 0
        var inStr = false
        var esc = false
        for (i in startIdx until s.length) {
            val c = s[i]
            if (esc) { esc = false; continue }
            if (c == '\\') { esc = true; continue }
            if (c == '"') { inStr = !inStr; continue }
            if (!inStr) {
                if (c == '[') depth++
                else if (c == ']') {
                    depth--
                    if (depth == 0) return s.substring(startIdx, i + 1)
                }
            }
        }
        return null
    }

    private fun normalizeUrl(raw: String?): String? {
        val u = raw?.trim().orEmpty()
        if (u.isBlank()) return null
        return when {
            u.startsWith("//") -> "https:$u"
            u.startsWith("http://") -> "https://${u.removePrefix("http://")}"
            else -> u
        }
    }
}

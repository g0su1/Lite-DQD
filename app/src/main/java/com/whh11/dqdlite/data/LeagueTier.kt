package com.whh11.dqdlite.data

/**
 * 赛事分级：用于比赛页「不看低级别和冷门比赛」筛选。
 * 官方赛事名没有统一的级别字段，只能按名称归并——主流赛事用白名单，其余按关键词降级。
 */
object LeagueTier {

    /** 0 = 主流（五大联赛 / 欧战 / 中超 / 亚冠 / 国家队大赛） */
    private val MAJOR_KEYS = listOf(
        "英超", "西甲", "意甲", "德甲", "法甲",
        "欧冠", "欧洲冠军", "欧联", "欧罗巴", "欧协", "欧洲协会",
        "中超", "亚冠", "亚足联冠军",
        "世界杯", "欧洲杯", "亚洲杯", "世预", "欧国联", "美洲杯", "非洲杯", "亚运会", "奥运"
    )

    /** 1 = 次级与常见联赛（二三线联赛、次级联赛、日韩美职等） */
    private val SECONDARY_KEYS = listOf(
        "英冠", "英甲", "德乙", "意乙", "西乙", "法乙",
        "荷甲", "葡超", "苏超", "土超", "比甲", "瑞士超", "奥甲", "丹超", "挪超", "瑞超", "俄超", "乌超", "希超",
        "美职", "巴甲", "阿甲", "墨超", "智甲", "哥甲", "秘甲",
        "日职", "J1", "J2", "K联赛", "K1", "K2", "澳超", "沙特", "卡塔尔", "阿联酋", "伊朗",
        "中甲", "中乙", "足协杯", "超级杯", "联赛杯", "国王杯", "德国杯", "意大利杯", "法国杯", "足总杯",
        "世俱杯", "欧青", "土伦杯"
    )

    /** 明显低级别/冷门/非竞技类关键词（命中即归为冷门） */
    private val COLD_KEYS = listOf(
        "友谊", "热身", "U17", "U18", "U19", "U20", "U21", "U23", "青年", "预备", "女足", "女子", "女超", "女甲",
        "地区", "业余", "丙级", "丁级", "第三级", "第四级", "reserve", "youth"
    )

    fun tierOf(name: String): Int {
        val n = name.trim()
        if (n.isBlank()) return 0
        if (COLD_KEYS.any { n.contains(it, ignoreCase = true) }) return 2
        if (MAJOR_KEYS.any { n.contains(it, ignoreCase = true) }) return 0
        if (SECONDARY_KEYS.any { n.contains(it, ignoreCase = true) }) return 1
        // 各国杯赛/锦标赛/资格赛不属低级别，保留在「次级」
        if (n.contains("杯") || n.contains("锦标赛") || n.contains("资格")) return 1
        return 2
    }

    fun isMajor(name: String): Boolean = tierOf(name) == 0

    /**
     * 首页「赛事预告」口径：五大联赛 + 欧战 + 国家队赛事。
     * 比 [isMajor] 更窄——刻意不含中超/亚冠/日职等本土与洲内联赛，
     * 也不含女足/青年/预备队等挂在大赛名下的次级赛事。
     */
    private val FOCUS_KEYS = listOf(
        "英超", "西甲", "意甲", "德甲", "法甲",
        "欧冠", "欧洲冠军", "欧联", "欧罗巴", "欧协", "欧洲协会", "欧洲超级杯", "欧超杯",
        "世界杯", "世预", "欧洲杯", "欧国联", "亚洲杯", "亚运会", "奥运",
        "美洲杯", "非洲杯", "联合会杯", "欧美杯", "金杯赛"
    )

    fun isFocus(name: String): Boolean {
        val n = name.trim()
        if (n.isBlank()) return false
        // 先排除女足/青年/友谊等挂名赛事，避免「奥运女足」这类命中大赛关键词
        if (COLD_KEYS.any { n.contains(it, ignoreCase = true) }) return false
        return FOCUS_KEYS.any { n.contains(it, ignoreCase = true) }
    }

    fun label(tier: Int): String = when (tier) {
        0 -> "主流"
        1 -> "次级"
        else -> "冷门"
    }
}

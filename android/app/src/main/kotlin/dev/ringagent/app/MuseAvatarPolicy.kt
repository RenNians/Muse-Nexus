// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app

import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Meta Muse 官方 `/api/gadget/identity` 接口定义的全部行为状态动画种类。
 *
 * 与官方 `avatar_clip_refs.c` 保持一一对应，外部设备可按云端实际生成情况增量同步。
 */
enum class MuseAvatarClipKind(val wireKey: String, val displayLabel: String) {
    IDLE("idle", "待机"),
    WAKING("waking", "唤醒"),
    WORKING("working", "工作中"),
    MAKING_SOMETHING("making_something", "创作中"),
    WAITING_FOR_SUBAGENTS("waiting_for_subagents", "协作中"),
    MILESTONE_LEVEL_UP("milestone_level_up", "里程碑");

    companion object {
        fun fromWireKey(raw: String?): MuseAvatarClipKind? =
            entries.firstOrNull { it.wireKey.equals(raw?.trim(), ignoreCase = true) }
    }
}

/** 官方形象底色变体：浅色主题优先 `LIGHT`，暗黑主题优先 `DARK`。 */
enum class MuseAvatarTone(val wireKey: String) {
    LIGHT("light"),
    DARK("dark");

    fun opposite(): MuseAvatarTone = if (this == LIGHT) DARK else LIGHT

    companion object {
        fun forDarkTheme(isDark: Boolean): MuseAvatarTone = if (isDark) DARK else LIGHT
    }
}

/** 解析后的云端官方形象元数据（纯值对象，不依赖 Android 框架）。 */
data class ParsedAvatarIdentity(
    val revision: String,
    val stillUrls: Map<MuseAvatarTone, String>,
    val clipUrls: Map<MuseAvatarClipKind, Map<MuseAvatarTone, String>>,
) {
    val totalClipVariantCount: Int
        get() = clipUrls.count { it.value.isNotEmpty() }
}

/** 归一化肖像裁切区域（相对整张素材宽高 0f..1f），供静态图与动态视频 `TextureView` 共用。 */
data class NormalizedPortraitCrop(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
) {
    /** 校验裁切框是否合法有效，避免异常值导致除以零或越界。 */
    val isValid: Boolean
        get() = left in 0f..0.95f &&
            top in 0f..0.95f &&
            width in 0.12f..1f &&
            height in 0.12f..1f &&
            left + width <= 1.001f &&
            top + height <= 1.001f
}

/** 像素级肖像裁切矩形（纯几何输出，便于单元测试断言）。 */
data class PortraitCropRect(
    val left: Int,
    val top: Int,
    val width: Int,
    val height: Int,
)

/**
 * 云端 Muse 实时行为活动快照（合并 `agent.status` / `task.status` 与本机回合追踪）。
 * 用于驱动顶部动态形象在待机、工作、创作、等待子代理等动画之间自动切换。
 */
data class MuseAvatarLiveActivity(
    val activityCode: String? = null,
    val activityText: String? = null,
    val isBusy: Boolean = false,
    val isWaking: Boolean = false,
    val updatedAtMs: Long = 0L,
)

/**
 * 官方 Muse 形象协议解析、状态驱动动画选择与自适应肖像构图策略（纯 Kotlin，可完整 JVM 单测）。
 */
object MuseAvatarPolicy {

    const val IDENTITY_PATH = "/api/gadget/identity"
    const val AVATAR_URL_PREFIX = "/api/gadget/identity/avatar?"
    private const val MAX_URL_LENGTH = 1023
    private const val MAX_RENDITION_EDGE = 2048

    /** 校验云端返回的头像资源路径是否严格落在官方安全前缀下，拒绝外链或非法字符。 */
    fun isValidAvatarUrl(raw: String?): Boolean {
        if (raw == null) return false
        if (!raw.startsWith(AVATAR_URL_PREFIX)) return false
        if (raw.length !in (AVATAR_URL_PREFIX.length + 1)..MAX_URL_LENGTH) return false
        return raw.all { ch -> ch in '!'..'~' && ch != '#' && ch != '\\' && ch != '"' }
    }

    /**
     * 解析 `/api/gadget/identity` 响应 JSON，抽取静态图（浅/深）与全部 6 种动态视频变体 URL。
     * 若服务端列出 `still_renditions` 支持 webp，则自动为静态图追加最匹配清晰度的 `&size=N&format=webp`。
     */
    fun parseIdentityManifest(
        jsonText: String,
        targetStillEdge: Int = 512,
    ): ParsedAvatarIdentity? {
        val root = runCatching { JSONObject(jsonText) }.getOrNull() ?: return null
        if (root.opt("ok") != true) return null
        val result = root.optJSONObject("result") ?: return null
        val avatar = result.optJSONObject("avatar") ?: return null

        val revision = if (!result.has("updated_ms") || result.isNull("updated_ms")) {
            ""
        } else {
            val num = (result.opt("updated_ms") as? Number)?.toDouble() ?: return null
            if (!num.isFinite() || num < 0.0 || num >= 9_007_199_254_740_992.0 || num != num.toLong().toDouble()) {
                return null
            }
            num.toLong().toString()
        }

        val renditionEdge = pickStillRenditionSize(avatar.optJSONObject("still_renditions"), targetStillEdge)
        val stillUrls = linkedMapOf<MuseAvatarTone, String>()
        val imageObj = avatar.optJSONObject("image")
        if (imageObj != null) {
            for (tone in MuseAvatarTone.entries) {
                val baseUrl = (imageObj.opt(tone.wireKey) as? String)?.takeIf(::isValidAvatarUrl) ?: continue
                val finalUrl = if (renditionEdge != null) {
                    val candidate = "$baseUrl&size=$renditionEdge&format=webp"
                    if (isValidAvatarUrl(candidate)) candidate else baseUrl
                } else {
                    baseUrl
                }
                stillUrls[tone] = finalUrl
            }
        }

        val clipUrls = linkedMapOf<MuseAvatarClipKind, Map<MuseAvatarTone, String>>()
        val variantsObj = avatar.optJSONObject("video_variants")
        if (variantsObj != null) {
            for (kind in MuseAvatarClipKind.entries) {
                val kindObj = variantsObj.optJSONObject(kind.wireKey) ?: continue
                val toneMap = linkedMapOf<MuseAvatarTone, String>()
                for (tone in MuseAvatarTone.entries) {
                    val url = (kindObj.opt(tone.wireKey) as? String)?.takeIf(::isValidAvatarUrl) ?: continue
                    toneMap[tone] = url
                }
                if (toneMap.isNotEmpty()) {
                    clipUrls[kind] = toneMap
                }
            }
        }

        return ParsedAvatarIdentity(
            revision = revision,
            stillUrls = stillUrls,
            clipUrls = clipUrls,
        )
    }

    /** 选取大于等于 [targetEdge] 的最小 webp 尺寸，否则回退至可用最大尺寸。 */
    internal fun pickStillRenditionSize(renditions: JSONObject?, targetEdge: Int): Int? {
        if (renditions == null || targetEdge <= 0) return null
        val formats = renditions.optJSONArray("formats") ?: return null
        val hasWebp = (0 until formats.length()).any {
            (formats.opt(it) as? String)?.equals("webp", ignoreCase = true) == true
        }
        if (!hasWebp) return null
        val sizes = renditions.optJSONArray("sizes") ?: return null
        val usable = (0 until sizes.length()).mapNotNull { idx ->
            val n = (sizes.opt(idx) as? Number)?.toDouble() ?: return@mapNotNull null
            n.toInt().takeIf { it in 1..MAX_RENDITION_EDGE && it.toDouble() == n }
        }
        return usable.filter { it >= targetEdge }.minOrNull() ?: usable.maxOrNull()
    }

    /**
     * 根据 Muse 实时推送的活动码与活动文案，决定当前应该播放哪一类行为动画。
     * 即使某项精细动作未配置，后续选择函数也会按行为家族平滑降级。
     */
    fun resolveDesiredClipKind(
        activityCode: String?,
        activityText: String?,
        isTurnActive: Boolean,
        isWaking: Boolean = false,
    ): MuseAvatarClipKind {
        if (isWaking) return MuseAvatarClipKind.WAKING

        val code = activityCode?.trim()?.lowercase().orEmpty()
        val text = activityText?.trim()?.lowercase().orEmpty()

        if (code in setOf("milestone_level_up", "level_up", "milestone", "celebrating")) {
            return MuseAvatarClipKind.MILESTONE_LEVEL_UP
        }
        if (code in setOf("waiting_for_subagents", "subagents", "delegating") ||
            text.contains("subagent") || text.contains("子代理")
        ) {
            return MuseAvatarClipKind.WAITING_FOR_SUBAGENTS
        }
        if (code in setOf("making_something", "generating", "creating", "building", "coding", "writing") ||
            text.contains("making") || text.contains("creating") || text.contains("创作") || text.contains("生成")
        ) {
            return MuseAvatarClipKind.MAKING_SOMETHING
        }
        if (code in setOf("waking", "wake", "booting")) {
            return MuseAvatarClipKind.WAKING
        }
        if (code in setOf("idle", "online", "completed", "failed", "errored", "cancelled", "canceled")) {
            return if (isTurnActive) MuseAvatarClipKind.WORKING else MuseAvatarClipKind.IDLE
        }
        if (code.isNotEmpty() || isTurnActive) {
            return MuseAvatarClipKind.WORKING
        }
        return MuseAvatarClipKind.IDLE
    }

    /** 给出某类目标动画在云端未生成对应视频时的行为家族降级顺序。 */
    fun fallbackClipOrder(desired: MuseAvatarClipKind): List<MuseAvatarClipKind> = when (desired) {
        MuseAvatarClipKind.IDLE -> listOf(
            MuseAvatarClipKind.IDLE,
            MuseAvatarClipKind.WORKING,
        )
        MuseAvatarClipKind.WAKING -> listOf(
            MuseAvatarClipKind.WAKING,
            MuseAvatarClipKind.IDLE,
            MuseAvatarClipKind.WORKING,
        )
        MuseAvatarClipKind.WORKING -> listOf(
            MuseAvatarClipKind.WORKING,
            MuseAvatarClipKind.MAKING_SOMETHING,
            MuseAvatarClipKind.IDLE,
        )
        MuseAvatarClipKind.MAKING_SOMETHING -> listOf(
            MuseAvatarClipKind.MAKING_SOMETHING,
            MuseAvatarClipKind.WORKING,
            MuseAvatarClipKind.IDLE,
        )
        MuseAvatarClipKind.WAITING_FOR_SUBAGENTS -> listOf(
            MuseAvatarClipKind.WAITING_FOR_SUBAGENTS,
            MuseAvatarClipKind.WORKING,
            MuseAvatarClipKind.IDLE,
        )
        MuseAvatarClipKind.MILESTONE_LEVEL_UP -> listOf(
            MuseAvatarClipKind.MILESTONE_LEVEL_UP,
            MuseAvatarClipKind.IDLE,
            MuseAvatarClipKind.WORKING,
        )
    }

    /** 从本机已同步的动画映射表中选出最佳 MP4 路径（优先匹配目标行为与当前深浅主题）。 */
    fun selectBestClipPath(
        clipsByKind: Map<MuseAvatarClipKind, Map<MuseAvatarTone, String>>,
        desired: MuseAvatarClipKind,
        preferDark: Boolean,
        fileExists: (String) -> Boolean = { true },
    ): String? {
        val preferredTone = MuseAvatarTone.forDarkTheme(preferDark)
        val toneOrder = listOf(preferredTone, preferredTone.opposite())
        for (kind in fallbackClipOrder(desired)) {
            val byTone = clipsByKind[kind] ?: continue
            for (tone in toneOrder) {
                val path = byTone[tone]
                if (!path.isNullOrBlank() && fileExists(path)) {
                    return path
                }
            }
        }
        return null
    }

    /** 从本机已同步的静态图映射表中选出最佳图片路径（优先匹配当前深浅主题，缺失时回退另一套）。 */
    fun selectBestStillPath(
        stillByTone: Map<MuseAvatarTone, String>,
        preferDark: Boolean,
        fileExists: (String) -> Boolean = { true },
    ): String? {
        val preferredTone = MuseAvatarTone.forDarkTheme(preferDark)
        val primary = stillByTone[preferredTone]
        if (!primary.isNullOrBlank() && fileExists(primary)) return primary
        val fallback = stillByTone[preferredTone.opposite()]
        if (!fallback.isNullOrBlank() && fileExists(fallback)) return fallback
        return null
    }

    /**
     * 自适应肖像构图裁切算法（通用所有开源用户的自定义全身/半身/宠物形象，零硬编码坐标）。
     *
     * 设计原则：
     * - 当检测到主体为站立全身立绘（高宽比 >= 1.28 且高度占画布 >= 52%）时，
     *   自动聚焦上半身头肩胸区域（取主体顶部微留白起的正方形区域），使圆形头像与官方端一样清晰大气；
     * - 当主体本身已是半身特写、Q 版大头或填满画布的构图时，温和居中保留主体完整轮廓，不裁掉五官。
     */
    fun computePortraitCrop(
        imageWidth: Int,
        imageHeight: Int,
        subjectLeft: Int,
        subjectTop: Int,
        subjectRight: Int,
        subjectBottom: Int,
    ): PortraitCropRect {
        if (imageWidth <= 0 || imageHeight <= 0) {
            return PortraitCropRect(0, 0, 0, 0)
        }
        val minEdge = min(imageWidth, imageHeight)
        val cleanLeft = subjectLeft.coerceIn(0, imageWidth - 1)
        val cleanRight = subjectRight.coerceIn(cleanLeft + 1, imageWidth)
        val cleanTop = subjectTop.coerceIn(0, imageHeight - 1)
        val cleanBottom = subjectBottom.coerceIn(cleanTop + 1, imageHeight)

        val subjectWidth = cleanRight - cleanLeft
        val subjectHeight = cleanBottom - cleanTop
        val heightRatio = subjectHeight.toFloat() / imageHeight.toFloat()
        val aspect = subjectHeight.toFloat() / max(1, subjectWidth).toFloat()

        // 识别全身/竖长立绘：聚焦完整上半身（头、肩、胸与手持道具/上衣）正方形区域
        val isFullBodyStanding = aspect >= 1.28f && heightRatio >= 0.52f
        val cropSide = if (isFullBodyStanding) {
            val desired = max(subjectHeight * 0.62f, subjectWidth * 1.28f)
            desired.roundToInt().coerceIn((minEdge * 0.48f).roundToInt(), minEdge)
        } else {
            val subjectSpan = max(subjectWidth, subjectHeight)
            val padded = (subjectSpan * 1.12f).roundToInt()
            if (padded < (minEdge * 0.88f).roundToInt()) {
                padded.coerceIn((minEdge * 0.45f).roundToInt(), minEdge)
            } else {
                minEdge
            }
        }

        val centerX = (cleanLeft + cleanRight) / 2f
        val left = (centerX - cropSide / 2f).roundToInt().coerceIn(0, imageWidth - cropSide)
        val top = if (isFullBodyStanding) {
            val headMargin = (cropSide * 0.04f).roundToInt()
            (cleanTop - headMargin).coerceIn(0, imageHeight - cropSide)
        } else {
            val centerY = (cleanTop + cleanBottom) / 2f
            (centerY - cropSide / 2f).roundToInt().coerceIn(0, imageHeight - cropSide)
        }
        return PortraitCropRect(left = left, top = top, width = cropSide, height = cropSide)
    }

    /** 将像素级肖像裁切区域转为归一化 `[0..1]` 坐标，便于复用到任意分辨率的同源动态视频。 */
    fun toNormalizedCrop(imageWidth: Int, imageHeight: Int, rect: PortraitCropRect): NormalizedPortraitCrop {
        if (imageWidth <= 0 || imageHeight <= 0 || rect.width <= 0 || rect.height <= 0) {
            return NormalizedPortraitCrop(0f, 0f, 1f, 1f)
        }
        return NormalizedPortraitCrop(
            left = (rect.left.toFloat() / imageWidth).coerceIn(0f, 0.9f),
            top = (rect.top.toFloat() / imageHeight).coerceIn(0f, 0.9f),
            width = (rect.width.toFloat() / imageWidth).coerceIn(0.15f, 1f),
            height = (rect.height.toFloat() / imageHeight).coerceIn(0.15f, 1f),
        )
    }

    /**
     * 基于自动推导的基础肖像框叠加用户自定义画面缩放倍率（0.60f..1.80f）：
     * - `1.0f`：保持默认完整上半身构图；
     * - `< 1.0f`：拉远视角，最多展露整张全身画面；
     * - `> 1.0f`：推进放大，聚焦头肩近景特写，并锁定顶部锚点避免切掉头顶。
     */
    fun applyUserZoom(
        baseCrop: NormalizedPortraitCrop?,
        zoomMultiplier: Float,
    ): NormalizedPortraitCrop {
        val base = baseCrop?.takeIf { it.isValid } ?: NormalizedPortraitCrop(0f, 0f, 1f, 1f)
        val zoom = zoomMultiplier.coerceIn(0.60f, 1.80f)
        val newSide = (base.width / zoom).coerceIn(0.28f, 1f)
        val centerX = base.left + base.width / 2f
        val newLeft = (centerX - newSide / 2f).coerceIn(0f, 1f - newSide)
        // 顶部留白锚点轻微随比例平滑过渡，拉远或拉近都优先保住头部构图
        val topAnchorY = base.top + base.height * 0.24f
        val newTop = (topAnchorY - newSide * 0.24f).coerceIn(0f, 1f - newSide)
        return NormalizedPortraitCrop(
            left = newLeft,
            top = newTop,
            width = newSide,
            height = newSide,
        )
    }

    /**
     * 判断像素颜色是否与四角采样的均匀背景色接近（支持浅色白底、深色黑底或纯色背景）。
     */
    fun isNearBackgroundColor(
        r: Int,
        g: Int,
        b: Int,
        a: Int,
        bgR: Int,
        bgG: Int,
        bgB: Int,
        tolerance: Int = 22,
    ): Boolean {
        if (a <= 24) return true
        return abs(r - bgR) <= tolerance &&
            abs(g - bgG) <= tolerance &&
            abs(b - bgB) <= tolerance
    }
}

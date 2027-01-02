// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.control

/**
 * 纯 Kotlin 原始节点输入模型，屏蔽无障碍 `AccessibilityNodeInfo` 与 `uiautomator dump` XML 的平台差异，
 * 以便在同一套纯领域管道中完成过滤、脱敏、编号与 JVM 单元测试。
 */
data class RawUiNode(
    val packageName: String = "",
    val text: String = "",
    val contentDesc: String = "",
    val resourceId: String = "",
    val className: String = "",
    val bounds: UiNodeBounds,
    val visibleToUser: Boolean = true,
    val enabled: Boolean = true,
    val clickable: Boolean = false,
    val editable: Boolean = false,
    val scrollable: Boolean = false,
    val checked: Boolean? = null,
    val password: Boolean = false,
)

/**
 * 轻量 `ref` 控件树扁平化器与 `uiautomator dump` XML 解析器（零 Android Framework 依赖）。
 *
 * 设计要点：
 * 1. 过滤屏幕外、零尺寸、不可见以及无交互语义的空壳布局容器，把单次快照控制在约 1–3 KB；
 * 2. 对所有密码框与命中验证码/安全口令特征的节点强制脱敏，绝不将密文原文放进返回 JSON；
 * 3. 为保留节点分配从 1 开始的紧凑顺序编号 `ref`，供模型在 `nexus.ui_tap` / `nexus.ui_input` 直接按号引用。
 */
object PhoneControlUiTreeParser {

    const val MAX_ELEMENTS = 80
    private const val MAX_TEXT_LENGTH = 80

    private val xmlNodeRegex = Regex("""<node\b([^>]*)/?>""")
    private val xmlAttrRegex = Regex("""([A-Za-z0-9_:-]+)="([^"]*)"""")
    private val boundsRegex = Regex("""\[(-?\d+),(-?\d+)]\[(-?\d+),(-?\d+)]""")

    /**
     * 将任意来源的原始节点列表清洗、脱敏并编码为轻量 [UiTreeSnapshot]。
     *
     * 优先级截断策略：当页面元素超出 [maxElements] 时，先保底保留所有可交互（可点击/可编辑/可滚动）
     * 与受保护的敏感节点，剩余名额再填充纯展示文本，并按原始屏幕顺序重新分配 `ref`，
     * 避免长信息流页面把底部的「发送 / 提交 / 搜索」等关键按钮挤出上限。
     */
    fun buildSnapshot(
        packageName: String,
        activityName: String,
        screenWidth: Int,
        screenHeight: Int,
        capturedAtMs: Long,
        engine: PhoneControlEngineKind,
        rawNodes: List<RawUiNode>,
        maxElements: Int = MAX_ELEMENTS,
    ): UiTreeSnapshot {
        data class IndexedCandidate(
            val order: Int,
            val element: UiNodeElement,
        )

        val candidates = ArrayList<IndexedCandidate>(minOf(rawNodes.size, maxElements * 2))
        val seenSignatures = HashSet<String>()
        var orderSeq = 0

        val targetPkg = packageName.trim()
        for (raw in rawNodes) {
            if (!raw.visibleToUser || !raw.bounds.isValid) continue
            // 严禁把顶部通知横幅（com.android.systemui）或分屏/浮窗中其他非目标应用节点混入白名单快照。
            val nodePkg = raw.packageName.trim()
            if (targetPkg.isNotEmpty() && nodePkg.isNotEmpty() && nodePkg != targetPkg) continue
            if (!isIntersectingScreen(raw.bounds, screenWidth, screenHeight)) continue

            val cleanText = normalizeText(raw.text)
            val cleanDesc = normalizeText(raw.contentDesc)
            val cleanId = raw.resourceId.trim().take(96)
            val cleanClass = raw.className.trim().take(96)

            val isSensitive = raw.password || PhoneControlPolicy.isSensitiveNodeSignal(
                text = cleanText,
                contentDesc = cleanDesc,
                resourceId = cleanId,
                className = cleanClass,
                isPassword = raw.password,
            )

            val meaningful = raw.clickable ||
                raw.editable ||
                raw.scrollable ||
                isSensitive ||
                cleanText.isNotEmpty() ||
                cleanDesc.isNotEmpty()
            if (!meaningful) continue

            // 去除完全重叠且文案相同的重复嵌套包装节点，显著压缩上下文体积。
            val sig = "${raw.bounds.left},${raw.bounds.top},${raw.bounds.right},${raw.bounds.bottom}|" +
                "${if (isSensitive) "*" else cleanText}|${if (isSensitive) "*" else cleanDesc}|" +
                "${raw.clickable}|${raw.editable}|${raw.scrollable}"
            if (!seenSignatures.add(sig)) continue

            candidates.add(
                IndexedCandidate(
                    order = orderSeq++,
                    element = UiNodeElement(
                        ref = 0,
                        text = if (isSensitive) "" else cleanText,
                        contentDesc = if (isSensitive) "" else cleanDesc,
                        resourceId = cleanId,
                        className = cleanClass,
                        bounds = raw.bounds,
                        clickable = raw.clickable,
                        editable = raw.editable,
                        scrollable = raw.scrollable,
                        checked = raw.checked,
                        password = raw.password,
                        sensitiveMasked = isSensitive,
                    ),
                ),
            )
        }

        val truncated = candidates.size > maxElements
        val selected: List<IndexedCandidate> = if (!truncated) {
            candidates
        } else {
            val interactive = candidates.filter { it.element.isInteractiveOrSensitive }.take(maxElements)
            val remain = (maxElements - interactive.size).coerceAtLeast(0)
            val passive = if (remain > 0) {
                candidates.filterNot { it.element.isInteractiveOrSensitive }.take(remain)
            } else {
                emptyList()
            }
            (interactive + passive).sortedBy { it.order }
        }

        val result = selected.mapIndexed { idx, item ->
            item.element.copy(ref = idx + 1)
        }

        return UiTreeSnapshot(
            packageName = packageName.trim(),
            activityName = activityName.trim(),
            screenWidth = screenWidth.coerceAtLeast(1),
            screenHeight = screenHeight.coerceAtLeast(1),
            capturedAtMs = capturedAtMs,
            engine = engine,
            elements = result,
            truncated = truncated,
        )
    }

    /** 解析 `uiautomator dump` 生成的 XML 字符串为 [RawUiNode] 列表及推断包名。 */
    fun parseUiAutomatorXml(xml: String): Pair<String, List<RawUiNode>> {
        if (xml.isBlank()) return "" to emptyList()
        val nodes = ArrayList<RawUiNode>()
        val packageCounts = LinkedHashMap<String, Int>()

        xmlNodeRegex.findAll(xml).forEach { match ->
            val attrsRaw = match.groupValues[1]
            val attrs = HashMap<String, String>(16)
            xmlAttrRegex.findAll(attrsRaw).forEach { attr ->
                attrs[attr.groupValues[1]] = unescapeXml(attr.groupValues[2])
            }
            val bounds = parseBounds(attrs["bounds"].orEmpty()) ?: return@forEach
            val pkg = attrs["package"].orEmpty().trim()
            if (pkg.isNotEmpty() && pkg != "com.android.systemui") {
                packageCounts[pkg] = (packageCounts[pkg] ?: 0) + 1
            }
            val cls = attrs["class"].orEmpty()
            val editable = cls.contains("EditText", ignoreCase = true) ||
                attrs["focusable"] == "true" && cls.contains("Text", ignoreCase = true) && attrs["password"] == "true"
            nodes.add(
                RawUiNode(
                    packageName = pkg,
                    text = attrs["text"].orEmpty(),
                    contentDesc = attrs["content-desc"].orEmpty(),
                    resourceId = attrs["resource-id"].orEmpty(),
                    className = cls,
                    bounds = bounds,
                    visibleToUser = true,
                    enabled = attrs["enabled"] != "false",
                    clickable = attrs["clickable"] == "true",
                    editable = editable,
                    scrollable = attrs["scrollable"] == "true",
                    checked = when (attrs["checkable"]) {
                        "true" -> attrs["checked"] == "true"
                        else -> null
                    },
                    password = attrs["password"] == "true",
                ),
            )
        }

        val dominantPackage = packageCounts.entries
            .maxByOrNull { it.value }
            ?.key
            .orEmpty()
        return dominantPackage to nodes
    }

    /**
     * 检测同一屏幕原始节点中是否存在除系统状态栏外的硬黑名单应用可见窗口（如分屏银行/支付/锁屏/安全设置），
     * 命中时返回对应黑名单包名以便直接拦截。
     */
    fun findHardBlacklistedVisiblePackage(rawNodes: List<RawUiNode>): String? {
        for (raw in rawNodes) {
            if (!raw.visibleToUser || !raw.bounds.isValid) continue
            val pkg = raw.packageName.trim()
            if (pkg.isEmpty() || pkg == "com.android.systemui") continue
            if (PhoneControlPolicy.isHardBlacklistedPackage(pkg)) return pkg
        }
        return null
    }

    /** 在最新快照中按优先级解析目标控件：`ref` > `resourceId` > 精确/包含文本或描述匹配。 */
    fun findTargetElement(
        snapshot: UiTreeSnapshot?,
        ref: Int?,
        targetText: String?,
        targetId: String?,
    ): UiNodeElement? {
        if (snapshot == null) return null
        if (ref != null && ref > 0) {
            return snapshot.findByRef(ref)
        }
        val cleanId = targetId?.trim().orEmpty()
        if (cleanId.isNotEmpty()) {
            snapshot.elements.firstOrNull {
                it.resourceId.equals(cleanId, ignoreCase = true) ||
                    it.resourceId.substringAfterLast('/').equals(cleanId, ignoreCase = true)
            }?.let { return it }
        }
        val query = targetText?.trim().orEmpty()
        if (query.isNotEmpty()) {
            val nonSensitive = snapshot.elements.filterNot { it.password || it.sensitiveMasked }
            // 优先精确匹配可点击节点，其次精确匹配任意节点，再回退包含匹配。
            nonSensitive.firstOrNull {
                it.clickable && (it.text.equals(query, ignoreCase = true) || it.contentDesc.equals(query, ignoreCase = true))
            }?.let { return it }
            nonSensitive.firstOrNull {
                it.text.equals(query, ignoreCase = true) || it.contentDesc.equals(query, ignoreCase = true)
            }?.let { return it }
            nonSensitive.firstOrNull {
                it.clickable && (it.text.contains(query, ignoreCase = true) || it.contentDesc.contains(query, ignoreCase = true))
            }?.let { return it }
            nonSensitive.firstOrNull {
                it.text.contains(query, ignoreCase = true) || it.contentDesc.contains(query, ignoreCase = true)
            }?.let { return it }
        }
        return null
    }

    internal fun parseBounds(raw: String): UiNodeBounds? {
        val m = boundsRegex.matchEntire(raw.trim()) ?: return null
        val l = m.groupValues[1].toIntOrNull() ?: return null
        val t = m.groupValues[2].toIntOrNull() ?: return null
        val r = m.groupValues[3].toIntOrNull() ?: return null
        val b = m.groupValues[4].toIntOrNull() ?: return null
        val bounds = UiNodeBounds(l, t, r, b)
        return if (bounds.isValid) bounds else null
    }

    private fun isIntersectingScreen(bounds: UiNodeBounds, screenW: Int, screenH: Int): Boolean {
        if (screenW <= 0 || screenH <= 0) return true
        return bounds.right > 0 && bounds.bottom > 0 && bounds.left < screenW && bounds.top < screenH
    }

    private fun normalizeText(raw: String): String =
        raw.replace(Regex("""\s+"""), " ").trim().take(MAX_TEXT_LENGTH)

    private fun unescapeXml(raw: String): String = raw
        .replace("&quot;", "\"")
        .replace("&apos;", "'")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&amp;", "&")
}

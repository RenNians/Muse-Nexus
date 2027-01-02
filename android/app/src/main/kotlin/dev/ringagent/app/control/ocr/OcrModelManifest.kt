// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.control.ocr

import java.net.URI

/** 单个可按需下载的离线 OCR ONNX 模型文件元数据（含强制 SHA-256 完整性校验）。 */
data class OcrModelArtifact(
    val id: String,
    val fileName: String,
    val displayName: String,
    val expectedBytes: Long,
    val sha256Hex: String,
    val mirrorUrls: List<String>,
)

/**
 * 端侧离线屏幕文字识别模型清单（PP-OCRv5 Mobile · RapidOCR 官方 ONNX 发行版，Apache-2.0 协议）。
 *
 * - 识别模型内嵌完整 PP-OCRv5 字符集（ONNX `custom_metadata_map["character"]`），无需额外字典文件；
 * - 主源使用 ModelScope 官方稳定标签 `v3.10.0`（国内直连高速），海外或主源异常时自动回退 HuggingFace 镜像；
 * - 所有文件下载落盘前必须通过精确字节长度与 SHA-256 校验，绝不加载被篡改或残缺的权重。
 */
object OcrModelManifest {

    const val MODEL_FAMILY_ID = "ppocrv5_mobile_v310"
    const val MODEL_DISPLAY_NAME = "PP-OCRv5 Mobile（中英轻量版）"

    val detModel = OcrModelArtifact(
        id = "det",
        fileName = "ch_PP-OCRv5_det_mobile.onnx",
        displayName = "文本检测模型（Det）",
        expectedBytes = 4_819_576L,
        sha256Hex = "4d97c44a20d30a81aad087d6a396b08f786c4635742afc391f6621f5c6ae78ae",
        mirrorUrls = listOf(
            "https://www.modelscope.cn/models/RapidAI/RapidOCR/resolve/v3.10.0/onnx/PP-OCRv5/det/ch_PP-OCRv5_det_mobile.onnx",
            "https://huggingface.co/m92/rapidocr-pp-ocrv5-mobile-onnx/resolve/main/ch_PP-OCRv5_det_mobile.onnx",
        ),
    )

    val recModel = OcrModelArtifact(
        id = "rec",
        fileName = "ch_PP-OCRv5_rec_mobile.onnx",
        displayName = "文本识别模型（Rec）",
        expectedBytes = 16_631_306L,
        sha256Hex = "5825fc7ebf84ae7a412be049820b4d86d77620f204a041697b0494669b1742c5",
        mirrorUrls = listOf(
            "https://www.modelscope.cn/models/RapidAI/RapidOCR/resolve/v3.10.0/onnx/PP-OCRv5/rec/ch_PP-OCRv5_rec_mobile.onnx",
            "https://huggingface.co/m92/rapidocr-pp-ocrv5-mobile-onnx/resolve/main/ch_PP-OCRv5_rec_mobile.onnx",
        ),
    )

    val allArtifacts: List<OcrModelArtifact> = listOf(detModel, recModel)

    val totalExpectedBytes: Long = allArtifacts.sumOf { it.expectedBytes }

    private val allowedDownloadHosts: Set<String> = setOf(
        "www.modelscope.cn",
        "modelscope.cn",
        "huggingface.co",
        "hf-mirror.com",
    )

    /** 校验下载链接是否属于受信任 HTTPS 公开模型源，防止误跳转到本地或非法地址。 */
    fun isTrustedModelUrl(rawUrl: String): Boolean {
        val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return false
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        val host = uri.host?.lowercase().orEmpty()
        return host in allowedDownloadHosts
    }

    /** 常量时间风格十六进制 SHA-256 比较（忽略大小写与首尾空白）。 */
    fun matchesSha256(actualHex: String, expectedHex: String): Boolean {
        val a = actualHex.trim().lowercase()
        val b = expectedHex.trim().lowercase()
        if (a.length != 64 || b.length != 64) return false
        var diff = 0
        for (i in 0 until 64) {
            diff = diff or (a[i].code xor b[i].code)
        }
        return diff == 0
    }

    fun mirrorDisplayLabel(url: String): String {
        val host = runCatching { URI(url).host?.lowercase().orEmpty() }.getOrDefault("")
        return when {
            host.contains("modelscope") -> "ModelScope 镜像"
            host.contains("huggingface") -> "HuggingFace 镜像"
            else -> host.ifBlank { "模型镜像" }
        }
    }
}

// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>

package dev.ringagent.app

import org.json.JSONArray
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.math.BigInteger
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException

/** Nexus 公开仓库地址的唯一来源，避免页面文案、更新源与许可证链接各自漂移。 */
object NexusLinks {
    const val OWNER = "RenNians"
    const val REPOSITORY = "Muse-Nexus"
    const val REPOSITORY_URL = "https://github.com/$OWNER/$REPOSITORY"
    const val RELEASES_URL = "$REPOSITORY_URL/releases"
    const val RELEASES_API_URL = "https://api.github.com/repos/$OWNER/$REPOSITORY/releases?per_page=20"
    const val LICENSE_URL = "$REPOSITORY_URL/blob/main/LICENSE"
    const val PRIVACY_URL = "$REPOSITORY_URL/blob/main/PRIVACY.md"
    const val COMMERCIAL_LICENSE_URL = "$REPOSITORY_URL/blob/main/COMMERCIAL-LICENSE.md"
}

/**
 * 严格的 SemVer 2.0.0 版本号。构建元数据不参与优先级比较；
 * 预发布版本低于同主版本的正式版，例如 0.7.0-beta.2 < 0.7.0。
 */
data class NexusSemVer(
    val major: Long,
    val minor: Long,
    val patch: Long,
    val prerelease: List<String> = emptyList(),
) : Comparable<NexusSemVer> {
    val isPrerelease: Boolean get() = prerelease.isNotEmpty()

    override fun compareTo(other: NexusSemVer): Int {
        compareValues(major, other.major).let { if (it != 0) return it }
        compareValues(minor, other.minor).let { if (it != 0) return it }
        compareValues(patch, other.patch).let { if (it != 0) return it }
        if (prerelease.isEmpty() && other.prerelease.isEmpty()) return 0
        if (prerelease.isEmpty()) return 1
        if (other.prerelease.isEmpty()) return -1
        val shared = minOf(prerelease.size, other.prerelease.size)
        for (index in 0 until shared) {
            val left = prerelease[index]
            val right = other.prerelease[index]
            if (left == right) continue
            val leftNumber = left.isNumericIdentifier()
            val rightNumber = right.isNumericIdentifier()
            return when {
                leftNumber && rightNumber -> BigInteger(left).compareTo(BigInteger(right))
                leftNumber -> -1
                rightNumber -> 1
                else -> left.compareTo(right, ignoreCase = false)
            }.let { if (it != 0) it else left.compareTo(right, ignoreCase = false) }
        }
        return prerelease.size.compareTo(other.prerelease.size)
    }

    private fun String.isNumericIdentifier(): Boolean =
        isNotEmpty() && all { it in '0'..'9' }

    companion object {
        private val PATTERN = Regex(
            """^[vV]?(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)""" +
                """(?:-([0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*))?""" +
                """(?:\+([0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*))?$""",
        )

        fun parseOrNull(raw: String): NexusSemVer? {
            val match = PATTERN.matchEntire(raw.trim()) ?: return null
            val prerelease = match.groupValues[4]
                .takeIf { it.isNotEmpty() }
                ?.split('.')
                ?.onEach { identifier ->
                    // SemVer 要求纯数字的预发布标识不能带前导零。
                    if (identifier.all { it in '0'..'9' } && identifier.length > 1 && identifier.startsWith('0')) {
                        return null
                    }
                }
                ?: emptyList()
            return NexusSemVer(
                major = match.groupValues[1].toLongOrNull() ?: return null,
                minor = match.groupValues[2].toLongOrNull() ?: return null,
                patch = match.groupValues[3].toLongOrNull() ?: return null,
                prerelease = prerelease,
            )
        }
    }
}

data class NexusRelease(
    val version: NexusSemVer,
    val tagName: String,
    val displayName: String,
    val htmlUrl: String,
    val notes: String,
    val publishedAt: String,
)

sealed interface UpdateCheckResult {
    val current: String

    data class UpdateAvailable(
        override val current: String,
        val latest: NexusRelease,
    ) : UpdateCheckResult

    data class UpToDate(
        override val current: String,
        val latest: NexusRelease,
    ) : UpdateCheckResult

    data class Failure(
        override val current: String,
        val message: String,
    ) : UpdateCheckResult
}

/**
 * 方案 A：只读查询 GitHub Releases，由用户决定是否打开浏览器下载。
 * 不自动下载 APK、不安装未知来源应用、不上传设备标识，也不在后台轮询。
 */
object NexusUpdateChecker {
    private const val MAX_RESPONSE_BYTES = 1_048_576
    private const val MAX_RELEASE_NOTES_CHARS = 6_000
    private const val TIMEOUT_MS = 8_000

    /**
     * 纯函数解析入口，便于用固定 JSON 测试。预发布版可以收到更新的预发布版；
     * 正式版只考虑稳定版，避免把实验版本推给稳定用户。
     */
    fun evaluateReleases(rawJson: String, currentVersion: String): UpdateCheckResult {
        val current = NexusSemVer.parseOrNull(currentVersion)
            ?: return UpdateCheckResult.Failure(currentVersion, "当前安装包的版本号无法识别。")
        val releases = runCatching { JSONArray(rawJson) }.getOrElse {
            return UpdateCheckResult.Failure(currentVersion, "GitHub 返回了无法识别的数据，请稍后再试。")
        }
        val candidates = buildList {
            for (index in 0 until releases.length()) {
                val item = releases.optJSONObject(index) ?: continue
                if (item.optBoolean("draft", false)) continue
                val tag = item.optString("tag_name").trim()
                val version = NexusSemVer.parseOrNull(tag) ?: continue
                if (item.optBoolean("prerelease", false) && !version.isPrerelease) continue
                if (version.isPrerelease && !current.isPrerelease) continue
                val htmlUrl = item.optString("html_url").trim()
                if (!isAllowedReleaseUrl(htmlUrl)) continue
                add(
                    NexusRelease(
                        version = version,
                        tagName = tag,
                        displayName = item.optString("name").trim().ifBlank { tag },
                        htmlUrl = htmlUrl,
                        notes = item.optString("body").take(MAX_RELEASE_NOTES_CHARS),
                        publishedAt = item.optString("published_at").trim(),
                    ),
                )
            }
        }
        val latest = candidates.maxByOrNull { it.version }
            ?: return UpdateCheckResult.Failure(
                currentVersion,
                if (current.isPrerelease) "没有找到可用的发布版本。" else "没有找到可用的正式版本。",
            )
        return if (latest.version > current) {
            UpdateCheckResult.UpdateAvailable(currentVersion, latest)
        } else {
            UpdateCheckResult.UpToDate(currentVersion, latest)
        }
    }

    /** 阻塞式 HTTPS 请求；调用方必须放在 Dispatchers.IO。 */
    fun check(currentVersion: String): UpdateCheckResult {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(NexusLinks.RELEASES_API_URL).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                useCaches = false
                instanceFollowRedirects = false
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
                setRequestProperty("User-Agent", "Nexus/$currentVersion")
            }
            val status = connection.responseCode
            if (status != HttpURLConnection.HTTP_OK) {
                val message = when (status) {
                    403, 429 -> "GitHub 暂时限制了检查请求，请稍后重试或直接前往 Releases 页面。"
                    404 -> "没有找到 GitHub 发布记录，请前往 Releases 页面查看。"
                    else -> "检查更新失败（GitHub HTTP $status），请稍后重试。"
                }
                return UpdateCheckResult.Failure(currentVersion, message)
            }
            val body = connection.inputStream.use { readLimited(it, MAX_RESPONSE_BYTES) }
            evaluateReleases(body, currentVersion)
        } catch (_: SocketTimeoutException) {
            UpdateCheckResult.Failure(currentVersion, "连接 GitHub 超时，请检查网络后重试。")
        } catch (_: UnknownHostException) {
            UpdateCheckResult.Failure(currentVersion, "无法连接 GitHub，请检查网络后重试。")
        } catch (_: IOException) {
            UpdateCheckResult.Failure(currentVersion, "检查更新失败，请检查网络后重试。")
        } catch (_: SecurityException) {
            UpdateCheckResult.Failure(currentVersion, "系统阻止了网络请求，请检查网络权限。")
        } finally {
            connection?.disconnect()
        }
    }

    private fun isAllowedReleaseUrl(raw: String): Boolean {
        val expectedPrefix = "${NexusLinks.REPOSITORY_URL}/releases/"
        return raw.startsWith(expectedPrefix) && raw.length <= 500 &&
            raw.none { it.isWhitespace() || it == '\\' || it == '"' || it == '\'' }
    }

    private fun readLimited(input: InputStream, maxBytes: Int): String {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            if (output.size() + count > maxBytes) throw IOException("GitHub response is too large")
            output.write(buffer, 0, count)
        }
        return output.toString("UTF-8")
    }
}

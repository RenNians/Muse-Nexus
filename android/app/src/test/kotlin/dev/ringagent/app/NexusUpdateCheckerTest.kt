// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>

package dev.ringagent.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NexusUpdateCheckerTest {
    private val repoUrl = "https://github.com/RenNians/Muse-Nexus/releases/tag"

    private fun release(
        tag: String,
        prerelease: Boolean = false,
        draft: Boolean = false,
        url: String = "$repoUrl/$tag",
        body: String = "release notes",
    ): String = """
        {
          "tag_name": "$tag",
          "name": "Nexus $tag",
          "html_url": "$url",
          "body": "$body",
          "published_at": "2027-01-01T12:00:00Z",
          "prerelease": $prerelease,
          "draft": $draft
        }
    """.trimIndent()

    @Test
    fun semVerPrecedenceMatchesStandardForNexusVersions() {
        val ordered = listOf(
            "0.7.0-alpha",
            "0.7.0-alpha.1",
            "0.7.0-alpha.beta",
            "0.7.0-beta",
            "0.7.0-beta.2",
            "0.7.0-beta.11",
            "0.7.0-rc.1",
            "0.7.0",
            "0.7.1",
            "0.8.0",
            "1.0.0",
        ).map { NexusSemVer.parseOrNull("v$it")!! }
        ordered.zipWithNext().forEach { (older, newer) ->
            assertTrue("$older should be older than $newer", older < newer)
        }
        assertEquals(
            "构建元数据不应改变版本优先级",
            0,
            NexusSemVer.parseOrNull("0.7.0+build.8")!!.compareTo(NexusSemVer.parseOrNull("v0.7.0+build.9")!!),
        )
    }

    @Test
    fun semVerParserRejectsMalformedOrNonStandardVersions() {
        listOf("", "latest", "v0.7", "v0.7.0.1", "v01.7.0", "v0.7.0-beta.01", "v0.7.0-", "v0.7.0+").forEach { raw ->
            assertEquals("should reject $raw", null, NexusSemVer.parseOrNull(raw))
        }
        assertTrue(NexusSemVer.parseOrNull("0.7.0-beta.1")!!.isPrerelease)
    }

    @Test
    fun betaUserIsOfferedNewerBetaAndStable() {
        val json = "[" + release("v0.8.0-beta.1", prerelease = true) + "," + release("v0.7.0-beta") + "]"
        val result = NexusUpdateChecker.evaluateReleases(json, "0.7.0-beta") as UpdateCheckResult.UpdateAvailable
        assertEquals("v0.8.0-beta.1", result.latest.tagName)
        assertEquals("Nexus v0.8.0-beta.1", result.latest.displayName)
    }

    @Test
    fun betaUserOnNewestPrereleaseSeesUpToDate() {
        val json = "[" + release("v0.7.0-beta.2", prerelease = true) + "]"
        val result = NexusUpdateChecker.evaluateReleases(json, "0.7.0-beta.2") as UpdateCheckResult.UpToDate
        assertEquals("v0.7.0-beta.2", result.latest.tagName)
    }

    @Test
    fun stableUserNeverGetsPrereleaseEvenWhenNumericVersionIsHigher() {
        val json = "[" + release("v0.9.0-beta.1", prerelease = true) + "," + release("v0.7.0") + "]"
        val result = NexusUpdateChecker.evaluateReleases(json, "0.7.0") as UpdateCheckResult.UpToDate
        assertEquals("v0.7.0", result.latest.tagName)
    }

    @Test
    fun newerStableIsPreferredOverOlderPrereleaseForBetaUser() {
        val json = "[" + release("v0.7.0-beta.2", prerelease = true) + "," + release("v0.7.0") + "]"
        val result = NexusUpdateChecker.evaluateReleases(json, "0.7.0-beta") as UpdateCheckResult.UpdateAvailable
        assertEquals("v0.7.0", result.latest.tagName)
    }

    @Test
    fun draftInvalidTagsAndForeignLinksAreIgnored() {
        val json = "[" +
            release("v9.9.9", draft = true) + "," +
            release("nightly") + "," +
            release("v9.8.0", url = "https://evil.example/releases/tag/v9.8.0") + "," +
            release("v0.8.0-beta.1", prerelease = true, body = "safe notes") + "]"
        val result = NexusUpdateChecker.evaluateReleases(json, "0.7.0-beta") as UpdateCheckResult.UpdateAvailable
        assertEquals("v0.8.0-beta.1", result.latest.tagName)
        assertEquals("safe notes", result.latest.notes)
        assertTrue(result.latest.htmlUrl.startsWith(NexusLinks.REPOSITORY_URL))
    }

    @Test
    fun onlyDraftsOrMalformedJsonReturnsReadableFailure() {
        val onlyDraft = "[" + release("v0.8.0", draft = true) + "]"
        assertTrue(NexusUpdateChecker.evaluateReleases(onlyDraft, "0.7.0") is UpdateCheckResult.Failure)
        assertTrue(NexusUpdateChecker.evaluateReleases("not json", "0.7.0") is UpdateCheckResult.Failure)
        assertTrue(NexusUpdateChecker.evaluateReleases("[]", "unknown") is UpdateCheckResult.Failure)
    }

    @Test
    fun officialEndpointsUseHttpsAndExpectedRepository() {
        assertTrue(NexusLinks.REPOSITORY_URL == "https://github.com/RenNians/Muse-Nexus")
        assertTrue(NexusLinks.RELEASES_API_URL.startsWith("https://api.github.com/repos/RenNians/Muse-Nexus/releases"))
        assertTrue(NexusLinks.LICENSE_URL.startsWith(NexusLinks.REPOSITORY_URL))
    }
}

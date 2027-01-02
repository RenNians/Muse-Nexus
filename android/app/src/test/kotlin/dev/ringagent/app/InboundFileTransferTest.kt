package dev.ringagent.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InboundFileTransferTest {

    @Test
    fun sanitizesFileNamesAndRejectsUnsafeDownloadUrls() {
        assertEquals("report_final.pdf", InboundFilePolicy.sanitizeFileName("  report_final.pdf  "))
        assertEquals("__secret_file.txt", InboundFilePolicy.sanitizeFileName("../secret/file.txt"))
        assertTrue(InboundFilePolicy.sanitizeFileName("   ", fallbackTsMs = 12345L).startsWith("nexus_12345"))

        assertTrue(InboundFilePolicy.isSafeDownloadUrl("https://cdn.example.com/files/report.pdf?token=abc"))
        assertFalse(InboundFilePolicy.isSafeDownloadUrl("http://cdn.example.com/files/report.pdf"))
        assertFalse(InboundFilePolicy.isSafeDownloadUrl("file:///etc/passwd"))
        assertFalse(InboundFilePolicy.isSafeDownloadUrl("https://localhost/a.pdf"))
        assertFalse(InboundFilePolicy.isSafeDownloadUrl("https://127.0.0.1/a.pdf"))
        assertFalse(InboundFilePolicy.isSafeDownloadUrl("https://10.0.0.5/a.pdf"))
        assertFalse(InboundFilePolicy.isSafeDownloadUrl("https://192.168.1.2/a.pdf"))
        assertFalse(InboundFilePolicy.isSafeDownloadUrl("https://172.16.0.9/a.pdf"))
        assertFalse(InboundFilePolicy.isSafeDownloadUrl("https://[::1]/a.pdf"))
        assertFalse(InboundFilePolicy.isSafeDownloadUrl("https://printer.local/a.pdf"))
    }

    @Test
    fun formatsReadableTypesSizesAndArchiveDetectionHonestly() {
        assertEquals("PDF 文档", InboundFilePolicy.displayTypeLabel("guide.pdf", "application/octet-stream"))
        assertEquals("Markdown 文档", InboundFilePolicy.displayTypeLabel("notes.md", "text/plain"))
        assertEquals("Word 文档", InboundFilePolicy.displayTypeLabel("plan.docx", "application/octet-stream"))
        assertEquals("Excel 表格", InboundFilePolicy.displayTypeLabel("budget.xlsx", "application/octet-stream"))
        assertEquals("ZIP 压缩包", InboundFilePolicy.displayTypeLabel("bundle.zip", "application/octet-stream"))
        assertEquals("未知类型", InboundFilePolicy.displayTypeLabel("mystery", "application/octet-stream"))

        assertTrue(InboundFilePolicy.isArchiveFile("pack.zip", "application/octet-stream"))
        assertTrue(InboundFilePolicy.isArchiveFile("backup.7z", "application/octet-stream"))
        assertFalse(InboundFilePolicy.isArchiveFile("report.pdf", "application/pdf"))
        assertEquals("application/zip", InboundFilePolicy.resolveOpenMimeType("pack.zip", "application/octet-stream"))
        assertEquals(
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            InboundFilePolicy.resolveOpenMimeType("sheet.xlsx", "application/octet-stream"),
        )

        assertEquals("正在确认大小", InboundFilePolicy.formatSizeLabel(null, checking = true))
        assertEquals("大小未知", InboundFilePolicy.formatSizeLabel(null, checking = false))
        assertEquals("大小未知", InboundFilePolicy.formatSizeLabel(0L, checking = false))
        assertEquals("512 B", InboundFilePolicy.formatSizeLabel(512L))
        assertEquals("1.5 KB", InboundFilePolicy.formatSizeLabel(1536L))
        assertEquals("2.50 MB", InboundFilePolicy.formatSizeLabel((2.5 * 1024 * 1024).toLong()))
    }

    @Test
    fun preservesAutoDownloadPolicyBoundaries() {
        val defaultSettings = FileTransferSettings(autoDownloadMaxMb = 10, wifiOnly = true)
        assertNull(InboundFilePolicy.evaluateAutoDownloadBlockReason(5L * 1024 * 1024, defaultSettings, isOnWifi = true))
        assertNotNull(InboundFilePolicy.evaluateAutoDownloadBlockReason(5L * 1024 * 1024, defaultSettings, isOnWifi = false))
        assertNotNull(InboundFilePolicy.evaluateAutoDownloadBlockReason(11L * 1024 * 1024, defaultSettings, isOnWifi = true))
        assertNotNull(InboundFilePolicy.evaluateAutoDownloadBlockReason(null, defaultSettings, isOnWifi = true))

        val manualOnly = FileTransferSettings(autoDownloadMaxMb = 0, wifiOnly = false)
        assertNotNull(InboundFilePolicy.evaluateAutoDownloadBlockReason(1024L, manualOnly, isOnWifi = true))

        val cellularAllowed = FileTransferSettings(autoDownloadMaxMb = 25, wifiOnly = false)
        assertNull(InboundFilePolicy.evaluateAutoDownloadBlockReason(15L * 1024 * 1024, cellularAllowed, isOnWifi = false))
    }

    @Test
    fun enforcesIdempotentStateMachineCancellationRetryCompletionAndRestartRecovery() {
        val offer = ChatInboundFile(
            transferId = "mft_1",
            fileName = "spec.pdf",
            mimeType = "application/pdf",
            sizeBytes = 2048L,
            status = InboundFileStatus.AWAITING_CONFIRMATION,
            sourceUrl = "https://cdn.example.com/spec.pdf",
            inlineTempPath = "/tmp/staging/mft_1.bin",
            updatedAtMs = 1_000L,
        )

        val downloading = InboundFilePolicy.markStartingDownload(offer, nowMs = 2_000L)
        assertNotNull(downloading)
        assertEquals(InboundFileStatus.DOWNLOADING, downloading!!.status)
        assertEquals(1, downloading.attempt)
        // 下载中再次点击必须幂等忽略，不能并发启动第二次下载。
        assertNull(InboundFilePolicy.markStartingDownload(downloading, nowMs = 2_100L))

        val progressed = InboundFilePolicy.markProgress(downloading, attempt = 1, bytesDownloaded = 1024L, nowMs = 2_200L)
        assertEquals(0.5f, progressed!!.progressFraction!!, 0.001f)
        // 过期代次回调必须被丢弃。
        assertNull(InboundFilePolicy.markProgress(progressed, attempt = 0, bytesDownloaded = 100L))

        // 取消后保留气泡与可重下来源，再重新下载直到成功并清理暂存路径。
        val cancelled = InboundFilePolicy.markCancelled(progressed, nowMs = 2_300L)
        assertEquals(InboundFileStatus.CANCELLED, cancelled.status)
        assertTrue(cancelled.hasDownloadSource)
        assertNull(InboundFilePolicy.markCompleted(cancelled, attempt = 1, savedUri = "content://x", savedLocationLabel = "下载/Nexus"))

        val redownloading = InboundFilePolicy.markStartingDownload(cancelled, nowMs = 3_000L)!!
        assertEquals(3, redownloading.attempt)
        val failed = InboundFilePolicy.markFailed(redownloading, attempt = 3, reason = "下载超时", nowMs = 3_500L)!!
        assertEquals(InboundFileStatus.FAILED, failed.status)
        assertEquals("下载超时", failed.statusDetail)
        assertTrue(failed.hasDownloadSource)

        val retrying = InboundFilePolicy.markStartingDownload(failed, nowMs = 4_000L)!!
        val completed = InboundFilePolicy.markCompleted(
            current = retrying,
            attempt = retrying.attempt,
            savedUri = "content://media/external/downloads/42",
            savedLocationLabel = "下载/Nexus",
            finalSizeBytes = 2048L,
            nowMs = 4_500L,
        )!!
        assertEquals(InboundFileStatus.COMPLETED, completed.status)
        assertEquals("content://media/external/downloads/42", completed.savedUri)
        assertEquals("下载/Nexus", completed.savedLocationLabel)
        assertNull(completed.inlineTempPath)

        // 清理后保留气泡并标记 CLEANED。
        val cleaned = InboundFilePolicy.markCleaned(completed, nowMs = 5_000L)
        assertEquals(InboundFileStatus.CLEANED, cleaned.status)
        assertNull(cleaned.savedUri)

        // 进程重建恢复：下载中转可重试失败，大小探测中转等待确认。
        val recoveredDl = InboundFilePolicy.recoverAfterProcessRestart(downloading, nowMs = 6_000L)
        assertEquals(InboundFileStatus.FAILED, recoveredDl.status)
        val recoveredCheck = InboundFilePolicy.recoverAfterProcessRestart(
            offer.copy(status = InboundFileStatus.CHECKING_SIZE),
            nowMs = 6_000L,
        )
        assertEquals(InboundFileStatus.AWAITING_CONFIRMATION, recoveredCheck.status)
    }

    @Test
    fun roundTripsInboundFileJsonPersistence() {
        val original = ChatInboundFile(
            transferId = "mft_99",
            batchId = "batch_7",
            fileName = "季度报表.xlsx",
            mimeType = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            sizeBytes = 42_000L,
            bytesDownloaded = 42_000L,
            status = InboundFileStatus.COMPLETED,
            caption = "这是 Q4 汇总表",
            sourceUrl = "https://cdn.example.com/q4.xlsx",
            savedUri = "content://media/external/downloads/99",
            savedLocationLabel = "下载/Nexus",
            attempt = 2,
            updatedAtMs = 1798869900000L,
        )
        val encoded = InboundFilePolicy.encode(original)
        assertEquals(original, InboundFilePolicy.decode(encoded))
        assertNull(InboundFilePolicy.decode(null))
    }

    @Test
    fun parsesOfficialDeltaPresentationFileAndRejectsUnsafePaths() {
        val row = org.json.JSONObject(
            """
            {
              "event_name": "delta.presentation",
              "message_id": "msg-file-1",
              "display_text_updated_at_ms": 1798872000000,
              "payload": {
                "id": "pres-1",
                "kind": "file",
                "data": {
                  "fallback_text": "![PDF 测试](sandbox://workspace/nexus-file-test2/test.pdf)",
                  "file": {
                    "path": "sandbox://workspace/nexus-file-test2/test.pdf",
                    "mime": "application/pdf",
                    "byte_len": 599,
                    "label": "PDF 测试",
                    "missing": false
                  }
                }
              }
            }
            """.trimIndent(),
        )
        val parsed = MuseChatPresentation.parseInboundFile(row)
        assertNotNull(parsed)
        assertEquals("ws_msg-file-1", parsed!!.transferId)
        assertEquals("test.pdf", parsed.fileName)
        assertEquals("application/pdf", parsed.mimeType)
        assertEquals(599L, parsed.sizeBytes)
        assertEquals("PDF 测试", parsed.caption)
        assertEquals("workspace/nexus-file-test2/test.pdf", parsed.remoteWorkspacePath)
        assertTrue(parsed.hasDownloadSource)

        val traversal = org.json.JSONObject(row.toString()).apply {
            getJSONObject("payload").getJSONObject("data").getJSONObject("file")
                .put("path", "sandbox://workspace/../secret.pdf")
        }
        assertNull(MuseChatPresentation.parseInboundFile(traversal))

        val missing = org.json.JSONObject(row.toString()).apply {
            getJSONObject("payload").getJSONObject("data").getJSONObject("file")
                .put("missing", true)
        }
        assertNull(MuseChatPresentation.parseInboundFile(missing))
    }
}

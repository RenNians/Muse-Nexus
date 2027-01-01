// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>

package dev.ringagent.app.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.PrivacyTip
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Update
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ringagent.app.BuildConfig
import dev.ringagent.app.NexusLinks
import dev.ringagent.app.NexusUpdateChecker
import dev.ringagent.app.UpdateCheckResult
import dev.ringagent.call.LiquidGlassCard
import dev.ringagent.call.LocalRingTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

private data class AboutDocument(val title: String, val assetPath: String)

private sealed interface UpdateUiState {
    data object Idle : UpdateUiState
    data object Checking : UpdateUiState
    data class Done(val result: UpdateCheckResult) : UpdateUiState
}

/**
 * “关于 Nexus”页：展示版本、版权、AGPL-3.0 与商业授权入口，
 * 同时提供用户主动触发的 GitHub Release 更新检查。
 */
@Composable
fun AboutNexusScreen(onBack: () -> Unit) {
    val theme = LocalRingTheme.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var document by remember { mutableStateOf<AboutDocument?>(null) }
    var updateState by remember { mutableStateOf<UpdateUiState>(UpdateUiState.Idle) }
    var availableUpdate by remember { mutableStateOf<UpdateCheckResult.UpdateAvailable?>(null) }
    var actionHint by remember { mutableStateOf("") }

    document?.let { current ->
        LicenseDocumentScreen(
            document = current,
            onBack = { document = null },
        )
        return
    }

    BackHandler(onBack = onBack)
    val currentVersion = BuildConfig.VERSION_NAME

    Column(
        modifier = Modifier
            .fillMaxSize()
            .navigationBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(theme.navBarBg.copy(alpha = 0.96f))
                .statusBarsPadding()
                .height(54.dp)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .clickable(onClick = onBack),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "返回",
                    tint = theme.accentPrimary,
                )
            }
            Text(
                text = "关于 Nexus",
                color = theme.textPrimary,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(0.5.dp)
                .background(theme.divider),
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 16.dp) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 22.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Image(
                        painter = painterResource(id = dev.ringagent.app.R.mipmap.ic_launcher),
                        contentDescription = "Nexus 图标",
                        modifier = Modifier
                            .size(78.dp)
                            .clip(RoundedCornerShape(18.dp)),
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = "Nexus",
                        color = theme.textPrimary,
                        fontSize = 23.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "版本 $currentVersion",
                        color = theme.textSecondary,
                        fontSize = 13.sp,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "面向 Meta Muse 的开源 Android 伴侣",
                        color = theme.textSecondary,
                        fontSize = 13.sp,
                    )
                }
            }

            AboutSectionTitle("开源与授权")
            LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "Nexus 以 GNU AGPL v3.0 开源。修改后再分发，或通过网络向他人提供服务时，须遵守 AGPL 的对应源码提供义务。闭源商用需另行取得商业授权。",
                        color = theme.textSecondary,
                        fontSize = 13.sp,
                        lineHeight = 20.sp,
                        modifier = Modifier.padding(horizontal = 15.dp, vertical = 13.dp),
                    )
                    AboutDivider()
                    AboutDocumentRow(
                        icon = Icons.Rounded.Description,
                        title = "GNU AGPL v3.0 许可证",
                        onClick = { document = AboutDocument("GNU AGPL v3.0", "licenses/AGPL-3.0.txt") },
                    )
                    AboutDivider()
                    AboutDocumentRow(
                        icon = Icons.Rounded.Info,
                        title = "商业授权说明",
                        onClick = { document = AboutDocument("商业授权说明", "licenses/COMMERCIAL-LICENSE.md") },
                    )
                    AboutDivider()
                    AboutDocumentRow(
                        icon = Icons.Rounded.Description,
                        title = "第三方开源许可",
                        onClick = { document = AboutDocument("第三方开源许可", "licenses/THIRD_PARTY_NOTICES.md") },
                    )
                    AboutDivider()
                    AboutDocumentRow(
                        icon = Icons.Rounded.PrivacyTip,
                        title = "隐私说明",
                        onClick = { document = AboutDocument("Nexus 隐私说明", "licenses/PRIVACY.md") },
                    )
                }
            }

            AboutSectionTitle("项目与更新")
            LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 15.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "更新检查由你手动触发，只读取 GitHub 上的公开 Release 信息，不上传账号、设备标识或聊天数据。发现新版本后由浏览器打开 GitHub 发布页，由你决定是否下载。",
                        color = theme.textSecondary,
                        fontSize = 13.sp,
                        lineHeight = 20.sp,
                    )
                    val checking = updateState is UpdateUiState.Checking
                    OutlinedButton(
                        onClick = {
                            if (checking) return@OutlinedButton
                            updateState = UpdateUiState.Checking
                            actionHint = ""
                            scope.launch {
                                val result = withContext(Dispatchers.IO) {
                                    NexusUpdateChecker.check(currentVersion)
                                }
                                updateState = UpdateUiState.Done(result)
                                when (result) {
                                    is UpdateCheckResult.UpdateAvailable -> {
                                        availableUpdate = result
                                        actionHint = "已发现新版本 ${result.latest.tagName}"
                                    }
                                    is UpdateCheckResult.UpToDate -> {
                                        actionHint = "已是最新可用版本（${result.latest.tagName}）"
                                    }
                                    is UpdateCheckResult.Failure -> {
                                        actionHint = result.message
                                    }
                                }
                            }
                        },
                        enabled = !checking,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        if (checking) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Update,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(if (checking) "正在检查…" else "检查更新")
                    }
                    if (actionHint.isNotBlank()) {
                        val failed = (updateState as? UpdateUiState.Done)?.result is UpdateCheckResult.Failure
                        Text(
                            text = actionHint,
                            color = if (failed) Color(0xFFE5484D) else theme.textSecondary,
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            actionHint = if (openExternal(context, NexusLinks.REPOSITORY_URL)) {
                                "已在浏览器打开项目主页"
                            } else {
                                "未找到可用浏览器，请手动访问 ${NexusLinks.REPOSITORY_URL}"
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("在 GitHub 查看源码与发布页")
                    }
                }
            }

            Text(
                text = "Copyright © RenNian\nGNU AGPL v3.0 · 可另行取得商业授权",
                color = theme.textSecondary,
                fontSize = 12.sp,
                lineHeight = 18.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp),
            )
        }
    }

    availableUpdate?.let { update ->
        AlertDialog(
            onDismissRequest = { availableUpdate = null },
            title = { Text("发现新版本 ${update.latest.tagName}") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("当前版本 ${update.current}，最新版本 ${update.latest.versionText()}")
                    update.latest.notes.trim().takeIf { it.isNotEmpty() }?.let { notes ->
                        Text(
                            text = notes,
                            fontSize = 13.sp,
                            lineHeight = 19.sp,
                        )
                    } ?: Text("该版本没有附加更新说明。", fontSize = 13.sp)
                    Text(
                        text = "将在浏览器打开 GitHub Release；安装包需由你确认后下载安装。",
                        fontSize = 12.sp,
                        color = Color.Gray,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        availableUpdate = null
                        actionHint = if (openExternal(context, update.latest.htmlUrl)) {
                            "已打开发布页 ${update.latest.tagName}"
                        } else {
                            "未找到可用浏览器，请手动访问 ${NexusLinks.RELEASES_URL}"
                        }
                    },
                ) { Text("前往 GitHub 下载") }
            },
            dismissButton = {
                TextButton(onClick = { availableUpdate = null }) { Text("稍后") }
            },
        )
    }
}

private fun dev.ringagent.app.NexusRelease.versionText(): String = version.let {
    buildString {
        append("v${it.major}.${it.minor}.${it.patch}")
        if (it.prerelease.isNotEmpty()) append("-${it.prerelease.joinToString(".")}")
    }
}

@Composable
private fun AboutSectionTitle(title: String) {
    Text(
        text = title,
        color = LocalRingTheme.current.textSecondary,
        fontSize = 13.sp,
        fontWeight = FontWeight.Medium,
        modifier = Modifier.padding(start = 12.dp, top = 2.dp),
    )
}

@Composable
private fun AboutDivider() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 52.dp)
            .height(0.5.dp)
            .background(LocalRingTheme.current.divider),
    )
}

@Composable
private fun AboutDocumentRow(
    icon: ImageVector,
    title: String,
    onClick: () -> Unit,
) {
    val theme = LocalRingTheme.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 15.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = theme.accentPrimary,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(14.dp))
        Text(
            text = title,
            color = theme.textPrimary,
            fontSize = 14.sp,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = "查看",
            color = theme.textSecondary,
            fontSize = 13.sp,
        )
    }
}

/** 离线读取 APK 内置的许可证/声明，不依赖外部网页或第三方 WebView。 */
@Composable
private fun LicenseDocumentScreen(document: AboutDocument, onBack: () -> Unit) {
    val theme = LocalRingTheme.current
    val context = LocalContext.current
    val content by remember(document.assetPath) {
        mutableStateOf(
            try {
                context.assets.open(document.assetPath).bufferedReader(Charsets.UTF_8).use { it.readText() }
            } catch (_: IOException) {
                "文档暂时无法读取。请访问 ${NexusLinks.REPOSITORY_URL} 查看在线版本。"
            },
        )
    }
    BackHandler(onBack = onBack)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .navigationBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(theme.navBarBg.copy(alpha = 0.96f))
                .statusBarsPadding()
                .height(54.dp)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .clickable(onClick = onBack),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "返回",
                    tint = theme.accentPrimary,
                )
            }
            Text(
                text = document.title,
                color = theme.textPrimary,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(0.5.dp)
                .background(theme.divider),
        )
        SelectionContainer(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 14.dp),
        ) {
            Text(
                text = content,
                color = theme.textPrimary,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                lineHeight = 19.sp,
            )
        }
    }
}

private fun openExternal(context: Context, url: String): Boolean {
    if (!url.startsWith("https://")) return false
    return try {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addCategory(Intent.CATEGORY_BROWSABLE)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
        )
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }
}

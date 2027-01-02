package dev.ringagent.app.ui

import androidx.activity.compose.BackHandler
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ringagent.app.DeviceStatusField
import dev.ringagent.app.DeviceStatusPermissions
import dev.ringagent.app.MuseExperienceStore
import dev.ringagent.app.MuseLifeProfile
import dev.ringagent.app.MuseToolCatalog
import dev.ringagent.app.MuseToolPermissionsStore
import dev.ringagent.app.MuseToolSpec
import dev.ringagent.call.LiquidGlassCard
import dev.ringagent.call.LocalRingTheme
import kotlinx.coroutines.delay

private fun copyPlainText(context: Context, label: String, text: String) {
    if (text.isBlank()) return
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    clipboard.setPrimaryClip(android.content.ClipData.newPlainText(label, text))
        Toast.makeText(context, "已复制。请自己回到 Muse 聊天框粘贴发送，Nexus 不会后台代发。", Toast.LENGTH_LONG).show()
}

@Composable
private fun GuidePage(
    title: String,
    subtitle: String,
    onBack: () -> Unit,
    content: @Composable () -> Unit,
) {
    val theme = LocalRingTheme.current
    // 系统返回键与左上角返回按钮保持同一层级语义，避免直接退出整个 App。
    BackHandler(onBack = onBack)
    // 与其他设置子页共用同一套壁纸透出规则，不再切到脱离应用的纯色页面。
    val bgAlpha = if (theme.appearance.hasWallpaper) {
        (theme.appearance.glassOpacity + 0.06f).coerceIn(0.45f, 0.92f)
    } else {
        0.96f
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(theme.navBarBg.copy(alpha = bgAlpha))
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 6.dp, end = 16.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回", tint = theme.accentPrimary)
                Text("返回", color = theme.accentPrimary, fontSize = 15.sp)
            }
        }
        Column(
            modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(title, color = theme.textPrimary, fontSize = 24.sp, fontWeight = FontWeight.Bold)
            Text(subtitle, color = theme.textSecondary, fontSize = 13.sp, lineHeight = 20.sp)
            content()
            Spacer(Modifier.height(28.dp))
        }
    }
}

/** 应用内完整工具手册：内容与真实注册清单同源，实时标注每项工具的隐私授权状态。 */
@Composable
fun MuseToolGuideScreen(
    onBack: () -> Unit,
    onOpenToolPermissions: (() -> Unit)? = null,
) {
    val theme = LocalRingTheme.current
    val allowed by DeviceStatusPermissions.allowed.collectAsState()
    val enabledTools by MuseToolPermissionsStore.enabledTools.collectAsState()
    GuidePage(
        title = "Muse 工具手册",
        subtitle = "Nexus 提供 ${MuseToolCatalog.tools.size} 项手机端原生工具，支持在「工具隐私授权」中逐项开关。未开启的工具不会注册给云端 Muse，并在本机执行入口二次硬拦截。",
        onBack = onBack,
    ) {
        LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "当前已授权 ${enabledTools.size} / ${MuseToolCatalog.tools.size} 项工具",
                    color = theme.textPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "这 ${MuseToolCatalog.tools.size} 项是 Nexus 可提供给 Muse 的手机工具，仅开启的项目才会同步到云端，什么时候调用由 Muse 自己判断。Nexus 没有“自动重拨”状态机；通知监听、文件传递、灵动岛显示、官方形象同步、实时视频通话与桌面小组件属于 App 本身能力。",
                    color = theme.textSecondary,
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                )
                if (onOpenToolPermissions != null) {
                    OutlinedButton(
                        onClick = onOpenToolPermissions,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        border = RingOutlinedButtonBorder(),
                        colors = OutlinedButtonDefaultsColor(),
                    ) {
                        Text("管理 ${MuseToolCatalog.tools.size} 项工具隐私授权", fontSize = 13.sp)
                    }
                }
            }
        }
        MuseToolCatalog.groups.forEach { group ->
            Text(group, color = theme.accentPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp))
            MuseToolCatalog.tools.filter { it.group == group }.forEach { tool ->
                val isAuthorized = tool.id in enabledTools
                MuseToolCard(
                    tool = tool,
                    enabled = isAuthorized,
                    liveNote = if (tool.id == "nexus.status") {
                        val statusSwitchText = if (isAuthorized) "工具总开关已开" else "工具总开关已关"
                        "$statusSwitchText；当前已授权字段：${if (allowed.isEmpty()) "无（调用只会得到“未获得任何设备状态授权”）" else allowed.joinToString("、") { it.label }}。可在设置 → Muse 管家 → 工具隐私授权 / 手机状态授权里修改。"
                    } else tool.limits,
                )
            }
        }
        LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("这些能力从哪里来？", color = theme.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text("Muse 本身的对话、记忆与云端能力由官方提供；nexus.* 是 Nexus 额外提供给 Muse 的手机工具。普通短信、大文本、InboxStyle 与 MessagingStyle 通知会取最新一条正文与发件人；验证码/银行支付短信在本地拦截，不会转发。App 不会替 Muse 自动重拨或自动操作其他应用。", color = theme.textSecondary, fontSize = 13.sp, lineHeight = 20.sp)
            }
        }
    }
}

@Composable
private fun MuseToolCard(
    tool: MuseToolSpec,
    enabled: Boolean = true,
    liveNote: String = tool.limits,
) {
    val theme = LocalRingTheme.current
    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(tool.name, color = theme.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                val statusColor = if (enabled) theme.accentEmerald else theme.textMuted
                Text(
                    text = if (enabled) "已授权" else "已关闭",
                    color = statusColor,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(statusColor.copy(alpha = if (theme.isDark) 0.16f else 0.11f))
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                )
            }
            Text(tool.id, color = theme.accentPrimary, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
            Text(tool.summary, color = theme.textPrimary, fontSize = 13.5.sp, lineHeight = 20.sp)
            Text("什么时候用：${tool.whenToUse}", color = theme.textSecondary, fontSize = 12.5.sp, lineHeight = 19.sp)
            Text("参数", color = theme.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 2.dp))
            if (tool.parameters.isEmpty()) {
                Text("无", color = theme.textSecondary, fontSize = 12.5.sp)
            } else {
                tool.parameters.forEach { p ->
                    Text("· ${p.name}（${if (p.required) "必填" else "可选"}）：${p.description}", color = theme.textSecondary, fontSize = 12.5.sp, lineHeight = 19.sp)
                }
            }
            Text("返回：${tool.result}", color = theme.textSecondary, fontSize = 12.5.sp, lineHeight = 19.sp)
            Text("边界：$liveNote", color = theme.textSecondary, fontSize = 12.5.sp, lineHeight = 19.sp)
            Box(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(theme.divider.copy(alpha = 0.35f)).padding(9.dp)) {
                Text("可以这样说：${tool.example}", color = theme.textPrimary, fontSize = 12.5.sp, lineHeight = 19.sp)
            }
        }
    }
}

@Composable
private fun ProfileField(label: String, placeholder: String, value: String, singleLine: Boolean = true, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(label, fontSize = 13.sp) },
        placeholder = { Text(placeholder, fontSize = 13.sp) },
        singleLine = singleLine,
        minLines = if (singleLine) 1 else 3,
        shape = RoundedCornerShape(10.dp),
        textStyle = androidx.compose.ui.text.TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    )
}

/** 生活档案与提示词：只采生活作息和照顾偏好，不重复问称呼身份；可选手改并受保护。 */
@Composable
fun MuseProfilePromptScreen(onBack: () -> Unit) {
    val theme = LocalRingTheme.current
    val context = LocalContext.current
    val state by MuseExperienceStore.state.collectAsState()
    val allowed by DeviceStatusPermissions.allowed.collectAsState()
    val enabledTools by MuseToolPermissionsStore.enabledTools.collectAsState()
    var editing by remember { mutableStateOf(false) }
    var askReplace by remember { mutableStateOf(false) }
    // 输入只改内存草稿，停顿 500ms 或离开页面时再落盘，避免每敲一个字都序列化整份档案。
    var draft by remember { mutableStateOf(state.profile) }
    var promptDraft by remember { mutableStateOf(state.customPrompt.orEmpty()) }
    val latestDraft by rememberUpdatedState(draft)
    val latestPromptDraft by rememberUpdatedState(promptDraft)
    val latestEditing by rememberUpdatedState(editing)
    val generated = MuseExperienceStore.buildPrompt(draft, allowed.map { it.key }.toSet(), enabledTools)
    val prompt = if (editing) promptDraft else (state.customPrompt ?: generated)
    fun update(block: (MuseLifeProfile) -> MuseLifeProfile) {
        draft = block(draft)
    }
    fun commitProfile() {
        if (draft != MuseExperienceStore.state.value.profile) MuseExperienceStore.updateProfile(draft)
    }
    LaunchedEffect(draft) {
        delay(500)
        commitProfile()
    }
    DisposableEffect(Unit) {
        onDispose {
            if (latestDraft != MuseExperienceStore.state.value.profile) {
                MuseExperienceStore.updateProfile(latestDraft)
            }
            if (latestEditing) {
                MuseExperienceStore.saveCustomPrompt(latestPromptDraft)
            }
        }
    }

    GuidePage(
        title = "我的偏好与提示词",
        subtitle = "这里只记录生活作息和希望被照顾的方式，不重复问你的称呼、身份或性格——那些以 Muse 已有的记忆为准。全部选填，只保存在本机。Nexus 不会后台发送提示词，需要你自己复制、回到 Muse 聊天框粘贴。",
        onBack = {
            commitProfile()
            if (editing) {
                MuseExperienceStore.saveCustomPrompt(promptDraft)
                editing = false
            }
            onBack()
        },
    ) {
        Text("一、作息与睡眠", color = theme.accentPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        ProfileField("平时大约几点起床", "例如：7:30", draft.usualWake) { v -> update { it.copy(usualWake = v) } }
        ProfileField("希望在几点左右起床", "例如：7:00；不要求可留空", draft.desiredWake) { v -> update { it.copy(desiredWake = v) } }
        ProfileField("平时大约几点睡觉", "例如：23:30", draft.usualSleep) { v -> update { it.copy(usualSleep = v) } }
        ProfileField("希望在几点左右睡觉", "例如：23:00；不要求可留空", draft.desiredSleep) { v -> update { it.copy(desiredSleep = v) } }
        ProfileField("午休或白天小憩", "例如：13:00-13:40 会午休，尽量别吵", draft.noonRest) { v -> update { it.copy(noonRest = v) } }

        Text("二、三餐与日常节律", color = theme.accentPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 4.dp))
        ProfileField("早餐时间", "例如：8:00 左右", draft.breakfast) { v -> update { it.copy(breakfast = v) } }
        ProfileField("午餐时间", "例如：12:00 左右", draft.lunch) { v -> update { it.copy(lunch = v) } }
        ProfileField("晚餐时间", "例如：18:30 左右", draft.dinner) { v -> update { it.copy(dinner = v) } }
        ProfileField("吃饭节奏与容易漏掉的餐", "例如：忙起来经常不吃早饭；吃饭比较快", draft.mealRhythm) { v -> update { it.copy(mealRhythm = v) } }
        ProfileField("喝水习惯", "例如：常忘记喝水，下午提醒我；不要每次只发一句多喝热水", draft.waterHabit) { v -> update { it.copy(waterHabit = v) } }
        ProfileField("久坐情况", "例如：一写代码就坐两小时，希望每 60 分钟轻提醒一次", draft.sittingHabit) { v -> update { it.copy(sittingHabit = v) } }

        Text("三、希望被怎样照顾", color = theme.accentPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = android_modifier_top())
        ProfileField("喜欢的提醒方式", "例如：日常主动提醒即可，语气简短；重要的事直接打电话", draft.reminderStyle) { v -> update { it.copy(reminderStyle = v) } }
        ProfileField("叫我起床的方式", "例如：先温柔一点，叫两次没反应就严格一些；必须把我叫醒", draft.wakeStyle) { v -> update { it.copy(wakeStyle = v) } }
        ProfileField("叫醒时我没接，希望怎么办", "例如：隔 5 分钟用闹钟唤醒模式再打，直到我接听或说不用再打；这只是给 Muse 的建议，不是 App 自动重拨", draft.missedWake, singleLine = false) { v -> update { it.copy(missedWake = v) } }
        ProfileField("希望安静的时段或情况", "例如：开会不方便接电话时先轻提醒；深夜除非紧急别主动来电", draft.quietPreference) { v -> update { it.copy(quietPreference = v) } }

        Text("四、自由补充", color = theme.accentPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 4.dp))
        ProfileField("还想让 Muse 知道的生活习惯", "只写生活作息或希望怎么被照顾，例如：周末会睡晚一点", draft.extra, singleLine = false) { v -> update { it.copy(extra = v) } }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("给 Muse 的提示词", color = theme.accentPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            if (state.customPrompt != null) Text("手动编辑版", color = theme.textSecondary, fontSize = 11.sp)
        }
        if (prompt.isBlank()) {
            Text("还没有填写任何内容，所以不会生成空模板或编造设定。填写上面任意一项后，这里会出现只在这台手机生成的提示词。", color = theme.textSecondary, fontSize = 13.sp, lineHeight = 20.sp)
        } else {
            Text("默认稿完全由当前档案与本机授权生成。点“编辑”可直接改字；手改版会单独保存，之后改档案不会悄悄覆盖它。", color = theme.textSecondary, fontSize = 12.5.sp, lineHeight = 19.sp)
            if (state.customPrompt != null) {
                Text("你正在使用手动编辑版。若档案有更新，默认稿不会自动替换它；需要你点“重新生成”并确认。", color = theme.accentAmber, fontSize = 12.sp, lineHeight = 18.sp)
            }
            Box(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color(0xFF11131A)).padding(14.dp)) {
                if (editing) {
                    androidx.compose.foundation.text.BasicTextField(
                        value = promptDraft,
                        onValueChange = { promptDraft = it },
                        modifier = Modifier.fillMaxWidth(),
                        textStyle = androidx.compose.ui.text.TextStyle(color = Color(0xFFE8EDF5), fontSize = 12.5.sp, lineHeight = 19.sp, fontFamily = FontFamily.Monospace),
                    )
                } else {
                    SelectionContainer {
                        Text(prompt, color = Color(0xFFE8EDF5), fontSize = 12.5.sp, lineHeight = 19.sp, fontFamily = FontFamily.Monospace)
                    }
                }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { copyPlainText(context, "给 Muse 的设定", prompt) },
                    enabled = prompt.isNotBlank(),
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = theme.accentPrimary,
                        contentColor = Color.White,
                        disabledContainerColor = theme.divider,
                        disabledContentColor = theme.textSecondary,
                    ),
                ) { Text("复制提示词", fontSize = 14.sp) }
                OutlinedButton(
                    onClick = {
                        if (editing) {
                            MuseExperienceStore.saveCustomPrompt(promptDraft)
                            editing = false
                        } else {
                            promptDraft = prompt
                            editing = true
                        }
                    },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Text(if (editing) "完成编辑" else "编辑", color = theme.textPrimary, fontSize = 14.sp)
                }
            }
            if (state.customPrompt != null) {
                OutlinedButton(
                    onClick = { askReplace = true },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                ) { Text("按当前档案重新生成（替换手改版）", color = theme.textPrimary, fontSize = 13.sp) }
            }
            Text("复制只写入本机剪贴板，既不自动发送也不保证 Muse 已记住。提示词里的“没接怎么办”只是给 Muse 的玩法建议，不是 App 的自动重拨承诺。", color = theme.textSecondary, fontSize = 12.sp, lineHeight = 18.sp)
        }
        if (askReplace) {
            AlertDialog(
                onDismissRequest = { askReplace = false },
                title = { Text("替换手动编辑版？") },
                text = { Text("重新生成会用当前档案的默认稿替换你手动改过的文字，且无法撤销。想保留手改版请点“保留”。") },
                confirmButton = { TextButton(onClick = { MuseExperienceStore.regenerate(); editing = false; promptDraft = ""; askReplace = false }) { Text("替换并生成") } },
                dismissButton = { TextButton(onClick = { askReplace = false }) { Text("保留手改版") } },
            )
        }
    }
}

private fun android_modifier_top(): Modifier = Modifier.padding(top = 4.dp)

/** 独立的手机状态权限页：每一项默认关闭、单独授权、逐项解释用途，可一键全部关闭。 */
@Composable
fun MuseDeviceStatusScreen(onBack: () -> Unit) {
    val theme = LocalRingTheme.current
    val context = LocalContext.current
    val allowed by DeviceStatusPermissions.allowed.collectAsState()
    val autoAttach by DeviceStatusPermissions.autoAttach.collectAsState()
    val enabledTools by MuseToolPermissionsStore.enabledTools.collectAsState()
    val statusToolEnabled = "nexus.status" in enabledTools
    GuidePage(
        title = "手机状态授权",
        subtitle = "Nexus 可以读取下面这些手机状态，但是否让 Muse 看到由你逐项决定。所有开关默认关闭；关掉的字段会从工具返回和自动附带里彻底消失，不会用 0 或 false 冒充。",
        onBack = onBack,
    ) {
        if (!statusToolEnabled) {
            LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
                Text(
                    text = "提示：主动查询工具 nexus.status 目前处于关闭状态，Muse 无法主动拉取这些字段（可在「工具隐私授权」中按需开启）。下方「发文字消息时附带手机状态」仍可独立控制。",
                    color = theme.accentAmber,
                    fontSize = 12.5.sp,
                    lineHeight = 19.sp,
                    modifier = Modifier.padding(14.dp),
                )
            }
        }
        DeviceStatusField.entries.groupBy { it.group }.forEach { (group, fields) ->
            Text(group, color = theme.accentPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 4.dp))
            LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp)) {
                    fields.forEach { field ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(field.label, color = theme.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                Text(field.explanation, color = theme.textSecondary, fontSize = 12.sp, lineHeight = 18.sp)
                                Text("返回字段：${field.key}", color = theme.textSecondary, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                            }
                            Switch(
                                checked = field in allowed,
                                onCheckedChange = { DeviceStatusPermissions.setAllowed(context, field, it) },
                                colors = RingSwitchColors(),
                            )
                        }
                    }
                }
            }
        }
        LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text("发文字消息时附带手机状态", color = theme.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text("独立开关，默认关闭。仅影响你主动发送的普通文字消息；只附带已授权的电量/充电、屏幕或锁屏、网络粗分类及响铃/音频/媒体场景状态。型号、系统版本、统计数绝不自动附带，语音消息和系统消息也不附带。", color = theme.textSecondary, fontSize = 12.sp, lineHeight = 18.sp)
                    }
                    Switch(
                        checked = autoAttach,
                        onCheckedChange = { DeviceStatusPermissions.setAutoAttach(context, it) },
                        colors = RingSwitchColors(),
                    )
                }
                if (autoAttach && allowed.isEmpty()) {
                    Text("现在没有授权任何状态字段，所以不会附带任何内容。", color = theme.accentAmber, fontSize = 12.sp, lineHeight = 18.sp)
                }
                Text("主动问 Muse“看看手机状态”只返回你在上面授权的字段；自动附带和主动查询互不替代。Nexus 聊天页会自动折叠这条状态前缀，但在 Muse 官方端仍会显示完整发出文本；如已开启 nexus.status 工具，日常可关闭此自动附带开关。", color = theme.textSecondary, fontSize = 12.sp, lineHeight = 18.sp)
            }
        }
        OutlinedButton(
            onClick = {
                DeviceStatusPermissions.revokeAll(context)
                DeviceStatusPermissions.setAutoAttach(context, false)
            },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(10.dp),
        ) { Text("一键关闭全部状态授权与自动附带", color = theme.textPrimary, fontSize = 13.sp) }
        Text("关闭授权不会删除通知转发的本地配置，也不会影响已经配对的官方 Muse 通道。", color = theme.textSecondary, fontSize = 12.sp, lineHeight = 18.sp)
    }
}

/** 初始化引导最后一步：先把“Muse 能做什么、怎么定制”讲清，再让用户进入应用。 */
@Composable
fun MuseOnboardingIntro(onOpenGuide: () -> Unit, onOpenProfile: () -> Unit) {
    val theme = LocalRingTheme.current
    Text("最后，认识你的 Muse 助手", color = theme.textPrimary, fontSize = 24.sp, fontWeight = FontWeight.Bold)
    Text("Nexus 提供 ${MuseToolCatalog.tools.size} 项手机端工具，支持在「设置 → Muse 管家 → 工具隐私授权」中按需逐项开关（默认开启核心提醒、语音、文件与来电，关闭设备读取与系统控制）：", color = theme.textSecondary, fontSize = 14.sp, lineHeight = 21.sp)
    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            MuseToolCatalog.groups.forEach { group ->
                val items = MuseToolCatalog.tools.filter { it.group == group }
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("${group} · ${items.size} 项", color = theme.accentPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Text(items.joinToString("、") { it.name }, color = theme.textPrimary, fontSize = 13.5.sp, lineHeight = 20.sp)
                }
            }
        }
    }
    Text("每一项怎么用、需要什么、做不到什么，都写在应用内工具手册里，之后随时可以在「设置 → Muse 管家」重新打开。", color = theme.textSecondary, fontSize = 13.sp, lineHeight = 20.sp)
    OutlinedButton(onClick = onOpenGuide, modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(10.dp)) {
        Text("查看 Muse 工具手册", color = theme.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
        Text("想让 Muse 按你的节奏照顾你？可以顺手填一份生活作息与照顾偏好，Nexus 只在本机生成提示词。完全可选，之后也能在设置里慢慢改。", color = theme.textSecondary, fontSize = 13.sp, lineHeight = 20.sp)
    OutlinedButton(onClick = onOpenProfile, modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(10.dp)) {
        Text("定制偏好并生成提示词（可选）", color = theme.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
        Text("偏好只保存在本机。提示词生成后需要你亲手复制，回到 Muse 聊天框粘贴给它，Muse 才会记住；Nexus 不会自动发送，也不做自动重拨。", color = theme.textSecondary, fontSize = 12.sp, lineHeight = 18.sp)
}

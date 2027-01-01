package dev.ringagent.root

import android.content.Context
import android.media.AudioManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

/**
 * 手机 Root 环境检测结果（完全与核心模块隔离，无 Root 机型安全返回 unavailable）。
 */
data class RootStatus(
    val available: Boolean,
    val detail: String,
)

/**
 * 一键满血守护执行报告。
 */
data class RootGuardReport(
    val success: Boolean,
    val appliedSteps: List<String>,
    val summary: String,
)

/**
 * 可独立开关的透明 Root 增强规则清单。
 * 每项均明确标出作用与底层系统命令，支持单独开启、单独撤销以及实时状态回读。
 */
enum class RootGuardRule(
    val title: String,
    val description: String,
    val commandHint: String,
) {
    DOZE_WHITELIST(
        title = "电池 Doze 休眠白名单",
        description = "防止息屏深度休眠后系统断网杀掉官方加密长连接。",
        commandHint = "dumpsys deviceidle whitelist",
    ),
    RUN_IN_BACKGROUND(
        title = "后台常驻运行放行",
        description = "允许应用在后台持续收发云端消息与来电指令。",
        commandHint = "appops RUN_IN_BACKGROUND",
    ),
    RUN_ANY_IN_BACKGROUND(
        title = "解除后台冻结限制",
        description = "防止系统墓碑机制挂起进程，确保随时响应主动来电。",
        commandHint = "appops RUN_ANY_IN_BACKGROUND",
    ),
    SYSTEM_ALERT_WINDOW(
        title = "自动授予悬浮窗权限",
        description = "直接放行顶部灵动岛悬浮窗，免去手动翻找系统设置。",
        commandHint = "appops SYSTEM_ALERT_WINDOW",
    ),
    POST_NOTIFICATION(
        title = "自动授予通知权限",
        description = "确保前台保活通知与来电提醒不会被系统静默拦截。",
        commandHint = "appops POST_NOTIFICATION",
    ),
    USE_FULL_SCREEN_INTENT(
        title = "自动授予锁屏全屏来电",
        description = "允许在黑屏或锁屏状态下直接亮屏弹出全屏来电界面。",
        commandHint = "appops USE_FULL_SCREEN_INTENT",
    ),
    NOTIFICATION_LISTENER(
        title = "自动开启通知白名单监听",
        description = "自动激活通知使用权，覆盖重装后无需再手动勾选。",
        commandHint = "cmd notification allow_listener",
    ),
}

/**
 * 灵响可选 Root 增强插件（专为 KernelSU / Magisk / ColorOS 透明保活设计）。
 *
 * 严格遵循开源解耦与权限透明原则：
 * - 无 Root 手机不调用任何特权命令，完全不影响核心功能；
 * - 已 Root 手机可逐项查看每条规则在系统中的实时生效状态，并独立开启或撤销。
 */
object RootGuardManager {

    private const val PREFS_NAME = "ringagent_p0_prefs"
    private const val KEY_FORCE_UNMUTE_ALARM = "root_force_unmute_alarm"

    fun isForceUnmuteAlarmEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_FORCE_UNMUTE_ALARM, false)

    fun setForceUnmuteAlarmEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_FORCE_UNMUTE_ALARM, enabled)
            .apply()
    }

    /** 检测当前设备是否已向本应用授予 su / KernelSU / Magisk Root 权限。 */
    suspend fun checkRootStatus(): RootStatus = withContext(Dispatchers.IO) {
        val (code, out) = runSuScript("id")
        if (code == 0 && out.contains("uid=0")) {
            RootStatus(available = true, detail = "已获取 Root 特权（KernelSU / Magisk 可用）")
        } else {
            RootStatus(available = false, detail = "未检测到 Root 权限（无 Root 模式正常运行中）")
        }
    }

    /** 通过单次 su 脚本实测读取全部 7 项 Root 增强规则在当前系统中的真实生效状态。 */
    suspend fun inspectRuleStates(
        packageName: String,
        notifListenerComponent: String,
    ): Map<RootGuardRule, Boolean> = withContext(Dispatchers.IO) {
        val script = """
            echo "===DOZE==="
            dumpsys deviceidle whitelist 2>/dev/null | grep -F "$packageName"
            echo "===APPOPS==="
            appops get $packageName RUN_IN_BACKGROUND 2>/dev/null
            appops get $packageName RUN_ANY_IN_BACKGROUND 2>/dev/null
            appops get $packageName SYSTEM_ALERT_WINDOW 2>/dev/null
            appops get $packageName POST_NOTIFICATION 2>/dev/null
            appops get $packageName USE_FULL_SCREEN_INTENT 2>/dev/null
            echo "===NOTIF==="
            settings get secure enabled_notification_listeners 2>/dev/null
        """.trimIndent()
        val (code, out) = runSuScript(script)
        if (code != 0 && out.isBlank()) {
            return@withContext RootGuardRule.entries.associateWith { false }
        }

        val dozeSection = out.substringAfter("===DOZE===", "").substringBefore("===APPOPS===")
        val appopsSection = out.substringAfter("===APPOPS===", "").substringBefore("===NOTIF===")
        val notifSection = out.substringAfter("===NOTIF===", "")

        fun appOpAllowed(op: String): Boolean {
            val line = appopsSection.lineSequence().firstOrNull { it.contains(op) }.orEmpty()
            return line.contains(": allow", ignoreCase = true)
        }

        mapOf(
            RootGuardRule.DOZE_WHITELIST to dozeSection.contains(packageName),
            RootGuardRule.RUN_IN_BACKGROUND to appOpAllowed("RUN_IN_BACKGROUND"),
            RootGuardRule.RUN_ANY_IN_BACKGROUND to appOpAllowed("RUN_ANY_IN_BACKGROUND"),
            RootGuardRule.SYSTEM_ALERT_WINDOW to appOpAllowed("SYSTEM_ALERT_WINDOW"),
            RootGuardRule.POST_NOTIFICATION to appOpAllowed("POST_NOTIFICATION"),
            RootGuardRule.USE_FULL_SCREEN_INTENT to appOpAllowed("USE_FULL_SCREEN_INTENT"),
            RootGuardRule.NOTIFICATION_LISTENER to (
                notifSection.contains(notifListenerComponent) ||
                    notifSection.contains("$packageName/.RingNotificationListenerService")
                ),
        )
    }

    /** 单独开启或撤销某一项 Root 增强规则。 */
    suspend fun setRuleEnabled(
        rule: RootGuardRule,
        enabled: Boolean,
        packageName: String,
        notifListenerComponent: String,
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        val cmd = buildRuleCommand(rule, enabled, packageName, notifListenerComponent)
        val (code, out) = runSuScript("$cmd >/dev/null 2>&1 && echo OK || echo FAIL")
        if (code == 0 && out.contains("OK")) {
            Result.success(enabled)
        } else {
            Result.failure(IllegalStateException("执行失败（${rule.title}）：${out.ifBlank { "Root 命令未通过" }}"))
        }
    }

    /**
     * 一键开启全部 7 项保活与权限规则（也可通过上方逐项开关单独控制）。
     */
    suspend fun applyFullBloodGuard(
        packageName: String,
        notifListenerComponent: String,
    ): RootGuardReport = withContext(Dispatchers.IO) {
        val rules = RootGuardRule.entries
        val script = buildString {
            rules.forEachIndexed { idx, rule ->
                append(buildRuleCommand(rule, true, packageName, notifListenerComponent))
                append(" >/dev/null 2>&1 && echo OK_$idx || echo FAIL_$idx\n")
            }
        }
        val (exitCode, output) = runSuScript(script)
        if (exitCode != 0 && output.isBlank()) {
            return@withContext RootGuardReport(
                success = false,
                appliedSteps = emptyList(),
                summary = "Root 授权未通过，请在 KernelSU / Magisk 管理器中允许灵响获取超级用户权限",
            )
        }

        val okList = mutableListOf<String>()
        rules.forEachIndexed { idx, rule ->
            if (output.contains("OK_$idx")) {
                okList.add(rule.title)
            }
        }

        RootGuardReport(
            success = okList.isNotEmpty(),
            appliedSteps = okList,
            summary = if (okList.size == rules.size) {
                "全部 ${rules.size} 项守护规则已生效！"
            } else {
                "已生效 ${okList.size}/${rules.size} 项：${okList.joinToString("、")}"
            },
        )
    }

    /**
     * 在 `alarm_wakeup` 强力叫醒模式下，若用户主动开启了防静音开关，自动抬升闹钟/铃声音量至安全可听水平。
     */
    fun boostAlarmVolumeIfEnabled(context: Context) {
        if (!isForceUnmuteAlarmEnabled(context)) return
        runCatching {
            val am = context.getSystemService(AudioManager::class.java) ?: return
            val maxAlarm = am.getStreamMaxVolume(AudioManager.STREAM_ALARM)
            val targetAlarm = (maxAlarm * 0.75f).toInt().coerceAtLeast(1)
            if (am.getStreamVolume(AudioManager.STREAM_ALARM) < targetAlarm) {
                am.setStreamVolume(AudioManager.STREAM_ALARM, targetAlarm, 0)
            }
        }
    }

    private fun buildRuleCommand(
        rule: RootGuardRule,
        enabled: Boolean,
        packageName: String,
        notifListenerComponent: String,
    ): String {
        val opMode = if (enabled) "allow" else "default"
        return when (rule) {
            RootGuardRule.DOZE_WHITELIST ->
                if (enabled) "dumpsys deviceidle whitelist +$packageName" else "dumpsys deviceidle whitelist -$packageName"
            RootGuardRule.RUN_IN_BACKGROUND -> "appops set $packageName RUN_IN_BACKGROUND $opMode"
            RootGuardRule.RUN_ANY_IN_BACKGROUND -> "appops set $packageName RUN_ANY_IN_BACKGROUND $opMode"
            RootGuardRule.SYSTEM_ALERT_WINDOW -> "appops set $packageName SYSTEM_ALERT_WINDOW $opMode"
            RootGuardRule.POST_NOTIFICATION -> "appops set $packageName POST_NOTIFICATION $opMode"
            RootGuardRule.USE_FULL_SCREEN_INTENT -> "appops set $packageName USE_FULL_SCREEN_INTENT $opMode"
            RootGuardRule.NOTIFICATION_LISTENER ->
                if (enabled) "cmd notification allow_listener $notifListenerComponent"
                else "cmd notification disallow_listener $notifListenerComponent"
        }
    }

    private fun runSuScript(script: String): Pair<Int, String> {
        return runCatching {
            val proc = ProcessBuilder("su").redirectErrorStream(true).start()
            proc.outputStream.bufferedWriter().use { writer ->
                writer.write(script)
                writer.write("\nexit\n")
                writer.flush()
            }
            val finished = proc.waitFor(8, TimeUnit.SECONDS)
            if (!finished) {
                proc.destroyForcibly()
                return@runCatching -1 to "timeout"
            }
            val out = BufferedReader(InputStreamReader(proc.inputStream)).use { it.readText() }
            proc.exitValue() to out.trim()
        }.getOrElse { err ->
            -1 to (err.message ?: "su failed")
        }
    }
}

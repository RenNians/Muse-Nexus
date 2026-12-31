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
 * 灵响可选 Root 增强插件（专为 KernelSU / Magisk / ColorOS 满血保活设计）。
 *
 * 严格遵循开源解耦原则：
 * - 无 Root 手机不调用任何特权命令，完全不影响 85%+ 核心功能；
 * - 有 Root 手机支持一键完成 ColorOS 省电白名单、后台不限制、悬浮窗、锁屏全屏来电与通知监听授权，
 *   并在强力叫醒模式下可选自动解除静音。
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

    /**
     * 一键执行 ColorOS / Android 14–16 满血守护配置：
     * 电池 Doze 白名单 + 后台无限制 + 全局灵动岛悬浮窗 + 锁屏全屏来电 + 通知白名单监听权限。
     */
    suspend fun applyFullBloodGuard(
        packageName: String,
        notifListenerComponent: String,
    ): RootGuardReport = withContext(Dispatchers.IO) {
        val commands = listOf(
            "电池 Doze 白名单" to "dumpsys deviceidle whitelist +$packageName",
            "后台常驻放行" to "appops set $packageName RUN_IN_BACKGROUND allow",
            "任意后台保活" to "appops set $packageName RUN_ANY_IN_BACKGROUND allow",
            "灵动岛悬浮窗权限" to "appops set $packageName SYSTEM_ALERT_WINDOW allow",
            "通知发送权限" to "appops set $packageName POST_NOTIFICATION allow",
            "锁屏全屏来电权限" to "appops set $packageName USE_FULL_SCREEN_INTENT allow",
            "通知白名单监听" to "cmd notification allow_listener $notifListenerComponent",
        )

        val script = buildString {
            commands.forEachIndexed { idx, (_, cmd) ->
                append(cmd)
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
        commands.forEachIndexed { idx, (label, _) ->
            if (output.contains("OK_$idx")) {
                okList.add(label)
            }
        }

        RootGuardReport(
            success = okList.isNotEmpty(),
            appliedSteps = okList,
            summary = if (okList.size == commands.size) {
                "全部 ${commands.size} 项满血守护规则已生效！"
            } else {
                "已生效 ${okList.size}/${commands.size} 项：${okList.joinToString("、")}"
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

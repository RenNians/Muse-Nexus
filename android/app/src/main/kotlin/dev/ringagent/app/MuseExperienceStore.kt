package dev.ringagent.app

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/**
 * 只保存在本机的“生活作息与手机工具使用习惯”。
 *
 * 这里刻意不采集称呼、身份、性格等档案信息：那些属于 Muse 官方已有的记忆，
 * 本应用只补充生活节奏与工具偏好，避免让用户重复填写或替 Muse 编造人设。
 */
data class MuseLifeProfile(
    // 一、作息与睡眠
    val usualWake: String = "",
    val desiredWake: String = "",
    val usualSleep: String = "",
    val desiredSleep: String = "",
    val noonRest: String = "",
    // 二、三餐与日常节律
    val breakfast: String = "",
    val lunch: String = "",
    val dinner: String = "",
    val mealRhythm: String = "",
    val waterHabit: String = "",
    val sittingHabit: String = "",
    // 三、希望被怎样照顾
    val reminderStyle: String = "",
    val wakeStyle: String = "",
    val missedWake: String = "",
    val quietPreference: String = "",
    // 四、自由补充
    val extra: String = "",
) {
    fun isBlank(): Boolean = listOf(
        usualWake, desiredWake, usualSleep, desiredSleep, noonRest, breakfast, lunch, dinner, mealRhythm,
        waterHabit, sittingHabit, reminderStyle, wakeStyle, missedWake, quietPreference, extra,
    ).all { it.isBlank() }
}

data class MuseExperienceState(
    val profile: MuseLifeProfile = MuseLifeProfile(),
    /** 非空表示用户手动改过提示词；它独立保存，不随手改档案或重新生成而被覆盖。 */
    val customPrompt: String? = null,
)

object MuseExperienceStore {
    private const val PREFS = "muse_experience_v2"
    private const val KEY_PROFILE = "profile_json"
    private const val KEY_CUSTOM_PROMPT = "custom_prompt"
    private val _state = MutableStateFlow(MuseExperienceState())
    val state: StateFlow<MuseExperienceState> = _state.asStateFlow()
    private var appContext: Context? = null

    @Synchronized
    fun init(context: Context) {
        if (appContext != null) return
        val app = context.applicationContext
        appContext = app
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val profile = runCatching { parseProfile(JSONObject(prefs.getString(KEY_PROFILE, "{}") ?: "{}")) }
            .getOrDefault(MuseLifeProfile())
        val custom = prefs.getString(KEY_CUSTOM_PROMPT, null)?.takeIf { it.isNotBlank() }
        _state.value = MuseExperienceState(profile, custom)
    }

    @Synchronized
    fun updateProfile(profile: MuseLifeProfile) {
        val ctx = appContext ?: return
        // 改档案只更新档案；手改版提示词保持原样，等待用户明确决定是否替换。
        _state.value = _state.value.copy(profile = profile)
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_PROFILE, toJson(profile).toString()).apply()
    }

    @Synchronized
    fun clearProfile() = updateProfile(MuseLifeProfile())

    @Synchronized
    fun saveCustomPrompt(text: String) {
        val ctx = appContext ?: return
        // 只保存与自动生成稿不同的内容为手改版；改回空或改回原稿则恢复跟随档案。
        val auto = buildPrompt(_state.value.profile, authorizedStatusKeys())
        val value = text.takeIf { it.isNotBlank() && it != auto }
        _state.value = _state.value.copy(customPrompt = value)
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .apply { if (value == null) remove(KEY_CUSTOM_PROMPT) else putString(KEY_CUSTOM_PROMPT, value) }.apply()
    }

    /** 丢弃手改版，按当前档案重新生成。调用方在存在手改版时应先让用户确认替换。 */
    @Synchronized
    fun regenerate() = saveCustomPrompt("")

    fun currentPrompt(): String = _state.value.customPrompt ?: buildPrompt(_state.value.profile, authorizedStatusKeys())

    private fun authorizedStatusKeys(): Set<String> = DeviceStatusPermissions.allowed.value.map { it.key }.toSet()

    private fun parseProfile(o: JSONObject) = MuseLifeProfile(
        usualWake = o.optString("usualWake"), desiredWake = o.optString("desiredWake"),
        usualSleep = o.optString("usualSleep"), desiredSleep = o.optString("desiredSleep"),
        noonRest = o.optString("noonRest"), breakfast = o.optString("breakfast"), lunch = o.optString("lunch"),
        dinner = o.optString("dinner"), mealRhythm = o.optString("mealRhythm"), waterHabit = o.optString("waterHabit"),
        sittingHabit = o.optString("sittingHabit"), reminderStyle = o.optString("reminderStyle"),
        wakeStyle = o.optString("wakeStyle"), missedWake = o.optString("missedWake"),
        quietPreference = o.optString("quietPreference"), extra = o.optString("extra"),
    )

    private fun toJson(p: MuseLifeProfile) = JSONObject()
        .put("usualWake", p.usualWake).put("desiredWake", p.desiredWake)
        .put("usualSleep", p.usualSleep).put("desiredSleep", p.desiredSleep).put("noonRest", p.noonRest)
        .put("breakfast", p.breakfast).put("lunch", p.lunch).put("dinner", p.dinner)
        .put("mealRhythm", p.mealRhythm).put("waterHabit", p.waterHabit).put("sittingHabit", p.sittingHabit)
        .put("reminderStyle", p.reminderStyle).put("wakeStyle", p.wakeStyle).put("missedWake", p.missedWake)
        .put("quietPreference", p.quietPreference).put("extra", p.extra)

    /**
     * 纯函数：完全未填写时返回空字符串（不生成空模板）；只输出用户写了的行，不编造内容。
     * 开头固定边界说明，工具段只描述真实可用能力，不承诺 App 会自动重拨或自动发送。
     */
    fun buildPrompt(
        p: MuseLifeProfile,
        authorizedStatusFields: Set<String> = emptySet(),
    ): String {
        if (p.isBlank()) return ""
        fun v(s: String) = s.trim()
        return buildString {
            appendLine("以下只补充我的生活作息和手机工具使用习惯；关于我的称呼、身份和性格偏好，以你已有的记忆为准。")
            val rhythm = buildList {
                if (v(p.usualWake).isNotEmpty()) add("- 我平时大约 ${v(p.usualWake)} 起床。")
                if (v(p.desiredWake).isNotEmpty()) add("- 我希望在 ${v(p.desiredWake)} 左右起床。")
                if (v(p.usualSleep).isNotEmpty()) add("- 我平时大约 ${v(p.usualSleep)} 睡觉。")
                if (v(p.desiredSleep).isNotEmpty()) add("- 我希望在 ${v(p.desiredSleep)} 左右睡觉。")
                if (v(p.noonRest).isNotEmpty()) add("- 午休或白天休息：${v(p.noonRest)}。")
                if (v(p.breakfast).isNotEmpty()) add("- 早餐时间：${v(p.breakfast)}。")
                if (v(p.lunch).isNotEmpty()) add("- 午餐时间：${v(p.lunch)}。")
                if (v(p.dinner).isNotEmpty()) add("- 晚餐时间：${v(p.dinner)}。")
                if (v(p.mealRhythm).isNotEmpty()) add("- 吃饭节奏与容易漏掉的餐：${v(p.mealRhythm)}。")
                if (v(p.waterHabit).isNotEmpty()) add("- 喝水习惯与希望被提醒的方式：${v(p.waterHabit)}。")
                if (v(p.sittingHabit).isNotEmpty()) add("- 久坐情况与希望被提醒的方式：${v(p.sittingHabit)}。")
            }
            if (rhythm.isNotEmpty()) {
                appendLine()
                appendLine("## 我的生活节奏")
                rhythm.forEach { appendLine(it) }
            }
            val care = buildList {
                if (v(p.reminderStyle).isNotEmpty()) add("- 提醒方式：${v(p.reminderStyle)}。")
                if (v(p.wakeStyle).isNotEmpty()) add("- 叫我起床时：${v(p.wakeStyle)}。")
                if (v(p.missedWake).isNotEmpty()) add("- 叫我起床而我没有接听时，我希望你这样处理：${v(p.missedWake)}。")
                if (v(p.quietPreference).isNotEmpty()) add("- 我方便接电话或希望安静的情况：${v(p.quietPreference)}。")
            }
            if (care.isNotEmpty()) {
                appendLine()
                appendLine("## 沟通与提醒偏好")
                care.forEach { appendLine(it) }
                appendLine("- 这些是日常相处偏好；如果我临时说在忙、取消或不用再提醒，以我当下的话为准。")
            }
            appendLine()
            appendLine("## 工具玩法建议")
        appendLine("- 你可以直接调用 Nexus 注册给你的真实手机工具，不需要写代码或脚本。可用工具：")
            appendLine("  - nexus.set_alarm：创建手机系统闹钟；参数 hour（0–23）、minute（0–59），可选 message（闹钟备注）。")
            appendLine("  - nexus.ring：让我的手机弹出全屏来电，接起后可与你实时语音；可选 caller_name、greeting_text，mode 填 normal 或 alarm_wakeup。")
            appendLine("  - nexus.alert：在手机顶部灵动岛显示短暂提醒卡片；必填 title、message，可选 accent（sky/emerald/amber/rose）、duration_sec（3–15 秒）。")
            appendLine("  - nexus.status：查手机状态；它只会返回我授权的字段：${if (authorizedStatusFields.isEmpty()) "目前没有授权任何字段，不要猜测数值" else authorizedStatusFields.joinToString("、")}。")
            appendLine("  - nexus.open_app：按应用名称或包名打开手机上已安装的应用；参数 app。")
            appendLine("  - nexus.set_clipboard：把文字放进我的手机剪贴板；参数 text，可选 label。")
        appendLine("  - nexus.send_voice：在 Nexus 对话里留下可播放的语音消息；可传 text，以及官方音频 message_id 或内联 audio_base64，或直接调用以标记接下来的回复。")
            appendLine("  - nexus.send_file：把文件或图片送到手机灵动岛；必填带扩展名的 file_name，再按需传 url、content_base64、mime_type、size_bytes、caption。小文件按我的设置自动保存，超限会请求确认。它只负责把文件送到我手机，不等于发到别的聊天软件。")
            appendLine("- 需要真正准时响铃时优先用系统闹钟；想让我立刻注意到时可以按上面的偏好考虑来电；普通轻提醒可用灵动岛卡片。")
            if (v(p.desiredWake).isNotEmpty() || v(p.wakeStyle).isNotEmpty() || v(p.missedWake).isNotEmpty()) {
                appendLine("- 叫我起床时可以配合使用系统闹钟与 nexus.ring 的 alarm_wakeup 模式；是否再次呼叫由你根据我写的情况自行判断，不是 App 的自动重拨功能。")
            }
            appendLine("- 工具是否可用、是否成功，以真实调用结果为准；没做过的事不要假装做过，失败了如实告诉我。")
            if (v(p.extra).isNotEmpty()) {
                appendLine()
                appendLine("## 补充")
                appendLine(v(p.extra).replace("\n", "\n"))
            }
        }.trimEnd()
    }
}

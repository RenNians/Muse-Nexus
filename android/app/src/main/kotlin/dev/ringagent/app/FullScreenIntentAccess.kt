package dev.ringagent.app

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

/**
 * 查询全屏来电（全屏 Intent）权限的真实授权状态。
 *
 * Android 14 起系统允许用户单独关闭全屏通知，不能再假设清单声明即已授权。
 */
object FullScreenIntentAccess {
    fun isGranted(context: Context): Boolean {
        val appContext = context.applicationContext
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            appContext.getSystemService(NotificationManager::class.java)?.canUseFullScreenIntent() == true
        } else {
            ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.USE_FULL_SCREEN_INTENT,
            ) == PackageManager.PERMISSION_GRANTED
        }
    }
}

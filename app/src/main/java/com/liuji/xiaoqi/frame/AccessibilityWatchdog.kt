package com.liuji.xiaoqi.frame

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.content.getSystemService
import com.liuji.xiaoqi.R
import com.liuji.xiaoqi.log.AppLog

/**
 * 巡检无障碍「假开着」：Secure 名单仍开，但服务未真正绑定。
 * 开机延迟检查 + App 回前台检查；恢复连接后清除通知。
 */
object AccessibilityWatchdog {
    private const val TAG = "A11yWatchdog"
    private const val CHANNEL_ID = "accessibility_watchdog"
    private const val NOTIFICATION_ID = 42_017
    private const val PREFS = "a11y_watchdog"
    private const val KEY_LAST_NOTIFY_AT = "last_stale_notify_at"
    private const val MIN_NOTIFY_INTERVAL_MS = 30L * 60L * 1000L
    const val BOOT_CHECK_DELAY_MS = 25_000L

    /** ViewModel 注册：服务真正连上时立刻刷新 UI，不必等下一次 onResume */
    @Volatile
    var onServiceConnectedListener: (() -> Unit)? = null

    data class Snapshot(
        val listed: Boolean,
        val operational: Boolean,
        val stale: Boolean,
        val legacyListed: Boolean,
    )

    fun snapshot(context: Context): Snapshot {
        val listed = FrameCaptureAccessibilityService.isListedInSecureSettings(context)
        val operational = FrameCaptureAccessibilityService.isOperational(context)
        return Snapshot(
            listed = listed,
            operational = operational,
            stale = listed && !operational,
            legacyListed = FrameCaptureAccessibilityService.isLegacyServiceListed(context),
        )
    }

    fun onServiceConnected(context: Context) {
        clearStaleNotification(context.applicationContext)
        onServiceConnectedListener?.invoke()
    }

    /**
     * @param forceNotify 开机等场景忽略间隔，必须提醒
     * @return 当前是否处于假开着
     */
    fun checkAndNotify(context: Context, forceNotify: Boolean = false): Boolean {
        val app = context.applicationContext
        val snap = snapshot(app)
        if (!snap.stale) {
            clearStaleNotification(app)
            return false
        }
        AppLog.w(TAG, "stale accessibility: listed but not bound")
        if (forceNotify || shouldNotify(app)) {
            showStaleNotification(app)
            markNotified(app)
        }
        return true
    }

    fun clearStaleNotification(context: Context) {
        val nm = context.getSystemService<NotificationManager>() ?: return
        nm.cancel(NOTIFICATION_ID)
    }

    private fun shouldNotify(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val last = prefs.getLong(KEY_LAST_NOTIFY_AT, 0L)
        return System.currentTimeMillis() - last >= MIN_NOTIFY_INTERVAL_MS
    }

    private fun markNotified(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putLong(KEY_LAST_NOTIFY_AT, System.currentTimeMillis())
            .apply()
    }

    private fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService<NotificationManager>() ?: return
        val existing = nm.getNotificationChannel(CHANNEL_ID)
        if (existing != null) return
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                "无障碍状态",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "画面记录无障碍失效时提醒重新开启"
            },
        )
    }

    private fun showStaleNotification(context: Context) {
        ensureChannel(context)
        val settingsPi = PendingIntent.getActivity(
            context,
            0,
            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("无障碍已失效，请重新开启")
            .setContentText("开关可能仍显示开启。请到系统无障碍中关掉再打开「留迹画面记录」。")
            .setStyle(
                NotificationCompat.BigTextStyle().bigText(
                    "系统名单里仍开着，但服务未真正连接，画面记录已暂停。" +
                        "请打开无障碍设置，找到「留迹画面记录」，先关闭再打开一次。",
                ),
            )
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(settingsPi)
            .addAction(0, "去设置", settingsPi)
            .build()
        val nm = context.getSystemService<NotificationManager>() ?: return
        nm.notify(NOTIFICATION_ID, notification)
    }
}

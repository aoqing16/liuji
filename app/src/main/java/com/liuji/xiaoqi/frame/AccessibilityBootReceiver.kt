package com.liuji.xiaoqi.frame

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.liuji.xiaoqi.log.AppLog

/**
 * 开机 / 应用更新后入队延迟巡检：无障碍是否「假开着」。
 */
class AccessibilityBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED &&
            action != Intent.ACTION_LOCKED_BOOT_COMPLETED &&
            action != Intent.ACTION_MY_PACKAGE_REPLACED
        ) {
            return
        }
        AppLog.i(TAG, "enqueue a11y check after $action")
        AccessibilityCheckWorker.enqueueDelayed(context.applicationContext)
    }

    companion object {
        private const val TAG = "A11yBoot"
    }
}

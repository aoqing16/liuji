package com.liuji.xiaoqi.frame

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.liuji.xiaoqi.log.AppLog
import java.util.concurrent.TimeUnit

/** 延迟巡检无障碍假开着（开机 / 更新后由 [AccessibilityBootReceiver] 入队）。 */
class AccessibilityCheckWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        AppLog.i(TAG, "running delayed a11y check")
        AccessibilityWatchdog.checkAndNotify(applicationContext, forceNotify = true)
        return Result.success()
    }

    companion object {
        private const val TAG = "A11yCheckWorker"
        private const val UNIQUE_WORK = "a11y_stale_check"

        fun enqueueDelayed(context: Context, delayMs: Long = AccessibilityWatchdog.BOOT_CHECK_DELAY_MS) {
            val req = OneTimeWorkRequestBuilder<AccessibilityCheckWorker>()
                .setInitialDelay(delayMs.coerceAtLeast(1_000L), TimeUnit.MILLISECONDS)
                .build()
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                UNIQUE_WORK,
                ExistingWorkPolicy.REPLACE,
                req,
            )
        }
    }
}

package com.liuji.xiaoqi.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKeys
import com.liuji.xiaoqi.log.AppLog
import java.security.KeyStore

/**
 * 加密偏好的打开入口。
 *
 * 密文文件可被换机 / 备份恢复搬走，但 Keystore 主密钥绑定原设备硬件无法迁移；
 * 二者不匹配时 EncryptedSharedPreferences.create 会抛异常，必须自愈而不是崩溃。
 */
object SecurePrefs {
    private const val TAG = "SecurePrefs"
    private const val MASTER_KEY_ALIAS = "_androidx_security_master_key_"

    /** 串行化：多线程同时发现损坏时，并发删建会互相覆盖对方刚生成的 keyset */
    @Synchronized
    fun open(context: Context, name: String): SharedPreferences {
        val app = context.applicationContext
        runCatching { return create(app, name) }
            .onFailure { AppLog.w(TAG, "$name 无法解密，重建配置", it) }

        app.deleteSharedPreferences(name)
        runCatching { return create(app, name) }
            .onFailure { AppLog.w(TAG, "$name 重建失败，主密钥不可用，重置主密钥", it) }

        // 主密钥失效时其它加密文件同样读不出，会在各自打开时走同一自愈流程
        deleteMasterKey()
        app.deleteSharedPreferences(name)
        return runCatching { create(app, name) }.getOrElse {
            AppLog.e(TAG, "$name Keystore 不可用，退回普通存储", it)
            app.getSharedPreferences("${name}_plain", Context.MODE_PRIVATE)
        }
    }

    private fun create(app: Context, name: String): SharedPreferences {
        val masterKeyAlias = MasterKeys.getOrCreate(MasterKeys.AES256_GCM_SPEC)
        return EncryptedSharedPreferences.create(
            name,
            masterKeyAlias,
            app,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

    private fun deleteMasterKey() {
        runCatching {
            KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
                .deleteEntry(MASTER_KEY_ALIAS)
        }.onFailure { AppLog.w(TAG, "删除主密钥失败", it) }
    }
}

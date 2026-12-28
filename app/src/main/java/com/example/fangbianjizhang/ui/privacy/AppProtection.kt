package com.example.fangbianjizhang.ui.privacy

import android.app.Activity
import android.app.KeyguardManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.util.AtomicFile
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File

internal class AppProtection(private val activity: ComponentActivity) {
    private val keyguard = activity.getSystemService(KeyguardManager::class.java)
    private val file = AtomicFile(File(activity.noBackupFilesDir, "app-protection"))
    var state by mutableStateOf(AccessState(read()))
        private set
    var message by mutableStateOf<String?>(null)
        private set
    private var biometric: CancellationSignal? = null
    private val credential = activity.registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (biometric == null) complete(it.resultCode == Activity.RESULT_OK)
    }

    // 独立于账本备份和恢复。首次无文件时默认关闭，已有文件读失败时绝不当成关闭。
    private fun read(): Protection? = try {
        if (!file.baseFile.exists() && !File(file.baseFile.path + ".bak").exists()) Protection()
        else when (file.readFully().decodeToString()) {
            "00" -> Protection()
            "01" -> Protection(privacy = true)
            "10" -> Protection(lock = true)
            "11" -> Protection(lock = true, privacy = true)
            else -> null
        }
    } catch (_: Exception) { null }

    private fun commit(next: AccessState) {
        val flags = next.protection ?: return
        if (flags != state.protection) {
            try {
                val bytes = byteArrayOf(if (flags.lock) 49 else 48, if (flags.privacy) 49 else 48)
                val output = file.startWrite()
                try {
                    output.write(bytes)
                    output.fd.sync()
                    file.finishWrite(output)
                } catch (e: Exception) {
                    file.failWrite(output)
                    throw e
                }
                check(read() == flags)
            } catch (_: Exception) {
                state = AccessState(null)
                message = "保护设置保存失败，请检查存储空间并重试。"
                return
            }
        }
        state = next
    }

    fun reload() {
        state = AccessState(read())
        message = null
    }

    fun togglePrivacy() {
        message = null
        commit(state.togglePrivacy())
    }

    private fun secure() = try { keyguard?.isDeviceSecure == true } catch (_: Exception) { false }

    fun pause() {
        state = state.background()
        if (biometric != null) {
            val signal = biometric
            biometric = null
            state = state.complete(false, false)
            signal?.cancel()
        }
    }

    fun resume() {
        if (state.protection?.lock == true && !secure()) {
            state = state.background()
            message = NO_CREDENTIAL
        }
    }

    @Suppress("DEPRECATION") // API 26 起的系统凭据入口；生物识别另用系统 BiometricPrompt。
    fun authenticate(action: AuthAction, useBiometric: Boolean = false) {
        val request = state.begin(action)
        if (request == state) return
        message = null
        state = request
        try {
            if (!secure()) {
                complete(false)
            } else if (useBiometric && Build.VERSION.SDK_INT >= 28) {
                promptBiometric()
            } else {
                val intent = keyguard?.createConfirmDeviceCredentialIntent("方便记账", "请验证设备锁屏凭据")
                if (intent == null) complete(false) else credential.launch(intent)
            }
        } catch (_: Exception) {
            biometric = null
            complete(false)
        }
    }

    @RequiresApi(28)
    private fun promptBiometric() {
        val signal = CancellationSignal()
        biometric = signal
        val finish = { success: Boolean ->
            if (biometric === signal) {
                biometric = null
                complete(success)
            }
        }
        val prompt = BiometricPrompt.Builder(activity)
            .setTitle("解锁方便记账")
            .setNegativeButton("取消", activity.mainExecutor) { _, _ -> finish(false) }
            .build()
        prompt.authenticate(signal, activity.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = finish(true)
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) = finish(false)
        })
    }

    private fun complete(success: Boolean) {
        if (state.pending == null) return
        val available = secure()
        message = when {
            !available -> NO_CREDENTIAL
            !success -> "验证未完成，请重试或使用设备密码。"
            else -> null
        }
        commit(state.complete(success, available))
    }

    private companion object {
        const val NO_CREDENTIAL = "设备锁屏凭据不可用，请先在系统设置中设置 PIN 码、图案或密码。"
    }
}

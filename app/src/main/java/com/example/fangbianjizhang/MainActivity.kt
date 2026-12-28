package com.example.fangbianjizhang

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.example.fangbianjizhang.data.local.datastore.PreferencesManager
import com.example.fangbianjizhang.data.local.db.AppDatabase
import com.example.fangbianjizhang.domain.model.ThemeMode
import com.example.fangbianjizhang.ui.LedgerStartup
import com.example.fangbianjizhang.ui.navigation.AppNavHost
import com.example.fangbianjizhang.ui.privacy.AccessPage
import com.example.fangbianjizhang.ui.privacy.AppProtection
import com.example.fangbianjizhang.ui.privacy.LocalProtection
import com.example.fangbianjizhang.ui.privacy.ProtectionScreen
import com.example.fangbianjizhang.ui.settings.LocalDocuments
import com.example.fangbianjizhang.ui.settings.rememberBackupDocuments
import com.example.fangbianjizhang.ui.theme.FangbianTheme
import com.example.fangbianjizhang.worker.UpdateCheckWorker
import dagger.Lazy
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject lateinit var prefs: PreferencesManager

    @Inject lateinit var database: Lazy<AppDatabase>

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { /* 拒绝则通知静默失效，不阻塞使用 */ }

    private var checkRequested by mutableStateOf(false)
    private lateinit var protection: AppProtection
    private var notificationRequested = false

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (UpdateCheckWorker.consumeCheck(this, intent)) checkRequested = true
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("checkRequested", checkRequested)
        outState.putBoolean("notificationRequested", notificationRequested)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 在创建任何 Compose 窗口前设置；弹窗和弹出菜单默认继承宿主的安全标记。
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(false)
        protection = AppProtection(this)
        notificationRequested = savedInstanceState?.getBoolean("notificationRequested") == true
        checkRequested = UpdateCheckWorker.consumeCheck(this, intent) || savedInstanceState?.getBoolean("checkRequested") == true
        enableEdgeToEdge()
        setContent {
            val themeMode by prefs.theme.collectAsState(initial = ThemeMode.SYSTEM)
            val darkTheme = when (themeMode) {
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
            }
            FangbianTheme(darkTheme = darkTheme) {
                val documents = rememberBackupDocuments()
                val pages = rememberSaveableStateHolder()
                val page = protection.state.page
                if (page == AccessPage.LEDGER) {
                    CompositionLocalProvider(LocalProtection provides protection, LocalDocuments provides documents) {
                        LedgerStartup(database, ::requestNotificationPermissionIfNeeded) {
                            pages.SaveableStateProvider("ledger") {
                                AppNavHost(checkRequested = checkRequested, onCheckHandled = { checkRequested = false })
                            }
                        }
                    }
                } else {
                    ProtectionScreen(protection)
                }
                SideEffect {
                    // 等锁页完成替换后再恢复窗口显示，避免回前台先绘制上一帧账本。
                    if (page == protection.state.page && window.decorView.alpha == 0f) {
                        window.decorView.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                        window.decorView.alpha = 1f
                    }
                }
            }
        }
    }

    override fun onPause() {
        if (protection.state.page == AccessPage.LEDGER && protection.state.protection?.lock == true) {
            window.decorView.alpha = 0f
            window.decorView.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        protection.pause()
        super.onPause()
    }

    override fun onResume() {
        protection.resume()
        super.onResume()
    }

    /** Android 13+ 通知需要运行时授权，否则定期扣款/更新通知会被系统静默丢弃 */
    private fun requestNotificationPermissionIfNeeded() {
        if (!notificationRequested && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
        ) {
            notificationRequested = true
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}

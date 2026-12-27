package com.example.fangbianjizhang

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.example.fangbianjizhang.data.local.datastore.PreferencesManager
import com.example.fangbianjizhang.data.local.db.AppDatabase
import com.example.fangbianjizhang.domain.model.ThemeMode
import com.example.fangbianjizhang.ui.LedgerStartup
import com.example.fangbianjizhang.ui.navigation.AppNavHost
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

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (UpdateCheckWorker.consumeCheck(this, intent)) checkRequested = true
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("checkRequested", checkRequested)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
                LedgerStartup(database, ::requestNotificationPermissionIfNeeded) {
                    AppNavHost(checkRequested = checkRequested, onCheckHandled = { checkRequested = false })
                }
            }
        }
    }

    /** Android 13+ 通知需要运行时授权，否则定期扣款/更新通知会被系统静默丢弃 */
    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}

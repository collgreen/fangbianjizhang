package com.example.fangbianjizhang.ui.settings

import android.app.Application
import android.content.Intent
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.fangbianjizhang.BuildConfig
import com.example.fangbianjizhang.util.UpdateSupport
import com.example.fangbianjizhang.util.UpdateSupport.ReleaseInfo
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

sealed interface UpdateUiState {
    data object Idle : UpdateUiState
    data object Checking : UpdateUiState
    data object Unavailable : UpdateUiState
    data object Current : UpdateUiState
    data class Available(val release: ReleaseInfo, val failed: Boolean = false) : UpdateUiState
    data class Downloading(val progress: Int) : UpdateUiState
    data class Verified(val file: File, val version: String, val failed: Boolean = false) : UpdateUiState
}

internal fun updateStatus(release: ReleaseInfo?, current: String): UpdateUiState = when {
    release == null -> UpdateUiState.Unavailable
    UpdateSupport.isNewerVersion(release.version, current) -> UpdateUiState.Available(release)
    else -> UpdateUiState.Current
}

@HiltViewModel
class UpdateViewModel @Inject constructor(private val app: Application) : AndroidViewModel(app) {
    private val state = MutableStateFlow<UpdateUiState>(UpdateUiState.Idle)
    val uiState: StateFlow<UpdateUiState> = state.asStateFlow()
    val currentVersion: String = BuildConfig.VERSION_NAME
    private var checking: Job? = null

    fun checkUpdate() {
        if (state.value is UpdateUiState.Downloading || state.value == UpdateUiState.Checking) return
        state.value = UpdateUiState.Checking
        checking = viewModelScope.launch {
            state.value = try {
                updateStatus(withContext(Dispatchers.IO) { UpdateSupport.fetchLatest() }, currentVersion)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                UpdateUiState.Unavailable
            }
        }
    }

    fun download() {
        val release = (state.value as? UpdateUiState.Available)?.release ?: return
        state.value = UpdateUiState.Downloading(0)
        viewModelScope.launch {
            state.value = try {
                val file = withContext(Dispatchers.IO) {
                    UpdateSupport.downloadVerified(app, release) { progress ->
                        state.value = UpdateUiState.Downloading(progress.coerceIn(0, 100))
                    }
                }
                UpdateUiState.Verified(file, release.version)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                UpdateUiState.Available(release, failed = true)
            }
        }
    }

    fun install() {
        val verified = state.value as? UpdateUiState.Verified ?: return
        if (!verified.file.isFile) {
            checkUpdate()
            return
        }
        try {
            val uri = FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", verified.file)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            app.startActivity(intent)
            state.value = UpdateUiState.Idle
        } catch (_: Exception) {
            state.value = verified.copy(failed = true)
        }
    }

    fun dismiss() {
        if (state.value is UpdateUiState.Downloading) return
        checking?.cancel()
        state.value = UpdateUiState.Idle
    }
}

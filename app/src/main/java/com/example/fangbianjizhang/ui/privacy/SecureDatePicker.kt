package com.example.fangbianjizhang.ui.privacy

import android.app.DatePickerDialog
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import java.time.LocalDate

/** 原生日期弹窗有独立窗口，离开账务页时必须同时关闭。 */
@Composable
internal fun rememberDatePicker(date: LocalDate, onSelect: (LocalDate) -> Unit): () -> Unit {
    val context = LocalContext.current
    var picker by remember { mutableStateOf<DatePickerDialog?>(null) }
    DisposableEffect(context) {
        onDispose { picker?.dismiss() }
    }
    return {
        if (picker == null) {
            val dialog = DatePickerDialog(context, { _, year, month, day ->
                onSelect(LocalDate.of(year, month + 1, day))
            }, date.year, date.monthValue - 1, date.dayOfMonth)
            dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            dialog.setOnDismissListener { picker = null }
            picker = dialog
            dialog.show()
        }
    }
}

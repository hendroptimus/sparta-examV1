package com.example

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.view.inputmethod.InputMethodManager

/**
 * Status ketersediaan dan pemilihan Sparta Simple Keyboard pada sistem Android.
 */
enum class KeyboardStatus {
    READY,
    NOT_ENABLED,
    NOT_SELECTED
}

/**
 * Utilitas pemeriksaan & pengarahan wajib ke Sparta Simple Keyboard
 * (tanpa menu pengaturan, tanpa clipboard/papan klip, dan tanpa tombol ganti keyboard).
 */
object ExamKeyboardHelper {

    fun getComponentName(context: Context): ComponentName {
        return ComponentName(context, SpartaSimpleKeyboardService::class.java)
    }

    fun getExpectedImeId(context: Context): String {
        return getComponentName(context).flattenToString()
    }

    fun getExpectedShortImeId(context: Context): String {
        return getComponentName(context).flattenToShortString()
    }

    fun isMatchesSpartaKeyboard(imeId: String?, context: Context): Boolean {
        if (imeId.isNullOrBlank()) return false
        val expectedFull = getExpectedImeId(context)
        val expectedShort = getExpectedShortImeId(context)
        return imeId == expectedFull ||
            imeId == expectedShort ||
            (imeId.startsWith("${context.packageName}/") &&
                imeId.endsWith(SpartaSimpleKeyboardService::class.java.simpleName))
    }

    fun isSimpleKeyboardEnabled(context: Context): Boolean {
        return try {
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                ?: return false
            val enabledList = imm.enabledInputMethodList ?: return false
            enabledList.any { info ->
                isMatchesSpartaKeyboard(info.id, context) ||
                    (info.packageName == context.packageName &&
                        info.serviceName == SpartaSimpleKeyboardService::class.java.name)
            }
        } catch (_: Exception) {
            false
        }
    }

    fun isSimpleKeyboardSelected(context: Context): Boolean {
        return try {
            val currentIme = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.DEFAULT_INPUT_METHOD
            )
            isMatchesSpartaKeyboard(currentIme, context)
        } catch (_: Exception) {
            false
        }
    }

    fun getKeyboardStatus(context: Context): KeyboardStatus {
        return when {
            !isSimpleKeyboardEnabled(context) -> KeyboardStatus.NOT_ENABLED
            !isSimpleKeyboardSelected(context) -> KeyboardStatus.NOT_SELECTED
            else -> KeyboardStatus.READY
        }
    }

    fun openInputMethodSettings(context: Context): Boolean {
        val intent = Intent(Settings.ACTION_INPUT_METHOD_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: Exception) {
            false
        }
    }

    fun showInputMethodPicker(context: Context): Boolean {
        return try {
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                ?: return false
            imm.showInputMethodPicker()
            true
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Menghapus isi clipboard saat masuk mode ujian agar teks salinan sebelumnya tidak bisa ditempel.
     */
    fun clearClipboardSafely(context: Context) {
        try {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                cm.clearPrimaryClip()
            } else {
                cm.setPrimaryClip(ClipData.newPlainText("", ""))
            }
        } catch (_: Exception) {
            // Sebagian ROM dapat membatasi akses clipboard di background
        }
    }
}

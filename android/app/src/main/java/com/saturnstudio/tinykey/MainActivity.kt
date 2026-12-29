package com.saturnstudio.tinykey

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.inputmethod.InputMethodManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier

class MainActivity : ComponentActivity() {
    private lateinit var app: AppState
    private var openPage by mutableStateOf<String?>(null)
    private val askMic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        // Refused for good, the system no longer asks: only its settings can change that.
        if (!granted && !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) openAppSettings()
        app.refresh()
    }

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        enableEdgeToEdge(SystemBarStyle.dark(0), SystemBarStyle.dark(0))
        openPage = intent?.getStringExtra(EXTRA_PAGE)
        app = AppState(this) { askMic.launch(Manifest.permission.RECORD_AUDIO) }
        setContent {
            AppTheme {
                Box(Modifier.fillMaxSize().background(Ink)) {
                    AnimatedContent(Store.onboarded || openPage == PAGE_MEMOS, transitionSpec = { fadeIn(tween(450)) togetherWith fadeOut(tween(450)) }, label = "root") { showHome ->
                        if (showHome) Home(app, openPage) { openPage = null } else Onboarding(app)
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        openPage = intent.getStringExtra(EXTRA_PAGE)
    }

    override fun onResume() { super.onResume(); Store.appVisible = true; app.refresh() }
    override fun onPause() { super.onPause(); Store.appVisible = false; app.talk.leave() }

    /** Coming back from the keyboard chooser changes the focus, not the resumed state. */
    override fun onWindowFocusChanged(hasFocus: Boolean) { super.onWindowFocusChanged(hasFocus); if (hasFocus) app.refresh() }

    companion object {
        const val EXTRA_PAGE = "page"
        const val PAGE_MEMOS = "memos"
    }
}

/** The app: the way to a working keyboard, and a place to try dictation. */
class AppState(private val activity: Activity, private val askMic: () -> Unit) {
    /** One thing at a time, in the order the user has to do them. */
    enum class Setup { MICROPHONE, ENABLE, CHOOSE, DONE }

    var micGranted by mutableStateOf(false)
        private set
    var enabled by mutableStateOf(false)               // switched on in the system's list of keyboards
        private set
    var chosen by mutableStateOf(false)                // the keyboard in use
        private set
    var talking by mutableStateOf(Talk.State())
        private set

    val talk = Talk(activity).also { t ->
        t.onChange = { talking = it }
        t.onText = { Store.add(it, byKeyboard = false) }
        t.onNoPermission = askMic
        t.onFeel = { activity.window.decorView.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY) }
    }

    init { refresh() }

    val setup get() = when {
        !micGranted -> Setup.MICROPHONE
        !enabled -> Setup.ENABLE
        !chosen -> Setup.CHOOSE
        else -> Setup.DONE
    }

    fun refresh() {
        micGranted = activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val keyboards = activity.getSystemService(InputMethodManager::class.java)
        enabled = keyboards.enabledInputMethodList.any { it.packageName == activity.packageName }
        chosen = enabled && Settings.Secure.getString(activity.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)?.startsWith(activity.packageName + "/") == true
    }

    fun requestMic() = askMic()
    fun openKeyboardSettings() = activity.startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
    fun chooseKeyboard() = activity.getSystemService(InputMethodManager::class.java).showInputMethodPicker()
}

val Context.activity: Activity? get() = generateSequence(this) { (it as? ContextWrapper)?.baseContext }.firstNotNullOfOrNull { it as? Activity }

package com.merrimentlabs.ducky

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.merrimentlabs.ducky.ui.TimerTheme
import com.merrimentlabs.ducky.ui.paintWindow
import com.merrimentlabs.ducky.ui.windowTopInset

/**
 * The alarm over whatever was on screen, the lock screen included. It shows [RingingScreen], as the
 * app does, and leaves when the ring ends.
 */
class AlarmActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        setContent {
            TimerTheme {
                val page = MaterialTheme.colorScheme.background
                val label = stringResource(R.string.app_name)
                LaunchedEffect(page) { paintWindow(page, label) }
                AlarmScreen(onStopped = { finishAndRemoveTask() })
            }
        }
    }
}

@Composable
private fun AlarmScreen(onStopped: () -> Unit) {
    val context = LocalContext.current
    val state by remember(context) { TimerStore.stateFlow(context) }.collectAsState(initial = null)
    val settings by remember(context) { TimerStore.settingsFlow(context) }.collectAsState(initial = null)

    // Whatever surface ends the ring (notification, widget, app, this
    // screen), the persisted state flips and this screen leaves.
    LaunchedEffect(state) {
        if (state != null && !state!!.isRinging) onStopped()
    }
    // The answered ring stays on screen while the window closes: an empty page would flash first.
    var shown by remember { mutableStateOf<TimerState?>(null) }
    state?.let { if (it.isRinging) shown = it }
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        val s = shown
        val look = settings
        if (s != null && look != null) {
            RingingScreen(s, look.seedColorArgb, look.highContrast, top = { Spacer(Modifier.windowTopInset()) })
        }
    }
}

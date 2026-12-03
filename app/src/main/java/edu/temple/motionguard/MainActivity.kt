package edu.temple.motionguard

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.SideEffect
import androidx.lifecycle.ViewModelProvider
import edu.temple.motionguard.ui.theme.MotionGuardTheme

class MainActivity : ComponentActivity() {
    private lateinit var model: MotionGuardViewModel

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        model = ViewModelProvider(this)[MotionGuardViewModel::class.java]
        setContent {
            val ui = model.ui
            SideEffect {
                val keepAwake = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                if (ui.state == MotionGuardState.DISARMED) window.clearFlags(keepAwake)
                else window.addFlags(keepAwake)
            }
            MotionGuardTheme {
                MotionGuardScreen(ui, model::selectSensitivity, model::arm, model::testAlarm) { model.disarm() }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        model.onForegrounded()
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) model.onBackgrounded()
    }
}

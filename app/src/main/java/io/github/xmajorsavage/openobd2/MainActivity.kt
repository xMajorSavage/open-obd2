package io.github.xmajorsavage.openobd2

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import io.github.xmajorsavage.openobd2.ui.OpenObd2App
import io.github.xmajorsavage.openobd2.ui.theme.OpenObd2Theme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            OpenObd2Theme {
                OpenObd2App()
            }
        }
    }
}

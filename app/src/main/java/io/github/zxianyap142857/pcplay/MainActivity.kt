package io.github.zxianyap142857.pcplay

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import io.github.zxianyap142857.pcplay.ui.PcPlayRoot
import io.github.zxianyap142857.pcplay.ui.PcPlayTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            PcPlayTheme {
                PcPlayRoot()
            }
        }
    }
}

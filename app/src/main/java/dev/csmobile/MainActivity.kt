package dev.csmobile

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import dev.csmobile.ui.AppRoot
import dev.csmobile.ui.theme.CsTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as CsApp).container
        setContent {
            CsTheme {
                AppRoot(container)
            }
        }
    }
}

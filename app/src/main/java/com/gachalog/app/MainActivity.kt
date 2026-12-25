package com.gachalog.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.gachalog.app.ui.navigation.GachaLogRootApp
import com.gachalog.app.ui.theme.GachaLogTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val appContainer = (application as GachaLogApplication).container
        setContent {
            GachaLogTheme {
                GachaLogRootApp(container = appContainer)
            }
        }
    }
}

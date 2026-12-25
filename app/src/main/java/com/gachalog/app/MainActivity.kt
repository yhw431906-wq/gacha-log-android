package com.gachalog.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.gachalog.app.ui.MainViewModel
import com.gachalog.app.ui.navigation.GachaLogRootApp
import com.gachalog.app.ui.theme.GachaLogTheme

class MainActivity : ComponentActivity() {

    private val mainViewModel: MainViewModel by viewModels {
        MainViewModel.Factory((application as GachaLogApplication).container)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val themeMode by mainViewModel.themeMode.collectAsState()
            GachaLogTheme(themeMode = themeMode) {
                GachaLogRootApp(viewModel = mainViewModel)
            }
        }
    }
}

package com.hi3.nettools

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import com.hi3.nettools.data.Prefs
import com.hi3.nettools.ui.NettoolsApp
import com.hi3.nettools.ui.NettoolsViewModel
import com.hi3.nettools.ui.theme.NettoolsTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val prefs = Prefs(applicationContext)
        setContent {
            val vm: NettoolsViewModel = viewModel(
                factory = object : ViewModelProvider.Factory {
                    @Suppress("UNCHECKED_CAST")
                    override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T =
                        NettoolsViewModel(prefs, applicationContext) as T
                }
            )
            NettoolsTheme(themeMode = vm.themeMode) {
                NettoolsApp(vm)
            }
        }
    }
}

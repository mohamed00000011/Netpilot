package com.netpilot.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.netpilot.app.ui.navigation.MainScaffold
import com.netpilot.app.ui.theme.NetpilotTheme

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            NetpilotTheme {
                MainScaffold()
            }
        }
    }
}

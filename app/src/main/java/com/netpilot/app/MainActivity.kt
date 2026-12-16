package com.netpilot.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.mutableStateOf
import com.netpilot.app.ui.navigation.MainScaffold
import com.netpilot.app.ui.theme.NetpilotTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

class MainActivity : ComponentActivity() {

    private val requestedRoute = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) {
            requestedRoute.value = intent?.getStringExtra(EXTRA_OPEN_ROUTE)
        }
        runSilentUpdateCheckOnce()
        setContent {
            NetpilotTheme {
                MainScaffold(
                    requestedRoute = requestedRoute.value,
                    onRequestedRouteConsumed = { requestedRoute.value = null },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.getStringExtra(EXTRA_OPEN_ROUTE)?.let { route ->
            requestedRoute.value = route
        }
    }

    override fun onPause() {
        super.onPause()
        (application as NetpilotApp).container.temporaryInstallerBypass.onHostPaused()
    }

    override fun onResume() {
        super.onResume()
        val hasPending = (application as NetpilotApp).container.updateStateHolder.pendingInstallUpdate.value != null
        (application as NetpilotApp).container.temporaryInstallerBypass.onHostResumed(hasPending)
    }

    /**
     * The only entry point for the silent update check: one `version.json` request per app
     * session when the UI actually opens (AGENTS.md M6 exception, docs/01-vision.md). It is
     * deliberately not triggered from Application/Service startup so background Workers and
     * boot receivers never touch the network on their own.
     */
    private fun runSilentUpdateCheckOnce() {
        if (!silentCheckStarted.compareAndSet(false, true)) return
        val container = (application as NetpilotApp).container
        container.applicationScope.launch(Dispatchers.IO) {
            container.updateStateHolder.checkSilentlyIfNeeded(BuildConfig.VERSION_CODE)
        }
    }

    companion object {
        const val EXTRA_OPEN_ROUTE = "extra_open_route"
        private val silentCheckStarted = AtomicBoolean(false)
    }
}

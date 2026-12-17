package com.netpilot.app

import android.app.Application
import com.netpilot.app.service.worker.TrafficSyncWorker

class NetpilotApp : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.notificationHelper.cancelLegacyFirewallAlerts()
        TrafficSyncWorker.schedule(this)
    }
}

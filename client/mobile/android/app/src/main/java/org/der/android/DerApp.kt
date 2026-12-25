package org.der.android

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import dagger.hilt.android.HiltAndroidApp
import org.der.android.bootstrap.RuntimeBootstrap
import org.der.android.core.sync.IncomingFrameConsumer
import org.der.android.notifications.DerNotifications
import timber.log.Timber
import javax.inject.Inject

@HiltAndroidApp
class DerApp : Application(), Configuration.Provider {

    @Inject lateinit var workerFactory: HiltWorkerFactory
    @Inject lateinit var incomingFrameConsumer: IncomingFrameConsumer
    @Inject lateinit var runtimeBootstrap: RuntimeBootstrap
    @Inject lateinit var idleTimeoutObserver: org.der.android.bootstrap.IdleTimeoutObserver
    @Inject lateinit var deviceUnlockResetWatcher: org.der.android.bootstrap.DeviceUnlockResetWatcher

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .build()

    override fun onCreate() {
        super.onCreate()
        CrashLogger.install(this)
        DerNotifications.ensureChannels(this)
        if (BuildConfig.DEBUG) {
            Timber.plant(Timber.DebugTree())
        }
        incomingFrameConsumer.install()
        // Bootstrap-aware runtime: starts the peer mesh + workflow-
        // handoff receiver once the device is enrolled + env-bound,
        // tears down on rebind. Replaces the previous per-screen
        // lazy `mesh.start()` callsites.
        runtimeBootstrap.install()
        // Idle-timeout re-lock: on every app foreground event we
        // ask the bootstrap gate whether the 5-minute unlock window
        // still stands; if not the gate recomputes to NeedUnlock.
        idleTimeoutObserver.install()
        // Admin-initiated unlock reset: when the handheld is in a
        // PIN lockout cooldown, poll the DER device endpoint for a
        // fresh unlock_reset_at timestamp that the admin may have
        // stamped from the server UI.
        deviceUnlockResetWatcher.install()
    }
}

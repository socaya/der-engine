package org.der.android.bootstrap

import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import org.der.android.core.auth.BootstrapStateProvider
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Watches app foreground/background transitions via
 * [ProcessLifecycleOwner]. When the app returns to the foreground,
 * asks [BootstrapStateProvider] to re-check the idle-unlock window;
 * if the window has elapsed the gate re-renders the unlock screen.
 *
 * Call [install] once from `Application.onCreate()`.
 */
@Singleton
class IdleTimeoutObserver @Inject constructor(
    private val bootstrap: BootstrapStateProvider,
) : DefaultLifecycleObserver {

    fun install() {
        ProcessLifecycleOwner.get().lifecycle.addObserver(this)
    }

    override fun onStart(owner: LifecycleOwner) {
        bootstrap.checkIdleTimeout()
    }
}

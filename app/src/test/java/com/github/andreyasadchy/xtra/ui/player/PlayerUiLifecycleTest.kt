package com.github.andreyasadchy.xtra.ui.player

import android.app.Application
import android.os.Looper
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class, manifest = Config.NONE)
@ConscryptMode(ConscryptMode.Mode.OFF)
class PlayerUiLifecycleTest {
    @Test fun delayedBindReconnectAndRecreationNeverOverlap() {
        val services = MutableStateFlow<String?>(null)
        val events = mutableListOf<String>()
        fun owner() = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry(this)
            init {
                observePlayerService(services) { service ->
                    events.add("+$service")
                    try {
                        awaitCancellation()
                    } finally {
                        events.add("-$service")
                    }
                }
            }
        }
        fun drain() = shadowOf(Looper.getMainLooper()).idle()
        val first = owner()
        first.lifecycle.currentState = Lifecycle.State.STARTED
        drain()
        assertEquals(emptyList<String>(), events)
        services.value = "one"
        drain()
        services.value = "one"
        first.lifecycle.currentState = Lifecycle.State.RESUMED
        drain()
        assertEquals(listOf("+one"), events)
        services.value = "two"
        drain()
        services.value = null
        drain()
        assertEquals(listOf("+one", "-one", "+two", "-two"), events)
        services.value = "three"
        drain()
        first.lifecycle.currentState = Lifecycle.State.CREATED
        drain()
        services.value = "four"
        drain()
        assertEquals(listOf("+three", "-three"), events.takeLast(2))
        first.lifecycle.currentState = Lifecycle.State.STARTED
        drain()
        first.lifecycle.currentState = Lifecycle.State.DESTROYED
        drain()
        val second = owner()
        second.lifecycle.currentState = Lifecycle.State.STARTED
        drain()
        second.lifecycle.currentState = Lifecycle.State.DESTROYED
        drain()
        assertEquals(listOf("+four", "-four", "+four", "-four"), events.drop(6))
    }
}

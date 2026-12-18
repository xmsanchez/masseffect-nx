package org.rexglue.masseffect.ui.ingame

import android.os.Bundle
import android.view.View
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner

/**
 * The lifecycle and saved-state owners a ComposeView needs, for an activity that has none: SDLActivity extends the
 * plain android.app.Activity. The activity forwards its lifecycle callbacks here.
 */
class ComposeHostOwner : LifecycleOwner, SavedStateRegistryOwner {
    private val registry = LifecycleRegistry(this)
    private val savedState = SavedStateRegistryController.create(this)

    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry: SavedStateRegistry get() = savedState.savedStateRegistry

    /** Restores the saved state (which must happen before ON_CREATE) and installs the owners on [root]. */
    fun create(root: View, savedInstanceState: Bundle?) {
        savedState.performAttach()
        savedState.performRestore(savedInstanceState)
        registry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        root.setViewTreeLifecycleOwner(this)
        root.setViewTreeSavedStateRegistryOwner(this)
    }

    fun handle(event: Lifecycle.Event) {
        if (registry.currentState != Lifecycle.State.INITIALIZED) registry.handleLifecycleEvent(event)
    }

    fun save(outState: Bundle) {
        if (registry.currentState != Lifecycle.State.INITIALIZED) savedState.performSave(outState)
    }
}

package org.koitharu.kotatsu.core.ui.list

import android.os.Bundle
import androidx.collection.LongSet
import androidx.collection.MutableLongSet
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryOwner
import kotlinx.coroutines.Dispatchers
import org.koitharu.kotatsu.core.ui.menu.MenuAction
import org.koitharu.kotatsu.core.ui.topbar.SelectionBarHost
import org.koitharu.kotatsu.core.util.ext.toLongArray
import org.koitharu.kotatsu.core.util.ext.toSet
import kotlin.coroutines.EmptyCoroutineContext

private const val KEY_SELECTION = "selection"
private const val PROVIDER_NAME = "selection_decoration"

/**
 * Holds the picked ids and shows the selection bar in [bar] while there are any; the items draw their own
 * selected look. The selection survives a recreation of [registryOwner], which can only have one of these.
 */
class SelectionController(
	private val bar: SelectionBarHost,
	private val registryOwner: SavedStateRegistryOwner,
	private val callback: Callback,
) : SavedStateRegistry.SavedStateProvider {

	private val selection = MutableLongSet()
	// A second resize can save the screen again before the selection bar has been restored.
	private var pendingRestore: LongArray? = null

	val count: Int
		get() = selection.size

	init {
		registryOwner.lifecycle.addObserver(
			object : LifecycleEventObserver {
				override fun onStateChanged(source: LifecycleOwner, event: Lifecycle.Event) {
					if (event != Lifecycle.Event.ON_CREATE) return
					source.lifecycle.removeObserver(this)
					restoreFrom(registryOwner.savedStateRegistry)
				}
			},
		)
	}

	fun snapshot(): Set<Long> = selection.toSet()

	fun peekCheckedIds(): LongSet = selection

	/** Starts selecting with this item. */
	fun startSelection(id: Long) {
		bar.show(this)
		selection.add(id)
		notifySelectionChanged()
	}

	/** While selecting, picks or drops the item. Returns false when nothing is selected. */
	fun onItemClick(id: Long): Boolean {
		if (selection.isEmpty()) return false
		if (!selection.remove(id)) {
			selection.add(id)
		}
		notifySelectionChanged()
		return true
	}

	fun addAll(ids: Collection<Long>) {
		if (ids.isEmpty()) return
		bar.show(this)
		ids.forEach { selection.add(it) }
		notifySelectionChanged()
	}

	/** Drops any selected ids that disappeared from the backing list, and finishes if none remain. */
	fun retainAll(validIds: Set<Long>) {
		val stale = selection.toSet().filterNot { it in validIds }
		if (stale.isEmpty()) return
		stale.forEach { selection.remove(it) }
		notifySelectionChanged()
	}

	/** Reads the actions again after the backing list changed under an open selection. */
	fun invalidate() {
		bar.update(this)
	}

	/** Unselects everything, which closes the selection bar. */
	fun clear() {
		if (selection.isEmpty() && !bar.isShowing(this)) return
		selection.clear()
		notifySelectionChanged()
	}

	internal fun actions(): List<MenuAction> = callback.selectionActions(this)

	private fun notifySelectionChanged() {
		pendingRestore = null
		callback.onSelectionChanged(this, selection.size)
		if (selection.isEmpty()) {
			bar.hide(this)
		} else {
			bar.update(this)
		}
	}

	override fun saveState(): Bundle {
		val bundle = Bundle(1)
		bundle.putLongArray(KEY_SELECTION, pendingRestore ?: selection.toLongArray())
		return bundle
	}

	private fun restoreFrom(registry: SavedStateRegistry) {
		// A fragment whose view is created again comes with a new controller
		registry.unregisterSavedStateProvider(PROVIDER_NAME)
		registry.registerSavedStateProvider(PROVIDER_NAME, this)
		val ids = registry.consumeRestoredStateForKey(PROVIDER_NAME)?.getLongArray(KEY_SELECTION) ?: return
		if (ids.isEmpty()) return
		pendingRestore = ids
		// Not before the screen is there to show it
		Dispatchers.Main.dispatch(EmptyCoroutineContext) {
			if (pendingRestore != null && registryOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.CREATED)) {
				addAll(ids.asList())
			}
		}
	}

	interface Callback {

		/** Also called with 0 when the selection ends. */
		fun onSelectionChanged(controller: SelectionController, count: Int)

		/** The buttons of the selection bar for what's selected now; what doesn't fit goes into its 3-dot menu. */
		fun selectionActions(controller: SelectionController): List<MenuAction>
	}
}

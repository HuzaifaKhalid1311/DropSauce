package org.koitharu.kotatsu.core.ui.list

import android.os.Bundle
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import androidx.appcompat.app.AppCompatDelegate
import androidx.appcompat.view.ActionMode
import androidx.collection.LongSet
import androidx.collection.MutableLongSet
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryOwner
import kotlinx.coroutines.Dispatchers
import org.koitharu.kotatsu.core.ui.util.applySelectionActionLimit
import org.koitharu.kotatsu.core.util.ext.setOptionalIconsVisibleCompat
import org.koitharu.kotatsu.core.util.ext.toLongArray
import org.koitharu.kotatsu.core.util.ext.toSet
import kotlin.coroutines.EmptyCoroutineContext

private const val KEY_SELECTION = "selection"
private const val PROVIDER_NAME = "selection_decoration"

/** Holds the picked ids and runs the action mode; the items draw their own selected look. */
class ListSelectionController(
	private val appCompatDelegate: AppCompatDelegate,
	private val registryOwner: SavedStateRegistryOwner,
	private val callback: Callback,
) : ActionMode.Callback, SavedStateRegistry.SavedStateProvider {

	private var actionMode: ActionMode? = null
	private val selection = MutableLongSet()

	val count: Int
		get() = selection.size

	init {
		registryOwner.lifecycle.addObserver(StateEventObserver())
	}

	fun snapshot(): Set<Long> = selection.toSet()

	fun peekCheckedIds(): LongSet = selection

	fun clear() {
		selection.clear()
		notifySelectionChanged()
	}

	/** Refreshes the action buttons after the backing list changed under an open selection. */
	fun invalidate() {
		actionMode?.invalidate()
	}

	/** Drops any selected ids that disappeared from the backing list, finishing action mode if none remain. */
	fun retainAll(validIds: Set<Long>) {
		if (selection.isEmpty()) return
		val stale = selection.toSet().filterNot { it in validIds }
		if (stale.isEmpty()) return
		stale.forEach { selection.remove(it) }
		notifySelectionChanged()
	}

	fun addAll(ids: Collection<Long>) {
		if (ids.isEmpty()) {
			return
		}
		startActionMode()
		ids.forEach { selection.add(it) }
		notifySelectionChanged()
	}

	override fun saveState(): Bundle {
		val bundle = Bundle(1)
		bundle.putLongArray(KEY_SELECTION, peekCheckedIds().toLongArray())
		return bundle
	}

	fun onItemClick(id: Long): Boolean {
		if (selection.isNotEmpty()) {
			if (!selection.remove(id)) {
				selection.add(id)
			}
			if (selection.isEmpty()) {
				actionMode?.finish()
			} else {
				actionMode?.invalidate()
			}
			notifySelectionChanged()
			return true
		}
		return false
	}

	private fun enableMenuIcons(menu: Menu) {
		menu.setOptionalIconsVisibleCompat(true)
	}

	fun startSelection(id: Long): Boolean = startActionMode()?.also {
		selection.add(id)
		notifySelectionChanged()
	} != null

	override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
		enableMenuIcons(menu)
		return callback.onCreateActionMode(this, mode.menuInflater, menu)
	}

	override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean {
		enableMenuIcons(menu)
		val handled = callback.onPrepareActionMode(this, mode, menu)
		menu.applySelectionActionLimit()
		return handled
	}

	override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
		return callback.onActionItemClicked(this, mode, item)
	}

	override fun onDestroyActionMode(mode: ActionMode) {
		callback.onDestroyActionMode(this, mode)
		clear()
		actionMode = null
	}

	private fun startActionMode(): ActionMode? {
		return actionMode ?: appCompatDelegate.startSupportActionMode(this).also {
			actionMode = it
		}
	}

	private fun notifySelectionChanged() {
		val count = selection.size
		callback.onSelectionChanged(this, count)
		if (count == 0) {
			actionMode?.finish()
		} else {
			actionMode?.invalidate()
		}
	}

	private fun restoreState(ids: Collection<Long>) {
		if (ids.isEmpty() || selection.isNotEmpty()) {
			return
		}
		ids.forEach { selection.add(it) }
		startActionMode()
		notifySelectionChanged()
	}

	interface Callback {

		fun onSelectionChanged(controller: ListSelectionController, count: Int)

		fun onCreateActionMode(controller: ListSelectionController, menuInflater: MenuInflater, menu: Menu): Boolean

		fun onPrepareActionMode(controller: ListSelectionController, mode: ActionMode?, menu: Menu): Boolean {
			mode?.title = controller.count.toString()
			return true
		}

		fun onActionItemClicked(controller: ListSelectionController, mode: ActionMode?, item: MenuItem): Boolean

		fun onDestroyActionMode(controller: ListSelectionController, mode: ActionMode) = Unit
	}

	private inner class StateEventObserver : LifecycleEventObserver {

		override fun onStateChanged(source: LifecycleOwner, event: Lifecycle.Event) {
			if (event == Lifecycle.Event.ON_CREATE) {
				source.lifecycle.removeObserver(this)
				val registry = registryOwner.savedStateRegistry
				registry.registerSavedStateProvider(PROVIDER_NAME, this@ListSelectionController)
				val state = registry.consumeRestoredStateForKey(PROVIDER_NAME)
				if (state != null) {
					Dispatchers.Main.dispatch(EmptyCoroutineContext) { // == Handler.post
						if (source.lifecycle.currentState.isAtLeast(Lifecycle.State.CREATED)) {
							restoreState(state.getLongArray(KEY_SELECTION)?.toList().orEmpty())
						}
					}
				}
			}
		}
	}
}

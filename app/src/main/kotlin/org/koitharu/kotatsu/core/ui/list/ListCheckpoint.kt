package org.koitharu.kotatsu.core.ui.list

import android.view.View
import androidx.compose.foundation.lazy.grid.LazyGridState
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.util.ext.HapticEffect
import org.koitharu.kotatsu.core.util.ext.hapticFeedback
import org.koitharu.kotatsu.list.ui.model.EmptyState
import org.koitharu.kotatsu.list.ui.model.ErrorState
import org.koitharu.kotatsu.list.ui.model.ListModel
import org.koitharu.kotatsu.list.ui.model.LoadingState
import org.koitharu.kotatsu.list.ui.model.rowId

/**
 * Remembers where the user was in a long Compose list and offers a one-tap jump back to it.
 *
 * The spot is stored as the *manga id* of the topmost visible row plus its pixel offset, rather
 * than a scroll position: History reorders itself constantly, so an index alone would be pointing
 * at a different manga by the time the user comes back.
 *
 * Unloaded rows carry their ids too, so a jump goes directly to the saved title.
 *
 * The pill itself belongs to the host activity, so several instances of this class can share one
 * pill. Ownership is claimed in [onResume] and kept in the pill's state.
 */
class ListCheckpoint(
	private val scope: String,
	private val settings: AppSettings,
) {

	private var host: ComposeHost? = null
	private var button: ListCheckpointState? = null
	private var onDisableRequested: (() -> Unit)? = null
	private var onRevealHidden: ((Long) -> Boolean)? = null

	/** Set while waiting for list content to arrive, so the decision is made on a filled list. */
	private var isArmed = false

	/** Non-null while unfolding a tapped checkpoint. */
	private var pendingTarget: Checkpoint? = null
	private var isObservingScroll = false

	private class ComposeHost(
		val gridState: () -> LazyGridState?,
		val items: () -> List<ListModel>,
		val hapticView: () -> View?,
	)

	fun attach(
		gridState: () -> LazyGridState?,
		items: () -> List<ListModel>,
		hapticView: () -> View?,
		button: ListCheckpointState?,
		onDisableRequested: () -> Unit,
		onRevealHidden: (mangaId: Long) -> Boolean,
	) {
		this.host = ComposeHost(gridState, items, hapticView)
		this.button = button
		this.onRevealHidden = onRevealHidden
		this.onDisableRequested = onDisableRequested
	}

	fun detach() {
		if (isOwner()) {
			button?.let {
				it.hide(immediate = true)
				it.owner = null
				it.onJumpClick = null
				it.onDisableClick = null
			}
		}
		isObservingScroll = false
		isArmed = false
		pendingTarget = null
		button = null
		host = null
	}

	/** Called by the Compose screen when its grid scrolls or when the user starts dragging it. */
	fun onScroll(isUserDragging: Boolean) {
		if (!isObservingScroll) return
		if (isUserDragging) {
			pendingTarget = null
			hide()
		} else if (pendingTarget == null) {
			hide()
		}
	}

	private fun isOwner() = button?.owner === this

	/** Persists the topmost visible manga row and how far it was scrolled past. */
	fun save() {
		val currentHost = host ?: return
		val gridState = currentHost.gridState() ?: return
		val visible = gridState.layoutInfo.visibleItemsInfo
		if (visible.isEmpty()) return
		val firstPosition = visible.minOf { it.index }
		if (firstPosition < MIN_DISTANCE) {
			settings.setListCheckpoint(scope, "")
			return
		}
		val items = currentHost.items()
		var targetPos = -1
		var targetId = 0L
		var targetOffset = 0
		for (info in visible.sortedBy { it.index }) {
			val candidate = items.getOrNull(info.index)?.rowId
			if (candidate != null) {
				targetPos = info.index
				targetId = candidate
				targetOffset = info.offset.y
				break
			}
		}
		if (targetPos < 0) {
			settings.setListCheckpoint(scope, "") // only folded headers on screen: an older spot would mislead
			return
		}
		settings.setListCheckpoint(scope, Checkpoint(targetId, targetPos, targetOffset).encode())
	}

	fun onResume() {
		button?.let {
			it.owner = this
			it.onJumpClick = ::jump
			it.onDisableClick = { onDisableRequested?.invoke() }
			// Whatever the previous screen left on show is not ours to keep.
			it.hide(immediate = true)
		}
		isArmed = true
		pendingTarget = null
		tryShow()
	}

	fun onPause() {
		save()
		if (isOwner()) {
			hide()
		}
	}

	/** Call whenever the list content changes — the checkpoint can only be resolved once loaded. */
	fun onContentChanged() {
		if (!isOwner()) {
			return
		}
		val target = pendingTarget
		if (target == null) {
			tryShow()
			return
		}
		scrollOrReveal(target, fromTap = false)
	}

	private fun tryShow() {
		if (!isArmed) {
			return
		}
		val button = button ?: return
		val items = items() ?: return
		if (items.isEmpty() || items.any { it is LoadingState }) {
			return // not loaded yet, stay armed
		}
		isArmed = false
		// No rows at all (empty or error) means nothing to jump to; headers alone are folded rows
		if (items.any { it is EmptyState || it is ErrorState }) return
		val checkpoint = checkpoint() ?: return
		if (!settings.isListCheckpointEnabled || checkpoint.index < MIN_DISTANCE) {
			return
		}
		// If it is already loaded and near the top there is nowhere worth jumping to.
		val loadedAt = indexOf(checkpoint.mangaId)
		if (loadedAt in 0 until MIN_DISTANCE) {
			return
		}
		button.show()
		isObservingScroll = true
	}

	fun hide() {
		isArmed = false
		pendingTarget = null
		isObservingScroll = false
		button?.hide()
	}

	private fun jump() {
		val checkpoint = checkpoint() ?: run {
			hide()
			return
		}
		scrollOrReveal(checkpoint, fromTap = true)
	}

	/** Scrolls to the checkpoint, opening a folded date section if needed. */
	private fun scrollOrReveal(checkpoint: Checkpoint, fromTap: Boolean) {
		val position = indexOf(checkpoint.mangaId)
		if (position >= 0) {
			pendingTarget = null
			scrollTo(position, checkpoint.offset)
			if (!fromTap) {
				host?.hapticView?.invoke()?.hapticFeedback(HapticEffect.LIGHT_CLICK)
			}
			hide()
			return
		}
		if (onRevealHidden?.invoke(checkpoint.mangaId) == true) {
			pendingTarget = checkpoint
			button?.setTravelling()
			return
		}
		hide()
	}

	// requestScrollToItem defers the snap to the next measure pass (after Compose commits a newly paged
	// or unfolded list) and preserves negative scrollOffsets (when a section header sits above the row).
	private fun scrollTo(position: Int, offset: Int) {
		host?.gridState?.invoke()?.requestScrollToItem(position, -offset)
	}

	private fun indexOf(mangaId: Long) = items()
		?.indexOfFirst { it.rowId == mangaId } ?: -1

	private fun checkpoint() = Checkpoint.parse(settings.getListCheckpoint(scope))

	private fun items(): List<ListModel>? = host?.items?.invoke()

	private data class Checkpoint(
		val mangaId: Long,
		val index: Int,
		val offset: Int,
	) {

		fun encode() = "$mangaId:$index:$offset"

		companion object {

			fun parse(raw: String?): Checkpoint? {
				val parts = raw?.lineSequence()?.firstOrNull()?.split(':') ?: return null
				if (parts.size != 3) {
					return null
				}
				val mangaId = parts[0].toLongOrNull() ?: return null
				val index = parts[1].toIntOrNull() ?: return null
				val offset = parts[2].toIntOrNull() ?: return null
				return if (mangaId == 0L) null else Checkpoint(mangaId, index, offset)
			}
		}
	}

	companion object {

		/** Below this the checkpoint is close enough to the top that jumping would do nothing. */
		private const val MIN_DISTANCE = 6
	}
}

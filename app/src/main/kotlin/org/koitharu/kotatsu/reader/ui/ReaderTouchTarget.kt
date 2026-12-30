package org.koitharu.kotatsu.reader.ui

import android.view.View
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.requireLayoutCoordinates
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalView
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.util.ext.findActivity

/**
 * Marks a Compose button lying over the reader's pages, so a tap on it isn't also a tap on the page.
 * The reader finds View buttons through [View.getTouchables], which doesn't know Compose ones.
 */
fun Modifier.readerTouchTarget(isEnabled: Boolean): Modifier =
	if (isEnabled) this then ReaderTouchTargetElement else this

/** Whether a button marked with [readerTouchTarget] is on screen at this point. */
fun View.hasReaderTouchTarget(rawX: Int, rawY: Int): Boolean {
	val point = Offset(rawX.toFloat(), rawY.toFloat())
	return touchTargets()?.any { it.contains(point) } == true
}

// Kept on the window's decor view: a page can be composed while it's detached from its list
@Suppress("UNCHECKED_CAST")
private fun View.touchTargets() = getTag(R.id.tag_reader_touch_targets) as? MutableSet<ReaderTouchTargetNode>

private data object ReaderTouchTargetElement : ModifierNodeElement<ReaderTouchTargetNode>() {

	override fun create() = ReaderTouchTargetNode()

	override fun update(node: ReaderTouchTargetNode) = Unit

	override fun InspectorInfo.inspectableProperties() {
		name = "readerTouchTarget"
	}
}

private class ReaderTouchTargetNode : Modifier.Node(), CompositionLocalConsumerModifierNode {

	private var view: View? = null
	private var targets: MutableSet<ReaderTouchTargetNode>? = null

	override fun onAttach() {
		val view = currentValueOf(LocalView)
		val decor = view.context.findActivity()?.window?.decorView ?: return
		this.view = view
		targets = (decor.touchTargets() ?: HashSet<ReaderTouchTargetNode>().also {
			decor.setTag(R.id.tag_reader_touch_targets, it)
		}).also { it.add(this) }
	}

	override fun onDetach() {
		targets?.remove(this)
		targets = null
		view = null
	}

	fun contains(point: Offset): Boolean {
		if (view?.isShown != true) return false // a recycled page
		val coordinates = requireLayoutCoordinates()
		if (!coordinates.isAttached) return false
		val local = coordinates.screenToLocal(point)
		return local.x >= 0f && local.y >= 0f && local.x < coordinates.size.width && local.y < coordinates.size.height
	}
}

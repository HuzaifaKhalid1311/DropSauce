package org.koitharu.kotatsu.list.ui.size

import android.content.SharedPreferences
import android.content.res.Resources
import android.view.View
import android.widget.TextView
import androidx.annotation.StyleRes
import androidx.core.widget.TextViewCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.ui.widgets.IconsView
import org.koitharu.kotatsu.history.ui.util.ReadingProgressView
import java.util.WeakHashMap
import kotlin.math.roundToInt

class DynamicItemSizeResolver(
	resources: Resources,
	private val lifecycleOwner: LifecycleOwner,
	private val settings: AppSettings,
	private val adjustWidth: Boolean,
) : ItemSizeResolver, DefaultLifecycleObserver, SharedPreferences.OnSharedPreferenceChangeListener {

	private val gridWidth = resources.getDimension(R.dimen.preferred_grid_width)
	private val widthThreshold = resources.getDimensionPixelSize(R.dimen.small_grid_width)
	private val activeEntries = WeakHashMap<View, ViewEntry>()
	private var isLifecycleRegistered = false
	private var isPrefsSubscribed = false

	private val scaleFactor: Float
		get() = settings.gridSize / 100f

	override val cellWidth: Int
		// Fixed-width rows (search) stay within the old 150% ceiling: the grid's single-column sizes
		// would make a horizontal row show barely one card.
		get() = (gridWidth * if (adjustWidth) scaleFactor.coerceAtMost(MAX_ROW_SCALE) else scaleFactor).roundToInt()

	override fun attachToView(
		view: View,
		textView: TextView?,
		progressView: ReadingProgressView?,
		iconsView: IconsView?,
	) {
		if (lifecycleOwner.lifecycle.currentState == Lifecycle.State.DESTROYED) {
			return
		}
		if (!isLifecycleRegistered) {
			isLifecycleRegistered = true
			lifecycleOwner.lifecycle.addObserver(this)
		}
		val entry = ViewEntry(textView, progressView, iconsView)
		view.addOnAttachStateChangeListener(entry)
		if (view.isAttachedToWindow) {
			onEntryAttached(view, entry)
		}
	}

	override fun onSharedPreferenceChanged(sharedPreferences: SharedPreferences?, key: String?) {
		if (key == AppSettings.KEY_GRID_SIZE) {
			val newWidth = cellWidth
			for ((view, entry) in activeEntries) {
				entry.update(view, newWidth)
			}
		}
	}

	override fun onDestroy(owner: LifecycleOwner) {
		super.onDestroy(owner)
		if (isPrefsSubscribed) {
			isPrefsSubscribed = false
			settings.unsubscribe(this)
		}
		for ((view, entry) in activeEntries) {
			view.removeOnAttachStateChangeListener(entry)
		}
		activeEntries.clear()
		isLifecycleRegistered = false
	}

	private fun onEntryAttached(view: View, entry: ViewEntry) {
		if (lifecycleOwner.lifecycle.currentState == Lifecycle.State.DESTROYED) {
			return
		}
		activeEntries[view] = entry
		if (!isPrefsSubscribed) {
			isPrefsSubscribed = true
			settings.subscribe(this)
		}
		entry.update(view, cellWidth)
	}

	private fun onEntryDetached(view: View) {
		activeEntries.remove(view)
		if (activeEntries.isEmpty() && isPrefsSubscribed) {
			isPrefsSubscribed = false
			settings.unsubscribe(this)
		}
	}

	private inner class ViewEntry(
		private val textView: TextView?,
		private val progressView: ReadingProgressView?,
		private val iconsView: IconsView?,
	) : View.OnAttachStateChangeListener {

		@StyleRes
		private var prevTextAppearance = 0

		override fun onViewAttachedToWindow(v: View) {
			onEntryAttached(v, this)
		}

		override fun onViewDetachedFromWindow(v: View) {
			onEntryDetached(v)
		}

		fun update(view: View, newWidth: Int) {
			textView?.adjustTextAppearance(newWidth)
			if (adjustWidth) {
				val lp = view.layoutParams
				if (lp != null && lp.width != newWidth) {
					lp.width = newWidth
					view.layoutParams = lp
				}
			}
			progressView?.adjustSize(newWidth)
			iconsView?.setSmall(newWidth < widthThreshold)
		}

		private fun ReadingProgressView.adjustSize(width: Int) {
			// The pill auto-sizes to its text now; just pick a smaller text size for compact cells.
			setSmall(width < widthThreshold)
		}

		private fun TextView.adjustTextAppearance(width: Int) {
			val textAppearanceResId = if (width < widthThreshold) {
				R.style.TextAppearance_Kotatsu_GridTitle_Small_Overlay
			} else {
				R.style.TextAppearance_Kotatsu_GridTitle_Overlay
			}
			if (textAppearanceResId != prevTextAppearance) {
				prevTextAppearance = textAppearanceResId
				TextViewCompat.setTextAppearance(this, textAppearanceResId)
				requestLayout()
			}
		}
	}

	private companion object {

		const val MAX_ROW_SCALE = 1.5f
	}
}

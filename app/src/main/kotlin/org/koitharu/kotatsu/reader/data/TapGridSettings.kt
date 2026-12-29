package org.koitharu.kotatsu.reader.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import dagger.Reusable
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOn
import org.koitharu.kotatsu.core.util.ext.getEnumValue
import org.koitharu.kotatsu.core.util.ext.observeChanges
import org.koitharu.kotatsu.core.util.ext.putAll
import org.koitharu.kotatsu.core.util.ext.putEnumValue
import org.koitharu.kotatsu.reader.domain.TapGridArea
import org.koitharu.kotatsu.reader.ui.tapgrid.TapAction
import javax.inject.Inject

@Reusable
class TapGridSettings @Inject constructor(@ApplicationContext context: Context) {

	private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

	init {
		if (!prefs.getBoolean(KEY_INIT, false)) {
			initPrefs(withDefaultValues = true)
		}
	}

	fun getTapAction(area: TapGridArea, isLongTap: Boolean): TapAction? {
		val key = getPrefKey(area, isLongTap)
		return prefs.getEnumValue(key, TapAction::class.java)
	}

	fun setTapAction(area: TapGridArea, isLongTap: Boolean, action: TapAction?) {
		val key = getPrefKey(area, isLongTap)
		prefs.edit { putEnumValue(key, action) }
	}

	fun reset() {
		initPrefs(withDefaultValues = true)
	}

	fun disableAll() {
		initPrefs(withDefaultValues = false)
	}

	fun applyPreset(preset: TapGridPreset) {
		prefs.edit {
			clear()
			putPreset(preset)
			putBoolean(KEY_INIT, true)
		}
	}

	fun observeChanges() = prefs.observeChanges().flowOn(Dispatchers.IO)

	fun getAllValues(): Map<String, *> = prefs.all

	fun upsertAll(m: Map<String, *>) {
		// An empty bundle means the sender (older sync/backup) had no tap-grid data. Clearing here
		// would wipe the _init marker too, so the next reader open re-seeds defaults — the "tap
		// actions reset after a while" bug. Keep the local config instead.
		if (m.isEmpty()) return
		prefs.edit {
			clear()
			putAll(m)
			putBoolean(KEY_INIT, true)
		}
	}

	private fun initPrefs(withDefaultValues: Boolean) {
		prefs.edit {
			clear()
			if (withDefaultValues) {
				putPreset(TapGridPreset.LTR)
			}
			putBoolean(KEY_INIT, true)
		}
	}

	private fun getPrefKey(area: TapGridArea, isLongTap: Boolean): String = if (isLongTap) {
		area.name + SUFFIX_LONG
	} else {
		area.name
	}

	private fun SharedPreferences.Editor.putPreset(preset: TapGridPreset) {
		TapGridArea.entries.forEachIndexed { index, area ->
			putEnumValue(getPrefKey(area, false), preset.actions[index])
		}
		putEnumValue(getPrefKey(TapGridArea.CENTER, true), TapAction.SHOW_MENU)
	}

	/** [actions] has what a tap does in every [TapGridArea], laid out like the screen. */
	enum class TapGridPreset(internal vararg val actions: TapAction) {

		LTR(
			TapAction.PAGE_PREV, TapAction.PAGE_PREV, TapAction.PAGE_NEXT,
			TapAction.PAGE_PREV, TapAction.TOGGLE_UI, TapAction.PAGE_NEXT,
			TapAction.PAGE_PREV, TapAction.PAGE_NEXT, TapAction.PAGE_NEXT,
		),

		/** [LTR] mirrored: the left side goes forward. */
		RTL(
			TapAction.PAGE_NEXT, TapAction.PAGE_PREV, TapAction.PAGE_PREV,
			TapAction.PAGE_NEXT, TapAction.TOGGLE_UI, TapAction.PAGE_PREV,
			TapAction.PAGE_NEXT, TapAction.PAGE_NEXT, TapAction.PAGE_PREV,
		),

		/** Top row back, bottom row forward, middle sides change chapter. */
		WEBTOON(
			TapAction.PAGE_PREV, TapAction.PAGE_PREV, TapAction.PAGE_PREV,
			TapAction.CHAPTER_PREV, TapAction.TOGGLE_UI, TapAction.CHAPTER_NEXT,
			TapAction.PAGE_NEXT, TapAction.PAGE_NEXT, TapAction.PAGE_NEXT,
		),
	}

	private companion object {

		private const val PREFS_NAME = "tap_grid"
		private const val KEY_INIT = "_init"
		private const val SUFFIX_LONG = "_long"
	}
}

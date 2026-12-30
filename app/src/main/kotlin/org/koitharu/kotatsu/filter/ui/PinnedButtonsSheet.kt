package org.koitharu.kotatsu.filter.ui

import android.os.Bundle
import android.view.View
import androidx.annotation.CallSuper
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.ui.sheet.BaseAdaptiveSheet

/** A filter sheet whose Save and Reset buttons stay at the bottom of the screen while the sheet is dragged. */
abstract class PinnedButtonsSheet : BaseAdaptiveSheet() {

	override val titleRes: Int
		get() = R.string.filter

	override val isHandleCollapsible: Boolean
		get() = true

	/** Top edge of a bottom sheet. Changes with every frame of a drag: read it in layout and drawing only. */
	protected var sheetTop by mutableIntStateOf(0)
		private set

	protected var buttonsHeight by mutableIntStateOf(0)
		private set

	private var buttonsColor by mutableIntStateOf(0)

	@Composable
	protected abstract fun Filters(modifier: Modifier)

	protected abstract fun onResetClick()

	/** How much of the filters' end is out of reach right now, below the screen or under the buttons. */
	protected abstract fun Density.hiddenContentHeight(): Int

	protected fun Density.filtersEndSpace(): Int = 8.dp.roundToPx() + hiddenContentHeight()

	@CallSuper
	override fun onSheetCreated(savedInstanceState: Bundle?) {
		buttonsColor = sheetSurfaceColor(bottomSheet)
	}

	@CallSuper
	override fun onStart() {
		super.onStart()
		setHalfExpanded()
	}

	override fun onSheetMoved(sheet: View) {
		sheetTop = sheet.top
		buttonsColor = sheetSurfaceColor(sheet)
	}

	@Composable
	final override fun Content() {
		Column(modifier = Modifier.fillMaxSize()) {
			Filters(Modifier.weight(1f))
			Buttons()
		}
	}

	@Composable
	private fun Buttons() {
		val filter = FilterCoordinator.require(this)
		val isEnabled by filter.canSaveFilter.collectAsStateWithLifecycle()
		Row(
			modifier = Modifier
				.fillMaxWidth()
				.onSizeChanged { buttonsHeight = it.height }
				.graphicsLayer { translationY = -sheetTop.toFloat() }
				.drawBehind { drawRect(Color(buttonsColor)) }
				.padding(horizontal = 8.dp)
				.padding(top = 8.dp, bottom = 8.dp + with(LocalDensity.current) { bottomInset.toDp() }),
			horizontalArrangement = Arrangement.spacedBy(16.dp),
		) {
			FilledTonalButton(
				onClick = { showSaveFilterDialog(filter) },
				shapes = ButtonDefaults.shapes(),
				enabled = isEnabled,
				contentPadding = ButtonDefaults.SmallContentPadding,
				modifier = Modifier.weight(1f),
			) {
				Text(stringResource(R.string.save))
			}
			OutlinedButton(
				onClick = ::onResetClick,
				shapes = ButtonDefaults.shapes(),
				enabled = isEnabled,
				contentPadding = ButtonDefaults.SmallContentPadding,
				modifier = Modifier.weight(1f),
			) {
				Text(stringResource(R.string.reset))
			}
		}
	}
}

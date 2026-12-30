package org.koitharu.kotatsu.settings.reader

import android.content.Context
import android.graphics.Rect
import android.os.Bundle
import android.view.View
import androidx.activity.viewModels
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.AbsoluteRoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.viewbinding.ViewBinding
import dagger.hilt.android.AndroidEntryPoint
import org.koitharu.kotatsu.core.ui.compose.topBarSidePadding
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.prefs.observeAsFlow
import org.koitharu.kotatsu.core.ui.BaseActivity
import org.koitharu.kotatsu.core.ui.compose.TonalBackButton
import org.koitharu.kotatsu.core.ui.compose.windowBounds
import org.koitharu.kotatsu.core.ui.dialog.DialogCornerAction
import org.koitharu.kotatsu.core.ui.dialog.ExpressiveChoiceRow
import org.koitharu.kotatsu.core.ui.dialog.ExpressiveDialogCard
import org.koitharu.kotatsu.core.ui.dialog.showComposeDialog
import org.koitharu.kotatsu.core.ui.dialog.showConfirmDialog
import org.koitharu.kotatsu.core.ui.menu.MenuPopup
import org.koitharu.kotatsu.core.util.ext.adjustPopupMenuIcons
import org.koitharu.kotatsu.core.util.ext.consumeAllSystemBarsInsets
import org.koitharu.kotatsu.reader.data.TapGridSettings
import org.koitharu.kotatsu.reader.domain.TapGridArea
import org.koitharu.kotatsu.reader.ui.tapgrid.TapAction
import org.koitharu.kotatsu.search.ui.TonalCircleIconButton
import org.koitharu.kotatsu.settings.compose.DropSauceTheme
import org.koitharu.kotatsu.settings.compose.SettingsSearchHighlight
import org.koitharu.kotatsu.settings.compose.asHero

@AndroidEntryPoint
class ReaderTapGridConfigActivity : BaseActivity<ViewBinding>() {

	private val viewModel: ReaderTapGridConfigViewModel by viewModels()

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		val composeView = ComposeView(this)
		setContentView(ViewBinding { composeView })
		val settings = entryPoint.settings
		val bubbleZoom = settings.observeAsFlow(AppSettings.KEY_SPEECH_BUBBLE_ZOOM) { isSpeechBubbleZoomEnabled }
		composeView.setContent {
			DropSauceTheme {
				val content by viewModel.content.collectAsStateWithLifecycle()
				val isLongTapReserved by bubbleZoom.collectAsStateWithLifecycle(settings.isSpeechBubbleZoomEnabled)
				TapGridScreen(
					content = content,
					isLongTapReserved = isLongTapReserved,
					onBackClick = ::dispatchNavigateUp,
					onMenuClick = ::showMenu,
					onZoneClick = { showActionSelector(it, isLongTap = false) },
					onZoneLongClick = {
						if (isLongTapReserved) showLongTapUnavailable() else showActionSelector(it, isLongTap = true)
					},
				)
			}
		}
	}

	override fun onApplyWindowInsets(v: View, insets: WindowInsetsCompat): WindowInsetsCompat {
		val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
		v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
		return insets.consumeAllSystemBarsInsets()
	}

	private fun showMenu(anchorBounds: Rect) {
		MenuPopup(viewBinding.root, anchorBounds).apply {
			fun add(@StringRes title: Int, @DrawableRes icon: Int, onClick: () -> Unit) {
				menu.add(title).setIcon(icon).setOnMenuItemClickListener {
					onClick()
					true
				}
			}
			add(R.string.tap_grid_presets, R.drawable.ic_tap_grid_presets, ::showPresetSelector)
			add(R.string.reset, R.drawable.ic_revert, ::confirmReset)
			add(R.string.disable_all, R.drawable.ic_disable, viewModel::disableAll)
			menu.adjustPopupMenuIcons(resources)
			setForceShowIcon(true)
			show()
		}
	}

	private fun showLongTapUnavailable() {
		showComposeDialog(this) { dismiss ->
			val title = stringResource(R.string.speech_bubble_zoom)
			val message = stringResource(R.string.bubble_zoom_grid_explanation, title)
			val colors = MaterialTheme.colorScheme
			ExpressiveDialogCard(
				icon = painterResource(R.drawable.ic_speech_bubble),
				title = stringResource(R.string.long_tap_action),
				cornerAction = DialogCornerAction(
					icon = painterResource(R.drawable.ic_close),
					label = stringResource(R.string.close),
					onClick = dismiss,
				),
			) {
				Text(
					text = buildAnnotatedString {
						append(message)
						val start = message.indexOf(title)
						val link = LinkAnnotation.Clickable(
							tag = AppSettings.KEY_SPEECH_BUBBLE_ZOOM,
							styles = TextLinkStyles(SpanStyle(color = colors.primary, textDecoration = TextDecoration.Underline)),
						) {
							dismiss()
							// The grid opens from Reader settings. Highlight the switch on return.
							SettingsSearchHighlight.request(title)
							finish()
						}
						if (start >= 0) addLink(link, start, start + title.length)
					},
					style = MaterialTheme.typography.bodyMedium,
					color = colors.onSurfaceVariant,
				)
			}
		}
	}

	private fun showActionSelector(area: TapGridArea, isLongTap: Boolean) {
		val selectedItem = viewModel.content.value[area]?.run {
			if (isLongTap) longTapAction else tapAction
		}?.ordinal ?: -1
		val names = listOf(getString(R.string.none)) + TapAction.entries.map { getString(it.nameStringResId) }
		showInstantChoiceDialog(
			context = this,
			icon = R.drawable.ic_tap,
			title = getString(if (isLongTap) R.string.long_tap_action else R.string.tap_action),
			options = names,
			selectedIndex = selectedItem + 1,
		) { which ->
			viewModel.setTapAction(area, isLongTap, TapAction.entries.getOrNull(which - 1))
		}
	}

	private fun showPresetSelector() {
		val presets = TapGridSettings.TapGridPreset.entries
		val names = presets.map {
			getString(
				when (it) {
					TapGridSettings.TapGridPreset.LTR -> R.string.tap_grid_preset_ltr
					TapGridSettings.TapGridPreset.RTL -> R.string.tap_grid_preset_rtl
					TapGridSettings.TapGridPreset.WEBTOON -> R.string.tap_grid_preset_webtoon
				},
			)
		}
		showInstantChoiceDialog(
			context = this,
			icon = R.drawable.ic_tap_grid_presets,
			title = getString(R.string.tap_grid_presets),
			options = names,
			selectedIndex = -1,
		) { index ->
			presets.getOrNull(index)?.let(viewModel::applyPreset)
		}
	}

	private fun confirmReset() {
		showConfirmDialog(
			context = this,
			icon = R.drawable.ic_revert,
			title = getString(R.string.reader_actions),
			message = getString(R.string.config_reset_confirm),
			confirmLabel = getString(R.string.reset),
			destructive = true,
		) {
			viewModel.reset()
		}
	}
}

// The middle row and column are slightly bigger.
private val GridWeights = floatArrayOf(0.33f, 0.34f, 0.33f)

@Composable
private fun TapGridScreen(
	content: Map<TapGridArea, ReaderTapGridConfigViewModel.TapActions>,
	isLongTapReserved: Boolean,
	onBackClick: () -> Unit,
	onMenuClick: (Rect) -> Unit,
	onZoneClick: (TapGridArea) -> Unit,
	onZoneLongClick: (TapGridArea) -> Unit,
) {
	Column(Modifier.fillMaxSize()) {
		Row(
			modifier = Modifier
				.fillMaxWidth()
				.height(64.dp)
				.padding(horizontal = topBarSidePadding()),
			verticalAlignment = Alignment.CenterVertically,
		) {
			TonalBackButton(onClick = onBackClick)
			Text(
				text = stringResource(R.string.reader_actions),
				style = MaterialTheme.typography.titleLarge.asHero(),
				maxLines = 1,
				overflow = TextOverflow.Ellipsis,
				modifier = Modifier
					.weight(1f)
					.padding(start = 10.dp, top = 4.dp),
			)
			val menuButton = remember { arrayOf<LayoutCoordinates?>(null) }
			TonalCircleIconButton(
				icon = R.drawable.ic_more_vert,
				contentDescription = R.string.more_options,
				onClick = { onMenuClick(menuButton[0].windowBounds()) },
				modifier = Modifier.onGloballyPositioned { menuButton[0] = it },
			)
		}
		Column(
			modifier = Modifier
				.weight(1f)
				.padding(6.dp),
		) {
			TapGridArea.entries.chunked(3).forEachIndexed { row, areas ->
				// Absolute: a zone is a place on the screen, it doesn't switch sides in right-to-left languages.
				Row(
					modifier = Modifier.weight(GridWeights[row]),
					horizontalArrangement = Arrangement.Absolute.Left,
				) {
					areas.forEachIndexed { column, area ->
						TapZone(
							area = area,
							actions = content[area],
							isLongTapReserved = isLongTapReserved,
							onClick = { onZoneClick(area) },
							onLongClick = { onZoneLongClick(area) },
							modifier = Modifier
								.weight(GridWeights[column])
								.fillMaxHeight()
								.padding(5.dp),
						)
					}
				}
			}
		}
	}
}

@Composable
private fun TapZone(
	area: TapGridArea,
	actions: ReaderTapGridConfigViewModel.TapActions?,
	isLongTapReserved: Boolean,
	onClick: () -> Unit,
	onLongClick: () -> Unit,
	modifier: Modifier = Modifier,
) {
	val colors = MaterialTheme.colorScheme
	// Only the outer corners are round, so the whole grid reads as a single rounded rectangle.
	val shape = remember(area) {
		fun corner(corner: TapGridArea) = if (area == corner) 24.dp else 0.dp
		AbsoluteRoundedCornerShape(
			topLeft = corner(TapGridArea.TOP_LEFT),
			topRight = corner(TapGridArea.TOP_RIGHT),
			bottomRight = corner(TapGridArea.BOTTOM_RIGHT),
			bottomLeft = corner(TapGridArea.BOTTOM_LEFT),
		)
	}
	val bold = SpanStyle(fontWeight = FontWeight.SemiBold)
	Box(
		modifier = modifier
			.clip(shape)
			.background(actions?.tapAction?.let { Color(it.color).copy(alpha = 70 / 255f) } ?: colors.surfaceContainerHighest)
			.combinedClickable(onLongClick = onLongClick, onClick = onClick)
			.padding(8.dp),
		contentAlignment = Alignment.Center,
	) {
		Text(
			text = buildAnnotatedString {
				appendLine(stringResource(R.string.tap_action))
				withStyle(bold) { appendLine(actions?.tapAction.label()) }
				appendLine()
				val longTapColor = if (isLongTapReserved) colors.onSurfaceVariant.copy(alpha = 0.38f) else Color.Unspecified
				withStyle(SpanStyle(color = longTapColor)) {
					appendLine(stringResource(R.string.long_tap_action))
					withStyle(bold) {
						append(if (isLongTapReserved) stringResource(R.string.not_available) else actions?.longTapAction.label())
					}
				}
			},
			color = colors.onSurfaceVariant,
			textAlign = TextAlign.Center,
			// Shrinks instead of losing the last lines where a zone is too low, like on a phone held sideways.
			// The normal size is 12sp; the limit is just above it so rounding can't make it skip that step.
			autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = 12.1.sp),
			style = MaterialTheme.typography.bodySmall.copy(lineHeight = (16 / 12f).em),
		)
	}
}

@Composable
private fun TapAction?.label(): String = stringResource(this?.nameStringResId ?: R.string.none)

/** Radio list that applies the tapped option immediately (no confirm button), like the old single-choice popup. */
private fun showInstantChoiceDialog(
	context: Context,
	@DrawableRes icon: Int,
	title: String,
	options: List<String>,
	selectedIndex: Int,
	onSelect: (Int) -> Unit,
) {
	showComposeDialog(context) { dismiss ->
		ExpressiveDialogCard(
			icon = painterResource(icon),
			title = title,
			cornerAction = DialogCornerAction(
				icon = painterResource(R.drawable.ic_close),
				label = stringResource(android.R.string.cancel),
				onClick = dismiss,
			),
		) {
			options.forEachIndexed { index, option ->
				ExpressiveChoiceRow(
					index = index,
					count = options.size,
					text = option,
					isSelected = index == selectedIndex,
					onClick = {
						dismiss()
						onSelect(index)
					},
				)
			}
		}
	}
}

package org.koitharu.kotatsu.core.ui.topbar

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.ui.compose.TonalBackButton
import org.koitharu.kotatsu.core.ui.compose.topBarIconColor
import org.koitharu.kotatsu.core.ui.compose.topBarSidePadding
import org.koitharu.kotatsu.core.ui.compose.windowBounds
import org.koitharu.kotatsu.core.ui.menu.BarButtons
import org.koitharu.kotatsu.core.ui.menu.MenuAction
import org.koitharu.kotatsu.core.ui.menu.maxBarButtons
import org.koitharu.kotatsu.core.ui.menu.showMenu
import org.koitharu.kotatsu.core.ui.menu.splitForTopBar
import org.koitharu.kotatsu.search.ui.IncognitoTextInput
import kotlin.math.roundToInt
import androidx.appcompat.R as appcompatR

/** The row of buttons, which always stays. */
internal val PinnedHeight = 64.dp

/** What the big title adds below it. */
private val ExpandedExtraHeight = 48.dp

/** A little of what's behind the bar shows through its buttons. */
internal const val BUTTON_ALPHA = 0.85f

private val ButtonSize = 46.dp
private val SearchEasing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
private const val SEARCH_ENTER_MS = 280
private const val SEARCH_EXIT_MS = 220
private val SearchSlide = 36.dp

/**
 * The top bar of every screen: the back button, a search field, connected buttons with a 3-dot menu and, below
 * them, the big title that moves up between them.
 *
 * It is always laid out in its full height. Whoever places it moves it up by [TopBarState.offset]; the buttons
 * go the other way inside, so they stay where they are.
 */
@Composable
fun TopBar(state: TopBarState, modifier: Modifier = Modifier) {
	val title = rememberTopBarTitle(state.titleStyle)
	val colors = MaterialTheme.colorScheme
	val sidePadding = topBarSidePadding()
	val hasTitle = state.titleStyle != TopBarTitleStyle.NONE
	val isCollapsed by remember(state) { derivedStateOf { state.isCollapsed } }
	val isSearchOpen = state.search?.isOpen == true
	SideEffect { state.onSearchOpenChanged(isSearchOpen) }
	Layout(
		modifier = modifier
			.fillMaxWidth()
			.clipToBounds()
			.then(if (hasTitle) Modifier.background(colors.background) else Modifier),
		content = {
			Spacer(
				if (!hasTitle) Modifier else Modifier
					.semantics {
						heading()
						contentDescription = state.title
						// An AppBarLayout offers this to TalkBack itself
						if (state.scope != null && state.isCollapsing) {
							fun moveTo(isExpanded: Boolean): Boolean {
								state.setExpanded(isExpanded, isAnimated = true)
								return true
							}
							if (isCollapsed) expand { moveTo(isExpanded = true) } else collapse { moveTo(isExpanded = false) }
						}
					}
					.drawBehind { title.draw(this, state) },
			)
			Box { state.expandedContent?.let { ExpandedContent(state, it) } }
			val search = state.search?.takeIf { it.isOpen }
			// While searching it is always an arrow that closes the search
			TonalBackButton(
				onClick = { if (search != null) search.close() else state.onNavigateUp() },
				icon = if (search != null) R.drawable.ic_arrow_back else state.navigationIcon,
				label = if (search != null) {
					appcompatR.string.abc_toolbar_collapse_description
				} else {
					appcompatR.string.abc_action_bar_up_description
				},
				containerColor = colors.surfaceContainer.copy(alpha = BUTTON_ALPHA),
			)
			BoxWithConstraints {
				// In two-pane settings only the first pane is available to the bar.
				val maxButtons = maxBarButtons(maxWidth.value.toInt(), LocalConfiguration.current.screenHeightDp)
				Row(verticalAlignment = Alignment.CenterVertically) {
					TopBarButtons(state, maxButtons)
					state.endContent?.invoke()
				}
			}
			Box { search?.let { key(it) { SearchField(it) } } }
		},
	) { measurables, constraints ->
		val insets = state.insets
		val fullWidth = constraints.maxWidth
		val width = fullWidth - insets.left - insets.right
		val side = sidePadding.roundToPx()
		val loose = Constraints(maxWidth = width, maxHeight = PinnedHeight.roundToPx())
		val navigation = measurables[2].measure(loose)
		val end = measurables[3].measure(loose)
		val endStart = width - side - end.width
		// In the Extension manager the field starts right at the button, to make up for its icon
		val searchStart = if (state.search?.hasLeadingIcon == true) {
			side + ButtonSize.roundToPx()
		} else {
			(CollapsedTitleStart - 4.dp).roundToPx()
		}
		val search = measurables[4].measure(loose.copy(maxWidth = (endStart - searchStart).coerceAtLeast(0)))

		// Before the title, which has to know how much room it gets
		val besideTitle = measurables[1].measure(
			Constraints.fixed(width, (PinnedHeight + ExpandedExtraHeight).roundToPx()),
		)
		val extraLines = title.measure(this, layoutDirection, state, width, collapsedEnd = endStart)
		val pinned = PinnedHeight.roundToPx()
		val expanded = if (state.isCollapsing) {
			pinned + (ExpandedExtraHeight + state.titleBottomSpace).roundToPx() + extraLines
		} else {
			pinned
		}
		val height = insets.top + expanded
		state.range = expanded - pinned
		state.expandedHeight = height

		val titleArea = measurables[0].measure(Constraints.fixed(width, height))
		layout(fullWidth, height) {
			val startInset = if (layoutDirection == LayoutDirection.Rtl) insets.right else insets.left
			titleArea.placeRelative(startInset, 0)
			if (state.fraction < 1f) besideTitle.placeRelative(startInset, height - besideTitle.height)
			val top = insets.top - state.offset.roundToInt()
			fun center(itemHeight: Int) = top + (pinned - itemHeight) / 2
			navigation.placeRelative(startInset + side, center(navigation.height))
			end.placeRelative(startInset + endStart, center(end.height))
			search.placeRelative(startInset + searchStart, center(search.height))
		}
	}
}

/** Falls behind while the bar moves up and is covered as soon as it starts to. */
@Composable
private fun ExpandedContent(state: TopBarState, content: @Composable BoxScope.() -> Unit) {
	val isExpanded by remember(state) { derivedStateOf { state.offset == 0f } }
	val alpha by animateFloatAsState(
		targetValue = if (isExpanded) 1f else 0f,
		animationSpec = tween(600, easing = SearchEasing),
		label = "topBarExpandedContent",
	)
	Box(
		modifier = Modifier
			.fillMaxWidth()
			.height(PinnedHeight + ExpandedExtraHeight)
			.graphicsLayer {
				this.alpha = alpha
				translationY = -state.offset * 0.5f
			},
		content = content,
	)
}

// region Buttons

@Composable
private fun TopBarButtons(state: TopBarState, maxButtons: Int) {
	val isSearchOpen = state.search?.isOpen == true
	// The buttons come back sliding when the search closes
	val progress = remember { Animatable(1f) }
	var wasSearchOpen by remember { mutableStateOf(isSearchOpen) }
	LaunchedEffect(isSearchOpen) {
		val isClosing = wasSearchOpen && !isSearchOpen
		if (isClosing) progress.snapTo(0f)
		wasSearchOpen = isSearchOpen
		if (isClosing) progress.animateTo(1f, tween(SEARCH_EXIT_MS, easing = SearchEasing)) else progress.snapTo(1f)
	}
	val direction = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1f else 1f
	BarButtonsRow(
		content = state.actions.splitForTopBar(maxButtons, isSearchOpen),
		readOverflow = {
			state.readActions().splitForTopBar(maxButtons, state.search?.isOpen == true).overflow
		},
		keepStartFlat = isSearchOpen,
		onOverflowOpener = { state.overflowOpener = it },
		modifier = Modifier.graphicsLayer {
			// Not yet started on the very first frame after the search
			val p = if (wasSearchOpen && !isSearchOpen) 0f else progress.value
			alpha = p
			translationX = -SearchSlide.toPx() * 0.4f * direction * (1f - p)
		},
	)
}

/** Connected buttons, or a single round one. [readOverflow] is read when the 3-dot menu opens. */
@Composable
internal fun BarButtonsRow(
	content: BarButtons,
	readOverflow: () -> List<MenuAction>,
	modifier: Modifier = Modifier,
	keepStartFlat: Boolean = false,
	onOverflowOpener: ((() -> Unit)?) -> Unit = {},
) {
	val count = content.buttons.size + if (content.overflow.isNotEmpty()) 1 else 0
	Row(modifier, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
		content.buttons.forEachIndexed { index, action ->
			// Key each button so removing the leading search button never hands its active
			// press ripple to the next button that shifts into index 0.
			key(action.title, action.icon) {
				BarButton(
					icon = painterResource(action.icon),
					label = action.title,
					index = index,
					count = count,
					keepStartFlat = keepStartFlat,
					isEnabled = action.isEnabled,
					iconAlpha = if (action.isDimmed) 0.38f else 1f,
					onClick = action.onClick,
				)
			}
		}
		if (content.overflow.isNotEmpty()) {
			key("overflow") {
				val view = LocalView.current
				val coordinates = remember { arrayOfNulls<LayoutCoordinates>(1) }
				val currentReadOverflow by rememberUpdatedState(readOverflow)
				val isOpen = remember { booleanArrayOf(false) }
				val open: () -> Unit = {
					// The menu key also works while the menu is open
					if (!isOpen[0]) {
						isOpen[0] = showMenu(view, coordinates[0].windowBounds(), onDismiss = { isOpen[0] = false }) {
							currentReadOverflow()
						}
					}
				}
				DisposableEffect(Unit) {
					onOverflowOpener(open)
					onDispose { onOverflowOpener(null) }
				}
				BarButton(
					icon = painterResource(R.drawable.ic_more_vert),
					label = stringResource(appcompatR.string.abc_action_menu_overflow_description),
					index = count - 1,
					count = count,
					keepStartFlat = keepStartFlat,
					modifier = Modifier.onPlaced { coordinates[0] = it },
					onClick = open,
				)
			}
		}
	}
}

/** One of [count] connected buttons. A lone one is as round and big as the back button unless [keepStartFlat]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BarButton(
	icon: Painter,
	label: String,
	index: Int,
	count: Int,
	modifier: Modifier = Modifier,
	keepStartFlat: Boolean = false,
	isEnabled: Boolean = true,
	iconAlpha: Float = 1f,
	onClick: () -> Unit,
) {
	val start = if (index == 0 && !keepStartFlat) ButtonSize / 2 else 8.dp
	val end = if (index == count - 1) ButtonSize / 2 else 8.dp
	TooltipBox(
		positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Below),
		tooltip = { PlainTooltip { Text(label) } },
		state = rememberTooltipState(),
	) {
		Box(
			contentAlignment = Alignment.Center,
			modifier = modifier
				.size(width = if (count == 1 && !keepStartFlat) ButtonSize else 42.dp, height = ButtonSize)
				.clip(RoundedCornerShape(topStart = start, bottomStart = start, topEnd = end, bottomEnd = end))
				.background(MaterialTheme.colorScheme.surfaceContainer.copy(alpha = BUTTON_ALPHA))
				.clickable(enabled = isEnabled, role = Role.Button, onClick = onClick),
		) {
			Icon(
				painter = icon,
				contentDescription = label,
				tint = topBarIconColor().copy(alpha = iconAlpha),
				modifier = Modifier.size(22.dp),
			)
		}
	}
}

/** A filled button with a text, for [TopBarState.endContent]. */
@Composable
fun TopBarTextButton(
	text: String,
	modifier: Modifier = Modifier,
	@DrawableRes icon: Int = 0,
	isEnabled: Boolean = true,
	onClick: () -> Unit,
) {
	Button(
		onClick = onClick,
		enabled = isEnabled,
		contentPadding = PaddingValues(horizontal = 16.dp),
		modifier = modifier.height(40.dp),
	) {
		if (icon != 0) {
			Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(18.dp))
			Spacer(Modifier.width(8.dp))
		}
		Text(text, maxLines = 1)
	}
}

// endregion

// region Search

@Composable
private fun SearchField(search: TopBarSearch) {
	val colors = MaterialTheme.colorScheme
	val keyboard = LocalSoftwareKeyboardController.current
	val focusRequester = remember { FocusRequester() }
	val progress = remember { Animatable(0f) }
	val direction = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1f else 1f
	var value by remember {
		val text = search.query.orEmpty()
		mutableStateOf(TextFieldValue(text, TextRange(text.length)))
	}
	LaunchedEffect(Unit) {
		focusRequester.requestFocus()
		keyboard?.show()
		progress.animateTo(1f, tween(SEARCH_ENTER_MS, easing = SearchEasing))
	}
	fun update(newValue: TextFieldValue) {
		value = newValue
		search.update(newValue.text)
	}

	val style = MaterialTheme.typography.bodyLarge.copy(fontSize = 18.sp, letterSpacing = 0.sp, color = colors.onSurface)
	Row(
		verticalAlignment = Alignment.CenterVertically,
		modifier = Modifier
			.graphicsLayer {
				alpha = progress.value
				translationX = SearchSlide.toPx() * direction * (1f - progress.value)
			}
			// SearchView's own limit
			.widthIn(max = 320.dp)
			.fillMaxWidth()
			.height(48.dp)
			.padding(horizontal = 8.dp),
	) {
		if (search.hasLeadingIcon) {
			Box(Modifier.padding(start = 8.dp).size(32.dp), contentAlignment = Alignment.Center) {
				SearchIcon(24.dp)
			}
		}
		val lineColor = colors.onSurfaceVariant.copy(alpha = 0.2f)
		Row(
			verticalAlignment = Alignment.CenterVertically,
			modifier = Modifier
				.weight(1f)
				.height(48.dp)
				.drawBehind {
					val y = size.height - 0.5.dp.toPx() / 2
					drawLine(lineColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 0.5.dp.toPx())
				},
		) {
			IncognitoTextInput(remember(search) { search.isIncognito() }) {
				BasicTextField(
					value = value,
					onValueChange = ::update,
					singleLine = true,
					textStyle = style,
					cursorBrush = SolidColor(colors.primary),
					keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
					keyboardActions = KeyboardActions(
						onSearch = { if (value.text.isNotBlank() && !search.onSubmit(value.text)) keyboard?.hide() },
					),
					decorationBox = { field ->
						Box(Modifier.fillMaxHeight(), contentAlignment = Alignment.CenterStart) {
							if (value.text.isEmpty()) SearchHint(search, style)
							field()
						}
					},
					modifier = Modifier
						.weight(1f)
						.height(36.dp)
						.padding(horizontal = 8.dp)
						.focusRequester(focusRequester),
				)
			}
			if (value.text.isNotEmpty()) {
				Box(
					contentAlignment = Alignment.Center,
					modifier = Modifier
						.size(width = 40.dp, height = 48.dp)
						.clickable(
							interactionSource = null,
							indication = ripple(bounded = false, radius = 20.dp),
							role = Role.Button,
							onClick = {
								update(TextFieldValue())
								focusRequester.requestFocus()
								keyboard?.show()
							},
						),
				) {
					Icon(
						painter = painterResource(appcompatR.drawable.abc_ic_clear_material),
						contentDescription = stringResource(appcompatR.string.abc_searchview_description_clear),
						tint = colors.onSurfaceVariant,
					)
				}
			}
		}
	}
}

@Composable
private fun SearchHint(search: TopBarSearch, style: TextStyle) {
	Row(verticalAlignment = Alignment.CenterVertically) {
		if (!search.hasLeadingIcon) {
			Spacer(Modifier.size(4.dp))
			SearchIcon(22.dp)
			Spacer(Modifier.size(4.dp))
		}
		Text(
			text = search.hint,
			style = style,
			color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
			maxLines = 1,
			overflow = TextOverflow.Ellipsis,
		)
	}
}

@Composable
private fun SearchIcon(size: Dp) = Icon(
	painter = painterResource(appcompatR.drawable.abc_ic_search_api_material),
	contentDescription = null,
	tint = MaterialTheme.colorScheme.onSurfaceVariant,
	modifier = Modifier.size(size),
)

// endregion

package org.koitharu.kotatsu.settings.compose

import android.graphics.Rect
import android.os.Build
import android.view.View
import android.view.WindowManager
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.annotation.RequiresApi
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onInterceptKeyBeforeSoftKeyboard
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.core.util.ext.findActivity
import org.koitharu.kotatsu.core.util.ext.getThemeColor
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import org.koitharu.kotatsu.settings.utils.AutoCompleteProvider
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

private val SuggestionHeight = 64.dp

/** Text field for a comma-separated list, with a drop-down of [provider]'s suggestions for the word being typed. */
@Composable
fun AutoCompleteTextField(
	value: TextFieldValue,
	onValueChange: (TextFieldValue) -> Unit,
	provider: AutoCompleteProvider,
	modifier: Modifier = Modifier,
) {
	val colors = MaterialTheme.colorScheme
	val scope = rememberCoroutineScope()
	var loading by remember { mutableStateOf<Job?>(null) }
	// Every result counts as new, even an equal one: the drop-down then measures its room again.
	var suggestions by remember { mutableStateOf(emptyList<String>(), referentialEqualityPolicy()) }
	// The suggestion picked with the arrow keys of a real keyboard.
	var selected by remember { mutableIntStateOf(-1) }
	var field by remember { mutableStateOf<LayoutCoordinates?>(null) }

	fun dismiss() {
		loading?.cancel()
		suggestions = emptyList()
		selected = -1
	}

	fun suggestFor(newValue: TextFieldValue) {
		val end = newValue.selection.end
		val word = newValue.text.substring(wordStart(newValue.text, end), end)
		if (word.isEmpty()) {
			dismiss()
			return
		}
		loading?.cancel()
		selected = -1
		loading = scope.launch {
			suggestions = runCatchingCancellable { provider.getSuggestions(word) }.getOrDefault(emptyList())
		}
	}

	fun pick(suggestion: String) {
		onValueChange(value.completeWord(suggestion))
		dismiss()
	}

	val interactionSource = remember { MutableInteractionSource() }
	val isFocused by interactionSource.collectIsFocusedAsState()
	Box(modifier.onGloballyPositioned { field = it }) {
		BasicTextField(
			value = value,
			onValueChange = {
				onValueChange(it)
				if (it.text != value.text) {
					suggestFor(it)
				}
			},
			textStyle = MaterialTheme.typography.bodyLarge.copy(
				color = colors.onSurface,
				fontSize = 18.sp,
				lineHeight = TextUnit.Unspecified,
				letterSpacing = 0.sp,
				textDirection = TextDirection.Content,
				platformStyle = PlatformTextStyle(includeFontPadding = true),
			),
			singleLine = true,
			keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
			interactionSource = interactionSource,
			cursorBrush = SolidColor(colors.primary),
			modifier = Modifier
				.fillMaxWidth()
				.onFocusChanged { if (!it.isFocused) dismiss() }
				// Back closes the drop-down before the keyboard.
				.onInterceptKeyBeforeSoftKeyboard { event ->
					val isBack = suggestions.isNotEmpty() && (event.key == Key.Back || event.key == Key.Escape)
					if (isBack && event.type == KeyEventType.KeyUp) dismiss()
					isBack
				}
				.onPreviewKeyEvent { event ->
					val isDown = event.type == KeyEventType.KeyDown
					when {
						suggestions.isEmpty() -> false
						event.key == Key.DirectionDown -> {
							if (isDown) selected = min(selected + 1, suggestions.lastIndex)
							true
						}
						event.key == Key.DirectionUp -> {
							if (isDown) selected = max(selected - 1, -1)
							true
						}
						event.key == Key.Tab || selected >= 0 && event.key in ConfirmKeys -> {
							if (isDown) suggestions.getOrNull(selected)?.let(::pick)
							true
						}
						else -> false
					}
				}
				.drawBehind {
					val inset = 4.dp.toPx()
					drawRect(
						color = if (isFocused) colors.primary else colors.onSurface,
						topLeft = Offset(inset, size.height - 9.dp.toPx()),
						size = Size(size.width - inset * 2, (if (isFocused) 2.dp else 1.dp).toPx()),
					)
				}
				.padding(start = 4.dp, end = 4.dp, top = 10.dp, bottom = 11.dp),
		)
		field?.let {
			SuggestionsDropDown(
				suggestions = suggestions,
				selected = selected,
				field = it,
				onPick = ::pick,
				onDismiss = ::dismiss,
			)
		}
	}
}

private val ConfirmKeys = setOf(Key.Enter, Key.NumPadEnter, Key.DirectionCenter)

@Composable
private fun SuggestionsDropDown(
	suggestions: List<String>,
	selected: Int,
	field: LayoutCoordinates,
	onPick: (String) -> Unit,
	onDismiss: () -> Unit,
) {
	val visibility = remember { MutableTransitionState(false) }
	visibility.targetState = suggestions.isNotEmpty()
	// Still there while the drop-down fades out.
	var rows by remember { mutableStateOf(suggestions) }
	if (suggestions.isNotEmpty()) {
		rows = suggestions
	}
	if (!visibility.currentState && !visibility.targetState || !field.isAttached) {
		return
	}
	val view = LocalView.current
	val screen = view.visibleScreen()
	val fieldTop = field.positionOnScreen().y.toInt()
	val roomAbove = fieldTop - screen.top
	val roomBelow = screen.bottom - fieldTop - field.size.height
	val density = LocalDensity.current
	val rowHeightPx = with(density) { SuggestionHeight.roundToPx() }
	val height = min(rows.size * rowHeightPx, max(roomAbove, roomBelow)).coerceAtLeast(0)
	val isBelow = height <= roomBelow
	val origin = TransformOrigin(0.5f, if (isBelow) 0f else 1f)

	if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && visibility.targetState) {
		BackBeforeKeyboard(view, onDismiss)
	}
	Popup(
		popupPositionProvider = remember(isBelow) { DropDownPosition(isBelow) },
		onDismissRequest = onDismiss,
		// Never focused, so typing goes on; and kept behind the keyboard, so its keys aren't taps outside.
		properties = remember {
			PopupProperties(
				flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
					WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM or
					WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
			)
		},
	) {
		AnimatedVisibility(
			visibleState = visibility,
			enter = scaleIn(tween(220, easing = decelerate(5)), 0.9f, origin) + fadeIn(tween(150, easing = decelerate(3))),
			exit = scaleOut(tween(220, easing = decelerate(5)), 0.9f, origin) + fadeOut(tween(150, easing = decelerate(3))),
		) {
			val scrollState = rememberScrollState()
			LaunchedEffect(selected) {
				if (selected >= 0) scrollState.scrollTo(selected * rowHeightPx)
			}
			Surface(
				shape = RoundedCornerShape(2.dp),
				color = Color(LocalContext.current.getThemeColor(android.R.attr.colorBackground)),
				contentColor = MaterialTheme.colorScheme.onSurface,
				shadowElevation = 8.dp,
				modifier = with(density) {
					Modifier
						.width(field.size.width.toDp())
						.heightIn(max = height.toDp())
				},
			) {
				Column(Modifier.verticalScroll(scrollState)) {
					rows.forEachIndexed { index, suggestion ->
						Text(
							text = suggestion,
							style = MaterialTheme.typography.bodyLarge.copy(letterSpacing = 0.sp),
							maxLines = 1,
							overflow = TextOverflow.Ellipsis,
							modifier = Modifier
								.fillMaxWidth()
								.height(SuggestionHeight)
								.background(
									if (index == selected) {
										MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)
									} else {
										Color.Transparent
									},
								)
								.clickable(enabled = suggestions.isNotEmpty()) { onPick(suggestion) }
								.padding(horizontal = 8.dp)
								.wrapContentHeight(),
						)
					}
				}
			}
		}
	}
}

/** The system's back gesture reaches the keyboard first, unless it's asked for as an overlay. */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
private fun BackBeforeKeyboard(view: View, onBack: () -> Unit) {
	val currentOnBack by rememberUpdatedState(onBack)
	DisposableEffect(view) {
		val dispatcher = view.findOnBackInvokedDispatcher()
		val callback = OnBackInvokedCallback { currentOnBack() }
		dispatcher?.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_OVERLAY, callback)
		onDispose { dispatcher?.unregisterOnBackInvokedCallback(callback) }
	}
}

private class DropDownPosition(private val isBelow: Boolean) : PopupPositionProvider {

	override fun calculatePosition(
		anchorBounds: IntRect,
		windowSize: IntSize,
		layoutDirection: LayoutDirection,
		popupContentSize: IntSize,
	) = IntOffset(
		x = anchorBounds.left,
		y = if (isBelow) anchorBounds.bottom else anchorBounds.top - popupContentSize.height,
	)
}

/**
 * The part of the screen the keyboard leaves free. A dialog's window only knows about a keyboard that
 * covers it, so the activity behind it is asked too.
 */
private fun View.visibleScreen(): Rect {
	val frame = Rect().also(::getWindowVisibleDisplayFrame)
	val decor = context.findActivity()?.window?.decorView ?: return frame
	val keyboard = ViewCompat.getRootWindowInsets(decor)?.getInsets(WindowInsetsCompat.Type.ime())?.bottom ?: 0
	if (keyboard > 0) {
		val location = IntArray(2).also(decor::getLocationOnScreen)
		frame.bottom = min(frame.bottom, location[1] + decor.height - keyboard)
	}
	return frame
}

private fun decelerate(power: Int) = Easing { 1f - (1f - it).pow(power) }

/** Where the word that ends at the [cursor] starts: after the comma before it, without the spaces in between. */
internal fun wordStart(text: String, cursor: Int): Int {
	var start = text.lastIndexOf(',', cursor - 1) + 1
	while (start < cursor && text[start] == ' ') {
		start++
	}
	return start
}

/** Replaces what's typed of the word before the cursor with [suggestion] and a comma, ready for the next word. */
internal fun TextFieldValue.completeWord(suggestion: String): TextFieldValue {
	val start = wordStart(text, selection.end)
	val word = if (suggestion.trimEnd(' ').endsWith(',')) suggestion else "$suggestion, "
	return TextFieldValue(
		text = text.replaceRange(start, selection.end, word),
		selection = TextRange(start + word.length),
	)
}

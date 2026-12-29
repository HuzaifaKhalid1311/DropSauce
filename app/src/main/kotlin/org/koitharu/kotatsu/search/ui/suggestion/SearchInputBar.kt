package org.koitharu.kotatsu.search.ui.suggestion

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.prefs.NavItem
import org.koitharu.kotatsu.core.ui.compose.topBarIconColor
import org.koitharu.kotatsu.search.ui.ActiveSearchBarHeight
import org.koitharu.kotatsu.search.ui.IncognitoTextInput

internal fun sanitizeSingleLineText(text: String): String {
	if ('\n' !in text && '\r' !in text) return text
	val sb = StringBuilder(text.length)
	var i = 0
	while (i < text.length) {
		when (val ch = text[i]) {
			'\r' -> {
				sb.append(' ')
				if (i + 1 < text.length && text[i + 1] == '\n') i++
			}
			'\n' -> sb.append(' ')
			else -> sb.append(ch)
		}
		i++
	}
	return sb.toString()
}

internal fun sanitizeSingleLine(value: TextFieldValue): TextFieldValue {
	val text = value.text
	if ('\n' !in text && '\r' !in text) return value
	val sb = StringBuilder(text.length)
	val indexMap = IntArray(text.length + 1)
	var i = 0
	while (i < text.length) {
		indexMap[i] = sb.length
		when (val ch = text[i]) {
			'\r' -> {
				sb.append(' ')
				if (i + 1 < text.length && text[i + 1] == '\n') {
					indexMap[i + 1] = sb.length
					i++
				}
			}
			'\n' -> sb.append(' ')
			else -> sb.append(ch)
		}
		i++
	}
	indexMap[text.length] = sb.length
	val selStart = indexMap[value.selection.start.coerceIn(0, text.length)]
	val selEnd = indexMap[value.selection.end.coerceIn(0, text.length)]
	val newComposition = value.composition?.let { comp ->
		TextRange(
			indexMap[comp.start.coerceIn(0, text.length)],
			indexMap[comp.end.coerceIn(0, text.length)],
		)
	}
	return value.copy(
		text = sb.toString(),
		selection = TextRange(selStart, selEnd),
		composition = newComposition,
	)
}

/**
 * Interior controls for the active search bar (the pill surface itself is painted by the morphing
 * GPU Canvas behind it so opening & closing never duplicates or shifts the capsule).
 */
@Composable
internal fun ActiveSearchInputBar(
	value: TextFieldValue,
	scopeTab: NavItem?,
	scope: NavItem?,
	onScopeClick: (NavItem) -> Unit,
	isIncognito: Boolean,
	focusRequester: FocusRequester,
	onValueChange: (TextFieldValue) -> Unit,
	onFieldFocused: () -> Unit,
	onBackClick: () -> Unit,
	onClearClick: () -> Unit,
	onSubmit: () -> Unit,
	modifier: Modifier = Modifier,
) {
	val colors = MaterialTheme.colorScheme
	val iconTint = topBarIconColor()
	val keyboardController = LocalSoftwareKeyboardController.current
	val hasText = value.text.isNotEmpty()
	val trailingEndPad by animateDpAsState(
		targetValue = when {
			hasText -> 86.dp
			isIncognito -> 44.dp
			else -> 12.dp
		},
		animationSpec = tween(durationMillis = 180, easing = EmphasizedDecelerate),
		label = "searchTrailingEndPad",
	)

	Row(
		modifier = modifier
			.height(ActiveSearchBarHeight)
			.clip(CircleShape)
			// The round search button is as far from the end of the pill as from its top and bottom.
			.padding(start = 4.dp, end = 12.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		IconButton(
			onClick = onBackClick,
			modifier = Modifier.size(44.dp),
		) {
			Icon(
				painter = painterResource(R.drawable.ic_arrow_back),
				contentDescription = stringResource(R.string.close),
				tint = iconTint,
				modifier = Modifier.size(22.dp),
			)
		}

		Spacer(Modifier.width(2.dp))

		// Favourites / History button of the tab search was opened from: tapping it limits the search to that tab.
		if (scopeTab != null) {
			ScopeTag(tab = scopeTab, isActive = scope == scopeTab, onClick = { onScopeClick(scopeTab) })
		}

		Box(
			modifier = Modifier
				.weight(1f)
				.fillMaxHeight(),
			contentAlignment = Alignment.CenterStart,
		) {
			Box(
				modifier = Modifier
					.fillMaxSize()
					.padding(end = trailingEndPad)
					.clickable(
						interactionSource = remember { MutableInteractionSource() },
						indication = null,
						onClick = {
							onFieldFocused()
							runCatching { focusRequester.requestFocus() }
							keyboardController?.show()
						},
					),
				contentAlignment = Alignment.CenterStart,
			) {
				androidx.compose.animation.AnimatedVisibility(
					visible = !hasText,
					enter = fadeIn(tween(durationMillis = 140)),
					exit = fadeOut(tween(durationMillis = 90)),
				) {
					Text(
						text = stringResource(R.string.search_hint),
						style = MaterialTheme.typography.bodyLarge,
						color = colors.onSurfaceVariant,
						maxLines = 1,
						overflow = TextOverflow.Ellipsis,
					)
				}
				IncognitoTextInput(isIncognito = isIncognito) {
					BasicTextField(
						value = value,
						onValueChange = onValueChange,
						singleLine = true,
						textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
						cursorBrush = SolidColor(colors.primary),
						keyboardOptions = KeyboardOptions(
							keyboardType = KeyboardType.Text,
							imeAction = ImeAction.Search,
						),
						keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
						modifier = Modifier
							.fillMaxWidth()
							.focusRequester(focusRequester)
							.onFocusChanged { state ->
								if (state.isFocused) {
									onFieldFocused()
								}
							},
					)
				}
			}

			androidx.compose.animation.AnimatedVisibility(
				visible = hasText,
				enter = fadeIn(tween(durationMillis = 160, easing = EmphasizedDecelerate)) +
					scaleIn(spring(dampingRatio = 0.78f, stiffness = 750f), initialScale = 0.78f) +
					slideInHorizontally(tween(durationMillis = 180, easing = EmphasizedDecelerate)) { it / 5 },
				exit = fadeOut(tween(durationMillis = 110, easing = EmphasizedAccelerate)) +
					scaleOut(tween(durationMillis = 110, easing = EmphasizedAccelerate), targetScale = 0.82f) +
					slideOutHorizontally(tween(durationMillis = 110, easing = EmphasizedAccelerate)) { it / 5 },
				modifier = Modifier.align(Alignment.CenterEnd),
			) {
				Row(
					verticalAlignment = Alignment.CenterVertically,
					horizontalArrangement = Arrangement.spacedBy(2.dp),
				) {
					IconButton(
						onClick = onClearClick,
						modifier = Modifier.size(38.dp),
					) {
						Icon(
							painter = painterResource(R.drawable.ic_close),
							contentDescription = stringResource(R.string.clear),
							tint = colors.onSurfaceVariant,
							modifier = Modifier.size(20.dp),
						)
					}
					Surface(
						onClick = onSubmit,
						shape = CircleShape,
						color = colors.primaryContainer,
						modifier = Modifier.size(40.dp),
					) {
						Box(contentAlignment = Alignment.Center) {
							Icon(
								painter = painterResource(R.drawable.ic_search),
								contentDescription = stringResource(R.string.search),
								tint = colors.onPrimaryContainer,
								modifier = Modifier.size(20.dp),
							)
						}
					}
				}
			}

			androidx.compose.animation.AnimatedVisibility(
				visible = !hasText && isIncognito,
				enter = fadeIn(tween(durationMillis = 160)) +
					scaleIn(spring(dampingRatio = 0.8f, stiffness = 700f), initialScale = 0.8f),
				exit = fadeOut(tween(durationMillis = 100)) +
					scaleOut(tween(durationMillis = 100), targetScale = 0.8f),
				modifier = Modifier
					.align(Alignment.CenterEnd)
					.padding(end = 3.dp),
			) {
				Box(
					modifier = Modifier
						.size(34.dp)
						.background(colors.secondaryContainer, CircleShape),
					contentAlignment = Alignment.Center,
				) {
					Icon(
						painter = painterResource(R.drawable.ic_incognito),
						contentDescription = stringResource(R.string.incognito_mode),
						tint = colors.onSecondaryContainer,
						modifier = Modifier.size(18.dp),
					)
				}
			}
		}
	}
}

/** Small outlined icon button that grows into a filled "Favourites ✕" tag while the search is limited to [tab]. */
@Composable
private fun ScopeTag(
	tab: NavItem,
	isActive: Boolean,
	onClick: () -> Unit,
) {
	val colors = MaterialTheme.colorScheme
	val fill by animateColorAsState(
		targetValue = if (isActive) colors.secondaryContainer else Color.Transparent,
		animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
		label = "scopeTagFill",
	)
	val outline by animateColorAsState(
		targetValue = if (isActive) Color.Transparent else colors.outlineVariant,
		animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
		label = "scopeTagOutline",
	)
	Row(
		verticalAlignment = Alignment.CenterVertically,
		modifier = Modifier
			.padding(end = 6.dp)
			.height(32.dp)
			.clip(CircleShape)
			.background(fill)
			.border(1.dp, outline, CircleShape)
			.clickable(onClick = onClick)
			.padding(horizontal = 8.dp),
	) {
		Icon(
			painter = painterResource(if (tab == NavItem.FAVORITES) R.drawable.ic_heart else R.drawable.ic_history),
			contentDescription = stringResource(tab.title),
			tint = if (isActive) colors.onSecondaryContainer else colors.onSurfaceVariant,
			modifier = Modifier.size(16.dp),
		)
		androidx.compose.animation.AnimatedVisibility(
			visible = isActive,
			enter = fadeIn(MaterialTheme.motionScheme.fastEffectsSpec()) +
				expandHorizontally(MaterialTheme.motionScheme.fastSpatialSpec()),
			exit = fadeOut(MaterialTheme.motionScheme.fastEffectsSpec()) +
				shrinkHorizontally(MaterialTheme.motionScheme.fastSpatialSpec()),
		) {
			Row(verticalAlignment = Alignment.CenterVertically) {
				Spacer(Modifier.width(6.dp))
				Text(
					text = stringResource(tab.title),
					style = MaterialTheme.typography.labelLarge,
					color = colors.onSecondaryContainer,
					maxLines = 1,
				)
				Spacer(Modifier.width(4.dp))
				Icon(
					painter = painterResource(R.drawable.ic_close_small),
					contentDescription = stringResource(R.string.clear),
					tint = colors.onSecondaryContainer,
					modifier = Modifier.size(18.dp),
				)
			}
		}
	}
}

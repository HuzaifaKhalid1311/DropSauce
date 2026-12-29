package org.koitharu.kotatsu.reader.ui.config

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.ui.sheet.SheetContentPadding
import org.koitharu.kotatsu.core.ui.util.syncedSliderState
import org.koitharu.kotatsu.settings.compose.LocalSettingsItemColor
import org.koitharu.kotatsu.settings.compose.SegmentedRow
import kotlin.math.roundToInt

private const val EPUB_THEME_CUSTOM = "custom"
private const val EPUB_THEME_SYSTEM = "system"
private const val EPUB_COLOR_BACKGROUND = "background"
private const val EPUB_COLOR_TEXT = "text"
private const val EPUB_COLOR_HIGHLIGHT = "highlight"
private val EPUB_COLOR_PRESETS = listOf(
	0xFFFFFFFF.toInt(), 0xFFE0E0E0.toInt(), 0xFF9E9E9E.toInt(), 0xFF424242.toInt(), 0xFF121212.toInt(), 0xFF6D4C41.toInt(),
	0xFFE53935.toInt(), 0xFFF4511E.toInt(), 0xFFFB8C00.toInt(), 0xFFFDD835.toInt(), 0xFFC0CA33.toInt(), 0xFF43A047.toInt(),
	0xFF00A86B.toInt(), 0xFF00897B.toInt(), 0xFF00ACC1.toInt(), 0xFF039BE5.toInt(), 0xFF1E88E5.toInt(), 0xFF3949AB.toInt(),
	0xFF5E35B1.toInt(), 0xFF8E24AA.toInt(), 0xFFD81B60.toInt(), 0xFFE91E63.toInt(), 0xFFFF7043.toInt(), 0xFFC99A00.toInt(),
)

/**
 * A slider that applies as it moves, so the page behind follows the thumb. The value pill doubles
 * as the reset button once the value has left [defaultValue].
 */
@Composable
internal fun EpubSliderRow(
	title: String,
	value: Int,
	range: IntRange,
	defaultValue: Int,
	shape: Shape,
	enabled: Boolean,
	valueLabel: (Int) -> String,
	onChange: (Int) -> Unit,
) {
	val cs = MaterialTheme.colorScheme
	val changed = value != defaultValue
	Surface(
		shape = shape,
		color = LocalSettingsItemColor.current ?: cs.surfaceContainer,
		modifier = Modifier.alpha(if (enabled) 1f else 0.38f),
	) {
		Column(modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 2.dp)) {
			Row(verticalAlignment = Alignment.CenterVertically) {
				Text(
					text = title,
					style = MaterialTheme.typography.titleMedium,
					maxLines = 1,
					overflow = TextOverflow.Ellipsis,
					modifier = Modifier.weight(1f),
				)
				Spacer(Modifier.width(8.dp))
				Row(
					modifier = Modifier
						.clip(CircleShape)
						.background(cs.secondaryContainer)
						.clickable(enabled = enabled && changed) { onChange(defaultValue) }
						.padding(horizontal = 10.dp, vertical = 5.dp),
					verticalAlignment = Alignment.CenterVertically,
				) {
					if (changed) {
						Icon(
							painter = painterResource(R.drawable.ic_revert),
							contentDescription = stringResource(R.string.reset),
							tint = cs.onSecondaryContainer,
							modifier = Modifier
								.padding(end = 4.dp)
								.size(16.dp),
						)
					}
					Text(
						text = valueLabel(value),
						style = MaterialTheme.typography.labelMedium,
						color = cs.onSecondaryContainer,
					)
				}
			}
			Slider(
				state = syncedSliderState(value.toFloat(), range.first.toFloat()..range.last.toFloat()),
				onValueChange = { position ->
					val rounded = position.roundToInt()
					if (rounded != value) onChange(rounded)
				},
				enabled = enabled,
				modifier = Modifier.fillMaxWidth(),
			)
		}
	}
}

/** A two-way choice on one line: the title, then both options as connected buttons. */
@Composable
internal fun EpubChoiceRow(
	title: String,
	choices: List<Pair<String, String>>,
	selected: String,
	shape: Shape,
	enabled: Boolean = true,
	onSelected: (String) -> Unit,
) {
	Surface(
		shape = shape,
		color = LocalSettingsItemColor.current ?: MaterialTheme.colorScheme.surfaceContainer,
	) {
		Row(
			modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
			verticalAlignment = Alignment.CenterVertically,
		) {
			Text(
				text = title,
				style = MaterialTheme.typography.titleMedium,
				maxLines = 2,
				overflow = TextOverflow.Ellipsis,
				modifier = Modifier
					.weight(1f)
					.alpha(if (enabled) 1f else 0.38f),
			)
			Spacer(Modifier.width(8.dp))
			Box(modifier = Modifier.width(216.dp)) {
				SegmentedRow(
					labels = choices.map { it.second },
					selectedIndex = choices.indexOfFirst { it.first == selected },
					onSelected = { onSelected(choices[it].first) },
					enabled = enabled,
				)
			}
		}
	}
}

/** The page switcher: a capsule with a filled pill that slides to the page showing. */
@Composable
internal fun PillTabBar(
	currentPage: Int,
	onTabClick: (Int) -> Unit,
	tabs: List<Pair<String, Int>>,
	modifier: Modifier = Modifier,
) {
	Surface(
		shape = CircleShape,
		color = MaterialTheme.colorScheme.surfaceContainerHighest,
		shadowElevation = 6.dp,
		border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
		modifier = modifier
			.widthIn(max = 336.dp)
			.fillMaxWidth()
			.height(52.dp),
	) {
		Box(modifier = Modifier.fillMaxSize()) {
			val animatedBias by animateFloatAsState(
				// -1f..1f across the tabs
				targetValue = currentPage * 2f / (tabs.size - 1) - 1f,
				animationSpec = tween(durationMillis = 300, easing = FastOutSlowInEasing),
				label = "pill_bias",
			)
			Box(
				modifier = Modifier
					.fillMaxHeight()
					.fillMaxWidth(1f / tabs.size)
					.padding(4.dp)
					.align(BiasAlignment(horizontalBias = animatedBias, verticalBias = 0f))
					.clip(CircleShape)
					.background(MaterialTheme.colorScheme.primary),
			)
			Row(
				modifier = Modifier.fillMaxSize(),
				verticalAlignment = Alignment.CenterVertically,
			) {
				tabs.forEachIndexed { index, (title, iconRes) ->
					val contentColor by animateColorAsState(
						targetValue = if (currentPage == index) {
							MaterialTheme.colorScheme.onPrimary
						} else {
							MaterialTheme.colorScheme.onSurfaceVariant
						},
						label = "pill_tab_content_color",
					)
					Row(
						modifier = Modifier
							.weight(1f)
							.fillMaxHeight()
							.padding(4.dp)
							.clip(CircleShape)
							.clickable(
								interactionSource = remember { MutableInteractionSource() },
								indication = LocalIndication.current,
							) { onTabClick(index) },
						horizontalArrangement = Arrangement.Center,
						verticalAlignment = Alignment.CenterVertically,
					) {
						Icon(
							painter = painterResource(iconRes),
							contentDescription = null,
							tint = contentColor,
							modifier = Modifier.size(18.dp),
						)
						Spacer(modifier = Modifier.width(6.dp))
						Text(
							text = title,
							style = MaterialTheme.typography.titleSmall,
							fontWeight = FontWeight.Bold,
							color = contentColor,
						)
					}
				}
			}
		}
	}
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EpubThemeSheet(settings: AppSettings, onDismiss: () -> Unit) {
	val sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded))
	val scope = rememberCoroutineScope()
	val dismissAnimated: () -> Unit = {
		scope.launch {
			sheetState.hide()
			onDismiss()
		}
	}
	var theme by remember { mutableStateOf(canonicalEpubTheme(settings.epubTheme)) }
	var background by remember { mutableIntStateOf(settings.epubCustomBackgroundColor) }
	var foreground by remember { mutableIntStateOf(settings.epubCustomTextColor) }
	var highlighter by remember { mutableIntStateOf(settings.epubCustomHighlightColor) }
	var colorTarget by remember { mutableStateOf(EPUB_COLOR_BACKGROUND) }
	val activeColor = when (colorTarget) {
		EPUB_COLOR_TEXT -> foreground
		EPUB_COLOR_HIGHLIGHT -> highlighter
		else -> background
	}
	val hsv = remember(activeColor) {
		FloatArray(3).also { android.graphics.Color.colorToHSV(activeColor, it) }
	}
	var hexColor by remember(colorTarget) { mutableStateOf(activeColor.toHexColor()) }
	LaunchedEffect(activeColor) {
		val current = activeColor.toHexColor()
		if (!hexColor.equals(current, ignoreCase = true)) hexColor = current
	}
	val updateActiveColor: (Int) -> Unit = { color ->
		when (colorTarget) {
			EPUB_COLOR_TEXT -> {
				foreground = color
				settings.epubCustomTextColor = color
			}
			EPUB_COLOR_HIGHLIGHT -> {
				highlighter = color
				settings.epubCustomHighlightColor = color
			}
			else -> {
				background = color
				settings.epubCustomBackgroundColor = color
			}
		}
	}
	val customSelected = theme == EPUB_THEME_CUSTOM
	ModalBottomSheet(
		onDismissRequest = dismissAnimated,
		sheetState = sheetState,
		dragHandle = null,
		containerColor = MaterialTheme.colorScheme.surface,
		contentColor = MaterialTheme.colorScheme.onSurface,
	) {
		Column(
			modifier = Modifier
				.fillMaxWidth()
				.verticalScroll(rememberScrollState())
				.padding(horizontal = SheetContentPadding)
				.padding(top = 20.dp, bottom = 8.dp),
			verticalArrangement = Arrangement.spacedBy(12.dp),
		) {
				Row(
					modifier = Modifier.fillMaxWidth(),
					verticalAlignment = Alignment.CenterVertically,
				) {
					Text(
						text = stringResource(R.string.theme),
						style = MaterialTheme.typography.headlineSmall,
						fontWeight = FontWeight.Bold,
						modifier = Modifier.weight(1f),
					)
					FilledTonalIconButton(
						onClick = dismissAnimated,
						modifier = Modifier.size(40.dp),
					) {
						Icon(
							painter = painterResource(R.drawable.ic_close),
							contentDescription = stringResource(R.string.close),
						)
					}
				}
				listOf(
					EPUB_THEME_SYSTEM to R.string.epub_theme_system,
					"white" to R.string.epub_theme_light,
					"gray" to R.string.epub_theme_dark,
					"black" to R.string.epub_theme_black,
				).chunked(2).forEach { row ->
					Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
						row.forEach { (value, label) ->
							val selected = theme == value
							Surface(
								onClick = {
									theme = value
									settings.epubTheme = value
								},
								shape = RoundedCornerShape(16.dp),
								color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
								border = androidx.compose.foundation.BorderStroke(
									1.dp,
									if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
								),
								modifier = Modifier.weight(1f).heightIn(min = 48.dp),
							) {
								Box(contentAlignment = Alignment.Center) {
									Text(
										text = stringResource(label),
										textAlign = TextAlign.Center,
										maxLines = 1,
										style = MaterialTheme.typography.labelMedium,
										modifier = Modifier.padding(horizontal = 4.dp),
									)
								}
							}
						}
					}
				}
				Surface(
					onClick = {
						theme = EPUB_THEME_CUSTOM
						settings.epubTheme = EPUB_THEME_CUSTOM
					},
					shape = RoundedCornerShape(20.dp),
					color = MaterialTheme.colorScheme.surfaceContainer,
					border = androidx.compose.foundation.BorderStroke(
						if (customSelected) 2.dp else 1.dp,
						if (customSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
					),
					modifier = Modifier.fillMaxWidth(),
				) {
					Column(
						modifier = Modifier.fillMaxWidth().padding(16.dp).alpha(if (customSelected) 1f else 0.38f),
						verticalArrangement = Arrangement.spacedBy(8.dp),
					) {
						Text(
							text = stringResource(R.string.epub_theme_custom),
							style = MaterialTheme.typography.titleMedium,
							fontWeight = FontWeight.SemiBold,
							color = MaterialTheme.colorScheme.onSurface,
						)
						Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
							listOf(
								EPUB_COLOR_BACKGROUND to R.string.epub_theme_background,
								EPUB_COLOR_TEXT to R.string.epub_theme_text,
								EPUB_COLOR_HIGHLIGHT to R.string.epub_theme_highlighter,
							).forEach { (value, label) ->
								val selected = colorTarget == value
								Surface(
									onClick = { colorTarget = value },
									enabled = customSelected,
									shape = RoundedCornerShape(12.dp),
									color = Color.Transparent,
									border = androidx.compose.foundation.BorderStroke(
										if (selected) 2.dp else 1.dp,
										if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
									),
									modifier = Modifier.weight(1f),
								) {
									Text(
										text = stringResource(label),
										textAlign = TextAlign.Center,
										maxLines = 1,
										style = MaterialTheme.typography.labelMedium,
										color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
										modifier = Modifier.padding(horizontal = 4.dp, vertical = 10.dp),
									)
								}
							}
						}
						EPUB_COLOR_PRESETS.chunked(8).forEach { row ->
							Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
								row.forEach { color ->
									Surface(
										onClick = { updateActiveColor(color) },
										enabled = customSelected,
										shape = CircleShape,
										color = Color.Transparent,
										modifier = Modifier.weight(1f).aspectRatio(1f),
									) {
										Box(contentAlignment = Alignment.Center) {
											Surface(
												shape = CircleShape,
												color = Color(color),
												border = androidx.compose.foundation.BorderStroke(
													if (activeColor == color) 3.dp else 1.dp,
													if (activeColor == color) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
												),
												modifier = Modifier.size(28.dp),
											) {}
										}
									}
								}
							}
						}
						Row(
							horizontalArrangement = Arrangement.spacedBy(12.dp),
							verticalAlignment = Alignment.CenterVertically,
						) {
							OutlinedTextField(
								value = hexColor,
								onValueChange = { input ->
									val digits = input.filter {
										it.isDigit() || it.lowercaseChar() in 'a'..'f'
									}.take(6).uppercase()
									hexColor = "#$digits"
									if (digits.length == 6) {
										updateActiveColor(0xFF000000.toInt() or digits.toInt(16))
									}
								},
								enabled = customSelected,
								singleLine = true,
								label = { Text(stringResource(R.string.epub_color_hex)) },
								keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
								modifier = Modifier.weight(1f),
							)
							EpubSaturationSlider(
								value = hsv[1],
								enabled = customSelected,
								modifier = Modifier.weight(1f),
							) {
								updateActiveColor(android.graphics.Color.HSVToColor(floatArrayOf(hsv[0], it, hsv[2])))
							}
						}
						Text(stringResource(R.string.epub_theme_preview), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
						Surface(
							shape = RoundedCornerShape(18.dp),
							color = Color(background),
							border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
							modifier = Modifier.fillMaxWidth(),
						) {
							val preview = stringResource(R.string.epub_theme_preview_text)
							val highlightedWord = stringResource(R.string.epub_theme_preview_highlighted)
							val highlightStart = preview.indexOf(highlightedWord).coerceAtLeast(0)
							Text(
								text = buildAnnotatedString {
									append(preview)
									addStyle(
										SpanStyle(background = Color(highlighter).copy(alpha = 0.4f)),
										highlightStart,
										(highlightStart + highlightedWord.length).coerceAtMost(preview.length),
									)
								},
								color = Color(foreground),
								style = MaterialTheme.typography.bodyLarge,
								modifier = Modifier.padding(18.dp),
							)
						}
					}
				}
		}
	}
}

@Composable
private fun EpubSaturationSlider(
	value: Float,
	enabled: Boolean,
	modifier: Modifier = Modifier,
	onChange: (Float) -> Unit,
) {
	Column(modifier) {
		Text(stringResource(R.string.epub_color_saturation), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
		Slider(state = syncedSliderState(value), onValueChange = onChange, enabled = enabled)
	}
}

private fun Int.toHexColor() = "#%06X".format(this and 0xFFFFFF)

private fun canonicalEpubTheme(value: String): String = when (value) {
	EPUB_THEME_SYSTEM -> EPUB_THEME_SYSTEM
	"light", "white" -> "white"
	"dark", "gray" -> "gray"
	"black" -> "black"
	EPUB_THEME_CUSTOM -> EPUB_THEME_CUSTOM
	else -> EPUB_THEME_SYSTEM
}

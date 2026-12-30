package org.koitharu.kotatsu.reader.ui.colorfilter

import android.content.res.Configuration
import androidx.compose.foundation.Image
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Label
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeColorFilter
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.ImageLoader
import coil3.asImage
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.request.ImageRequest
import coil3.request.allowRgb565
import coil3.request.transformations
import org.koitharu.kotatsu.core.ui.compose.topBarSidePadding
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.os.NetworkState
import org.koitharu.kotatsu.core.ui.compose.TonalBackButton
import org.koitharu.kotatsu.core.ui.image.AnimatedPlaceholderDrawable
import org.koitharu.kotatsu.core.ui.image.TrimTransformation
import org.koitharu.kotatsu.core.ui.util.syncedSliderState
import org.koitharu.kotatsu.core.util.ext.coverCrossfade
import org.koitharu.kotatsu.core.util.ext.decodeRegion
import org.koitharu.kotatsu.core.util.ext.isNetworkError
import org.koitharu.kotatsu.core.util.ext.mangaSourceExtra
import org.koitharu.kotatsu.image.ui.getShortMessage
import org.koitharu.kotatsu.parsers.model.MangaPage
import org.koitharu.kotatsu.parsers.util.format
import org.koitharu.kotatsu.reader.domain.ReaderColorFilter
import org.koitharu.kotatsu.settings.compose.asHero

private val SliderRange = -1f..1f
private val ButtonPadding = PaddingValues(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 10.dp)

@Composable
internal fun ColorFilterConfigScreen(
	viewModel: ColorFilterConfigViewModel,
	imageLoader: ImageLoader,
	networkState: NetworkState,
	onCloseClick: () -> Unit,
	onDoneClick: () -> Unit,
) {
	val configuration = LocalConfiguration.current
	val isWide = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE && configuration.screenWidthDp >= 600
	val isLoading by viewModel.isLoading.collectAsStateWithLifecycle()
	val state = viewModel.colorFilter.collectAsStateWithLifecycle()
	// Read only where a value is shown, so dragging a slider doesn't recompose the page
	val colorFilter = { state.value }

	Column(Modifier.fillMaxSize()) {
		Row(
			modifier = Modifier
				.fillMaxWidth()
				.height(64.dp)
				.padding(start = topBarSidePadding(), end = topBarSidePadding() + 10.dp),
			horizontalArrangement = Arrangement.spacedBy(10.dp),
			verticalAlignment = Alignment.CenterVertically,
		) {
			TonalBackButton(onClick = onCloseClick, icon = R.drawable.ic_close)
			Text(
				text = stringResource(R.string.color_correction),
				style = MaterialTheme.typography.titleLarge.asHero(),
				maxLines = 1,
				overflow = TextOverflow.Ellipsis,
				modifier = Modifier
					.weight(1f)
					.padding(top = 4.dp),
			)
			if (isWide) ResetButton(viewModel::reset)
			Button(
				onClick = onDoneClick,
				shapes = ButtonDefaults.shapes(),
				enabled = !isLoading,
				contentPadding = ButtonPadding,
				modifier = Modifier.widthIn(min = 88.dp),
			) {
				Text(stringResource(R.string.done))
			}
		}
		val content = Modifier
			.fillMaxWidth()
			.verticalScroll(rememberScrollState())
			.padding(16.dp)
		if (isWide) {
			Row(content) {
				Preview(
					page = viewModel.preview,
					imageLoader = imageLoader,
					networkState = networkState,
					colorFilter = colorFilter,
					strokeColor = MaterialTheme.colorScheme.outline,
					imagePadding = 2.dp,
					arrowColor = MaterialTheme.colorScheme.onSurface,
					arrowPadding = 16.dp,
					modifier = Modifier.weight(1f),
				)
				Column(
					Modifier
						.weight(1f)
						.padding(start = 16.dp),
				) {
					InvertSwitch(viewModel, colorFilter, !isLoading)
					GrayscaleSwitch(viewModel, colorFilter, !isLoading, Modifier.padding(top = 4.dp))
					Sliders(viewModel, colorFilter, !isLoading, Modifier.padding(top = 16.dp))
					BookSwitch(viewModel, colorFilter, !isLoading, Modifier.padding(top = 8.dp))
				}
			}
		} else {
			Column(content) {
				Card {
					Preview(
						page = viewModel.preview,
						imageLoader = imageLoader,
						networkState = networkState,
						colorFilter = colorFilter,
						strokeColor = MaterialTheme.colorScheme.outlineVariant,
						imagePadding = 0.dp,
						arrowColor = MaterialTheme.colorScheme.primary,
						arrowPadding = 8.dp,
						modifier = Modifier.padding(12.dp),
					)
				}
				Card(Modifier.padding(top = 16.dp)) {
					Sliders(viewModel, colorFilter, !isLoading, Modifier.padding(16.dp))
				}
				Card(Modifier.padding(top = 16.dp)) {
					Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
						InvertSwitch(viewModel, colorFilter, !isLoading)
						GrayscaleSwitch(viewModel, colorFilter, !isLoading)
						BookSwitch(viewModel, colorFilter, !isLoading)
					}
				}
				ResetButton(
					onClick = viewModel::reset,
					modifier = Modifier
						.align(Alignment.End)
						.padding(top = 17.dp),
				)
			}
		}
	}
}

@Composable
private fun Card(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
	Surface(
		shape = MaterialTheme.shapes.large,
		color = MaterialTheme.colorScheme.surfaceContainerHigh,
		modifier = modifier.fillMaxWidth(),
		content = content,
	)
}

@Composable
private fun ResetButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
	OutlinedButton(
		onClick = onClick,
		shapes = ButtonDefaults.shapes(),
		contentPadding = ButtonPadding,
		modifier = modifier.widthIn(min = 88.dp),
	) {
		Text(stringResource(R.string.reset))
	}
}

/** The page before and after the filter. It is loaded once and drawn twice. */
@Composable
private fun Preview(
	page: MangaPage,
	imageLoader: ImageLoader,
	networkState: NetworkState,
	colorFilter: () -> ReaderColorFilter?,
	strokeColor: Color,
	imagePadding: Dp,
	arrowColor: Color,
	arrowPadding: Dp,
	modifier: Modifier,
) {
	val context = LocalContext.current
	val colors = MaterialTheme.colorScheme
	var state by remember { mutableStateOf<AsyncImagePainter.State>(AsyncImagePainter.State.Empty) }
	var retries by remember { mutableIntStateOf(0) }
	val error = (state as? AsyncImagePainter.State.Error)?.result?.throwable
	val isOffline = remember(error) { error?.isNetworkError() == true && !networkState.isOnline() }
	LaunchedEffect(error) {
		if (isOffline) {
			networkState.awaitForConnection()
			retries++
		}
	}
	val errorPainter = remember(colors) {
		ColorPainter(Color(ColorUtils.blendARGB(colors.errorContainer.toArgb(), colors.surface.toArgb(), 0.25f)))
	}
	val isLoaded = state is AsyncImagePainter.State.Success || error != null
	Row(modifier, verticalAlignment = Alignment.CenterVertically) {
		PreviewFrame(strokeColor, imagePadding, isLoaded) {
			key(retries) {
				AsyncImage(
					model = remember(page) {
						ImageRequest.Builder(context)
							.data(page)
							.mangaSourceExtra(page.source)
							.allowRgb565(false)
							.decodeRegion(0)
							.transformations(TrimTransformation())
							.placeholder(AnimatedPlaceholderDrawable(context).asImage())
							.coverCrossfade(context)
							.build()
					},
					contentDescription = null,
					imageLoader = imageLoader,
					transform = { if (it is AsyncImagePainter.State.Error) it.copy(painter = errorPainter) else it },
					onState = { state = it },
					contentScale = ContentScale.Crop,
					modifier = Modifier.fillMaxSize(),
				)
			}
			if (isOffline) {
				Icon(
					painter = painterResource(R.drawable.ic_offline),
					contentDescription = null,
					tint = colorResource(R.color.dim_lite),
				)
			} else {
				error?.getShortMessage()?.let {
					Text(
						text = it,
						style = MaterialTheme.typography.titleSmall,
						modifier = Modifier.clearAndSetSemantics { },
					)
				}
			}
		}
		Icon(
			painter = painterResource(R.drawable.ic_arrow_forward),
			contentDescription = null,
			tint = arrowColor,
			modifier = Modifier.padding(arrowPadding),
		)
		PreviewFrame(strokeColor, imagePadding, isLoaded) {
			val filter = colorFilter()
			state.painter?.let {
				Image(
					painter = it,
					contentDescription = null,
					contentScale = ContentScale.Crop,
					// The placeholder is never filtered
					colorFilter = remember(filter, isLoaded) {
						filter?.takeIf { isLoaded }?.toColorFilter()?.asComposeColorFilter()
					},
					modifier = Modifier.fillMaxSize(),
				)
			}
		}
	}
}

@Composable
private fun RowScope.PreviewFrame(
	strokeColor: Color,
	padding: Dp,
	isLoaded: Boolean,
	content: @Composable BoxScope.() -> Unit,
) {
	Box(
		contentAlignment = Alignment.Center,
		modifier = Modifier
			.weight(1f)
			.aspectRatio(9f / 14f)
			.clipToBounds()
			.padding(padding)
			.drawWithContent {
				drawContent()
				drawRoundRect(strokeColor, cornerRadius = CornerRadius(24.dp.toPx()), style = Stroke(1.dp.toPx()))
			}
			.clip(MaterialTheme.shapes.large),
	) {
		content()
		if (!isLoaded) ContainedLoadingIndicator()
	}
}

@Composable
private fun Sliders(
	viewModel: ColorFilterConfigViewModel,
	colorFilter: () -> ReaderColorFilter?,
	isEnabled: Boolean,
	modifier: Modifier,
) {
	Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
		LabeledSlider(
			title = stringResource(R.string.brightness),
			value = { colorFilter()?.brightness ?: 0f },
			isEnabled = isEnabled,
			onValueChange = viewModel::setBrightness,
		)
		LabeledSlider(
			title = stringResource(R.string.contrast),
			value = { colorFilter()?.contrast ?: 0f },
			isEnabled = isEnabled,
			onValueChange = viewModel::setContrast,
		)
	}
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LabeledSlider(
	title: String,
	value: () -> Float,
	isEnabled: Boolean,
	onValueChange: (Float) -> Unit,
) {
	Title(title)
	val current = value().coerceIn(SliderRange)
	val percent = stringResource(R.string.percent_string_pattern, ((current + 1f) * 100).format(0))
	val interactionSource = remember { MutableInteractionSource() }
	val stopColor = MaterialTheme.colorScheme.run { if (isEnabled) onSecondaryContainer else onSurface }
	Slider(
		state = syncedSliderState(current, SliderRange),
		onValueChange = onValueChange,
		enabled = isEnabled,
		interactionSource = interactionSource,
		thumb = {
			Label(
				label = { ValueBubble(percent) },
				interactionSource = interactionSource,
			) {
				SliderDefaults.Thumb(interactionSource = interactionSource, enabled = isEnabled)
			}
		},
		track = {
			SliderDefaults.Track(
				sliderState = it,
				enabled = isEnabled,
				drawStopIndicator = { center -> drawCircle(stopColor, radius = 2.dp.toPx(), center = center) },
				thumbTrackGapSize = 4.dp,
			)
		},
		modifier = Modifier
			.padding(horizontal = 12.dp)
			.semantics {
				contentDescription = title
				stateDescription = percent
			},
	)
}

/** Shows the value above the handle while it is held. */
@Composable
private fun ValueBubble(text: String) {
	Surface(
		shape = CircleShape,
		color = MaterialTheme.colorScheme.inverseSurface,
		contentColor = MaterialTheme.colorScheme.inverseOnSurface,
	) {
		Box(
			contentAlignment = Alignment.Center,
			modifier = Modifier
				.heightIn(min = 32.dp)
				.widthIn(min = 28.dp)
				.padding(horizontal = 4.dp),
		) {
			Text(text, style = MaterialTheme.typography.bodySmall)
		}
	}
}

@Composable
private fun InvertSwitch(
	viewModel: ColorFilterConfigViewModel,
	colorFilter: () -> ReaderColorFilter?,
	isEnabled: Boolean,
	modifier: Modifier = Modifier,
) = SwitchRow(
	title = stringResource(R.string.invert_colors),
	isChecked = colorFilter()?.isInverted == true,
	isEnabled = isEnabled,
	onCheckedChange = viewModel::setInversion,
	modifier = modifier,
)

@Composable
private fun GrayscaleSwitch(
	viewModel: ColorFilterConfigViewModel,
	colorFilter: () -> ReaderColorFilter?,
	isEnabled: Boolean,
	modifier: Modifier = Modifier,
) = SwitchRow(
	title = stringResource(R.string.grayscale),
	isChecked = colorFilter()?.isGrayscale == true,
	isEnabled = isEnabled,
	onCheckedChange = viewModel::setGrayscale,
	modifier = modifier,
)

@Composable
private fun BookSwitch(
	viewModel: ColorFilterConfigViewModel,
	colorFilter: () -> ReaderColorFilter?,
	isEnabled: Boolean,
	modifier: Modifier = Modifier,
) = SwitchRow(
	title = stringResource(R.string.book_effect),
	isChecked = colorFilter()?.isBookBackground == true,
	isEnabled = isEnabled,
	onCheckedChange = viewModel::setBookEffect,
	modifier = modifier,
)

@Composable
private fun SwitchRow(
	title: String,
	isChecked: Boolean,
	isEnabled: Boolean,
	onCheckedChange: (Boolean) -> Unit,
	modifier: Modifier,
) {
	val interactionSource = remember { MutableInteractionSource() }
	Row(
		modifier = modifier
			.fillMaxWidth()
			.toggleable(
				value = isChecked,
				interactionSource = interactionSource,
				indication = null,
				enabled = isEnabled,
				role = Role.Switch,
				onValueChange = onCheckedChange,
			)
			.heightIn(min = 48.dp),
		horizontalArrangement = Arrangement.spacedBy(16.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		Title(title, Modifier.weight(1f))
		// Keyed so a saved filter shows at once when it has loaded, instead of sliding the switch over
		key(isEnabled) {
			Switch(
				checked = isChecked,
				onCheckedChange = null,
				enabled = isEnabled,
				interactionSource = interactionSource,
			)
		}
	}
}

@Composable
private fun Title(text: String, modifier: Modifier = Modifier) {
	Text(
		text = text,
		style = MaterialTheme.typography.titleMedium,
		modifier = modifier.padding(top = 2.5.dp),
	)
}

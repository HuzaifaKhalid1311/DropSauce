package org.koitharu.kotatsu.reader.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import coil3.request.ImageRequest
import coil3.request.allowRgb565
import coil3.request.transformations
import kotlinx.coroutines.delay
import org.koitharu.kotatsu.core.ui.image.TrimTransformation
import org.koitharu.kotatsu.core.util.ext.coverCrossfade
import org.koitharu.kotatsu.core.util.ext.decodeRegion
import org.koitharu.kotatsu.core.util.ext.mangaSourceExtra
import org.koitharu.kotatsu.image.ui.StatusImage
import org.koitharu.kotatsu.reader.ui.pager.ReaderPage

private const val COLLAPSED_SCALE = 0.85f
private const val LOAD_DELAY = 90L
private const val ANIMATION_DURATION = 150

// 13:18, same ratio as the page thumbnails in the chapters/pages sheet
private val PreviewWidth = 104.dp
private val PreviewHeight = 144.dp

/**
 * The page thumbnail that floats beside the reader's slider while the user scrubs, so finding a
 * page stops being a guessing game. It rides on the same Coil fetcher as the thumbnails in the
 * chapters/pages sheet, which means an already-read page appears straight from cache.
 */
@Composable
internal fun PageScrubPreview(state: ReaderActionsState, isRtl: Boolean, isBelow: Boolean) {
	val page = state.scrubPage ?: return
	val progress = remember { Animatable(0f) }
	LaunchedEffect(state.isScrubbing) {
		if (state.isScrubbing) {
			progress.animateTo(1f, tween(ANIMATION_DURATION, easing = Decelerate))
		} else {
			progress.animateTo(0f, tween(ANIMATION_DURATION, easing = Accelerate))
			state.dismissScrubPreview()
		}
	}
	ThumbPopup({ state.scrubValue }, state, isRtl, isBelow, gap = 4.dp) {
		Box(
			Modifier
				.graphicsLayer {
					alpha = progress.value
					scaleX = lerp(COLLAPSED_SCALE, 1f, progress.value)
					scaleY = scaleX
					// Grow out of the slider, so the preview reads as coming from the thumb
					transformOrigin = TransformOrigin(0.5f, if (isBelow) 0f else 1f)
				}
				// Room for the shadow
				.padding(8.dp),
		) {
			Surface(
				shape = RoundedCornerShape(16.dp),
				color = MaterialTheme.colorScheme.surfaceContainerHigh,
				border = BorderStroke(2.dp, MaterialTheme.colorScheme.outline),
				shadowElevation = 6.dp,
				modifier = Modifier.size(PreviewWidth, PreviewHeight),
			) {
				PagePicture(state, page)
				Box(contentAlignment = Alignment.BottomEnd) {
					Box(
						contentAlignment = Alignment.Center,
						modifier = Modifier
							.padding(4.dp)
							.size(32.dp)
							.background(MaterialTheme.colorScheme.secondary, CircleShape),
					) {
						Text(
							text = (page.index + 1).toString(),
							style = MaterialTheme.typography.bodyMedium,
							color = MaterialTheme.colorScheme.onTertiary,
							maxLines = 1,
							softWrap = false,
						)
					}
				}
			}
		}
	}
}

@Composable
private fun PagePicture(state: ReaderActionsState, page: ReaderPage) {
	val context = LocalContext.current
	val density = LocalDensity.current
	var request by remember { mutableStateOf<ImageRequest?>(null) }
	LaunchedEffect(page.id) {
		// A scrub crosses a lot of pages - only fetch the one the thumb actually settles on
		delay(LOAD_DELAY)
		request = ImageRequest.Builder(context)
			.data(page.toMangaPage())
			.mangaSourceExtra(page.source)
			.decodeRegion(0)
			.transformations(TrimTransformation())
			.allowRgb565(true)
			.size(with(density) { PreviewWidth.roundToPx() }, with(density) { PreviewHeight.roundToPx() })
			.coverCrossfade(context)
			.build()
	}
	StatusImage(
		request = request ?: return,
		imageLoader = state.imageLoader ?: return,
		networkState = state.networkState ?: return,
		contentDescription = null,
		modifier = Modifier.fillMaxSize(),
	)
}

private val Decelerate = Easing { 1f - (1f - it) * (1f - it) }
private val Accelerate = Easing { it * it }

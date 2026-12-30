package org.koitharu.kotatsu.reader.ui.upscale

import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import androidx.annotation.RequiresApi
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.RequestDisallowInterceptTouchEvent
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentManager
import androidx.fragment.app.activityViewModels
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.image.BitmapDecoderCompat
import org.koitharu.kotatsu.core.nav.AppRouter
import org.koitharu.kotatsu.core.ui.ComposeAlertDialogFragment
import org.koitharu.kotatsu.core.ui.dialog.DialogCornerAction
import org.koitharu.kotatsu.core.ui.dialog.ExpressiveDialogCard
import org.koitharu.kotatsu.core.util.MimeTypes
import org.koitharu.kotatsu.core.util.ext.getDisplayMessage
import org.koitharu.kotatsu.core.util.ext.isZipUri
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import org.koitharu.kotatsu.reader.domain.PageLoader
import org.koitharu.kotatsu.reader.domain.UpscaleEffect
import org.koitharu.kotatsu.reader.ui.ReaderViewModel
import org.koitharu.kotatsu.settings.compose.SettingsSearchHighlight
import java.io.File
import java.util.zip.ZipFile
import javax.inject.Inject
import kotlin.math.abs

@AndroidEntryPoint
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
class UpscalePreviewDialog : ComposeAlertDialogFragment() {

	private val viewModel by activityViewModels<ReaderViewModel>()

	@Inject
	lateinit var pageLoader: PageLoader

	@Composable
	override fun Content() {
		val page by produceState<Result<PreviewPage>?>(null) {
			value = runCatchingCancellable { loadPage() }
		}
		ExpressiveDialogCard(
			icon = painterResource(R.drawable.ic_sparkles),
			title = stringResource(R.string.upscale_preview),
			cornerAction = DialogCornerAction(
				icon = painterResource(R.drawable.ic_close),
				label = stringResource(R.string.close),
				onClick = ::dismiss,
			),
		) {
			val colors = MaterialTheme.colorScheme
			val typography = MaterialTheme.typography
			// The original is on the left in every language, so its label is too.
			CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
				BoxWithConstraints(
					modifier = Modifier
						.fillMaxWidth()
						.height(380.dp)
						.clip(RoundedCornerShape(16.dp)),
					contentAlignment = Alignment.Center,
				) {
					page?.onSuccess {
						Comparison(it, constraints.maxWidth, constraints.maxHeight)
					}?.onFailure {
						StatusText(it.getDisplayMessage(resources))
					} ?: CircularProgressIndicator(
						modifier = Modifier.size(40.dp),
						trackColor = Color.Transparent,
					)
				}
				Row(Modifier.padding(top = 8.dp)) {
					Text(
						text = stringResource(R.string.upscale_preview_original),
						style = typography.labelMedium,
						color = colors.onSurfaceVariant,
						modifier = Modifier.weight(1f),
					)
					Text(
						text = stringResource(R.string.upscale_preview_ai),
						style = typography.labelMedium,
						color = colors.onSurfaceVariant,
					)
				}
			}
			Text(
				text = stringResource(R.string.upscale_preview_description),
				style = typography.bodySmall,
				color = colors.onSurfaceVariant,
				modifier = Modifier.padding(top = 12.dp),
			)
			Text(
				text = stringResource(R.string.upscale_open_settings),
				style = typography.labelLarge,
				color = colors.primary,
				modifier = Modifier
					.padding(top = 8.dp)
					.clickable(onClick = ::openSettings)
					.padding(4.dp),
			)
		}
	}

	private fun openSettings() {
		SettingsSearchHighlight.request(getString(R.string.reader_upscale))
		startActivity(AppRouter.readerSettingsIntent(requireContext()))
		dismiss()
	}

	private suspend fun loadPage(): PreviewPage {
		val page = checkNotNull(viewModel.getCurrentPage()) { "Cannot find current page" }
		val uri = pageLoader.loadPageImage(page)
		return PreviewPage(page.id, runInterruptible(Dispatchers.Default) { decode(uri) })
	}

	private fun decode(uri: Uri): Bitmap = if (uri.isZipUri()) {
		ZipFile(uri.schemeSpecificPart).use { zip ->
			val entry = zip.getEntry(uri.fragment)
			zip.getInputStream(entry).use {
				BitmapDecoderCompat.decode(it, MimeTypes.getMimeTypeFromExtension(entry.name))
			}
		}
	} else {
		BitmapDecoderCompat.decode(File(requireNotNull(uri.path) { "Invalid page uri" }))
	}

	companion object {

		private const val TAG = "UpscalePreviewDialog"

		fun show(fm: FragmentManager) {
			if (UpscaleEffect.isSupported) {
				UpscalePreviewDialog().show(fm, TAG)
			}
		}
	}
}

private class PreviewPage(val id: Long, val bitmap: Bitmap)

/** The page as it is, with the upscaled one over it from the draggable divider to the right edge. */
@OptIn(ExperimentalComposeUiApi::class)
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
private fun Comparison(page: PreviewPage, width: Int, height: Int) {
	val context = LocalContext.current
	val bitmap = page.bitmap
	val image = remember(bitmap) { bitmap.asImageBitmap() }
	val fitScale = context.resources.displayMetrics.widthPixels / bitmap.width.toFloat()
	val transform = remember(page, width, height) {
		// start from what the reader is showing right now; fall back to fit-width
		val viewport = UpscaleEffect.viewportFor(page.id)
		val scale = viewport?.scale ?: fitScale
		PreviewTransform(
			imageWidth = bitmap.width,
			imageHeight = bitmap.height,
			viewWidth = width,
			viewHeight = height,
			startScale = scale,
			centerX = viewport?.centerX ?: (bitmap.width / 2f),
			centerY = viewport?.centerY ?: (height / (2f * scale)),
		)
	}
	val isUpscaled = fitScale > UpscaleEffect.MIN_SCALE
	var divider by remember { mutableFloatStateOf(0.5f) }
	// Read only while drawing and placing, so a drag never recomposes the popup.
	val cut = { (width * divider).toInt() }

	val drawPage: DrawScope.() -> Unit = {
		withTransform(
			{
				translate(transform.x, transform.y)
				scale(transform.scale, transform.scale, Offset.Zero)
			},
		) {
			drawImage(image)
		}
	}
	val gestures = remember(transform) {
		val disallowIntercept = RequestDisallowInterceptTouchEvent()
		val scaleDetector = ScaleGestureDetector(
			context,
			object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
				override fun onScale(detector: ScaleGestureDetector): Boolean {
					transform.zoom(detector.scaleFactor, detector.focusX, detector.focusY)
					return true
				}
			},
		)
		var isDraggingDivider = false
		var lastX = 0f
		var lastY = 0f
		Modifier.pointerInteropFilter(disallowIntercept) { event ->
			if (event.actionMasked > MotionEvent.ACTION_POINTER_UP) {
				return@pointerInteropFilter false // a mouse moving over it or its wheel
			}
			scaleDetector.onTouchEvent(event)
			when (event.actionMasked) {
				MotionEvent.ACTION_DOWN -> {
					// The popup body scrolls; keep it from stealing pan/pinch/divider drags.
					disallowIntercept(true)
					isDraggingDivider = isUpscaled && abs(event.x - cut()) < width * 0.08f
				}

				MotionEvent.ACTION_POINTER_DOWN -> isDraggingDivider = false

				MotionEvent.ACTION_MOVE -> if (isDraggingDivider) {
					divider = (event.x / width).coerceIn(0f, 1f)
				} else if (event.pointerCount == 1 && !scaleDetector.isInProgress) {
					transform.pan(event.x - lastX, event.y - lastY)
				}
			}
			// The lifted finger is still present in POINTER_UP, but gone on the next move.
			val index = if (event.actionMasked == MotionEvent.ACTION_POINTER_UP && event.actionIndex == 0) 1 else 0
			lastX = event.getX(index)
			lastY = event.getY(index)
			true
		}
	}

	Box(
		modifier = Modifier
			.fillMaxSize()
			.then(gestures),
		contentAlignment = Alignment.CenterStart,
	) {
		Canvas(Modifier.fillMaxSize(), drawPage)
		if (isUpscaled) {
			val effect = remember(fitScale) { UpscaleEffect.create(fitScale)?.asComposeRenderEffect() }
			Canvas(
				modifier = Modifier
					.fillMaxSize()
					.drawWithContent {
						clipRect(left = cut().toFloat()) {
							this@drawWithContent.drawContent()
						}
					}
					.graphicsLayer(renderEffect = effect, clip = true),
				onDraw = drawPage,
			)
			val colors = MaterialTheme.colorScheme
			Box(
				Modifier
					.offset { IntOffset(cut(), 0) }
					.width(3.dp)
					.fillMaxHeight()
					.background(colors.primary),
			)
			Icon(
				painter = painterResource(R.drawable.ic_compare_arrows),
				contentDescription = null,
				tint = colors.onPrimary,
				modifier = Modifier
					.offset { IntOffset(cut() - 16.dp.roundToPx(), 0) }
					.background(colors.primary, CircleShape)
					.padding(5.dp)
					.size(22.dp),
			)
		} else {
			StatusText(stringResource(R.string.upscale_not_applied))
		}
	}
}

@Composable
private fun StatusText(text: String) = Text(
	text = text,
	style = MaterialTheme.typography.bodyMedium,
	textAlign = TextAlign.Center,
	modifier = Modifier
		.fillMaxWidth()
		.padding(16.dp),
)

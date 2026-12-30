package org.koitharu.kotatsu.image.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.drawable.toDrawable
import coil3.ImageLoader
import coil3.asImage
import coil3.compose.AsyncImage
import coil3.network.HttpException
import coil3.request.ImageRequest
import coil3.request.error
import coil3.request.fallback
import coil3.request.placeholder
import okio.FileNotFoundException
import org.jsoup.HttpStatusException
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.exceptions.CloudFlareProtectedException
import org.koitharu.kotatsu.core.exceptions.UnsupportedSourceException
import org.koitharu.kotatsu.core.os.NetworkState
import org.koitharu.kotatsu.core.ui.image.AnimatedPlaceholderDrawable
import org.koitharu.kotatsu.core.util.ext.isNetworkError
import org.koitharu.kotatsu.parsers.exception.TooManyRequestExceptions

/** Says why a cover or page is missing, and loads it again once the network is back. */
@Composable
internal fun StatusImage(
	request: ImageRequest,
	imageLoader: ImageLoader,
	networkState: NetworkState,
	contentDescription: String?,
	modifier: Modifier = Modifier,
) {
	val context = LocalContext.current
	val colors = MaterialTheme.colorScheme
	var isOffline by remember { mutableStateOf(false) }
	var errorText by remember { mutableStateOf<String?>(null) }
	var retries by remember { mutableIntStateOf(0) }
	LaunchedEffect(isOffline) {
		if (isOffline) {
			networkState.awaitForConnection()
			isOffline = false
			retries++
		}
	}
	Box(modifier, contentAlignment = Alignment.Center) {
		key(retries) {
			AsyncImage(
				model = remember(request) {
					request.newBuilder()
						.placeholder(AnimatedPlaceholderDrawable(context).asImage())
						.error(
							ColorUtils.blendARGB(colors.errorContainer.toArgb(), colors.surface.toArgb(), 0.25f)
								.toDrawable().asImage(),
						)
						.fallback(colors.surfaceContainer.toArgb().toDrawable().asImage())
						.build()
				},
				imageLoader = imageLoader,
				contentDescription = contentDescription,
				contentScale = ContentScale.Crop,
				onLoading = {
					isOffline = false
					errorText = null
				},
				onError = {
					val error = it.result.throwable
					isOffline = error.isNetworkError() && !networkState.isOnline()
					errorText = if (isOffline) null else error.getShortMessage()
				},
				modifier = Modifier.fillMaxSize(),
			)
		}
		if (isOffline) {
			Icon(
				painter = painterResource(R.drawable.ic_offline),
				contentDescription = null,
				tint = colorResource(R.color.dim_lite),
			)
		}
		errorText?.let {
			Text(
				text = it,
				style = MaterialTheme.typography.titleSmall,
				modifier = Modifier.clearAndSetSemantics { },
			)
		}
	}
}

/** What a cover that failed to load shows in its place: usually the HTTP status. */
internal fun Throwable.getShortMessage(): String? = when (this) {
	is HttpException -> response.code.toString()
	is HttpStatusException -> statusCode.toString()
	is FileNotFoundException -> "404"

	is TooManyRequestExceptions -> "429"
	is UnsupportedSourceException -> "X"
	is CloudFlareProtectedException -> "?"
	else -> cause?.getShortMessage()
}

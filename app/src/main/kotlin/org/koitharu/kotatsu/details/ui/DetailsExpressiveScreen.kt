@file:Suppress("DEPRECATION")

package org.koitharu.kotatsu.details.ui

import android.os.Build
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.pullToRefresh
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.prefs.DetailsUiMode
import org.koitharu.kotatsu.core.ui.widgets.ChipsView
import org.koitharu.kotatsu.core.util.ext.HapticEffect
import org.koitharu.kotatsu.core.util.ext.mangaSourceExtra
import org.koitharu.kotatsu.core.util.ext.rememberHapticEffect
import org.koitharu.kotatsu.details.data.MangaDetails
import org.koitharu.kotatsu.details.ui.model.HistoryInfo
import org.koitharu.kotatsu.list.ui.model.MangaListModel
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaTag
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblingInfo

/**
 * Navigation/action hooks for the expressive details screen. The activity owns the router
 * and supplies these so the Compose layer stays free of Android navigation plumbing.
 */
class DetailsExpressiveActions(
	val onCoverClick: (Manga) -> Unit,
	val onTitleClick: (String) -> Unit,
	val onSourceClick: (Manga) -> Unit,
	val onLocalClick: (Manga) -> Unit,
	val onFavoriteClick: (Manga) -> Unit,
	val onQuickFavoriteClick: () -> Unit,
	val onAuthorClick: (String) -> Unit,
	val onTagClick: (MangaTag) -> Unit,
	val onScrobblingMore: () -> Unit,
	val onScrobblingCardClick: (Int) -> Unit,
	val onRelatedMore: (Manga) -> Unit,
	val onRelatedClick: (Manga) -> Unit,
	val onReadClick: () -> Unit,
	val onIncognitoClick: () -> Unit,
	val onForgetHistoryClick: () -> Unit,
	/** Null when the chapters are always on screen (two-pane layout), which hides the chapters pill. */
	val onChaptersClick: (() -> Unit)?,
	/** Where the chapters popup's top edge opens, on screen (px): the progress card's top, or just below the cover when centred. */
	val onChaptersSheetAnchorMoved: (Float) -> Unit,
)

/** Where the circle of a SwipeRefreshLayout with a 180px offset rested, for the indicator that is 8dp bigger. */
private const val INDICATOR_OFFSET_PX = 180
private val IndicatorSpace = 44.dp

/** The loading indicator shows below the status bar while [isRefreshing], and follows a swipe down on the page. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun DetailsPullToRefresh(
	isRefreshing: Boolean,
	scrollState: ScrollState,
	topInset: Dp,
	onRefresh: () -> Unit,
	content: @Composable () -> Unit,
) {
	val haptic = rememberHapticEffect()
	val state = rememberPullToRefreshState()
	val gestures = WindowInsets.systemGestures
	val layoutDirection = LocalLayoutDirection.current
	val view = LocalView.current
	// Android can deliver some downward movement before it takes over a diagonal Back swipe.
	// Gate only the leftover pull, synchronously, so the page itself can still scroll.
	val pull = remember {
		object : NestedScrollConnection {
			var allowed = false

			override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource) =
				if (!allowed && source == NestedScrollSource.UserInput && available.y > 0f) {
					Offset(0f, available.y)
				} else Offset.Zero
		}
	}
	Box(
		modifier = Modifier
			.fillMaxSize()
			.pointerInput(scrollState, gestures, layoutDirection) {
				val location = IntArray(2)
				awaitEachGesture {
					val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
					view.getLocationInWindow(location)
					val x = location[0] + down.position.x
					pull.allowed = scrollState.value == 0 && x >= gestures.getLeft(this, layoutDirection) &&
						x < view.rootView.width - gestures.getRight(this, layoutDirection)
				}
			}
			.pullToRefresh(
				isRefreshing = isRefreshing,
				state = state,
				threshold = 64.dp, // SwipeRefreshLayout's
				onRefresh = {
					haptic(HapticEffect.GESTURE_END)
					onRefresh()
				},
			)
			.nestedScroll(pull),
	) {
		content()
		PullToRefreshDefaults.LoadingIndicator(
			state = state,
			isRefreshing = isRefreshing,
			maxDistance = with(LocalDensity.current) { INDICATOR_OFFSET_PX.toDp() } + IndicatorSpace,
			modifier = Modifier
				.align(Alignment.TopCenter)
				.padding(top = topInset),
		)
	}
}

@Composable
fun DetailsExpressiveScreen(
	details: MangaDetails?,
	tags: List<ChipsView.ChipModel>,
	historyInfo: HistoryInfo,
	isLoading: Boolean,
	favouriteCount: Int,
	favouriteLabel: String?,
	scrobblings: List<ScrobblingInfo>,
	related: List<MangaListModel>,
	localSize: Long,
	sourceTitle: String?,
	imageLoader: ImageLoader,
	coverUrl: String?,
	coverRefreshes: Int,
	backdropUrl: String?,
	isBackdropEnabled: Boolean,
	backdropBlurAmount: Int,
	showBackdrop: Boolean = true,
	style: DetailsUiMode,
	topInset: Dp,
	bottomContentPadding: Dp,
	scrollState: ScrollState,
	actions: DetailsExpressiveActions,
) {
	val manga = details?.toManga()

	val scheme = MaterialTheme.colorScheme
	val accentColor = scheme.primary

	BoxWithConstraints(
		modifier = Modifier
			.fillMaxSize()
			.then(if (showBackdrop) Modifier.background(scheme.surface) else Modifier),
	) {
		val centered = style != DetailsUiMode.COMPACT || maxWidth < 320.dp
		if (showBackdrop && isBackdropEnabled && backdropUrl != null) {
			ExpressiveBackdrop(
				url = backdropUrl,
				coverRefreshes = coverRefreshes,
				manga = manga,
				imageLoader = imageLoader,
				surface = scheme.surface,
				blurAmount = backdropBlurAmount,
			)
		}

		Column(
			modifier = Modifier
				.fillMaxSize()
				.verticalScroll(scrollState)
				.padding(bottom = bottomContentPadding + DETAIL_DOCK_RESERVE),
			horizontalAlignment = Alignment.CenterHorizontally,
		) {
			// Push the hero clear of the translucent top bar / back button.
		Spacer(Modifier.height(topInset + if (centered) 84.dp else 72.dp))

		if (manga == null) {
			LoadingHero()
		} else {
			val favLabel = favouriteLabel ?: stringResource(R.string.add_to_favourites)
			val isFavourite = favouriteCount > 0
			HeroSection(
				centered = centered,
				manga = manga,
				details = details,
				sourceTitle = sourceTitle,
				accent = accentColor,
				imageLoader = imageLoader,
				coverUrl = coverUrl,
				coverRefreshes = coverRefreshes,
				favouriteLabel = favLabel,
				isFavourite = isFavourite,
				onFavouriteClick = { actions.onFavoriteClick(manga) },
				actions = actions,
			)

			if (centered) {
				Spacer(Modifier.height(20.dp))
				FavouriteButton(
					label = favLabel,
					isFavourite = isFavourite,
					accent = accentColor,
					onClick = { actions.onFavoriteClick(manga) },
					onQuickClick = actions.onQuickFavoriteClick,
				)
			}

			Spacer(Modifier.height(8.dp))
			ProgressCard(
				historyInfo = historyInfo,
				isLoading = isLoading,
				accent = accentColor,
				modifier = if (centered) {
					Modifier
				} else {
					Modifier.onGloballyPositioned { actions.onChaptersSheetAnchorMoved(it.positionOnScreen().y) }
				},
			)

			DescriptionCard(
				description = details.description,
				manga = manga,
				details = details,
				accent = accentColor,
			)

			TagsSection(tags = tags, accent = accentColor, onTagClick = actions.onTagClick)

			if (scrobblings.isNotEmpty()) {
				ScrobblingSection(
					items = scrobblings,
					imageLoader = imageLoader,
					accent = accentColor,
					onMore = actions.onScrobblingMore,
					onCardClick = actions.onScrobblingCardClick,
				)
			}

			if (related.isNotEmpty()) {
				RelatedSection(
					items = related,
					accent = accentColor,
					imageLoader = imageLoader,
					onMore = { actions.onRelatedMore(manga) },
					onItemClick = actions.onRelatedClick,
				)
			}

			if (localSize > 0L) {
				LocalSizeRow(size = localSize, manga = manga, onClick = actions.onLocalClick)
			}

				Spacer(Modifier.height(28.dp))
			}
		}

			// Floating action dock: a "N chapters" pill stacked above the read FAB. Both pin to the
			// bottom-end and stay clear of the navigation bar; the modal chapters sheet draws its own
			// scrim over them, so they read as "behind" the sheet without any extra hide/show logic.
			ActionDock(
				historyInfo = historyInfo,
				isLoading = isLoading,
				accent = accentColor,
				actions = actions,
				modifier = Modifier
					.align(Alignment.BottomEnd)
					.padding(end = SCREEN_PADDING, bottom = bottomContentPadding + 16.dp),
			)

	}
}

@Composable
internal fun ExpressiveBackdrop(
	url: String,
	/** Changes when a pull-to-refresh saved a new copy of the cover, so it is loaded again. */
	coverRefreshes: Int,
	manga: Manga?,
	imageLoader: ImageLoader,
	surface: Color,
	blurAmount: Int,
) {
	val ctx = LocalContext.current
	val blurDp = when (blurAmount) {
		0 -> 0.dp
		1 -> 20.dp
		else -> 40.dp
	}
	val isBlurred = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && blurDp > 0.dp
	val request = remember(url, manga?.source, coverRefreshes) {
		ImageRequest.Builder(ctx)
			.data(url)
			.crossfade(true)
			.mangaSourceExtra(manga?.source)
			.build()
	}
	val scrimBrush = remember(surface) {
		Brush.verticalGradient(
			0f to surface.copy(alpha = 0.30f),
			0.4f to surface.copy(alpha = 0.55f),
			0.78f to surface.copy(alpha = 0.94f),
			1f to surface,
		)
	}
	Box(
		modifier = Modifier
			.fillMaxWidth()
			.height(480.dp),
	) {
		val blurMod = if (isBlurred) {
			Modifier.blur(blurDp)
		} else {
			Modifier
		}
		AsyncImage(
			model = request,
			imageLoader = imageLoader,
			contentDescription = null,
			contentScale = ContentScale.Crop,
			modifier = Modifier
				.fillMaxSize()
				.then(blurMod),
		)
		Box(
			modifier = Modifier
				.fillMaxSize()
				.background(scrimBrush),
		)
	}
}

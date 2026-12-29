package org.koitharu.kotatsu.scrobbling.common.ui.config

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.rememberNestedScrollInteropConnection
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.allowRgb565
import coil3.request.error
import coil3.request.fallback
import coil3.request.placeholder
import coil3.request.transformations
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.ui.image.TrimTransformation
import org.koitharu.kotatsu.core.ui.list.fastscroll.ComposeFastScroller
import org.koitharu.kotatsu.core.ui.list.fastscroll.ListMarginEnd
import org.koitharu.kotatsu.core.ui.list.fastscroll.ListMarginStart
import org.koitharu.kotatsu.core.ui.util.RoundedTopShape
import org.koitharu.kotatsu.core.util.ext.coverCrossfade
import org.koitharu.kotatsu.list.ui.compose.ExpressiveEmptyState
import org.koitharu.kotatsu.list.ui.compose.ItemFadeInSpec
import org.koitharu.kotatsu.list.ui.compose.ItemFadeOutSpec
import org.koitharu.kotatsu.list.ui.compose.ItemPlacementSpec
import org.koitharu.kotatsu.list.ui.model.EmptyState
import org.koitharu.kotatsu.list.ui.model.ListModel
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerUser
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblingInfo
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblingStatus
import java.text.NumberFormat
import kotlin.math.roundToInt
import androidx.appcompat.R as appcompatR

private const val MAX_STARS = 5
private val StarSize = 16.dp

/** Every title linked to the tracker, under a header per reading status. */
@Composable
internal fun ScrobblerConfigScreen(
	items: List<ListModel>,
	isLoading: Boolean,
	bottomInset: Dp,
	imageLoader: ImageLoader,
	onItemClick: (ScrobblingInfo) -> Unit,
) {
	val listState = rememberLazyListState()
	Box(
		modifier = Modifier
			.fillMaxSize()
			.nestedScroll(rememberNestedScrollInteropConnection()),
	) {
		val emptyState = items.singleOrNull() as? EmptyState
		if (emptyState != null) {
			Box(
				modifier = Modifier
					.fillMaxSize()
					.verticalScroll(rememberScrollState())
					.padding(bottom = bottomInset + 56.dp),
				contentAlignment = Alignment.Center,
			) {
				ExpressiveEmptyState(emptyState, onActionClick = {})
			}
		} else if (items.isNotEmpty()) { // an empty list would forget the restored scroll position
			val statuses = stringArrayResource(R.array.scrobbling_statuses)
			val keys = remember(items) {
				// The same title can have more than one link to a tracker
				val counts = HashMap<Long, Int>()
				items.map { item ->
					if (item is ScrobblingInfo) {
						"${item.mangaId}:${counts.merge(item.mangaId, 1, Int::plus)}"
					} else {
						item.toString()
					}
				}
			}
			LazyColumn(
				state = listState,
				contentPadding = PaddingValues(
					start = ListMarginStart,
					top = 8.dp,
					end = ListMarginEnd,
					bottom = bottomInset + 8.dp,
				),
				modifier = Modifier
					.fillMaxSize()
					.clip(RoundedTopShape(dimensionResource(R.dimen.list_selector_corner), ListMarginStart, ListMarginEnd)),
			) {
				items(
					count = items.size,
					key = { keys[it] },
					contentType = { items[it]::class },
				) { index ->
					val itemModifier = Modifier.animateItem(ItemFadeInSpec, ItemPlacementSpec, ItemFadeOutSpec)
					when (val item = items[index]) {
						is ScrobblingStatus -> Text(
							text = statuses.getOrNull(item.ordinal).orEmpty(),
							style = MaterialTheme.typography.titleSmall,
							maxLines = 1,
							overflow = TextOverflow.Ellipsis,
							modifier = itemModifier
								.fillMaxWidth()
								.padding(8.dp),
						)

						is ScrobblingInfo -> ScrobblingRow(
							item = item,
							imageLoader = imageLoader,
							onClick = { onItemClick(item) },
							modifier = itemModifier,
						)
					}
				}
			}
			ComposeFastScroller(
				listState = listState,
				sectionTitleAt = { position ->
					(position.coerceAtMost(items.lastIndex) downTo 0)
						.firstNotNullOfOrNull { items[it] as? ScrobblingStatus }
						?.let { statuses.getOrNull(it.ordinal) }
				},
			)
		}
		if (isLoading) {
			LoadingIndicator(Modifier.align(Alignment.Center))
		}
	}
}

@Composable
private fun ScrobblingRow(
	item: ScrobblingInfo,
	imageLoader: ImageLoader,
	onClick: () -> Unit,
	modifier: Modifier = Modifier,
) {
	val context = LocalContext.current
	val interactionSource = remember { MutableInteractionSource() }
	Row(
		modifier = modifier
			.fillMaxWidth()
			.clickable(interactionSource, indication = null, onClick = onClick)
			.padding(2.dp)
			.clip(RoundedCornerShape(dimensionResource(R.dimen.list_selector_corner)))
			.indication(interactionSource, LocalIndication.current)
			.padding(6.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		AsyncImage(
			model = remember(item.coverUrl) {
				ImageRequest.Builder(context)
					.data(item.coverUrl)
					.allowRgb565(true)
					.transformations(TrimTransformation())
					.coverCrossfade(context)
					.build()
			},
			imageLoader = imageLoader,
			contentDescription = null,
			contentScale = ContentScale.Crop,
			modifier = Modifier
				.size(48.dp)
				.clip(RoundedCornerShape(8.dp))
				.background(MaterialTheme.colorScheme.surfaceContainer),
		)
		Column(
			modifier = Modifier
				.weight(1f)
				.padding(start = 16.dp)
				.heightIn(min = 48.dp),
			verticalArrangement = Arrangement.SpaceEvenly,
		) {
			Text(
				text = item.title,
				style = MaterialTheme.typography.bodyMedium,
				maxLines = 1,
				overflow = TextOverflow.Ellipsis,
			)
			RatingStars(item.rating, Modifier.padding(top = 2.dp))
		}
	}
}

/** [rating] from 0 to 1, shown in steps of half a star. */
@Composable
private fun RatingStars(rating: Float, modifier: Modifier = Modifier) {
	val halves = MAX_STARS * 2
	val filled = ((rating * halves).roundToInt() / halves.toFloat()).coerceIn(0f, 1f)
	val label = "${stringResource(R.string.by_rating)} ${NumberFormat.getPercentInstance().format(filled)}"
	val star = painterResource(appcompatR.drawable.abc_star_black_48dp)
	val filledColor = MaterialTheme.colorScheme.primary
	val emptyColor = MaterialTheme.colorScheme.onSurface.copy(alpha = if (isSystemInDarkTheme()) 0.3f else 0.26f)
	Canvas(
		modifier = modifier
			.size(StarSize * MAX_STARS, StarSize)
			.semantics { contentDescription = label },
	) {
		fun DrawScope.drawStars(color: Color) = repeat(MAX_STARS) { index ->
			translate(left = index * size.height) {
				with(star) { draw(Size(size.height, size.height), colorFilter = ColorFilter.tint(color)) }
			}
		}
		scale(scaleX = if (layoutDirection == LayoutDirection.Rtl) -1f else 1f, scaleY = 1f) {
			drawStars(emptyColor)
			clipRect(right = size.width * filled) { drawStars(filledColor) }
		}
	}
}

/** The account's picture for the end of the top bar; it opens the sign-out popup. */
@Composable
internal fun ScrobblerAvatar(user: ScrobblerUser?, imageLoader: ImageLoader, onClick: () -> Unit) {
	val context = LocalContext.current
	val colors = MaterialTheme.colorScheme
	val label = if (user == null) {
		stringResource(R.string.more_options)
	} else {
		stringResource(R.string.logged_in_as, user.nickname)
	}
	Box(
		modifier = Modifier
			.size(48.dp)
			.clickable(
				interactionSource = null,
				indication = ripple(bounded = false, radius = 20.dp),
				role = Role.Button,
				onClick = onClick,
			)
			.semantics { contentDescription = label },
		contentAlignment = Alignment.Center,
	) {
		// The outline is centred on the edge of the picture
		val pictureModifier = Modifier
			.size(28.dp)
			.padding(0.5.dp)
			.border(1.dp, colors.outline, CircleShape)
			.padding(0.5.dp)
			.clip(CircleShape)
		if (user == null) {
			Icon(
				painter = painterResource(appcompatR.drawable.abc_ic_menu_overflow_material),
				contentDescription = null,
				tint = colors.onSurfaceVariant,
				modifier = pictureModifier,
			)
		} else {
			AsyncImage(
				model = remember(user.avatar) {
					ImageRequest.Builder(context)
						.data(user.avatar)
						.placeholder(R.drawable.bg_badge_empty)
						.error(R.drawable.ic_shortcut_default)
						.fallback(R.drawable.ic_shortcut_default)
						.coverCrossfade(context)
						.build()
				},
				imageLoader = imageLoader,
				contentDescription = null,
				contentScale = ContentScale.Crop,
				modifier = pictureModifier,
			)
		}
	}
}

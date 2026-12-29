package org.koitharu.kotatsu.explore.ui

import android.graphics.Rect as AndroidRect
import androidx.annotation.AttrRes
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Badge
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.toPath
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.graphics.shapes.Morph
import androidx.graphics.shapes.RoundedPolygon
import coil3.ImageLoader
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.ui.compose.MovingContainerComposeHost
import org.koitharu.kotatsu.core.ui.compose.rememberCoordinatorBarScrollConnection
import org.koitharu.kotatsu.core.ui.list.fastscroll.ComposeFastScroller
import org.koitharu.kotatsu.core.ui.list.ScrollSections
import org.koitharu.kotatsu.core.ui.list.fastscroll.ListMarginEnd
import org.koitharu.kotatsu.core.ui.list.scrollSection
import org.koitharu.kotatsu.core.ui.util.RoundedTopShape
import org.koitharu.kotatsu.core.util.ext.getThemeColor
import org.koitharu.kotatsu.explore.data.ExtensionLayout
import org.koitharu.kotatsu.explore.ui.model.ExploreSources
import org.koitharu.kotatsu.explore.ui.model.MangaSourceItem
import org.koitharu.kotatsu.list.ui.compose.CardJoinedGap
import org.koitharu.kotatsu.list.ui.compose.CardOuterCorner
import org.koitharu.kotatsu.list.ui.compose.ExpressiveTipCard
import org.koitharu.kotatsu.list.ui.model.EmptyState
import org.koitharu.kotatsu.list.ui.model.MangaCompactListModel
import org.koitharu.kotatsu.list.ui.model.TipModel
import org.koitharu.kotatsu.parsers.model.Manga
import androidx.appcompat.R as appcompatR

interface ExploreActions {
	fun onLocalClick()
	fun onBookmarksClick()
	fun onDownloadsClick()
	fun onSuggestionsMoreClick()
	fun onMangaClick(manga: Manga)
	fun onMangaLongClick(manga: Manga, anchorBounds: AndroidRect)
	fun onManageClick()
	fun onCycleLayoutClick()
	fun onKindLongClick()
	fun onSourceClick(item: MangaSourceItem)
	fun onSourceLongClick(item: MangaSourceItem)
	fun onSourceWebsiteClick(item: MangaSourceItem)
	fun onSourceSettingsClick(item: MangaSourceItem)
	fun onTipClose(tip: TipModel)
}

/**
 * Explore: expressive quick-access cards, the looping suggestions poster carousel, and installed
 * extensions split into spotlighted pinned sources + full catalog with an inline layout switcher
 * and live pager-synced Manga / Novels pill switcher.
 */
@Composable
fun ExploreScreen(
	host: MovingContainerComposeHost,
	scrollState: ScrollState,
	suggestions: List<MangaCompactListModel>?,
	sources: ExploreSources,
	layout: ExtensionLayout,
	gridColumns: Int,
	isNovelFirst: Boolean,
	isSingleKind: Boolean,
	hasExtensionUpdates: Boolean,
	selectedIds: Set<Long>,
	startInset: Dp,
	endInset: Dp,
	bottomInset: Dp,
	imageLoader: ImageLoader,
	actions: ExploreActions,
	onContentHeightChanged: (Int) -> Unit = {},
) {
	val config = LocalConfiguration.current
	val density = LocalDensity.current
	val barScrollConnection = rememberCoordinatorBarScrollConnection(host)
	val listSpacingNormal = dimensionResource(R.dimen.list_spacing_normal)
	val startPad = startInset + listSpacingNormal
	val endPad = endInset + ListMarginEnd
	val topPad = listSpacingNormal
	val topPadPx = with(density) { topPad.roundToPx() }
	val bottomPad = bottomInset + listSpacingNormal

	var containerWidthPx by remember { mutableIntStateOf(0) }
	val containerWidthDp = if (containerWidthPx > 0) {
		with(density) { containerWidthPx.toDp() }
	} else {
		(config.screenWidthDp.dp - startPad - endPad).coerceAtLeast(280.dp)
	}
	val isWide = containerWidthDp >= 520.dp
	val sections = remember { ScrollSections() }

	Box(
		modifier = Modifier
			.fillMaxSize()
			.nestedScroll(barScrollConnection),
	) {
		Column(
			modifier = Modifier
				.fillMaxSize()
				.clip(RoundedTopShape(radius = CardOuterCorner, startInset = startPad, endInset = endPad))
				.verticalScroll(scrollState)
				.then(sections.content)
				.padding(start = startPad, end = endPad, top = topPad, bottom = bottomPad),
		) {
			Column(
				modifier = Modifier
					.fillMaxWidth()
					.onSizeChanged {
						containerWidthPx = it.width
						onContentHeightChanged(topPadPx + it.height)
					},
			) {
				QuickButtons(isWide = isWide, actions = actions)
				if (suggestions != null) {
					Spacer(Modifier.scrollSection(stringResource(R.string.suggestions), sections).height(14.dp))
					SuggestionsHeader(
						title = stringResource(R.string.suggestions),
						action = stringResource(R.string.more),
						onAction = actions::onSuggestionsMoreClick,
					)
					Spacer(Modifier.height(6.dp))
					MangaCarousel(
						items = suggestions,
						containerWidthDp = containerWidthDp,
						imageLoader = imageLoader,
						onItemClick = actions::onMangaClick,
						onItemLongClick = actions::onMangaLongClick,
						horizontalPadding = 0.dp,
					)
				}
				Spacer(Modifier.scrollSection(stringResource(R.string.extensions), sections).height(16.dp))
				ExtensionsSection(
					sources = sources,
					layout = layout,
					gridColumns = gridColumns,
					containerWidthDp = containerWidthDp,
					isWide = isWide,
					isNovelFirst = isNovelFirst,
					isSingleKind = isSingleKind,
					hasExtensionUpdates = hasExtensionUpdates,
					selectedIds = selectedIds,
					imageLoader = imageLoader,
					actions = actions,
				)
			}
		}
		ComposeFastScroller(
			scrollState = scrollState,
			sectionTitleAt = sections::titleAt,
			topContentPadding = topPad,
			bottomContentPadding = bottomPad,
			endInset = endInset,
		)
	}
}

/** A theme colour the shared Compose colour scheme doesn't carry over from the app theme. */
@Composable
private fun themeColor(@AttrRes attr: Int): Color {
	val context = LocalContext.current
	val uiMode = LocalConfiguration.current.uiMode
	return remember(context, uiMode, attr) { Color(context.getThemeColor(attr)) }
}

/** The app theme's badge colour, matching update dots across the app. */
@Composable
internal fun UpdateDot(modifier: Modifier = Modifier) {
	Badge(modifier = modifier, containerColor = themeColor(appcompatR.attr.colorError))
}

// region Quick buttons

private val QuickInnerCorner = 6.dp

/**
 * Local storage, bookmarks and downloads: three joined expressive cards, each with its own
 * theme-harmonized tonal badge that morphs into a circle when pressed. Like an M3 Expressive button
 * group, the pressed card widens and pushes its neighbours aside. Wide screens place the label beside the icon.
 */
@Composable
private fun QuickButtons(isWide: Boolean, actions: ExploreActions) {
	val colors = MaterialTheme.colorScheme
	Row(
		modifier = Modifier.fillMaxWidth(),
		horizontalArrangement = Arrangement.spacedBy(CardJoinedGap),
	) {
		QuickButton(
			title = R.string.local_storage,
			icon = R.drawable.ic_storage,
			shape = MaterialShapes.Cookie9Sided,
			badgeContainer = colors.primaryContainer,
			badgeContent = colors.onPrimaryContainer,
			startCorner = CardOuterCorner,
			endCorner = QuickInnerCorner,
			onClick = actions::onLocalClick,
			isWide = isWide,
		)
		QuickButton(
			title = R.string.bookmarks,
			icon = R.drawable.ic_bookmark,
			shape = MaterialShapes.Clover4Leaf,
			badgeContainer = colors.secondaryContainer,
			badgeContent = colors.onSecondaryContainer,
			startCorner = QuickInnerCorner,
			endCorner = QuickInnerCorner,
			onClick = actions::onBookmarksClick,
			isWide = isWide,
		)
		QuickButton(
			title = R.string.downloads,
			icon = R.drawable.ic_download,
			shape = MaterialShapes.Pentagon,
			// Tertiary is a deliberately different hue, so blend the other two to stay in the same family.
			badgeContainer = lerp(colors.primaryContainer, colors.secondaryContainer, 0.5f),
			badgeContent = lerp(colors.onPrimaryContainer, colors.onSecondaryContainer, 0.5f),
			startCorner = QuickInnerCorner,
			endCorner = CardOuterCorner,
			onClick = actions::onDownloadsClick,
			isWide = isWide,
		)
	}
}

@Composable
private fun RowScope.QuickButton(
	@StringRes title: Int,
	@DrawableRes icon: Int,
	shape: RoundedPolygon,
	badgeContainer: Color,
	badgeContent: Color,
	startCorner: Dp,
	endCorner: Dp,
	onClick: () -> Unit,
	isWide: Boolean,
) {
	val interactionSource = remember { MutableInteractionSource() }
	val isPressed by interactionSource.collectIsPressedAsState()
	val motion = MaterialTheme.motionScheme
	val inner by animateDpAsState(
		targetValue = if (isPressed) 18.dp else QuickInnerCorner,
		animationSpec = motion.fastSpatialSpec(),
		label = "quickCorner",
	)
	// The M3 button group's 15% expansion; the others give up the space.
	val weight by animateFloatAsState(
		targetValue = if (isPressed) 1.15f else 1f,
		animationSpec = motion.fastSpatialSpec(),
		label = "quickWeight",
	)
	val start = if (startCorner == QuickInnerCorner) inner else startCorner
	val end = if (endCorner == QuickInnerCorner) inner else endCorner
	val morph = remember(shape) { Morph(shape, MaterialShapes.Circle) }
	val progress = remember { Animatable(0f) }
	LaunchedEffect(isPressed) {
		progress.animateTo(if (isPressed) 1f else 0f, motion.fastSpatialSpec())
	}
	Surface(
		onClick = onClick,
		modifier = Modifier.weight(weight),
		shape = RoundedCornerShape(topStart = start, bottomStart = start, topEnd = end, bottomEnd = end),
		color = MaterialTheme.colorScheme.surfaceContainer,
		interactionSource = interactionSource,
	) {
		val path = remember { Path() }
		val matrix = remember { Matrix() }
		val iconShape = @Composable {
			Box(
				modifier = Modifier
					.size(if (isWide) 46.dp else 52.dp)
					.drawBehind {
						path.rewind()
						morph.toPath(progress.value, path)
						matrix.reset()
						matrix.scale(size.width, size.height)
						path.transform(matrix)
						rotate(progress.value * 90f) { drawPath(path, badgeContainer) }
					},
				contentAlignment = Alignment.Center,
			) {
				Icon(
					painter = painterResource(icon),
					contentDescription = null,
					tint = badgeContent,
					modifier = Modifier.size(if (isWide) 24.dp else 25.dp),
				)
			}
		}
		if (isWide) {
			Row(
				modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
				horizontalArrangement = Arrangement.Center,
				verticalAlignment = Alignment.CenterVertically,
			) {
				iconShape()
				Spacer(Modifier.width(12.dp))
				Text(
					text = stringResource(title),
					style = MaterialTheme.typography.titleSmall,
					fontWeight = FontWeight.SemiBold,
					color = MaterialTheme.colorScheme.onSurface,
					maxLines = 1,
					overflow = TextOverflow.Ellipsis,
				)
			}
		} else {
			Column(
				modifier = Modifier.padding(start = 6.dp, end = 6.dp, top = 12.dp, bottom = 11.dp),
				horizontalAlignment = Alignment.CenterHorizontally,
			) {
				iconShape()
				Spacer(Modifier.height(8.dp))
				Text(
					text = stringResource(title),
					style = MaterialTheme.typography.labelMedium,
					fontWeight = FontWeight.SemiBold,
					color = MaterialTheme.colorScheme.onSurface,
					maxLines = 1,
					overflow = TextOverflow.Ellipsis,
				)
			}
		}
	}
}

// endregion

@Composable
internal fun EmptyStateBlock(state: EmptyState) {
	Column(
		modifier = Modifier
			.fillMaxWidth()
			.padding(horizontal = 32.dp, vertical = 24.dp),
		horizontalAlignment = Alignment.CenterHorizontally,
	) {
		if (state.icon != 0) {
			Image(
				painter = painterResource(state.icon),
				contentDescription = null,
				modifier = Modifier.size(192.dp),
			)
			Spacer(Modifier.height(16.dp))
		}
		Text(
			text = stringResource(state.textPrimary),
			style = MaterialTheme.typography.titleLarge,
			color = MaterialTheme.colorScheme.onSurface,
			textAlign = TextAlign.Center,
		)
		if (state.textSecondary != 0) {
			Spacer(Modifier.height(16.dp))
			Text(
				text = stringResource(state.textSecondary),
				style = MaterialTheme.typography.bodyMedium,
				color = MaterialTheme.colorScheme.onSurfaceVariant,
				textAlign = TextAlign.Center,
			)
		}
	}
}

@Composable
internal fun TipBlock(tip: TipModel, onClose: (TipModel) -> Unit) {
	ExpressiveTipCard(
		tip = tip,
		onDismiss = { onClose(tip) },
		modifier = Modifier.padding(top = 12.dp),
	)
}

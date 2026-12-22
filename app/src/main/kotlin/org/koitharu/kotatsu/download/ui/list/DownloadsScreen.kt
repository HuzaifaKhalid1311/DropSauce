package org.koitharu.kotatsu.download.ui.list

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.stopScroll
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.rememberNestedScrollInteropConnection
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.work.WorkInfo
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.ui.list.fastscroll.ComposeFastScroller
import org.koitharu.kotatsu.core.ui.util.RoundedTopShape
import org.koitharu.kotatsu.core.util.ext.coverCrossfade
import org.koitharu.kotatsu.core.util.ext.getQuantityStringSafe
import org.koitharu.kotatsu.core.util.ext.isAnimationsEnabled
import org.koitharu.kotatsu.core.util.ext.mangaSourceExtra
import org.koitharu.kotatsu.core.util.ext.stableMangaCoverKey
import org.koitharu.kotatsu.download.ui.list.chapters.DownloadChapter
import org.koitharu.kotatsu.list.ui.compose.ExpressiveEmptyState
import org.koitharu.kotatsu.list.ui.model.EmptyState
import org.koitharu.kotatsu.list.ui.model.ListHeader
import org.koitharu.kotatsu.list.ui.model.ListModel
import org.koitharu.kotatsu.list.ui.model.LoadingState
import org.koitharu.kotatsu.parsers.util.format

@Stable
interface DownloadActions {
	fun onItemClick(item: DownloadItemModel)
	fun onItemLongClick(item: DownloadItemModel)
	fun onExpandClick(item: DownloadItemModel)
	fun onCancelClick(item: DownloadItemModel)
	fun onPauseClick(item: DownloadItemModel)
	fun onResumeClick(item: DownloadItemModel)
	fun onRetryClick(item: DownloadItemModel)
	fun onSolveCaptchaClick(item: DownloadItemModel)
	fun onSkipClick(item: DownloadItemModel)
	fun onSkipAllClick(item: DownloadItemModel)
}

private val CoverSize = 64.dp
private val ActionButtonHeight = 38.dp
private val ChapterListMaxHeight = 240.dp

@Composable
internal fun DownloadsScreen(
	items: List<ListModel>,
	selectedIds: Set<Long>,
	imageLoader: ImageLoader,
	bottomInset: Dp,
	actions: DownloadActions,
	onScrollToTop: () -> Unit,
) {
	val context = LocalContext.current
	val scope = rememberCoroutineScope()
	val listState = rememberLazyListState()
	val tileCorner = dimensionResource(R.dimen.tile_corner)
	val margin = dimensionResource(R.dimen.tile_margin_horizontal)
	val isSelecting = selectedIds.isNotEmpty()
	var scrollTopJob by remember { mutableStateOf<Job?>(null) }

	val single = items.singleOrNull()
	LaunchedEffect(single) {
		if (single is EmptyState || single is LoadingState) {
			onScrollToTop()
		}
	}

	Box(Modifier.fillMaxSize()) {
		when (single) {
			is LoadingState -> {
				LoadingIndicator(
					modifier = Modifier
						.align(Alignment.Center)
						.padding(bottom = bottomInset),
				)
			}

			is EmptyState -> {
				ExpressiveEmptyState(
					state = single,
					onActionClick = {},
					modifier = Modifier
						.align(Alignment.Center)
						.padding(bottom = bottomInset),
				)
			}

			else -> {
				val showTop by remember(listState) { derivedStateOf { listState.firstVisibleItemIndex >= 6 } }
				val itemKeys = remember(items, context) {
					val seen = HashSet<String>(items.size)
					items.mapIndexed { index, row ->
						val base = when (row) {
							is DownloadItemModel -> row.id.toString()
							is ListHeader -> "header_${row.getText(context)?.toString().orEmpty()}"
							else -> "${row::class.simpleName}_$index"
						}
						if (seen.add(base)) base else "${base}_$index"
					}
				}
				LazyColumn(
					state = listState,
					contentPadding = PaddingValues(top = 4.dp, bottom = bottomInset + 64.dp),
					verticalArrangement = Arrangement.spacedBy(8.dp),
					modifier = Modifier
						.fillMaxSize()
						.clip(RoundedTopShape(radius = tileCorner, inset = margin))
						.nestedScroll(rememberNestedScrollInteropConnection()),
				) {
					itemsIndexed(
						items = items,
						key = { index, _ -> itemKeys[index] },
						contentType = { _, row -> row::class },
					) { index, row ->
						when (row) {
							is ListHeader -> DownloadSectionHeader(
								title = row.getText(context)?.toString().orEmpty(),
								isFirst = index == 0,
							)

							is DownloadItemModel -> DownloadCard(
								item = row,
								isSelected = row.id.mostSignificantBits in selectedIds,
								isSelecting = isSelecting,
								imageLoader = imageLoader,
								actions = actions,
								modifier = Modifier
									.padding(horizontal = margin)
									.animateItem(),
							)
						}
					}
				}
				ComposeFastScroller(
					listState = listState,
					totalItemsCount = items.size,
					sectionTitleAt = { null },
					topContentPadding = 4.dp,
					bottomContentPadding = bottomInset + 8.dp,
				)
				val motion = MaterialTheme.motionScheme
				AnimatedVisibility(
					visible = showTop,
					modifier = Modifier
						.align(Alignment.BottomCenter)
						.padding(bottom = bottomInset + 12.dp),
					enter = slideInVertically(motion.fastSpatialSpec()) { it / 3 } + fadeIn(motion.fastEffectsSpec()),
					exit = slideOutVertically(motion.fastSpatialSpec()) { -it / 3 } + fadeOut(motion.fastEffectsSpec()),
				) {
					SmallFloatingActionButton(
						onClick = {
							scrollTopJob?.cancel()
							scrollTopJob = scope.launch {
								listState.stopScroll()
								onScrollToTop()
								if (context.isAnimationsEnabled) {
									listState.animateScrollToItem(0)
								} else {
									listState.scrollToItem(0)
								}
							}
						},
						modifier = Modifier.size(48.dp),
						shape = CircleShape,
					) {
						Icon(painterResource(R.drawable.ic_arrow_up), stringResource(R.string.back_to_top))
					}
				}
			}
		}
	}
}

@Composable
private fun DownloadSectionHeader(
	title: String,
	isFirst: Boolean,
) {
	Text(
		text = title,
		style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp, lineHeight = 20.sp),
		fontWeight = FontWeight.SemiBold,
		color = MaterialTheme.colorScheme.onSurface,
		maxLines = 1,
		overflow = TextOverflow.Ellipsis,
		modifier = Modifier
			.fillMaxWidth()
			.padding(start = 20.dp, end = 16.dp, top = if (isFirst) 4.dp else 10.dp)
			.semantics { heading() },
	)
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun DownloadCard(
	item: DownloadItemModel,
	isSelected: Boolean,
	isSelecting: Boolean,
	imageLoader: ImageLoader,
	actions: DownloadActions,
	modifier: Modifier = Modifier,
) {
	val context = LocalContext.current
	val density = LocalDensity.current
	val colors = MaterialTheme.colorScheme
	val motion = MaterialTheme.motionScheme
	val wide = LocalConfiguration.current.screenWidthDp >= 600
	val chapters by item.chapters.collectAsStateWithLifecycle()

	val currentItem by rememberUpdatedState(item)
	val currentActions by rememberUpdatedState(actions)
	val currentIsSelecting by rememberUpdatedState(isSelecting)

	val tileCorner = dimensionResource(R.dimen.tile_corner)
	val coverCorner = dimensionResource(R.dimen.cover_corner)
	val selectionStrokeWidth = dimensionResource(R.dimen.selection_stroke_width)
	val cardShape = RoundedCornerShape(tileCorner)
	val cardPad = if (wide) 14.dp else 12.dp

	val interactionSource = remember { MutableInteractionSource() }
	val isPressed by interactionSource.collectIsPressedAsState()
	val pressScale by animateFloatAsState(
		targetValue = if (isPressed) 0.985f else 1f,
		animationSpec = motion.fastSpatialSpec(),
		label = "downloadPressScale",
	)
	val selectDip = remember { Animatable(1f) }
	val isFirstSelectPass = remember { booleanArrayOf(true) }
	LaunchedEffect(isSelected) {
		if (isFirstSelectPass[0]) {
			isFirstSelectPass[0] = false
			return@LaunchedEffect
		}
		selectDip.animateTo(0.97f, spring(stiffness = Spring.StiffnessHigh))
		selectDip.animateTo(1f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow))
	}

	val baseFill = colors.surfaceContainerHigh
	val selectedFill = lerp(baseFill, colors.primary, 0.20f)
	val cardFill by animateColorAsState(
		targetValue = if (isSelected) selectedFill else baseFill,
		animationSpec = motion.fastEffectsSpec(),
		label = "downloadCardFill",
	)

	val showIndeterminate = item.workState == WorkInfo.State.RUNNING &&
		!item.isPaused && (item.isIndeterminate || item.max <= 0)
	val showPercent = item.workState == WorkInfo.State.RUNNING && !showIndeterminate && item.max > 0
	val showProgress = item.workState == WorkInfo.State.RUNNING

	val statusText = when (item.workState) {
		WorkInfo.State.ENQUEUED,
		WorkInfo.State.BLOCKED -> stringResource(if (item.isPaused) R.string.paused else R.string.queued)
		WorkInfo.State.RUNNING -> stringResource(if (item.isPaused) R.string.paused else R.string.manga_downloading_)
		WorkInfo.State.SUCCEEDED -> stringResource(R.string.download_complete)
		WorkInfo.State.FAILED -> stringResource(R.string.error_occurred)
		WorkInfo.State.CANCELLED -> stringResource(R.string.canceled)
	}
	val statusColor = when {
		item.workState == WorkInfo.State.RUNNING && !item.isPaused -> colors.primary
		item.workState == WorkInfo.State.FAILED -> colors.error
		else -> colors.onSurfaceVariant
	}

	val isErrorDetail = when (item.workState) {
		WorkInfo.State.RUNNING -> item.isPaused && item.error != null
		WorkInfo.State.FAILED -> item.error != null
		else -> false
	}
	val detailsText: String? = when (item.workState) {
		WorkInfo.State.RUNNING -> when {
			item.isPaused -> item.error
			item.isStuck -> stringResource(R.string.stuck)
			else -> item.getEtaString()?.toString()
		}

		WorkInfo.State.SUCCEEDED -> if (item.chaptersDownloaded > 0) {
			LocalResources.current.getQuantityStringSafe(R.plurals.chapters, item.chaptersDownloaded, item.chaptersDownloaded)
		} else {
			null
		}

		WorkInfo.State.FAILED -> item.error
		else -> null
	}

	val showSolve = (item.workState == WorkInfo.State.RUNNING && item.isPaused && item.isCaptchaError) ||
		(item.workState == WorkInfo.State.FAILED && item.isCaptchaError)
	val showPause = item.workState == WorkInfo.State.RUNNING && item.canPause
	val showResume = (item.workState == WorkInfo.State.ENQUEUED || item.workState == WorkInfo.State.BLOCKED) && item.canResume ||
		(item.workState == WorkInfo.State.RUNNING && item.isPaused) ||
		item.workState == WorkInfo.State.FAILED
	val resumeLabelRes = when (item.workState) {
		WorkInfo.State.RUNNING -> if (item.error == null) R.string.resume else R.string.retry
		WorkInfo.State.FAILED -> R.string.retry
		else -> R.string.resume
	}
	val showSkip = item.workState == WorkInfo.State.RUNNING && item.isPaused && item.error != null
	val showSkipAll = showSkip
	val showCancel = item.workState == WorkInfo.State.ENQUEUED ||
		item.workState == WorkInfo.State.BLOCKED ||
		item.workState == WorkInfo.State.RUNNING
	val hasButtons = showSolve || showPause || showResume || showSkip || showSkipAll || showCancel

	val coverPx = with(density) { CoverSize.roundToPx() }
	val manga = item.manga

	fun dispatchButtonAction(action: () -> Unit) {
		if (currentIsSelecting) {
			currentActions.onItemClick(currentItem)
		} else {
			action()
		}
	}

	Column(
		modifier = modifier
			.fillMaxWidth()
			.pointerInput(item.id) {
				awaitPointerEventScope {
					while (true) {
						val event = awaitPointerEvent()
						if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed) {
							event.changes.forEach { it.consume() }
							currentActions.onItemLongClick(currentItem)
						}
					}
				}
			}
			.combinedClickable(
				interactionSource = interactionSource,
				indication = null,
				hapticFeedbackEnabled = false,
				onClick = { currentActions.onItemClick(currentItem) },
				onLongClick = { currentActions.onItemLongClick(currentItem) },
			)
			.graphicsLayer {
				val scale = pressScale * selectDip.value
				scaleX = scale
				scaleY = scale
			}
			.clip(cardShape)
			.background(cardFill)
			.then(if (isSelected) Modifier.border(selectionStrokeWidth, colors.primary, cardShape) else Modifier)
			.indication(interactionSource, LocalIndication.current)
			.padding(cardPad),
	) {
		Row(
			modifier = Modifier.fillMaxWidth(),
			verticalAlignment = Alignment.Top,
		) {
			AsyncImage(
				model = remember(manga?.id, manga?.coverUrl, coverPx) {
					ImageRequest.Builder(context)
						.data(manga?.coverUrl)
						.size(coverPx)
						.mangaSourceExtra(manga?.source)
						.apply {
							if (manga != null) {
								stableMangaCoverKey(manga, manga.coverUrl)
							}
						}
						.coverCrossfade(context)
						.build()
				},
				imageLoader = imageLoader,
				contentDescription = manga?.title,
				contentScale = ContentScale.Crop,
				modifier = Modifier
					.size(CoverSize)
					.clip(RoundedCornerShape(coverCorner))
					.background(colors.surfaceContainerHighest),
			)

			Column(
				modifier = Modifier
					.weight(1f)
					.padding(start = 14.dp, end = 6.dp),
			) {
				Text(
					text = manga?.title ?: stringResource(R.string.unknown),
					style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp, lineHeight = 20.sp),
					fontWeight = FontWeight.SemiBold,
					color = colors.onSurface,
					maxLines = 2,
					overflow = TextOverflow.Ellipsis,
				)
				Spacer(Modifier.height(3.dp))
				Text(
					text = statusText,
					style = MaterialTheme.typography.bodySmall,
					fontWeight = if (item.workState == WorkInfo.State.RUNNING && !item.isPaused) FontWeight.Medium else FontWeight.Normal,
					color = statusColor,
					maxLines = 1,
					overflow = TextOverflow.Ellipsis,
				)
				if (!detailsText.isNullOrEmpty()) {
					Spacer(Modifier.height(2.dp))
					Text(
						text = detailsText,
						style = MaterialTheme.typography.bodySmall.copy(
							fontFeatureSettings = if (!isErrorDetail) "tnum" else null,
						),
						fontWeight = if (isErrorDetail) FontWeight.SemiBold else FontWeight.Normal,
						color = if (isErrorDetail) colors.error else colors.onSurfaceVariant,
						maxLines = 4,
						overflow = TextOverflow.Ellipsis,
					)
				}
			}

			val hasChapters = !chapters.isNullOrEmpty()
			if (hasChapters || showPercent) {
				Column(
					horizontalAlignment = Alignment.End,
					verticalArrangement = Arrangement.spacedBy(2.dp),
				) {
					if (hasChapters) {
						val expandLabel = stringResource(if (item.isExpanded) R.string.collapse else R.string.expand)
						val rotation by animateFloatAsState(
							targetValue = if (item.isExpanded) 180f else 0f,
							animationSpec = motion.fastSpatialSpec(),
							label = "expandChevron",
						)
						TooltipBox(
							positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
							tooltip = { PlainTooltip { Text(expandLabel) } },
							state = rememberTooltipState(),
						) {
							IconButton(
								onClick = { currentActions.onExpandClick(currentItem) },
								modifier = Modifier.size(44.dp),
							) {
								Icon(
									painter = painterResource(R.drawable.ic_expand_more),
									contentDescription = expandLabel,
									tint = if (item.isExpanded) colors.primary else colors.onSurfaceVariant,
									modifier = Modifier
										.size(22.dp)
										.graphicsLayer { rotationZ = rotation },
								)
							}
						}
					}
					if (showPercent) {
						Text(
							text = stringResource(R.string.percent_string_pattern, (item.percent * 100f).format(1)),
							style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
							fontWeight = FontWeight.SemiBold,
							color = if (item.isPaused) colors.onSurfaceVariant else colors.primary,
							maxLines = 1,
							softWrap = false,
						)
					}
				}
			}
		}

		if (showProgress) {
			Spacer(Modifier.height(12.dp))
			if (showIndeterminate) {
				LinearWavyProgressIndicator(
					color = colors.primary,
					trackColor = colors.surfaceContainerLowest,
					modifier = Modifier.fillMaxWidth(),
				)
			} else {
				val target = if (item.max > 0) item.percent else 0f
				val animatedProgress by animateFloatAsState(
					targetValue = target,
					animationSpec = motion.defaultEffectsSpec(),
					label = "downloadProgress",
				)
				val indicatorColor by animateColorAsState(
					targetValue = if (item.isPaused) colors.onSurfaceVariant.copy(alpha = 0.45f) else colors.primary,
					animationSpec = motion.fastEffectsSpec(),
					label = "downloadProgressColor",
				)
				LinearWavyProgressIndicator(
					progress = { animatedProgress.coerceIn(0f, 1f) },
					color = indicatorColor,
					trackColor = colors.surfaceContainerLowest,
					amplitude = { progress ->
						if (item.isPaused || progress <= 0.1f || progress >= 0.95f) 0f else 1f
					},
					modifier = Modifier.fillMaxWidth(),
				)
			}
		}

		AnimatedVisibility(
			visible = item.isExpanded && !chapters.isNullOrEmpty(),
			enter = expandVertically(motion.defaultSpatialSpec()) + fadeIn(motion.fastEffectsSpec()),
			exit = shrinkVertically(motion.defaultSpatialSpec()) + fadeOut(motion.fastEffectsSpec()),
		) {
			val chapterItems = chapters.orEmpty()
			if (chapterItems.isNotEmpty()) {
				DownloadChaptersBox(
					chapters = chapterItems,
					chaptersDownloaded = item.chaptersDownloaded,
					modifier = Modifier.padding(top = 12.dp),
				)
			}
		}

		if (hasButtons) {
			Spacer(Modifier.height(10.dp))
			FlowRow(
				modifier = Modifier
					.fillMaxWidth()
					.alpha(if (isSelecting) 0.5f else 1f),
				horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
				verticalArrangement = Arrangement.spacedBy(6.dp),
			) {
				if (showSolve) {
					DownloadTonalButton(
						labelRes = R.string.captcha_solve,
						iconRes = R.drawable.ic_bot,
						onClick = { dispatchButtonAction { currentActions.onSolveCaptchaClick(currentItem) } },
					)
				}
				if (showPause) {
					DownloadTonalButton(
						labelRes = R.string.pause,
						iconRes = R.drawable.ic_action_pause,
						onClick = { dispatchButtonAction { currentActions.onPauseClick(currentItem) } },
					)
				}
				if (showResume) {
					DownloadTonalButton(
						labelRes = resumeLabelRes,
						iconRes = R.drawable.ic_play,
						onClick = {
							dispatchButtonAction {
								if (currentItem.canRetry) {
									currentActions.onRetryClick(currentItem)
								} else {
									currentActions.onResumeClick(currentItem)
								}
							}
						},
					)
				}
				if (showSkip) {
					DownloadOutlinedButton(
						labelRes = R.string.skip,
						onClick = { dispatchButtonAction { currentActions.onSkipClick(currentItem) } },
					)
				}
				if (showSkipAll) {
					DownloadOutlinedButton(
						labelRes = R.string.skip_all,
						onClick = { dispatchButtonAction { currentActions.onSkipAllClick(currentItem) } },
					)
				}
				if (showCancel) {
					DownloadOutlinedButton(
						labelRes = android.R.string.cancel,
						onClick = { dispatchButtonAction { currentActions.onCancelClick(currentItem) } },
					)
				}
			}
		}
	}
}

@Composable
private fun DownloadChaptersBox(
	chapters: List<DownloadChapter>,
	chaptersDownloaded: Int,
	modifier: Modifier = Modifier,
) {
	val colors = MaterialTheme.colorScheme
	val layoutDirection = LocalLayoutDirection.current
	val listState = rememberLazyListState()
	val consumeParentVerticalScroll = remember(listState) {
		object : NestedScrollConnection {
			override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
				return if (listState.canScrollForward || listState.canScrollBackward) {
					Offset(0f, available.y)
				} else {
					Offset.Zero
				}
			}

			override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
				return if (listState.canScrollForward || listState.canScrollBackward) {
					Velocity(0f, available.y)
				} else {
					Velocity.Zero
				}
			}
		}
	}
	LaunchedEffect(chaptersDownloaded, chapters.size) {
		if (chapters.isEmpty()) return@LaunchedEffect
		val viewportHeight = snapshotFlow { listState.layoutInfo.viewportSize.height }.first { it > 0 }
		val targetPos = chaptersDownloaded.coerceIn(chapters.indices)
		listState.scrollToItem(targetPos, -(viewportHeight / 3))
	}
	val scrollbarColor = colors.onSurfaceVariant.copy(alpha = 0.35f)
	Surface(
		shape = RoundedCornerShape(14.dp),
		color = colors.surfaceContainerLow,
		modifier = modifier.fillMaxWidth(),
	) {
		LazyColumn(
			state = listState,
			contentPadding = PaddingValues(vertical = 8.dp),
			modifier = Modifier
				.fillMaxWidth()
				.heightIn(max = ChapterListMaxHeight)
				.nestedScroll(consumeParentVerticalScroll)
				.drawWithContent {
					drawContent()
					val layout = listState.layoutInfo
					val total = layout.totalItemsCount
					val visible = layout.visibleItemsInfo
					if (total > 0 && visible.size < total) {
						val padY = 8.dp.toPx()
						val trackHeight = (size.height - padY * 2).coerceAtLeast(1f)
						val thumbWidth = 3.dp.toPx()
						val thumbHeight = (trackHeight * visible.size / total).coerceIn(20.dp.toPx(), trackHeight)
						val fraction = listState.firstVisibleItemIndex.toFloat() / (total - visible.size).coerceAtLeast(1)
						val top = padY + (trackHeight - thumbHeight) * fraction.coerceIn(0f, 1f)
						val x = if (layoutDirection == LayoutDirection.Rtl) {
							4.dp.toPx()
						} else {
							size.width - thumbWidth - 4.dp.toPx()
						}
						drawRoundRect(
							color = scrollbarColor,
							topLeft = Offset(x, top),
							size = Size(thumbWidth, thumbHeight),
							cornerRadius = CornerRadius(thumbWidth / 2f, thumbWidth / 2f),
						)
					}
				},
		) {
			itemsIndexed(
				items = chapters,
				key = { index, chapter -> "${chapter.id}_$index" },
			) { _, chapter ->
				DownloadChapterRow(chapter)
			}
		}
	}
}

@Composable
private fun DownloadChapterRow(chapter: DownloadChapter) {
	val colors = MaterialTheme.colorScheme
	Row(
		modifier = Modifier
			.fillMaxWidth()
			.padding(horizontal = 12.dp, vertical = 4.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		if (!chapter.number.isNullOrEmpty()) {
			Box(
				modifier = Modifier
					.widthIn(min = 28.dp)
					.height(26.dp)
					.clip(RoundedCornerShape(8.dp))
					.background(colors.secondaryContainer)
					.padding(horizontal = 6.dp),
				contentAlignment = Alignment.Center,
			) {
				Text(
					text = chapter.number,
					style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
					color = colors.onSecondaryContainer,
					maxLines = 1,
					softWrap = false,
				)
			}
			Spacer(Modifier.width(12.dp))
		}
		Text(
			text = chapter.name,
			style = MaterialTheme.typography.bodySmall,
			color = if (chapter.isDownloaded) colors.onSurface else colors.onSurfaceVariant,
			maxLines = 1,
			overflow = TextOverflow.Ellipsis,
			modifier = Modifier.weight(1f),
		)
		if (chapter.isDownloaded) {
			Spacer(Modifier.width(8.dp))
			Icon(
				painter = painterResource(R.drawable.ic_check),
				contentDescription = null,
				tint = colors.primary,
				modifier = Modifier.size(16.dp),
			)
		}
	}
}

@Composable
private fun DownloadTonalButton(
	@StringRes labelRes: Int,
	@DrawableRes iconRes: Int,
	onClick: () -> Unit,
) {
	FilledTonalButton(
		onClick = onClick,
		shape = CircleShape,
		contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
		modifier = Modifier.height(ActionButtonHeight),
	) {
		Icon(
			painter = painterResource(iconRes),
			contentDescription = null,
			modifier = Modifier.size(18.dp),
		)
		Spacer(Modifier.width(6.dp))
		Text(
			text = stringResource(labelRes),
			style = MaterialTheme.typography.labelLarge,
			maxLines = 1,
			softWrap = false,
		)
	}
}

@Composable
private fun DownloadOutlinedButton(
	@StringRes labelRes: Int,
	onClick: () -> Unit,
) {
	OutlinedButton(
		onClick = onClick,
		shape = CircleShape,
		border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
		colors = ButtonDefaults.outlinedButtonColors(
			contentColor = MaterialTheme.colorScheme.onSurface,
		),
		contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
		modifier = Modifier.height(ActionButtonHeight),
	) {
		Text(
			text = stringResource(labelRes),
			style = MaterialTheme.typography.labelLarge,
			maxLines = 1,
			softWrap = false,
		)
	}
}

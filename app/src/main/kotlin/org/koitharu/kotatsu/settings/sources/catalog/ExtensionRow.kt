package org.koitharu.kotatsu.settings.sources.catalog

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.exceptions.resolve.CaptchaHandler.Companion.suppressCaptchaErrors
import org.koitharu.kotatsu.core.ui.list.fastscroll.ListMarginEnd
import org.koitharu.kotatsu.core.ui.list.fastscroll.ListMarginStart
import org.koitharu.kotatsu.core.model.MangaSource
import org.koitharu.kotatsu.core.nav.AppRouter
import org.koitharu.kotatsu.core.parser.favicon.extensionPackageFaviconUri
import org.koitharu.kotatsu.core.parser.favicon.faviconUri
import org.koitharu.kotatsu.core.ui.compose.RowActionButton
import org.koitharu.kotatsu.core.ui.compose.topBarIconColor
import org.koitharu.kotatsu.core.ui.image.FaviconDrawable
import org.koitharu.kotatsu.core.util.ext.mangaSourceExtra
import org.koitharu.kotatsu.main.ui.nav.DrawablePainter
import org.koitharu.kotatsu.search.ui.TonalActionItem
import org.koitharu.kotatsu.settings.sources.catalog.SourceCatalogItem.Extension
import org.koitharu.kotatsu.settings.sources.catalog.SourceCatalogItem.Extension.Action

private val CardOuterCorner = 24.dp
private val CardInnerCorner = 4.dp
private val CardPressedSeamCorner = 14.dp
private val ActionButtonSize = 40.dp
private val ActionButtonGap = 2.dp
private val ThreeActionsWidth = ActionButtonSize * 3 + ActionButtonGap * 2

@Composable
internal fun ExtensionRow(
	item: Extension,
	hasAbove: Boolean,
	hasBelow: Boolean,
	imageLoader: ImageLoader,
	viewModel: SourcesCatalogViewModel,
	router: AppRouter,
	modifier: Modifier = Modifier,
) {
	val source = item.sourceName
	val installed = item.action != Action.INSTALL && item.action != Action.ENABLE
	val actions = remember(item, viewModel, router) {
		buildList {
			if (installed) {
				add(TonalActionItem(
					if (item.isHidden) R.drawable.ic_eye_off else R.drawable.ic_eye,
					if (item.isHidden) R.string.unhide else R.string.hide,
				) { viewModel.setExtensionHidden(item.packageName, !item.isHidden) })
				if (source != null) {
					add(TonalActionItem(R.drawable.ic_extension_settings, R.string.settings) {
						router.openSourceSettings(MangaSource(source))
					})
				}
			}
			val label = if (item.isInProgress) R.string.in_progress else item.action.titleRes
			add(TonalActionItem(item.action.iconRes, label) { viewModel.onInstallEntryClick(item) })
		}
	}
	val interactionSource = remember { MutableInteractionSource() }
	val isPressed by interactionSource.collectIsPressedAsState()
	val seamCorner by animateDpAsState(
		targetValue = if (isPressed && source != null) CardPressedSeamCorner else CardInnerCorner,
		animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
		label = "extensionRowCorner",
	)
	val topCorner = if (hasAbove) seamCorner else CardOuterCorner
	val bottomCorner = if (hasBelow) seamCorner else CardOuterCorner
	val shape = RoundedCornerShape(
		topStart = topCorner,
		topEnd = topCorner,
		bottomEnd = bottomCorner,
		bottomStart = bottomCorner,
	)
	Row(
		modifier = modifier
			.fillMaxWidth()
			.padding(start = ListMarginStart, end = ListMarginEnd, bottom = if (hasBelow) 2.dp else 0.dp)
			.clip(shape)
			.background(MaterialTheme.colorScheme.surfaceContainer)
			.then(
				if (source == null) Modifier
				else Modifier.clickable(interactionSource = interactionSource, indication = LocalIndication.current) {
					router.openList(MangaSource(source), null, null)
				},
			)
			.padding(start = 12.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		ExtensionIcon(item, installed, imageLoader)
		Column(Modifier.weight(1f).padding(start = 12.dp, end = 10.dp)) {
			Text(
				text = item.title,
				style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp, lineHeight = 20.sp),
				color = MaterialTheme.colorScheme.onSurface,
				maxLines = 1,
				overflow = TextOverflow.Ellipsis,
			)
			Spacer(Modifier.height(2.dp))
			Row(verticalAlignment = Alignment.CenterVertically) {
				Text(
					text = item.subtitle,
					style = MaterialTheme.typography.bodySmall,
					color = MaterialTheme.colorScheme.onSurfaceVariant,
					maxLines = 1,
					overflow = TextOverflow.Ellipsis,
					modifier = Modifier.weight(1f, fill = false),
				)
				// Reserve the rating even when the store name is ellipsized.
				val tag = item.contentWarning?.tagResId
				val tint = item.contentWarning?.tagColorRes
				if (tag != null && tint != null) {
					Text(
						text = " • " + stringResource(tag),
						style = MaterialTheme.typography.bodySmall,
						color = colorResource(tint),
						maxLines = 1,
					)
				}
			}
		}
		if (actions.size == 1) {
			SingleCatalogActionPill(
				action = actions[0],
				textRes = item.action.titleRes,
				enabled = !item.isInProgress,
			)
		} else {
			CatalogActions(
				actions = actions,
				enabled = !item.isInProgress,
			)
		}
	}
}

@Composable
private fun SingleCatalogActionPill(
	action: TonalActionItem,
	@StringRes textRes: Int,
	enabled: Boolean,
	containerColor: Color = MaterialTheme.colorScheme.surfaceContainerHighest,
) {
	val contentColor = topBarIconColor()
	val description = stringResource(action.contentDescription)
	Surface(
		onClick = action.onClick,
		enabled = enabled,
		shape = CircleShape,
		color = containerColor,
		contentColor = contentColor,
		modifier = Modifier
			.height(ActionButtonSize)
			.widthIn(min = ThreeActionsWidth, max = 148.dp)
			.alpha(if (enabled) 1f else 0.45f)
			.semantics { contentDescription = description },
	) {
		Row(
			modifier = Modifier.padding(horizontal = 12.dp),
			horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
			verticalAlignment = Alignment.CenterVertically,
		) {
			Icon(
				painter = painterResource(action.icon),
				contentDescription = null,
				tint = contentColor,
				modifier = Modifier.size(18.dp),
			)
			Text(
				text = stringResource(textRes),
				style = MaterialTheme.typography.labelMedium,
				fontWeight = FontWeight.SemiBold,
				color = contentColor,
				maxLines = 1,
				softWrap = false,
				overflow = TextOverflow.Ellipsis,
			)
		}
	}
}

@Composable
private fun ExtensionIcon(item: Extension, installed: Boolean, imageLoader: ImageLoader) {
	val context = LocalContext.current
	val size = Modifier.size(42.dp)
	if (item.isInProgress) {
		Box(size, contentAlignment = Alignment.Center) {
			LoadingIndicator(Modifier.size(36.dp))
		}
		return
	}
	val fallback = remember(context, item.title) {
		DrawablePainter(FaviconDrawable(context, R.style.FaviconDrawable_Small, item.title))
	}
	val request = remember(context, installed, item.packageName, item.iconUrl, item.sourceIconName) {
		// Installed APKs carry their own icon, so they also work offline. Plugins only have URLs.
		val source = item.sourceIconName?.let { MangaSource(it) }
		val data = if (installed && item.sourceIconName?.startsWith("LN_") != true) {
			extensionPackageFaviconUri(item.packageName)
		} else {
			item.iconUrl ?: source?.faviconUri()
		}
		ImageRequest.Builder(context).data(data).mangaSourceExtra(source).suppressCaptchaErrors().build()
	}
	AsyncImage(
		model = request,
		imageLoader = imageLoader,
		contentDescription = null,
		error = fallback,
		fallback = fallback,
		contentScale = ContentScale.Crop,
		modifier = size.clip(RoundedCornerShape(12.dp)),
	)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CatalogActions(
	actions: List<TonalActionItem>,
	modifier: Modifier = Modifier,
	enabled: Boolean = true,
	@DrawableRes destructiveIcon: Int? = null,
	containerColor: Color = MaterialTheme.colorScheme.surfaceContainerHighest,
) {
	val borderless = containerColor == Color.Transparent
	val spacing = if (borderless) 0.dp else 2.dp
	Row(
		modifier = modifier.widthIn(max = ((40 + spacing.value.toInt()) * actions.size - spacing.value.toInt()).dp)
			.alpha(if (enabled) 1f else 0.45f),
		horizontalArrangement = Arrangement.spacedBy(spacing),
	) {
		actions.forEachIndexed { index, action ->
			val shape = if (borderless) {
				CircleShape
			} else {
				val start = if (index == 0) 20.dp else 6.dp
				val end = if (index == actions.lastIndex) 20.dp else 6.dp
				RoundedCornerShape(start, end, end, start)
			}
			TooltipBox(
				positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
				tooltip = { PlainTooltip { Text(stringResource(action.contentDescription)) } },
				state = rememberTooltipState(),
				modifier = Modifier.weight(1f),
			) {
				RowActionButton(
					icon = action.icon,
					description = action.contentDescription,
					onClick = action.onClick,
					enabled = enabled,
					containerColor = containerColor,
					contentColor = if (action.icon == destructiveIcon) MaterialTheme.colorScheme.error else topBarIconColor(),
					shape = shape,
				)
			}
		}
	}
}

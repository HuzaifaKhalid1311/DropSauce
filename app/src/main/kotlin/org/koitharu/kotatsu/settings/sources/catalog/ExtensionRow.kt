package org.koitharu.kotatsu.settings.sources.catalog

import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.exceptions.resolve.CaptchaHandler.Companion.suppressCaptchaErrors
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

@Composable
internal fun ExtensionRow(
	item: Extension,
	imageLoader: ImageLoader,
	viewModel: SourcesCatalogViewModel,
	router: AppRouter,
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
	Row(
		modifier = Modifier.fillMaxWidth()
			.then(if (source == null) Modifier else Modifier.clickable { router.openList(MangaSource(source), null, null) })
			.padding(start = 16.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		ExtensionIcon(item, installed, imageLoader)
		Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
			Text(
				text = item.title,
				style = MaterialTheme.typography.titleSmall,
				color = MaterialTheme.colorScheme.onSurface,
				maxLines = 1,
				overflow = TextOverflow.Ellipsis,
			)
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
		CatalogActions(
			actions = actions,
			enabled = !item.isInProgress,
			containerColor = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.85f),
		)
	}
}

@Composable
private fun ExtensionIcon(item: Extension, installed: Boolean, imageLoader: ImageLoader) {
	val context = LocalContext.current
	val size = Modifier.size(32.dp)
	if (item.isInProgress) {
		LoadingIndicator(size)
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
		modifier = size.clip(MaterialTheme.shapes.small),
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

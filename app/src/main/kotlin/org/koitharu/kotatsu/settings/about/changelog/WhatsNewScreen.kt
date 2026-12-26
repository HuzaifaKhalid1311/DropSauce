package org.koitharu.kotatsu.settings.about.changelog

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.rememberNestedScrollInteropConnection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.graphics.shapes.RoundedPolygon
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.ui.list.fastscroll.ListMarginEnd
import org.koitharu.kotatsu.core.ui.list.fastscroll.ListMarginStart
import org.koitharu.kotatsu.core.ui.list.fastscroll.ScrollbarBox
import org.koitharu.kotatsu.list.ui.compose.ExpressiveErrorState
import org.koitharu.kotatsu.list.ui.model.ErrorState
import org.koitharu.kotatsu.settings.compose.asDisplayTitle
import org.koitharu.kotatsu.settings.compose.asHero
import org.koitharu.kotatsu.settings.compose.groupItemShape

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun WhatsNewScreen(
	releases: List<ReleaseNotes>,
	error: ErrorState?,
	bottomInset: Dp,
	onRetry: () -> Unit,
) {
	Box(
		modifier = Modifier
			.fillMaxSize()
			.nestedScroll(rememberNestedScrollInteropConnection()),
		contentAlignment = Alignment.TopCenter,
	) {
		when {
			error != null -> ExpressiveErrorState(
				state = error,
				modifier = Modifier.align(Alignment.Center),
				onRetryClick = onRetry,
			)

			releases.isEmpty() -> LoadingIndicator(Modifier.align(Alignment.Center).size(64.dp))

			else -> ReleaseNotesList(
				bottomPadding = bottomInset + 24.dp,
				// Every item's key starts with its version
				sectionTitle = { key -> key.substringBefore('/') },
			) {
				releases.forEachIndexed { index, release -> release(release, isLatest = index == 0) }
			}
		}
	}
}

/** [sectionTitle] turns an item's key into the scrollbar's label. */
@Composable
internal fun ReleaseNotesList(
	bottomPadding: Dp,
	sectionTitle: (key: String) -> String?,
	content: LazyListScope.() -> Unit,
) {
	val listState = rememberLazyListState()
	ScrollbarBox(
		state = listState,
		modifier = Modifier.widthIn(max = 720.dp),
		sectionTitleAt = { index ->
			val item = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }
			(item?.key as? String)?.let(sectionTitle)
		},
	) {
		LazyColumn(
			state = listState,
			modifier = Modifier
				.fillMaxSize()
				.padding(start = ListMarginStart, end = ListMarginEnd)
				// Rounded like the settings pages, so cards aren't cut flat under the app bar.
				.clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)),
			contentPadding = PaddingValues(top = 8.dp, bottom = bottomPadding),
			content = content,
		)
	}
}

private fun LazyListScope.release(release: ReleaseNotes, isLatest: Boolean) {
	item(key = release.version, contentType = if (isLatest) "hero" else "version") {
		if (isLatest) {
			VersionHero(release)
		} else {
			Column { VersionHeader(release) }
		}
	}
	releaseSections(release)
}

internal fun LazyListScope.releaseSections(release: ReleaseNotes) {
	release.sections.forEachIndexed { sectionIndex, section ->
		if (section.title.isNotEmpty()) {
			item(key = "${release.version}/$sectionIndex", contentType = "section") {
				SectionHeader(section.title)
			}
		}
		items(
			count = section.entries.size,
			key = { "${release.version}/$sectionIndex/$it" },
			contentType = { "entry" },
		) { index ->
			EntryCard(section.entries[index], index, section.entries.size)
		}
	}
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun VersionHero(release: ReleaseNotes) {
	val colors = MaterialTheme.colorScheme
	Surface(
		shape = RoundedCornerShape(32.dp),
		color = colors.primaryContainer,
		contentColor = colors.onPrimaryContainer,
		modifier = Modifier.fillMaxWidth(),
	) {
		Box {
			val decor = colors.onPrimaryContainer.copy(alpha = 0.12f)
			Box(
				modifier = Modifier
					.align(Alignment.CenterEnd)
					.offset(x = 36.dp, y = 28.dp)
					.size(168.dp)
					.rotate(12f)
					.background(decor, MaterialShapes.Cookie12Sided.toShape()),
			)
			Icon(
				painter = painterResource(R.drawable.ic_sparkles),
				contentDescription = null,
				modifier = Modifier
					.align(Alignment.CenterEnd)
					.padding(end = 24.dp)
					.offset(y = 20.dp)
					.size(64.dp),
			)
			Column(Modifier.padding(start = 24.dp, end = 120.dp, top = 28.dp, bottom = 28.dp)) {
				Text(
					text = stringResource(R.string.app_name),
					style = MaterialTheme.typography.titleMedium,
				)
				Text(
					text = release.version,
					style = MaterialTheme.typography.displayLarge.asHero(),
					modifier = Modifier.semantics { heading() },
				)
				if (release.date.isNotEmpty()) {
					Text(
						text = release.date,
						style = MaterialTheme.typography.bodyMedium,
						modifier = Modifier.padding(top = 4.dp),
					)
				}
			}
		}
	}
}

@Composable
private fun VersionHeader(release: ReleaseNotes) {
	HorizontalDivider(
		modifier = Modifier.padding(top = 32.dp, bottom = 24.dp),
		color = MaterialTheme.colorScheme.outlineVariant,
	)
	Row(
		modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
		horizontalArrangement = Arrangement.SpaceBetween,
	) {
		Text(
			text = release.version,
			style = MaterialTheme.typography.displaySmall.asHero(),
			modifier = Modifier.alignByBaseline().semantics { heading() },
		)
		Text(
			text = release.date,
			style = MaterialTheme.typography.bodyMedium,
			color = MaterialTheme.colorScheme.onSurfaceVariant,
			modifier = Modifier.alignByBaseline(),
		)
	}
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SectionHeader(title: String) {
	val colors = MaterialTheme.colorScheme
	// Section names come from the release itself, so an unknown one just gets the neutral look.
	when (title.lowercase()) {
		"new" -> SectionHeader(
			title, R.drawable.ic_celebration, MaterialShapes.Cookie9Sided, colors.primaryContainer, colors.onPrimaryContainer,
		)

		"fixed" -> SectionHeader(
			title, R.drawable.ic_healing, MaterialShapes.Cookie4Sided, colors.tertiaryContainer, colors.onTertiaryContainer,
		)

		else -> SectionHeader(
			title, R.drawable.ic_rocket_launch, MaterialShapes.Clover4Leaf, colors.secondaryContainer, colors.onSecondaryContainer,
		)
	}
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SectionHeader(
	title: String,
	@DrawableRes icon: Int,
	shape: RoundedPolygon,
	container: Color,
	content: Color,
) {
	Row(
		modifier = Modifier.fillMaxWidth().padding(start = 4.dp, top = 24.dp, bottom = 12.dp),
		verticalAlignment = Alignment.CenterVertically,
		horizontalArrangement = Arrangement.spacedBy(12.dp),
	) {
		Box(
			modifier = Modifier.size(44.dp).background(container, shape.toShape()),
			contentAlignment = Alignment.Center,
		) {
			Icon(
				painter = painterResource(icon),
				contentDescription = null,
				tint = content,
				modifier = Modifier.size(22.dp),
			)
		}
		Text(
			text = title,
			style = MaterialTheme.typography.titleLarge.asDisplayTitle(),
			modifier = Modifier.semantics { heading() },
		)
	}
}

@Composable
private fun EntryCard(text: String, index: Int, count: Int) {
	Surface(
		shape = groupItemShape(index, count),
		color = MaterialTheme.colorScheme.surfaceContainer,
		modifier = Modifier.fillMaxWidth().padding(bottom = 2.dp),
	) {
		Text(
			text = text,
			style = MaterialTheme.typography.bodyLarge,
			modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
		)
	}
}

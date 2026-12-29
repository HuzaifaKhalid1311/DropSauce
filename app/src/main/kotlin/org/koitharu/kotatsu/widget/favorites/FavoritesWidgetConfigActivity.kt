package org.koitharu.kotatsu.widget.favorites

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.model.getTitle
import org.koitharu.kotatsu.core.ui.compose.TonalBackButton
import org.koitharu.kotatsu.core.util.ext.mangaExtra
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.settings.compose.DropSauceTheme
import org.koitharu.kotatsu.settings.compose.asHero
import org.koitharu.kotatsu.widget.common.widgetEntryPoint

class FavoritesWidgetConfigActivity : AppCompatActivity() {

	private var widgetId: Int = AppWidgetManager.INVALID_APPWIDGET_ID

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)

		widgetId = intent.getIntExtra(
			AppWidgetManager.EXTRA_APPWIDGET_ID,
			AppWidgetManager.INVALID_APPWIDGET_ID,
		)

		// Cancel by default — system removes the widget if user backs out of the initial
		// configuration. Reconfigure flow ignores RESULT_CANCELED (the widget already exists).
		setResult(Activity.RESULT_CANCELED, resultIntent())

		if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
			finish()
			return
		}

		// Android 15+ always draws behind the system bars; older versions have to match for the insets below
		WindowCompat.setDecorFitsSystemWindows(window, false)
		val imageLoader = widgetEntryPoint().imageLoader
		setContent {
			DropSauceTheme {
				var selectedIds by rememberSaveable {
					mutableStateOf(FavoritesWidgetPrefs.load(applicationContext, widgetId))
				}
				val favourites by produceState<List<Pair<Manga, String?>>?>(null) { value = loadFavourites() }
				PinFavoritesScreen(
					favourites = favourites,
					selectedIds = selectedIds,
					imageLoader = imageLoader,
					onBackClick = ::finish,
					onItemClick = { selectedIds = toggleSelection(selectedIds, it.id) },
					onSaveClick = { commitAndFinish(selectedIds) },
				)
			}
		}
	}

	/** All favourites with the names of their sources. */
	private suspend fun loadFavourites(): List<Pair<Manga, String?>> = withContext(Dispatchers.IO) {
		runCatching {
			val entry = widgetEntryPoint()
			// Resolve the cached `source_title` column for each manga in parallel.
			// `Manga.source.getTitle(context)` returns "missing extension (unknown)"
			// for Mihon/Tachiyomi-sourced manga because the runtime MangaSource
			// instance doesn't carry the displayName — only the DB does.
			val mangaDao = entry.database.getMangaDao()
			coroutineScope {
				entry.favouritesRepository.getAllManga().map { manga ->
					async { manga to mangaDao.findSourceTitle(manga.id) }
				}.awaitAll()
			}
		}.getOrDefault(emptyList())
	}

	private fun toggleSelection(selectedIds: List<Long>, id: Long): List<Long> = when {
		id in selectedIds -> selectedIds - id
		selectedIds.size < FavoritesWidgetPrefs.MAX_PINS -> selectedIds + id
		else -> {
			Toast.makeText(
				this,
				getString(R.string.widget_favorites_limit_reached, FavoritesWidgetPrefs.MAX_PINS),
				Toast.LENGTH_SHORT,
			).show()
			selectedIds
		}
	}

	private fun commitAndFinish(selectedIds: List<Long>) {
		FavoritesWidgetPrefs.save(applicationContext, widgetId, selectedIds)
		setResult(Activity.RESULT_OK, resultIntent())
		// Tell the widget host to re-render with the new pins.
		val update = Intent(applicationContext, FavoritesWidget::class.java)
			.setAction(AppWidgetManager.ACTION_APPWIDGET_UPDATE)
			.putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, intArrayOf(widgetId))
		sendBroadcast(update)
		finish()
	}

	private fun resultIntent() = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
}

/** [favourites] is null while loading. */
@Composable
private fun PinFavoritesScreen(
	favourites: List<Pair<Manga, String?>>?,
	selectedIds: List<Long>,
	imageLoader: ImageLoader,
	onBackClick: () -> Unit,
	onItemClick: (Manga) -> Unit,
	onSaveClick: () -> Unit,
) {
	Column(
		modifier = Modifier
			.fillMaxSize()
			.windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout)),
	) {
		Row(
			modifier = Modifier
				.fillMaxWidth()
				.height(64.dp)
				.padding(horizontal = 16.dp),
			verticalAlignment = Alignment.CenterVertically,
		) {
			TonalBackButton(onClick = onBackClick)
			Text(
				text = stringResource(R.string.widget_favorites_config_title),
				style = MaterialTheme.typography.titleLarge.asHero(),
				maxLines = 1,
				overflow = TextOverflow.Ellipsis,
				modifier = Modifier.padding(start = 10.dp, top = 4.dp),
			)
		}
		Box(
			modifier = Modifier
				.fillMaxWidth()
				.weight(1f),
			contentAlignment = Alignment.Center,
		) {
			if (favourites?.isEmpty() == true) {
				Text(
					text = stringResource(R.string.widget_favorites_no_favorites),
					style = MaterialTheme.typography.bodyMedium,
					textAlign = TextAlign.Center,
					modifier = Modifier.padding(24.dp),
				)
			} else if (favourites != null) {
				LazyColumn(
					modifier = Modifier.fillMaxSize(),
					contentPadding = PaddingValues(bottom = 96.dp),
				) {
					items(favourites, key = { it.first.id }) { (manga, sourceTitle) ->
						FavoriteRow(
							manga = manga,
							sourceTitle = sourceTitle,
							isSelected = manga.id in selectedIds,
							imageLoader = imageLoader,
							onClick = { onItemClick(manga) },
						)
					}
				}
			}
		}
		ElevatedCard(
			shape = RoundedCornerShape(20.dp),
			modifier = Modifier
				.fillMaxWidth()
				.padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
		) {
			Row(
				modifier = Modifier.padding(start = 16.dp, top = 9.dp, end = 8.dp, bottom = 9.dp),
				verticalAlignment = Alignment.CenterVertically,
			) {
				Text(
					text = stringResource(
						R.string.widget_favorites_pin_counter,
						selectedIds.size,
						FavoritesWidgetPrefs.MAX_PINS,
					),
					style = MaterialTheme.typography.titleMedium,
					color = MaterialTheme.colorScheme.onSurface,
					modifier = Modifier
						.weight(1f)
						.padding(top = 2.dp),
				)
				Button(
					onClick = onSaveClick,
					shapes = ButtonDefaults.shapes(),
					enabled = favourites?.isEmpty() != true || selectedIds.isNotEmpty(),
					contentPadding = PaddingValues(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 10.dp),
					modifier = Modifier.widthIn(min = 88.dp),
				) {
					Text(stringResource(R.string.save))
				}
			}
		}
	}
}

@Composable
private fun FavoriteRow(
	manga: Manga,
	sourceTitle: String?,
	isSelected: Boolean,
	imageLoader: ImageLoader,
	onClick: () -> Unit,
) {
	val context = LocalContext.current
	val placeholder = painterResource(R.drawable.ic_widget_cover_placeholder)
	Row(
		modifier = Modifier
			.fillMaxWidth()
			.toggleable(value = isSelected, role = Role.Checkbox, onValueChange = { onClick() })
			.padding(horizontal = 16.dp, vertical = 10.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		AsyncImage(
			model = remember(manga) {
				ImageRequest.Builder(context)
					.data(manga.coverUrl)
					.mangaExtra(manga)
					.build()
			},
			imageLoader = imageLoader,
			contentDescription = stringResource(R.string.widget_cover_content_description),
			placeholder = placeholder,
			error = placeholder,
			contentScale = ContentScale.Crop,
			modifier = Modifier.size(width = 48.dp, height = 64.dp),
		)
		Column(
			modifier = Modifier
				.weight(1f)
				.padding(start = 14.dp),
		) {
			Text(
				text = manga.title,
				style = MaterialTheme.typography.titleSmall,
				maxLines = 2,
				overflow = TextOverflow.Ellipsis,
				modifier = Modifier.padding(top = 2.dp),
			)
			Text(
				text = sourceTitle?.takeIf { it.isNotBlank() } ?: manga.source.getTitle(context),
				style = MaterialTheme.typography.bodySmall,
				color = MaterialTheme.colorScheme.onSurfaceVariant,
				maxLines = 1,
				overflow = TextOverflow.Ellipsis,
				modifier = Modifier.padding(top = 4.dp),
			)
		}
		Spacer(Modifier.size(12.dp))
		if (isSelected) {
			Icon(
				painter = painterResource(R.drawable.ic_check),
				contentDescription = null,
				tint = MaterialTheme.colorScheme.primary,
				modifier = Modifier.size(24.dp),
			)
		} else {
			Spacer(Modifier.size(24.dp))
		}
	}
}

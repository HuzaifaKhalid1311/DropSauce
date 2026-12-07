package org.koitharu.kotatsu.favourites.domain

import androidx.room.withTransaction
import dagger.Reusable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import org.koitharu.kotatsu.core.db.MangaDatabase
import org.koitharu.kotatsu.core.db.TABLE_FAVOURITES
import org.koitharu.kotatsu.core.db.TABLE_FAVOURITE_CATEGORIES
import org.koitharu.kotatsu.core.db.entity.toEntities
import org.koitharu.kotatsu.core.db.entity.toEntity
import org.koitharu.kotatsu.core.db.entity.hasAllTags
import org.koitharu.kotatsu.core.db.entity.toMangaList
import org.koitharu.kotatsu.core.model.FavouriteCategory
import org.koitharu.kotatsu.core.model.toMangaSources
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.prefs.observeAsFlow
import org.koitharu.kotatsu.core.ui.util.ReversibleHandle
import org.koitharu.kotatsu.core.util.ext.mapItems
import org.koitharu.kotatsu.favourites.data.FavouriteCategoryEntity
import org.koitharu.kotatsu.favourites.data.FavouriteEntity
import org.koitharu.kotatsu.favourites.data.toFavouriteCategory
import org.koitharu.kotatsu.favourites.data.toMangaList
import org.koitharu.kotatsu.favourites.domain.model.CategoriesOrder
import org.koitharu.kotatsu.favourites.domain.model.Cover
import org.koitharu.kotatsu.list.domain.ListFilterOption
import org.koitharu.kotatsu.list.domain.ListSortOrder
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaSource
import org.koitharu.kotatsu.parsers.util.levenshteinDistance
import org.koitharu.kotatsu.search.domain.SearchKind
import org.koitharu.kotatsu.search.domain.splitTagQuery
import javax.inject.Inject

@Reusable
class FavouritesRepository @Inject constructor(
	private val db: MangaDatabase,
	private val localObserver: LocalFavoritesObserver,
	private val settings: AppSettings,
) {

	var defaultCategoryId: Long by settings::defaultFavouriteCategoryId
	var isQuickAddEnabled: Boolean by settings::isFavouritesQuickAddEnabled

	suspend fun getAllManga(): List<Manga> {
		val entities = db.getFavouritesDao().findAll()
		return entities.toMangaList()
	}

	suspend fun getLastManga(limit: Int): List<Manga> {
		val entities = db.getFavouritesDao().findLast(limit)
		return entities.toMangaList()
	}

	suspend fun search(query: String, kind: SearchKind, limit: Int): List<Manga> {
		val dao = db.getFavouritesDao()
		val q = "%$query%"
		val entities = when (kind) {
			SearchKind.SIMPLE,
			SearchKind.TITLE -> dao.searchByTitle(q, limit).sortedBy { it.manga.title.levenshteinDistance(query) }

			SearchKind.AUTHOR -> dao.searchByAuthor(q, limit)
			SearchKind.TAG -> {
				// shortcut: the limit applies before the other genres are checked; fine for a results row
				val genres = splitTagQuery(query)
				dao.searchByTag("%${genres.firstOrNull().orEmpty()}%", limit).filter { it.hasAllTags(genres) }
			}
		}
		return entities.toMangaList()
	}

	fun observeAll(
		order: ListSortOrder,
		filterOptions: Set<ListFilterOption>,
		limit: Int,
		pinned: List<Long> = emptyList(),
	): Flow<List<Manga>> {
		if (ListFilterOption.Downloaded in filterOptions) {
			// ponytail: pins not applied to the downloaded-only local list
			return localObserver.observeAll(order, filterOptions, limit)
		}
		return db.getFavouritesDao().observeAll(order, filterOptions, limit, pinned)
			.map { it.toMangaList() }
	}

	suspend fun getManga(categoryId: Long): List<Manga> {
		val entities = db.getFavouritesDao().findAll(categoryId)
		return entities.toMangaList()
	}

	fun observeAll(
		categoryId: Long,
		order: ListSortOrder,
		filterOptions: Set<ListFilterOption>,
		limit: Int,
		pinned: List<Long> = emptyList(),
	): Flow<List<Manga>> {
		if (ListFilterOption.Downloaded in filterOptions) {
			return localObserver.observeAll(categoryId, order, filterOptions, limit)
		}
		return db.getFavouritesDao().observeAll(categoryId, order, filterOptions, limit, pinned)
			.map { it.toMangaList() }
	}

	fun observeAll(
		categoryId: Long,
		filterOptions: Set<ListFilterOption>,
		limit: Int,
		pinned: List<Long> = emptyList(),
	): Flow<List<Manga>> {
		return observeOrder(categoryId)
			.flatMapLatest { order -> observeAll(categoryId, order, filterOptions, limit, pinned) }
	}

	fun observeMangaCount(): Flow<Int> {
		return db.getFavouritesDao().observeMangaCount()
			.distinctUntilChanged()
	}

	fun observeLibraryCategoryCounts(
		skipNsfw: Boolean,
		excludedSources: Set<String> = emptySet(),
	): Flow<Map<Long, Int>> {
		val dao = db.getFavouritesDao()
		val skipMixed = excludedSources.isNotEmpty()
		val sqlSources = if (skipMixed) excludedSources else listOf("")
		return combine(
			dao.observeLibraryCategoryCounts(skipNsfw, skipMixed, sqlSources),
			dao.observeLibraryMangaCount(skipNsfw, skipMixed, sqlSources),
		) { perCategory, total ->
			buildMap(perCategory.size + 1) {
				put(0L, total)
				for (entry in perCategory) {
					put(entry.categoryId, entry.count)
				}
			}
		}.distinctUntilChanged()
	}

	fun observeCategories(): Flow<List<FavouriteCategory>> = observeCategories(onlyVisible = false)

	fun observeCategoriesForLibrary(): Flow<List<FavouriteCategory>> = observeCategories(onlyVisible = true)

	private fun observeCategories(onlyVisible: Boolean): Flow<List<FavouriteCategory>> {
		return observeCategoriesOrder().flatMapLatest { order ->
			db.getFavouriteCategoriesDao().observeAll(order, onlyVisible)
		}.mapItems {
			it.toFavouriteCategory()
		}.distinctUntilChanged()
	}

	fun observeCategoriesWithCovers(coversLimit: Int): Flow<List<FavouriteCategoryCovers>> {
		return observeCategoriesOrder().flatMapLatest { order ->
			db.invalidationTracker.createFlow(
				TABLE_FAVOURITES,
				TABLE_FAVOURITE_CATEGORIES,
				emitInitialState = true,
			).mapLatest { order }
		}.mapLatest { order ->
			db.withTransaction {
				val dao = db.getFavouritesDao()
				val categories = db.getFavouriteCategoriesDao().findAll(order)
				val countsByCategory = dao.findCategoryCounts().associateBy({ it.categoryId }, { it.count })
				// A list, not a map: map equality ignores order, which would drop pure reorders below
				categories.map { entity ->
					val cat = entity.toFavouriteCategory()
					val count = countsByCategory[cat.id] ?: 0
					val covers = if (count > 0 && coversLimit > 0) {
						dao.findCovers(
							categoryId = cat.id,
							order = cat.order,
							limit = coversLimit,
						)
					} else {
						emptyList()
					}
					FavouriteCategoryCovers(
						category = cat,
						mangaCount = count,
						covers = covers,
					)
				}
			}
		}.distinctUntilChanged()
	}

	suspend fun getAllFavoritesCovers(order: ListSortOrder, limit: Int): List<Cover> {
		return db.getFavouritesDao().findCovers(order, limit)
	}

	fun observeCategory(id: Long): Flow<FavouriteCategory?> {
		return db.getFavouriteCategoriesDao().observe(id)
			.map { it?.toFavouriteCategory() }
	}

	fun observeCategories(mangaId: Long): Flow<Set<FavouriteCategory>> {
		return db.getFavouritesDao().observeCategories(mangaId).map {
			it.mapTo(LinkedHashSet(it.size)) { x -> x.toFavouriteCategory() }
		}
	}

	suspend fun getCategory(id: Long): FavouriteCategory {
		return db.getFavouriteCategoriesDao().find(id.toInt()).toFavouriteCategory()
	}

	suspend fun isFavorite(mangaId: Long): Boolean {
		return db.getFavouritesDao().findCategoriesCount(mangaId) != 0
	}

	suspend fun getCategoriesIds(mangaId: Long): Set<Long> {
		return db.getFavouritesDao().findCategoriesIds(mangaId).toSet()
	}

	suspend fun findPopularSources(categoryId: Long, limit: Int): List<MangaSource> {
		return db.getFavouritesDao().run {
			if (categoryId == 0L) {
				findPopularSources(limit)
			} else {
				findPopularSources(categoryId, limit)
			}
		}.toMangaSources()
	}

	suspend fun findSources(categoryId: Long): List<MangaSource> {
		return findPopularSources(categoryId, Int.MAX_VALUE)
	}

	suspend fun createCategory(
		title: String,
		sortOrder: ListSortOrder,
		isTrackerEnabled: Boolean,
		isNewChaptersDownloadEnabled: Boolean,
		isVisibleOnShelf: Boolean,
	): FavouriteCategory {
		val entity = FavouriteCategoryEntity(
			title = title,
			createdAt = System.currentTimeMillis(),
			sortKey = db.getFavouriteCategoriesDao().getNextSortKey(),
			categoryId = 0,
			order = sortOrder.name,
			track = isTrackerEnabled,
			downloadNewChapters = isNewChaptersDownloadEnabled,
			deletedAt = 0L,
			isVisibleInLibrary = isVisibleOnShelf,
		)
		val id = db.getFavouriteCategoriesDao().insert(entity)
		val category = entity.toFavouriteCategory(id)
		return category
	}

	suspend fun updateCategory(
		id: Long,
		title: String,
		sortOrder: ListSortOrder,
		isTrackerEnabled: Boolean,
		isNewChaptersDownloadEnabled: Boolean,
		isVisibleOnShelf: Boolean,
	) {
		db.getFavouriteCategoriesDao().update(
			id = id,
			title = title,
			order = sortOrder.name,
			tracker = isTrackerEnabled,
			downloadNewChapters = isNewChaptersDownloadEnabled,
			onShelf = isVisibleOnShelf,
		)
	}

	suspend fun updateCategory(id: Long, isVisibleInLibrary: Boolean) {
		db.getFavouriteCategoriesDao().updateVisibility(id, isVisibleInLibrary)
	}

	suspend fun updateCategoryTracking(id: Long, isTrackingEnabled: Boolean) {
		db.getFavouriteCategoriesDao().updateTracking(id, isTrackingEnabled)
	}

	suspend fun setNewChaptersDownloadCategories(ids: Set<Long>) {
		db.withTransaction {
			val dao = db.getFavouriteCategoriesDao()
			dao.clearNewChaptersDownload()
			for (id in ids) {
				dao.updateNewChaptersDownload(id, true)
			}
		}
	}

	suspend fun enableNewChaptersDownloadForTrackedCategories() {
		db.getFavouriteCategoriesDao().enableNewChaptersDownloadForTracked()
	}

	suspend fun isNewChaptersDownloadEnabled(mangaId: Long): Boolean {
		return db.getFavouritesDao().isNewChaptersDownloadEnabled(mangaId)
	}

	suspend fun removeCategories(ids: Collection<Long>) {
		db.withTransaction {
			for (id in ids) {
				db.getFavouritesDao().deleteAll(id)
				db.getFavouriteCategoriesDao().delete(id)
			}
			db.getChaptersDao().gc()
		}
	}

	suspend fun setCategoryOrder(id: Long, order: ListSortOrder) {
		db.getFavouriteCategoriesDao().updateOrder(id, order.name)
	}

	suspend fun setAllCategoriesOrder(order: ListSortOrder) {
		db.getFavouriteCategoriesDao().updateOrderForAll(order.name)
	}

	/** Stores the categories as [order] sorts them now as the user's own order, so switching to random keeps it. */
	suspend fun saveCategoriesOrder(order: CategoriesOrder) {
		reorderCategories(db.getFavouriteCategoriesDao().findAll(order).map { it.categoryId.toLong() })
	}

	private fun observeCategoriesOrder() = settings.observeAsFlow(AppSettings.KEY_CATEGORIES_ORDER) {
		favouriteCategoriesOrder
	}

	suspend fun reorderCategories(orderedIds: List<Long>) {
		val dao = db.getFavouriteCategoriesDao()
		db.withTransaction {
			for ((i, id) in orderedIds.withIndex()) {
				dao.updateSortKey(id, i)
			}
		}
	}

	suspend fun addToCategory(categoryId: Long, mangas: Collection<Manga>) {
		// Distinct, descending timestamps so a batch keeps its given order under the default "newest" sort
		val now = System.currentTimeMillis()
		db.withTransaction {
			for ((index, manga) in mangas.withIndex()) {
				val tags = manga.tags.toEntities()
				db.getTagsDao().upsert(tags)
				db.getMangaDao().upsert(manga.toEntity(), tags)
				val entity = FavouriteEntity(
					mangaId = manga.id,
					categoryId = categoryId,
					createdAt = now - index,
					sortKey = 0,
					deletedAt = 0L,
					isPinned = false,
				)
				db.getFavouritesDao().insert(entity)
			}
		}
	}

	/**
	 * Moves [mangas] from [fromCategoryId] to [toCategoryId], or adds them when [fromCategoryId] is `0L`
	 * ("All favorites"). Never overwrites existing `manga` rows (e.g., when the Downloaded filter has
	 * temporarily substituted a `LocalMangaSource` wrapper). Undo restores only the exact memberships
	 * and pins changed by this action.
	 */
	suspend fun moveToCategory(
		fromCategoryId: Long,
		toCategoryId: Long,
		mangas: Collection<Manga>,
	): ReversibleHandle? {
		if (mangas.isEmpty() || toCategoryId == 0L || fromCategoryId == toCategoryId) {
			return null
		}
		val now = System.currentTimeMillis()
		val newlyAddedIds = ArrayList<Long>(mangas.size)
		val removedFromSourceIds = ArrayList<Long>(mangas.size)
		db.withTransaction {
			val dao = db.getFavouritesDao()
			val mangaDao = db.getMangaDao()
			val existingInTarget = dao.findMangaIdsInCategories(listOf(toCategoryId)).toHashSet()
			val existingInSource = if (fromCategoryId != 0L) {
				dao.findMangaIdsInCategories(listOf(fromCategoryId)).toHashSet()
			} else {
				emptySet()
			}
			for ((index, manga) in mangas.withIndex()) {
				if (manga.id !in existingInTarget) {
					// Favourited titles already exist in `manga`; only upsert if somehow absent.
					if (mangaDao.find(manga.id) == null) {
						val tags = manga.tags.toEntities()
						db.getTagsDao().upsert(tags)
						mangaDao.upsert(manga.toEntity(), tags)
					}
					dao.insert(
						FavouriteEntity(
							mangaId = manga.id,
							categoryId = toCategoryId,
							createdAt = now - index,
							sortKey = 0,
							deletedAt = 0L,
							isPinned = false,
						),
					)
					newlyAddedIds += manga.id
				}
				if (fromCategoryId != 0L && manga.id in existingInSource) {
					dao.delete(mangaId = manga.id, categoryId = fromCategoryId)
					removedFromSourceIds += manga.id
				}
			}
		}
		if (newlyAddedIds.isEmpty() && removedFromSourceIds.isEmpty()) {
			return null
		}
		// Record only the removed pins (and their positions) so Undo merges them back without wiping newer pin edits.
		val removedPins = if (fromCategoryId != 0L && removedFromSourceIds.isNotEmpty()) {
			val current = settings.getPinnedFavourites(fromCategoryId)
			val removedSet = removedFromSourceIds.toSet()
			val removedWithIndex = current.mapIndexedNotNull { idx, id ->
				if (id in removedSet) idx to id else null
			}
			if (removedWithIndex.isNotEmpty()) {
				settings.setPinnedFavourites(fromCategoryId, current.filterNot { it in removedSet })
				removedWithIndex
			} else {
				emptyList()
			}
		} else {
			emptyList()
		}
		return ReversibleHandle {
			db.withTransaction {
				val dao = db.getFavouritesDao()
				for (id in newlyAddedIds) {
					dao.delete(mangaId = id, categoryId = toCategoryId)
				}
				if (fromCategoryId != 0L) {
					for (id in removedFromSourceIds) {
						dao.recover(categoryId = fromCategoryId, mangaId = id)
					}
				}
			}
			if (removedPins.isNotEmpty()) {
				val current = settings.getPinnedFavourites(fromCategoryId).toMutableList()
				for ((originalIndex, id) in removedPins) {
					if (id !in current) {
						current.add(originalIndex.coerceIn(0, current.size), id)
					}
				}
				settings.setPinnedFavourites(fromCategoryId, current)
			}
		}
	}

	suspend fun removeFromFavourites(ids: Collection<Long>): ReversibleHandle {
		db.withTransaction {
			for (id in ids) {
				db.getFavouritesDao().delete(mangaId = id)
			}
			db.getChaptersDao().gc()
		}
		return ReversibleHandle { recoverToFavourites(ids) }
	}

	suspend fun removeFromCategory(categoryId: Long, ids: Collection<Long>): ReversibleHandle {
		db.withTransaction {
			for (id in ids) {
				db.getFavouritesDao().delete(categoryId = categoryId, mangaId = id)
			}
			db.getChaptersDao().gc()
		}
		return ReversibleHandle { recoverToCategory(categoryId, ids) }
	}

	private fun observeOrder(categoryId: Long): Flow<ListSortOrder> {
		return db.getFavouriteCategoriesDao().observe(categoryId)
			.filterNotNull()
			.map { x -> ListSortOrder(x.order, ListSortOrder.NEWEST) }
			.distinctUntilChanged()
	}

	suspend fun getCategories(): List<FavouriteCategory> {
		return db.getFavouriteCategoriesDao().findAll(settings.favouriteCategoriesOrder).map {
			it.toFavouriteCategory()
		}
	}

	private suspend fun recoverToFavourites(ids: Collection<Long>) {
		db.withTransaction {
			for (id in ids) {
				db.getFavouritesDao().recover(mangaId = id)
			}
		}
	}

	private suspend fun recoverToCategory(categoryId: Long, ids: Collection<Long>) {
		db.withTransaction {
			for (id in ids) {
				db.getFavouritesDao().recover(mangaId = id, categoryId = categoryId)
			}
		}
	}

	data class FavouriteCategoryCovers(
		val category: FavouriteCategory,
		val mangaCount: Int,
		val covers: List<Cover>,
	)
}

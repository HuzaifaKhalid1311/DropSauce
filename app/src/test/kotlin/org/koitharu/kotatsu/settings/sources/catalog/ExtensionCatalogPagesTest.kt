package org.koitharu.kotatsu.settings.sources.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.list.ui.model.ButtonFooter
import org.koitharu.kotatsu.list.ui.model.ListHeader

class ExtensionCatalogPagesTest {

	@Test
	fun `available stays first and stores retain their configured order`() {
		val stores = listOf(
			store("second", "Second"),
			store("first", "First"),
		)

		assertEquals(
			listOf(
				ExtensionCatalogPage.Available,
				ExtensionCatalogPage.Store("second", "Second"),
				ExtensionCatalogPage.Store("first", "First"),
			),
			buildExtensionCatalogPages(stores),
		)
	}

	@Test
	fun `installed page always exists without stores or extensions`() {
		assertEquals(
			listOf(ExtensionCatalogPage.Available),
			buildExtensionCatalogPages(emptyList()),
		)
	}

	@Test
	fun `duplicate store ids only create one pager key`() {
		val first = store("first", "First")
		val repeated = first.copy(indexUrl = "https://example.com/moved/index.min.json")
		assertEquals(buildExtensionCatalogPages(listOf(first)), buildExtensionCatalogPages(listOf(first, repeated)))
	}

	@Test
	fun `selected tab follows the store after a move and falls back to installed after removal`() {
		val stores = listOf(store("first", "First"), store("second", "Second"))
		assertEquals(2, buildExtensionCatalogPages(stores).catalogPageIndex("second"))
		assertEquals(1, buildExtensionCatalogPages(stores.reversed()).catalogPageIndex("second"))
		assertEquals(0, buildExtensionCatalogPages(stores.take(1)).catalogPageIndex("second"))
	}

	@Test
	fun `available page shows updates before every installed extension`() {
		val update = SourceCatalogItem.Extension(
			packageName = "example.extension",
			title = "Example",
			subtitle = "English",
			action = SourceCatalogItem.Extension.Action.UPDATE,
		)
		val installed = update.copy(action = SourceCatalogItem.Extension.Action.UNINSTALL)

		assertEquals(
			listOf(
				ListHeader(R.string.updates_available),
				update,
				ButtonFooter(R.string.update_all),
				ListHeader(R.string.installed),
				installed,
			),
			buildAvailablePageItems(listOf(update), listOf(installed), isPrivateMode = false),
		)
	}

	@Test
	fun `scroll keys keep the top and installed rows stable when updates arrive and duplicates are present`() {
		val installed = SourceCatalogItem.Extension(
			packageName = "example.extension",
			title = "Example",
			subtitle = "English",
			action = SourceCatalogItem.Extension.Action.UNINSTALL,
		)
		val update = installed.copy(action = SourceCatalogItem.Extension.Action.UPDATE)
		val before = catalogRowKeys(buildAvailablePageItems(emptyList(), listOf(installed), false))
		val after = catalogRowKeys(buildAvailablePageItems(listOf(update), listOf(installed, installed), false))

		assertEquals(before.first(), after.first())
		assertEquals(before.last(), after[4])
		assertEquals(after.size, after.toSet().size)
	}

	@Test
	fun `no store warning appears before installed extensions`() {
		val installed = SourceCatalogItem.Extension(
			packageName = "example.extension",
			title = "Example",
			subtitle = "English",
			action = SourceCatalogItem.Extension.Action.UNINSTALL,
		)

		assertEquals(
			listOf(
				SourceCatalogItem.Hint(
					R.drawable.ic_empty_feed,
					R.string.no_extension_store_found,
					R.string.no_extension_store_found_summary,
				),
				ListHeader(R.string.installed),
				installed,
			),
			buildAvailablePageItems(
				updates = emptyList(),
				installed = listOf(installed),
				isPrivateMode = false,
				hasStores = false,
			),
		)
	}

	@Test
	fun `divider appears only before the first store tab`() {
		assertEquals(-1, buildExtensionCatalogPages(emptyList()).storeTabDividerIndex())
		val pages = buildExtensionCatalogPages(listOf(store("first", "First"), store("second", "Second")))
		assertEquals(1, pages.storeTabDividerIndex())
	}

	@Test
	fun `store tabs exclude extensions already installed from that store`() {
		assertFalse(isStoreInstallCandidate(isInstalled = true, ownerStoreId = "current", currentStoreId = "current"))
		assertTrue(isStoreInstallCandidate(isInstalled = true, ownerStoreId = "other", currentStoreId = "current"))
		assertTrue(isStoreInstallCandidate(isInstalled = false, ownerStoreId = null, currentStoreId = "current"))
	}

	@Test
	fun `updates remain visible while a store refresh is checking`() {
		assertTrue(canUseStoreCatalogForUpdates(StoreHealth.AVAILABLE))
		assertTrue(canUseStoreCatalogForUpdates(StoreHealth.CHECKING))
		assertFalse(canUseStoreCatalogForUpdates(StoreHealth.UNAVAILABLE))
	}

	@Test
	fun `search ignores spacing and punctuation on both sides`() {
		assertTrue(matchesExtensionQuery("manga fire", "MangaFire"))
		assertTrue(matchesExtensionQuery("mangafire", "Manga Fire"))
		assertTrue(matchesExtensionQuery("mangafire", null, "eu.kanade.extension.manga-fire"))
		assertTrue(matchesExtensionQuery("  ", "Anything"))
		assertFalse(matchesExtensionQuery("mangadex", "MangaFire"))
	}

	@Test
	fun `novel extensions are recognised by flag, package prefix or js plugin`() {
		val manga = repoEntry(pkg = "eu.kanade.tachiyomi.extension.en.example", apk = "example.apk")
		val novelFlag = repoEntry(pkg = "com.example.novels", apk = "novels.apk", isNovel = true)
		val novelPrefix = repoEntry(
			pkg = "eu.kanade.tachiyomi.novelextension.en.allnovelfull",
			apk = "tsundoku-en.allnovelfull-v1.4.11.apk",
		)
		val plugin = repoEntry(pkg = "somePlugin", apk = "https://example.com/somePlugin.js")

		assertFalse(manga.isNovelExtension)
		assertTrue(novelFlag.isNovelExtension)
		assertTrue(novelPrefix.isNovelExtension)
		assertTrue(plugin.isNovelExtension)
		// Only real plugin code installs as a plugin; a novel APK installs like any other extension.
		assertFalse(novelPrefix.isLnPlugin)

		assertEquals(ExtensionStoreKind.MANGA, listOf(manga).extensionStoreKind())
		assertEquals(ExtensionStoreKind.NOVEL, listOf(novelPrefix, novelFlag, plugin).extensionStoreKind())
		assertEquals(ExtensionStoreKind.MIXED, listOf(manga, novelPrefix).extensionStoreKind())
	}

	@Test
	fun `recommendations only come from the current store catalog`() {
		val references = collectRecommendedExtensionRefs(
			externalSourceNames = listOf("MIHON_42:Known", "MIHON_99:Other"),
			installedSourceIds = emptySet(),
			installedPackages = emptySet(),
			repoSourceIndex = mapOf(42L to ("known.extension" to "Known")),
		)

		assertEquals(listOf(RecommendedExtensionRef("known.extension", "Known")), references)
	}

	private fun repoEntry(pkg: String, apk: String, isNovel: Boolean = false) = ExternalExtensionRepoEntry(
		name = pkg.substringAfterLast('.'),
		packageName = pkg,
		apkName = apk,
		versionCode = 1L,
		versionName = "1.4.1",
		isNovel = isNovel,
	)

	private fun store(id: String, name: String) = ExtensionStoreRecord(
		id = id,
		indexUrl = "https://example.com/$id/index.min.json",
		name = name,
	)
}

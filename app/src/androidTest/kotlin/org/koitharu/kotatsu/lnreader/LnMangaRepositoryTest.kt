package org.koitharu.kotatsu.lnreader

import android.app.Application
import android.content.SharedPreferences
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koitharu.kotatsu.core.cache.MemoryContentCache
import org.koitharu.kotatsu.core.network.proxy.ProxyProvider
import org.koitharu.kotatsu.core.network.webview.WebViewExecutor
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.lnreader.js.JsHost
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaListFilter
import org.koitharu.kotatsu.parsers.model.SortOrder
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread

/** Runs the repository against a made-up plugin in a real WebView. */
@RunWith(AndroidJUnit4::class)
class LnMangaRepositoryTest {

	private val context = ApplicationProvider.getApplicationContext<Application>()
	private val host = JsHost(context, { OkHttpClient() }, WebViewExecutor(context), ProxyProvider(AppSettings(context)))
	private val manager = LnPluginManager(context) { host }
	private val settings = prefs("db")
	private val state = prefs("state")

	private fun prefs(name: String) = context.getSharedPreferences("ln_${PLUGIN_ID}_$name", 0)

	private fun repository() = LnMangaRepository(
		checkNotNull(manager.getById(PLUGIN_ID)),
		MemoryContentCache(context),
		host,
		manager,
		context,
	)

	@Before
	fun install() = runBlocking<Unit> {
		uninstall()
		manager.install(PLUGIN_ID, PLUGIN)
	}

	@After
	fun uninstall() = runBlocking {
		manager.uninstall(PLUGIN_ID)
		listOf("db", "state", "web").forEach { name -> prefs(name).edit(commit = true) { clear() } }
		listOf("chapter_texts", "chapter_lists").forEach { File(context.cacheDir, it).deleteRecursively() }
	}

	@Test
	fun everyFilterReachesThePlugin() = runBlocking {
		// The title is what the plugin got: a plain filter after the ones the app didn't know, too
		val novel = repository().getList(0, SortOrder.POPULARITY, MangaListFilter.EMPTY).single()
		assertEquals("""tags=["a","b"] genre=["x"] odd=7 sort=new""", novel.title)
	}

	@Test
	fun chapterDetailsAreKept() = runBlocking {
		setChapters(1..3)
		val chapter = load().chapters!!.first()
		assertTrue(chapter.uploadDate > 0)
		assertEquals("One, Two", chapter.scanlator)
	}

	@Test
	fun refreshAsksOnlyForPagesThatCanHaveNewChapters() = runBlocking {
		setChapters(1..45) // 5 pages of 10, oldest first
		assertEquals((1..45).toList(), load().numbers())
		assertEquals("2,3,4,5", takeRequests())

		assertEquals((1..45).toList(), load().numbers())
		assertEquals("5", takeRequests())

		setChapters(1..62)
		assertEquals((1..62).toList(), load().numbers())
		assertEquals("5,6,7", takeRequests())
	}

	@Test
	fun refreshFindsChaptersAddedOnTop() = runBlocking {
		setChapters(45 downTo 1)
		load()
		takeRequests()

		setChapters(70 downTo 1) // more than two pages of new ones
		assertEquals((70 downTo 1).toList(), load().numbers())
		assertEquals("2,3,5,6,7", takeRequests())
	}

	@Test
	fun refusedPageLeavesNoHole() = runBlocking {
		setChapters(1..45)
		state.put("refused", 3)
		assertEquals((1..20).toList(), load().numbers())
		assertEquals("2,3,3", takeRequests())

		state.put("refused", 0)
		assertEquals((1..45).toList(), load().numbers())
		takeRequests()

		// Known chapters stay when a later refresh is refused
		setChapters(1..62)
		state.put("refused", 6)
		assertEquals((1..50).toList(), load().numbers())
		state.put("refused", 0)
		assertEquals((1..62).toList(), load().numbers())
	}

	@Test
	fun chapterTextIsFetchedOnce() = runBlocking {
		setChapters(1..1)
		val chapter = load().chapters!!.single()
		val text = repository().getChapterHtml(chapter)
		assertEquals(text, repository().getChapterHtml(chapter))
		assertEquals("1", state.read("texts"))
	}

	@Test
	fun linksBecomePaths() = runBlocking {
		val repository = repository()
		assertEquals(listOf("abc"), repository.findNovelPaths("https://www.example.com/novel/abc?ref=1"))
		assertEquals(listOf("abc/chapter-1", "abc"), repository.findNovelPaths("http://example.com/novel/abc/chapter-1#top"))
		assertEquals(emptyList<String>(), repository.findNovelPaths("https://example.com/forum/abc"))
		assertEquals("https://example.com/novel/abc", load().publicUrl)
		// Same novel as the one found by browsing, however the link wrote it
		assertEquals(load().id, repository.findNovel("abc/")?.id)
	}

	@Test
	fun siteLoginReachesThePluginButNotItsSettings() = runBlocking {
		prefs("web").edit(commit = true) { putString("local", """{"auth":"token"}""") }
		assertEquals("token", host.call(PLUGIN_ID, "login", emptyList()))
		assertEquals("token", state.read("user"))
		assertFalse(settings.contains("user"))
	}

	@Test
	fun changedSettingIsUsedAfterInvalidating() = runBlocking {
		assertEquals("off", host.call(PLUGIN_ID, "mode", emptyList()))
		settings.put("mode", "on")
		repository().invalidateCache()
		manager.ensureLoaded(PLUGIN_ID)
		assertEquals("on", host.call(PLUGIN_ID, "mode", emptyList()))
	}

	@Test
	fun pluginsCannotReachTheBridge() = runBlocking {
		assertEquals("undefined", host.call(PLUGIN_ID, "bridge", emptyList()))
	}

	@Test
	fun hiddenBrowserWaitsForTheScripts() = runBlocking {
		ServerSocket(0, 8, InetAddress.getByName("127.0.0.1")).use { server ->
			thread(isDaemon = true) {
				while (!server.isClosed) runCatching {
					server.accept().use { socket ->
						socket.getInputStream().bufferedReader().readLine()
						val body = "<title>Page</title><p id=text></p>" +
							"<script>setTimeout(function(){document.getElementById('text').textContent='unlocked'},700)</script>"
						socket.getOutputStream().write(
							"HTTP/1.1 200 OK\r\nContent-Type: text/html\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body"
								.toByteArray(),
						)
					}
				}
			}
			val site = "http://127.0.0.1:${server.localPort}"
			manager.install(PLUGIN_ID, PLUGIN.replace("https://example.com", site))
			assertEquals("true Page unlocked", host.call(PLUGIN_ID, "render", listOf("$site/chapter")))
			val error = runCatching { host.call(PLUGIN_ID, "render", listOf("https://example.org/")) }.exceptionOrNull()
			assertTrue(error.toString(), error.toString().contains("is not on"))
		}
	}

	private suspend fun load(): Manga {
		val repository = repository()
		return repository.getDetails(repository.getList(0, SortOrder.POPULARITY, MangaListFilter.EMPTY).single())
	}

	private fun Manga.numbers() = chapters!!.map { it.number.toInt() }

	private fun setChapters(numbers: IntProgression) = state.put("chapters", numbers.joinToString(","))

	private fun takeRequests(): String? = state.read("requests").also { state.edit(commit = true) { remove("requests") } }

	// The way plugins store values, see mkStorage in lnreader-host.js
	private fun SharedPreferences.put(key: String, value: Any) =
		edit(commit = true) { putString(key, JSONObject().put("value", value).toString()) }

	private fun SharedPreferences.read(key: String): String? =
		getString(key, null)?.let { JSONObject(it).get("value").toString() }

	private companion object {

		const val PLUGIN_ID = "repository-test"

		// Its "site" is what the test puts into the plugin's own storage
		val PLUGIN = """
			var libs = require('@libs/storage'), db = libs.storage, T = require('@libs/filterInputs').FilterTypes;
			var numbers = function () { return (db.get('chapters') || '1').split(','); };
			var page = function (n) {
				return numbers().slice((n - 1) * 10, n * 10).map(function (c) {
					return { name: 'Chapter ' + c, path: 'abc/' + c, chapterNumber: Number(c), releaseTime: '3 days ago', scanlator: ['One', 'Two'] };
				});
			};
			var mode = db.get('mode') || 'off';
			exports.default = {
				id: 'repository-test', name: 'Test', site: 'https://example.com', version: '1', webStorageUtilized: true,
				pluginSettings: { mode: { value: 'off', label: 'Mode' } },
				filters: {
					tags: { type: T.MultiText, label: 'Tags', value: ['a', 'b'] },
					genre: { type: 'CheckboxGroup', label: 'Genre', value: ['x'], options: [{ label: 'X', value: 'x' }, { label: 'Y', value: 'y' }] },
					odd: { type: 'FromTheFuture', label: 'Odd', value: 7 },
					sort: { type: T.Picker, label: 'Sort', value: 'new', options: [{ label: 'Old', value: 'old' }, { label: 'New', value: 'new' }] },
				},
				popularNovels: async function (n, o) {
					var f = o.filters;
					return [{ path: 'abc', name: 'tags=' + JSON.stringify(f.tags.value) + ' genre=' + JSON.stringify(f.genre.value) + ' odd=' + f.odd.value + ' sort=' + f.sort.value }];
				},
				parseNovel: async function (p) {
					return { path: p.replace(/\/$/, ''), name: 'Novel', chapters: page(1), totalPages: Math.ceil(numbers().length / 10) };
				},
				parsePage: async function (p, n) {
					db.set('requests', (db.get('requests') ? db.get('requests') + ',' : '') + n);
					return { chapters: Number(n) === db.get('refused') ? [] : page(Number(n)) };
				},
				parseChapter: async function () { db.set('texts', (db.get('texts') || 0) + 1); return new Array(1000).join('word '); },
				resolveUrl: function (p, isNovel) { return 'https://example.com/' + (isNovel ? 'novel/' : 'read/') + p + '?ui=42'; },
				render: async function (url) {
					var r = await require('@libs/fetch').fetchViaWebview(url, { waitForSelector: '#text' });
					return r.ok + ' ' + r.title + ' ' + /<p id="text">(.*?)</.exec(r.html)[1];
				},
				login: async function () { var auth = libs.localStorage.get().auth; db.set('user', auth); return auth; },
				mode: async function () { return mode; },
				bridge: async function () { return typeof Native; },
			};
		""".trimIndent()
	}
}

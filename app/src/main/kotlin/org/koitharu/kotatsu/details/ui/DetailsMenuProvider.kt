package org.koitharu.kotatsu.details.ui

import android.app.Activity
import android.net.Uri
import android.view.View
import androidx.activity.result.ActivityResult
import androidx.activity.result.ActivityResultCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.model.LocalMangaSource
import org.koitharu.kotatsu.core.nav.AppRouter
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.core.os.AppShortcutManager
import org.koitharu.kotatsu.core.ui.dialog.showConfirmDialog
import org.koitharu.kotatsu.core.ui.menu.MenuAction
import org.koitharu.kotatsu.core.util.ext.isHttpUrl
import org.koitharu.kotatsu.core.util.ext.toFileNameSafe
import org.koitharu.kotatsu.local.data.input.PdfPages
import org.koitharu.kotatsu.local.data.isEpub
import org.koitharu.kotatsu.parsers.model.Manga

class DetailsMenuProvider(
	private val activity: FragmentActivity,
	private val viewModel: DetailsViewModel,
	private val snackbarHost: View,
	private val appShortcutManager: AppShortcutManager,
) : ActivityResultCallback<ActivityResult> {

	private val activityForResultLauncher = activity.registerForActivityResult(
		ActivityResultContracts.StartActivityForResult(),
		this,
	)

	/** Registered eagerly alongside [activityForResultLauncher] — both must exist before STARTED. */
	private val exportEpubLauncher = activity.registerForActivityResult(
		ActivityResultContracts.CreateDocument(MIME_EPUB),
	) { uri -> if (uri != null) exportEpubTo(uri) }

	private val router: AppRouter
		get() = activity.router

	/** The buttons and the 3-dot menu of the top bar, for what is known about the title right now. */
	fun actions(): List<MenuAction> = buildList {
		val manga = viewModel.getMangaOrNull()
		val isLocal = manga?.source == LocalMangaSource

		fun add(
			@StringRes title: Int,
			@DrawableRes icon: Int,
			inBar: MenuAction.InBar = MenuAction.InBar.NEVER,
			onClick: (Manga) -> Unit,
		) = add(
			MenuAction(activity.getString(title), icon, inBar) {
				viewModel.getMangaOrNull()?.let(onClick)
			},
		)

		if (manga != null && !isLocal) {
			add(R.string.download, R.drawable.ic_download, MenuAction.InBar.IF_ROOM) {
				router.showDownloadDialog(it, snackbarHost)
			}
		}
		if (isLocal) {
			add(R.string.delete, R.drawable.ic_delete) { confirmDelete(it) }
		}
		add(R.string.edit, R.drawable.ic_edit) {
			// Pass the pristine source manga so the editor always shows the true original
			// title/cover, independent of any previously saved override.
			val original = viewModel.getSourceMangaOrNull() ?: it
			activityForResultLauncher.launch(AppRouter.overrideEditIntent(activity, original))
		}
		if (manga != null && AppRouter.isShareSupported(manga)) {
			add(R.string.share, R.drawable.ic_share, MenuAction.InBar.IF_ROOM) { router.showShareDialog(it) }
		}
		if (viewModel.isScrobblingAvailable) {
			add(R.string.tracking, R.drawable.ic_sync) { router.showScrobblingSelectorSheet(it, null) }
		}
		if (viewModel.isStatsAvailable.value) {
			add(R.string.statistics, R.drawable.ic_timelapse) { router.showStatisticSheet(it) }
		}
		add(R.string.find_similar, R.drawable.ic_heart_outline) { router.openSearch(it.title) }
		if (!isLocal) {
			add(R.string.alternatives, R.drawable.ic_list_group) { router.openAlternatives(it) }
		}
		if (viewModel.remoteManga.value != null) {
			add(R.string.online_variant, R.drawable.ic_web) { viewModel.remoteManga.value?.let(router::openDetails) }
		}
		if (manga?.publicUrl?.isHttpUrl() == true) {
			add(R.string.open_in_browser, R.drawable.ic_open_external) {
				router.openBrowser(url = it.publicUrl, source = it.source, title = it.title)
			}
		}
		if (ShortcutManagerCompat.isRequestPinShortcutSupported(activity)) {
			add(R.string.create_shortcut, R.drawable.ic_shortcut) { requestShortcut(it) }
		}
		// Novels and local books only — there is nothing to put in an epub for an image manga.
		if (manga?.isEpub == true) {
			add(R.string.export_epub, R.drawable.ic_export_notes) {
				if (viewModel.getLocalEpubFile() == null) {
					Snackbar.make(snackbarHost, R.string.export_epub_nothing, Snackbar.LENGTH_LONG).show()
				} else {
					exportEpubLauncher.launch("${it.title.toFileNameSafe()}.epub")
				}
			}
		}
		if (PdfPages.isTextSupported && viewModel.getLocalPdfManga() != null) {
			add(R.string.convert_to_epub, R.drawable.ic_convert_to_text) { viewModel.convertPdfToEpub() }
		}
	}

	private fun confirmDelete(manga: Manga) = showConfirmDialog(
		context = activity,
		icon = R.drawable.ic_delete,
		title = activity.getString(R.string.delete_manga),
		message = activity.getString(R.string.text_delete_local_manga, manga.title),
		confirmLabel = activity.getString(R.string.delete),
		destructive = true,
	) { viewModel.deleteLocal() }

	private fun requestShortcut(manga: Manga) {
		activity.lifecycleScope.launch {
			if (!appShortcutManager.requestPinShortcut(manga)) {
				Snackbar.make(snackbarHost, R.string.operation_not_supported, Snackbar.LENGTH_SHORT).show()
			}
		}
	}

	/**
	 * A downloaded novel is already a valid EPUB (written by `LocalNovelEpubOutput`), so exporting is a
	 * stream copy into whatever the user picked — no rebuild, and nothing is re-fetched.
	 */
	private fun exportEpubTo(destination: Uri) {
		val source = viewModel.getLocalEpubFile() ?: return
		activity.lifecycleScope.launch {
			val result = runCatching {
				withContext(Dispatchers.IO) {
					checkNotNull(activity.contentResolver.openOutputStream(destination)) {
						"Cannot open $destination for writing"
					}.use { output -> source.inputStream().use { it.copyTo(output) } }
				}
			}
			val message = if (result.isSuccess) R.string.export_epub_done else R.string.export_epub_failed
			Snackbar.make(snackbarHost, message, Snackbar.LENGTH_SHORT).show()
		}
	}

	override fun onActivityResult(result: ActivityResult) {
		if (result.resultCode == Activity.RESULT_OK) {
			viewModel.reload()
		}
	}

	private companion object {
		const val MIME_EPUB = "application/epub+zip"
	}
}

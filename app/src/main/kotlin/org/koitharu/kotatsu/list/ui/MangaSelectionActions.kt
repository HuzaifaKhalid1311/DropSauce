package org.koitharu.kotatsu.list.ui

import androidx.fragment.app.Fragment
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.alternatives.ui.AutoFixService
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.core.ui.compose.ComposePageFragment
import org.koitharu.kotatsu.core.ui.dialog.showConfirmDialog
import org.koitharu.kotatsu.core.ui.list.SelectionController
import org.koitharu.kotatsu.core.ui.menu.MenuAction
import org.koitharu.kotatsu.core.util.ShareHelper
import org.koitharu.kotatsu.list.ui.config.ListConfigSection
import org.koitharu.kotatsu.parsers.model.Manga

// The entries that several title lists share. What is selected is read when one of them is picked.

internal fun Fragment.listOptionsAction(section: ListConfigSection) =
	MenuAction(getString(R.string.list_options), R.drawable.ic_list_detailed, order = 40) {
		router.showListConfigSheet(section)
	}

internal fun ComposePageFragment.shareAction(manga: () -> Set<Manga>) =
	selectionAction(R.string.share, R.drawable.ic_share) { ShareHelper(requireContext()).shareMangaLinks(manga()) }

internal fun ComposePageFragment.favouriteAction(manga: () -> Set<Manga>) =
	selectionAction(R.string.add_to_favourites, R.drawable.ic_heart_outline) { router.showFavoriteDialog(manga()) }

internal fun ComposePageFragment.saveAction(manga: () -> Set<Manga>) =
	selectionAction(R.string.save, R.drawable.ic_save) { router.showDownloadDialog(manga(), pageHost) }

/** Only for a single title. */
internal fun ComposePageFragment.editAction(controller: SelectionController, manga: () -> Set<Manga>): MenuAction? =
	MenuAction(getString(R.string.edit), R.drawable.ic_edit) {
		manga().singleOrNull()?.let {
			router.openMangaOverrideConfig(it)
			controller.clear()
		}
	}.takeIf { controller.count == 1 }

internal fun ComposePageFragment.fixAction(controller: SelectionController) =
	MenuAction(getString(R.string.fix), R.drawable.ic_auto_fix) {
		val ctx = requireContext()
		val ids = controller.snapshot()
		showConfirmDialog(
			context = ctx,
			icon = R.drawable.ic_auto_fix,
			title = ctx.getString(R.string.fix),
			message = ctx.getString(R.string.manga_fix_prompt),
			confirmLabel = ctx.getString(R.string.fix),
		) {
			AutoFixService.start(ctx, ids)
			controller.clear()
		}
	}

internal fun ComposePageFragment.markAsAction(
	controller: SelectionController,
	manga: () -> Set<Manga>,
	onMarkAsRead: (Set<Manga>, Boolean) -> Unit,
): MenuAction {
	fun confirm(isRead: Boolean) {
		val ctx = requireContext()
		val selected = manga()
		showConfirmDialog(
			context = ctx,
			icon = if (isRead) R.drawable.ic_eye_check else R.drawable.ic_mark_unread,
			title = ctx.getString(if (isRead) R.string.mark_as_read else R.string.mark_as_unread),
			message = ctx.getString(if (isRead) R.string.mark_as_completed_prompt else R.string.mark_as_unread_prompt),
		) {
			onMarkAsRead(selected, isRead)
			controller.clear()
		}
	}
	return MenuAction(
		title = getString(R.string.mark_as),
		icon = R.drawable.ic_mark_as,
		children = {
			listOf(
				MenuAction(getString(R.string.read), R.drawable.ic_eye_check) { confirm(isRead = true) },
				MenuAction(getString(R.string.unread), R.drawable.ic_mark_unread) { confirm(isRead = false) },
			)
		},
	)
}

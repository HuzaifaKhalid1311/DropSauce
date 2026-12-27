package org.koitharu.kotatsu.list.ui

import android.view.MenuItem
import androidx.appcompat.view.ActionMode
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.alternatives.ui.AutoFixService
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.core.ui.compose.ComposePageFragment
import org.koitharu.kotatsu.core.ui.dialog.showConfirmDialog
import org.koitharu.kotatsu.core.util.ShareHelper
import org.koitharu.kotatsu.parsers.model.Manga

/** The selection actions History and Favourites share. Returns false for one of the page's own. */
fun ComposePageFragment.onMangaActionClicked(
	mode: ActionMode?,
	item: MenuItem,
	ids: Set<Long>,
	manga: Set<Manga>,
	onMarkAsRead: (Set<Manga>, Boolean) -> Unit,
): Boolean {
	when (item.itemId) {
		R.id.action_share -> ShareHelper(requireContext()).shareMangaLinks(manga)
		R.id.action_favourite -> router.showFavoriteDialog(manga)
		R.id.action_save -> router.showDownloadDialog(manga, viewBinding?.host)
		R.id.action_edit_override -> router.openMangaOverrideConfig(manga.singleOrNull() ?: return false)

		R.id.action_fix -> {
			val ctx = context ?: return false
			showConfirmDialog(
				context = ctx,
				icon = R.drawable.ic_auto_fix,
				title = item.title?.toString().orEmpty(),
				message = ctx.getString(R.string.manga_fix_prompt),
				confirmLabel = ctx.getString(R.string.fix),
			) {
				AutoFixService.start(ctx, ids)
				mode?.finish()
			}
			return true
		}

		R.id.action_mark_read, R.id.action_mark_unread -> {
			val isRead = item.itemId == R.id.action_mark_read
			val ctx = context ?: return false
			showConfirmDialog(
				context = ctx,
				icon = if (isRead) R.drawable.ic_eye_check else R.drawable.ic_mark_unread,
				title = ctx.getString(if (isRead) R.string.mark_as_read else R.string.mark_as_unread),
				message = ctx.getString(if (isRead) R.string.mark_as_completed_prompt else R.string.mark_as_unread_prompt),
			) {
				onMarkAsRead(manga, isRead)
				mode?.finish()
			}
			return true
		}

		else -> return false
	}
	mode?.finish()
	return true
}

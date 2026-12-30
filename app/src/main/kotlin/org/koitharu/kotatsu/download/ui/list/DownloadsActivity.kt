package org.koitharu.kotatsu.download.ui.list

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.viewModels
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.core.app.NotificationManagerCompat
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.ImageLoader
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.merge
import okhttp3.Headers
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.browser.cloudflare.CloudFlareActivity
import org.koitharu.kotatsu.core.exceptions.CloudFlareProtectedException
import org.koitharu.kotatsu.core.model.MangaSource
import org.koitharu.kotatsu.core.nav.AppRouter
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.core.network.CommonHeaders
import org.koitharu.kotatsu.core.ui.compose.CollapsingComposeActivity
import org.koitharu.kotatsu.core.ui.dialog.showConfirmDialog
import org.koitharu.kotatsu.core.ui.list.SelectionController
import org.koitharu.kotatsu.core.ui.menu.MenuAction
import org.koitharu.kotatsu.core.ui.util.ReversibleActionObserver
import org.koitharu.kotatsu.core.util.ext.HapticEffect
import org.koitharu.kotatsu.core.util.ext.hapticFeedback
import org.koitharu.kotatsu.core.util.ext.observe
import org.koitharu.kotatsu.core.util.ext.observeEvent
import org.koitharu.kotatsu.download.ui.worker.DownloadWorker
import java.util.UUID
import javax.inject.Inject
import androidx.appcompat.R as appcompatR

@AndroidEntryPoint
class DownloadsActivity : CollapsingComposeActivity(),
	DownloadActions,
	SelectionController.Callback {

	@Inject
	lateinit var scheduler: DownloadWorker.Scheduler

	@Inject
	lateinit var imageLoader: ImageLoader

	private val viewModel by viewModels<DownloadsViewModel>()
	private lateinit var selectionController: SelectionController
	private val selectedIds = mutableStateOf(emptySet<Long>())
	private val currentTab = mutableIntStateOf(0)
	private val cloudflareLauncher = registerForActivityResult(CloudFlareActivity.Contract()) { resolved ->
		viewModel.onCaptchaResolved(resolved)
	}

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		if (savedInstanceState != null) {
			currentTab.intValue = savedInstanceState.getInt(KEY_CURRENT_TAB, 0)
		}

		selectionController = SelectionController(selectionBar, registryOwner = this, callback = this)

		setPageContent { bottomInset ->
			val uiState by viewModel.uiState.collectAsStateWithLifecycle()
			DownloadsScreen(
				uiState = uiState,
				selectedIds = selectedIds.value,
				imageLoader = imageLoader,
				bottomInset = bottomInset,
				actions = this,
				onTabChanged = { currentTab.intValue = it },
				onScrollToTop = { bar.setExpanded(isExpanded = true, isAnimated = true) },
			)
		}

		bar.addActions(this, provider = ::menuActions)
		viewModel.uiState.observe(this) { state ->
			if (selectionController.count > 0 && !state.isLoading) {
				selectionController.retainAll(viewModel.allIds(isHistoryTab = currentTab.intValue == 1))
				selectionController.invalidate()
			}
		}
		viewModel.onActionDone.observeEvent(this, ReversibleActionObserver(composeView))
		viewModel.run {
			merge(hasActiveWorks, hasPausedWorks, hasFailedWorks, hasCancellableWorks)
		}.observe(this) { bar.invalidate() }
		if (savedInstanceState == null) {
			handleSolveCaptchaIntent(intent)
		}
	}

	override fun onSaveInstanceState(outState: Bundle) {
		super.onSaveInstanceState(outState)
		outState.putInt(KEY_CURRENT_TAB, currentTab.intValue)
	}

	override fun onNewIntent(intent: Intent) {
		super.onNewIntent(intent)
		setIntent(intent)
		handleSolveCaptchaIntent(intent)
	}

	override fun onItemClick(item: DownloadItemModel) {
		if (toggleIfSelecting(item.id.mostSignificantBits)) return
		router.openDetails(item.manga ?: return)
	}

	override fun onItemLongClick(item: DownloadItemModel) {
		selectionController.startSelection(item.id.mostSignificantBits)
		composeView.hapticFeedback(HapticEffect.LONG_PRESS)
	}

	override fun onExpandClick(item: DownloadItemModel) {
		if (!toggleIfSelecting(item.id.mostSignificantBits)) {
			viewModel.expandCollapse(item)
		}
	}

	private fun toggleIfSelecting(id: Long): Boolean {
		if (!selectionController.onItemClick(id)) return false
		val isChecked = id in selectionController.peekCheckedIds()
		composeView.hapticFeedback(if (isChecked) HapticEffect.LIGHT_CLICK else HapticEffect.DESELECT)
		return true
	}

	override fun onCancelClick(item: DownloadItemModel) {
		viewModel.cancel(item.id)
	}

	override fun onPauseClick(item: DownloadItemModel) {
		viewModel.pause(item.id)
	}

	override fun onResumeClick(item: DownloadItemModel) {
		viewModel.resume(item.id)
	}

	override fun onRetryClick(item: DownloadItemModel) {
		viewModel.retry(item.id)
	}

	override fun onSolveCaptchaClick(item: DownloadItemModel) {
		val url = item.captchaUrl ?: return
		val source = item.manga?.source ?: return
		launchCaptchaSolver(item.id, url, source, item.captchaUserAgent)
	}

	private fun handleSolveCaptchaIntent(intent: Intent?) {
		if (intent?.action != ACTION_SOLVE_CAPTCHA) return
		val workIdStr = intent.getStringExtra(EXTRA_WORK_ID) ?: return
		val workId = runCatching { UUID.fromString(workIdStr) }.getOrNull() ?: return
		val url = intent.getStringExtra(EXTRA_CAPTCHA_URL)?.takeIf { it.isNotBlank() } ?: return
		val sourceName = intent.getStringExtra(AppRouter.KEY_SOURCE)?.takeIf { it.isNotBlank() } ?: return
		val userAgent = intent.getStringExtra(AppRouter.KEY_USER_AGENT)
		intent.action = null
		NotificationManagerCompat.from(this).cancel(workIdStr, workId.hashCode())
		launchCaptchaSolver(workId, url, MangaSource(sourceName), userAgent)
	}

	private fun launchCaptchaSolver(
		workId: UUID,
		url: String,
		source: org.koitharu.kotatsu.parsers.model.MangaSource,
		userAgent: String?,
	) {
		val headers = Headers.Builder().apply {
			userAgent?.takeIf { it.isNotBlank() }?.let { ua ->
				addUnsafeNonAscii(CommonHeaders.USER_AGENT, ua)
			}
		}.build()
		viewModel.setPendingCaptchaWork(workId)
		cloudflareLauncher.launch(CloudFlareProtectedException(url = url, source = source, headers = headers))
	}

	override fun onSkipClick(item: DownloadItemModel) {
		scheduler.skip(item.id)
	}

	override fun onSkipAllClick(item: DownloadItemModel) {
		scheduler.skipAll(item.id)
	}

	override fun onSelectionChanged(controller: SelectionController, count: Int) {
		selectedIds.value = controller.snapshot()
	}

	override fun selectionActions(controller: SelectionController): List<MenuAction> {
		val items = viewModel.snapshot(controller.peekCheckedIds())
		fun action(@StringRes title: Int, @DrawableRes icon: Int, onPick: (Set<Long>) -> Unit) =
			MenuAction(getString(title), icon) {
				onPick(controller.snapshot())
				controller.clear()
			}
		return buildList {
			if (items.isNotEmpty()) {
				if (items.all { it.canResume }) add(action(R.string.resume, R.drawable.ic_action_resume, viewModel::resume))
				if (items.all { it.canPause }) add(action(R.string.pause, R.drawable.ic_action_pause, viewModel::pause))
				if (items.none { it.workState.isFinished }) {
					add(action(android.R.string.cancel, R.drawable.ic_cancel_multiple, viewModel::cancel))
				}
				if (items.all { it.workState.isFinished }) add(action(R.string.remove, R.drawable.ic_delete, viewModel::remove))
			}
			val allIds = viewModel.allIds(isHistoryTab = currentTab.intValue == 1)
			if (items.size < allIds.size) {
				add(
					MenuAction(getString(android.R.string.selectAll), appcompatR.drawable.abc_ic_menu_selectall_mtrl_alpha) {
						controller.addAll(viewModel.allIds(isHistoryTab = currentTab.intValue == 1))
					},
				)
			}
		}
	}

	private fun menuActions() = buildList {
		fun button(@StringRes title: Int, @DrawableRes icon: Int, onClick: () -> Unit) =
			add(MenuAction(getString(title), icon, inBar = MenuAction.InBar.IF_ROOM, onClick = onClick))
		if (viewModel.hasActiveWorks.value) button(R.string.pause, R.drawable.ic_action_pause, viewModel::pauseAll)
		if (viewModel.hasPausedWorks.value) button(R.string.resume, R.drawable.ic_action_resume, viewModel::resumeAll)
		if (viewModel.hasFailedWorks.value) {
			button(R.string.retry_failed, R.drawable.ic_retry_failed, viewModel::retryAllFailed)
		}
		if (viewModel.hasCancellableWorks.value) {
			add(MenuAction(getString(R.string.cancel_all), R.drawable.ic_cancel_multiple, onClick = ::confirmCancelAll))
		}
		add(MenuAction(getString(R.string.remove_completed), R.drawable.ic_delete, onClick = ::confirmRemoveCompleted))
		add(MenuAction(getString(R.string.settings), R.drawable.ic_settings, onClick = router::openDownloadsSetting))
	}

	private fun confirmCancelAll() {
		showConfirmDialog(
			context = this,
			icon = R.drawable.ic_cancel_multiple,
			title = getString(R.string.cancel_all),
			message = getString(R.string.cancel_all_downloads_confirm),
			confirmLabel = getString(R.string.confirm),
			destructive = true,
		) { viewModel.cancelAll() }
	}

	private fun confirmRemoveCompleted() {
		showConfirmDialog(
			context = this,
			icon = R.drawable.ic_clear_all,
			title = getString(R.string.remove_completed),
			message = getString(R.string.remove_completed_downloads_confirm),
			confirmLabel = getString(R.string.clear),
			destructive = true,
		) { viewModel.removeCompleted() }
	}

	companion object {

		private const val KEY_CURRENT_TAB = "current_tab"
		private const val ACTION_SOLVE_CAPTCHA = "org.koitharu.kotatsu.action.SOLVE_DOWNLOAD_CAPTCHA"
		private const val EXTRA_WORK_ID = "work_id"
		private const val EXTRA_CAPTCHA_URL = "captcha_url"

		fun createSolveCaptchaIntent(
			context: Context,
			workId: UUID,
			error: CloudFlareProtectedException,
		): Intent = Intent(context, DownloadsActivity::class.java).apply {
			action = ACTION_SOLVE_CAPTCHA
			data = "dropsauce://downloads/solve/$workId".toUri()
			putExtra(EXTRA_WORK_ID, workId.toString())
			putExtra(EXTRA_CAPTCHA_URL, error.url)
			putExtra(AppRouter.KEY_SOURCE, error.source.name)
			error.headers[CommonHeaders.USER_AGENT]?.let {
				putExtra(AppRouter.KEY_USER_AGENT, it)
			}
		}
	}
}

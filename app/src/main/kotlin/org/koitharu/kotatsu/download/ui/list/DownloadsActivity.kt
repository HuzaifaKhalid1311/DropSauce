package org.koitharu.kotatsu.download.ui.list

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import androidx.activity.viewModels
import androidx.appcompat.view.ActionMode
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.core.app.NotificationManagerCompat
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.ImageLoader
import dagger.hilt.android.AndroidEntryPoint
import okhttp3.Headers
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.browser.cloudflare.CloudFlareActivity
import org.koitharu.kotatsu.core.exceptions.CloudFlareProtectedException
import org.koitharu.kotatsu.core.model.MangaSource
import org.koitharu.kotatsu.core.nav.AppRouter
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.core.network.CommonHeaders
import org.koitharu.kotatsu.core.ui.compose.CollapsingComposeActivity
import org.koitharu.kotatsu.core.ui.list.ListSelectionController
import org.koitharu.kotatsu.core.ui.util.MenuInvalidator
import org.koitharu.kotatsu.core.ui.util.ReversibleActionObserver
import org.koitharu.kotatsu.core.util.ext.HapticEffect
import org.koitharu.kotatsu.core.util.ext.hapticFeedback
import org.koitharu.kotatsu.core.util.ext.isAnimationsEnabled
import org.koitharu.kotatsu.core.util.ext.observe
import org.koitharu.kotatsu.core.util.ext.observeEvent
import org.koitharu.kotatsu.core.util.ext.toSet
import org.koitharu.kotatsu.download.ui.worker.DownloadWorker
import java.util.UUID
import javax.inject.Inject

@AndroidEntryPoint
class DownloadsActivity : CollapsingComposeActivity(),
	DownloadActions,
	ListSelectionController.Callback {

	@Inject
	lateinit var scheduler: DownloadWorker.Scheduler

	@Inject
	lateinit var imageLoader: ImageLoader

	private val viewModel by viewModels<DownloadsViewModel>()
	private lateinit var selectionController: ListSelectionController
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

		selectionController = ListSelectionController(
			appCompatDelegate = delegate,
			registryOwner = this,
			callback = this,
		)

		setPageContent { bottomInset ->
			val uiState by viewModel.uiState.collectAsStateWithLifecycle()
			DownloadsScreen(
				uiState = uiState,
				selectedIds = selectedIds.value,
				imageLoader = imageLoader,
				bottomInset = bottomInset,
				actions = this,
				onTabChanged = { currentTab.intValue = it },
				onScrollToTop = { appBar.setExpanded(true, isAnimationsEnabled) },
			)
		}

		addMenuProvider(DownloadsMenuProvider(this, viewModel))
		viewModel.uiState.observe(this) { state ->
			if (selectionController.count > 0 && !state.isLoading) {
				selectionController.retainAll(viewModel.allIds(isHistoryTab = currentTab.intValue == 1))
				selectionController.invalidate()
			}
		}
		viewModel.onActionDone.observeEvent(this, ReversibleActionObserver(viewBinding.composeView))
		val menuInvalidator = MenuInvalidator(this)
		viewModel.hasActiveWorks.observe(this, menuInvalidator)
		viewModel.hasPausedWorks.observe(this, menuInvalidator)
		viewModel.hasFailedWorks.observe(this, menuInvalidator)
		viewModel.hasCancellableWorks.observe(this, menuInvalidator)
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
		if (selectionController.onItemLongClick(null, item.id.mostSignificantBits)) {
			viewBinding.composeView.hapticFeedback(HapticEffect.LONG_PRESS)
		}
	}

	override fun onExpandClick(item: DownloadItemModel) {
		if (!toggleIfSelecting(item.id.mostSignificantBits)) {
			viewModel.expandCollapse(item)
		}
	}

	private fun toggleIfSelecting(id: Long): Boolean {
		if (!selectionController.onItemClick(null, id)) return false
		val isChecked = id in selectionController.peekCheckedIds()
		viewBinding.composeView.hapticFeedback(if (isChecked) HapticEffect.LIGHT_CLICK else HapticEffect.DESELECT)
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

	override fun onSelectionChanged(controller: ListSelectionController, count: Int) {
		selectedIds.value = if (count == 0) emptySet() else controller.peekCheckedIds().toSet()
	}

	override fun onCreateActionMode(
		controller: ListSelectionController,
		menuInflater: MenuInflater,
		menu: Menu,
	): Boolean {
		menuInflater.inflate(R.menu.mode_downloads, menu)
		return true
	}

	override fun onActionItemClicked(controller: ListSelectionController, mode: ActionMode?, item: MenuItem): Boolean {
		return when (item.itemId) {
			R.id.action_resume -> {
				viewModel.resume(controller.snapshot())
				mode?.finish()
				true
			}

			R.id.action_pause -> {
				viewModel.pause(controller.snapshot())
				mode?.finish()
				true
			}

			R.id.action_cancel -> {
				viewModel.cancel(controller.snapshot())
				mode?.finish()
				true
			}

			R.id.action_remove -> {
				viewModel.remove(controller.snapshot())
				mode?.finish()
				true
			}

			R.id.action_select_all -> {
				controller.addAll(viewModel.allIds(isHistoryTab = currentTab.intValue == 1))
				true
			}

			else -> false
		}
	}

	override fun onPrepareActionMode(controller: ListSelectionController, mode: ActionMode?, menu: Menu): Boolean {
		val snapshot = viewModel.snapshot(controller.peekCheckedIds())
		var canPause = snapshot.isNotEmpty()
		var canResume = snapshot.isNotEmpty()
		var canCancel = snapshot.isNotEmpty()
		var canRemove = snapshot.isNotEmpty()
		for (item in snapshot) {
			canPause = canPause and item.canPause
			canResume = canResume and item.canResume
			canCancel = canCancel and !item.workState.isFinished
			canRemove = canRemove and item.workState.isFinished
		}
		menu.findItem(R.id.action_pause)?.isVisible = canPause
		menu.findItem(R.id.action_resume)?.isVisible = canResume
		menu.findItem(R.id.action_cancel)?.isVisible = canCancel
		menu.findItem(R.id.action_remove)?.isVisible = canRemove
		menu.findItem(R.id.action_select_all)?.isVisible =
			snapshot.size < viewModel.allIds(isHistoryTab = currentTab.intValue == 1).size
		return super.onPrepareActionMode(controller, mode, menu)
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

package org.koitharu.kotatsu.download.ui.list

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import androidx.activity.viewModels
import androidx.appcompat.view.ActionMode
import androidx.core.app.NotificationManagerCompat
import androidx.core.graphics.Insets
import androidx.core.net.toUri
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import dagger.hilt.android.AndroidEntryPoint
import okhttp3.Headers
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.util.ext.listInsets
import org.koitharu.kotatsu.browser.cloudflare.CloudFlareActivity
import org.koitharu.kotatsu.core.exceptions.CloudFlareProtectedException
import org.koitharu.kotatsu.core.model.MangaSource
import org.koitharu.kotatsu.core.network.CommonHeaders
import org.koitharu.kotatsu.core.util.ext.roundTopCorners
import org.koitharu.kotatsu.core.nav.AppRouter
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.core.ui.BaseActivity
import org.koitharu.kotatsu.core.ui.list.ListSelectionController
import org.koitharu.kotatsu.core.ui.list.RecyclerScrollKeeper
import org.koitharu.kotatsu.core.ui.util.MenuInvalidator
import org.koitharu.kotatsu.core.ui.util.ReversibleActionObserver
import org.koitharu.kotatsu.core.util.ext.observe
import org.koitharu.kotatsu.core.util.ext.observeEvent
import org.koitharu.kotatsu.databinding.ActivityDownloadsBinding
import org.koitharu.kotatsu.download.ui.worker.DownloadWorker
import org.koitharu.kotatsu.list.ui.adapter.TypedListSpacingDecoration
import java.util.UUID
import javax.inject.Inject

@AndroidEntryPoint
class DownloadsActivity : BaseActivity<ActivityDownloadsBinding>(),
	DownloadItemListener,
	ListSelectionController.Callback {

	@Inject
	lateinit var scheduler: DownloadWorker.Scheduler

	private val viewModel by viewModels<DownloadsViewModel>()
	private lateinit var selectionController: ListSelectionController
	private val cloudflareLauncher = registerForActivityResult(CloudFlareActivity.Contract()) { resolved ->
		viewModel.onCaptchaResolved(resolved)
	}

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		setContentView(ActivityDownloadsBinding.inflate(layoutInflater))
		setDisplayHomeAsUp(isEnabled = true, showUpAsClose = false)
		val downloadsAdapter = DownloadsAdapter(this, this)
		val decoration = TypedListSpacingDecoration(this, false)
		selectionController = ListSelectionController(
			appCompatDelegate = delegate,
			decoration = DownloadsSelectionDecoration(this),
			registryOwner = this,
			callback = this,
		)
		with(viewBinding.recyclerView) {
			roundTopCorners(
				radius = resources.getDimension(R.dimen.tile_corner),
				extraInset = resources.getDimensionPixelOffset(R.dimen.list_spacing_normal),
			)
			setHasFixedSize(true)
			addItemDecoration(decoration)
			adapter = downloadsAdapter
			selectionController.attachToRecyclerView(this)
			RecyclerScrollKeeper(this).attach()
		}
		addMenuProvider(DownloadsMenuProvider(this, viewModel))
		viewModel.items.observe(this, downloadsAdapter)
		viewModel.onActionDone.observeEvent(this, ReversibleActionObserver(viewBinding.recyclerView))
		val menuInvalidator = MenuInvalidator(this)
		viewModel.hasActiveWorks.observe(this, menuInvalidator)
		viewModel.hasPausedWorks.observe(this, menuInvalidator)
		viewModel.hasFailedWorks.observe(this, menuInvalidator)
		viewModel.hasCancellableWorks.observe(this, menuInvalidator)
		if (savedInstanceState == null) {
			handleSolveCaptchaIntent(intent)
		}
	}

	override fun onNewIntent(intent: Intent) {
		super.onNewIntent(intent)
		setIntent(intent)
		handleSolveCaptchaIntent(intent)
	}

	override fun onApplyWindowInsets(v: View, insets: WindowInsetsCompat): WindowInsetsCompat {
		val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
			.listInsets(resources)
		viewBinding.recyclerView.updatePadding(
			left = bars.left,
			right = bars.right,
			bottom = bars.bottom,
		)
		viewBinding.appbar.updatePadding(
			left = bars.left,
			right = bars.right,
			top = bars.top,
		)
		return WindowInsetsCompat.Builder(insets)
			.setInsets(WindowInsetsCompat.Type.systemBars(), Insets.NONE)
			.build()
	}

	override fun onItemClick(item: DownloadItemModel, view: View) {
		if (selectionController.onItemClick(view, item.id.mostSignificantBits)) {
			return
		}
		router.openDetails(item.manga ?: return)
	}

	override fun onItemLongClick(item: DownloadItemModel, view: View): Boolean {
		return selectionController.onItemLongClick(view, item.id.mostSignificantBits)
	}

	override fun onItemContextClick(item: DownloadItemModel, view: View): Boolean {
		return selectionController.onItemContextClick(view, item.id.mostSignificantBits)
	}

	override fun onExpandClick(item: DownloadItemModel, view: View) {
		if (!selectionController.onItemClick(view, item.id.mostSignificantBits)) {
			viewModel.expandCollapse(item)
		}
	}

	override fun onCancelClick(item: DownloadItemModel) {
		viewModel.cancel(item.id)
	}

	override fun onPauseClick(item: DownloadItemModel) {
		scheduler.pause(item.id)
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
		viewBinding.recyclerView.invalidateItemDecorations()
	}

	override fun onCreateActionMode(
		controller: ListSelectionController,
		menuInflater: MenuInflater,
		menu: Menu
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
				controller.addAll(viewModel.allIds())
				true
			}

			else -> false
		}
	}

	override fun onPrepareActionMode(controller: ListSelectionController, mode: ActionMode?, menu: Menu): Boolean {
		val snapshot = viewModel.snapshot(controller.peekCheckedIds())
		var canPause = true
		var canResume = true
		var canCancel = true
		var canRemove = true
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
		menu.findItem(R.id.action_select_all)?.isVisible = snapshot.size < viewModel.allIds().size
		return super.onPrepareActionMode(controller, mode, menu)
	}

	companion object {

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

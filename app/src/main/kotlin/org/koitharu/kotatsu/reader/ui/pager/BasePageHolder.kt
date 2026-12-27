package org.koitharu.kotatsu.reader.ui.pager

import android.content.ComponentCallbacks2
import android.content.ComponentCallbacks2.TRIM_MEMORY_COMPLETE
import android.content.Context
import android.content.res.Configuration
import android.graphics.Rect
import android.os.Build
import android.os.PowerManager
import android.view.View
import androidx.annotation.CallSuper
import androidx.core.graphics.drawable.toDrawable
import androidx.core.view.drawToBitmap
import androidx.core.view.isGone
import androidx.core.view.isVisible
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.viewbinding.ViewBinding
import com.davemorrissey.labs.subscaleview.DefaultOnImageEventListener
import com.davemorrissey.labs.subscaleview.ImageSource
import com.davemorrissey.labs.subscaleview.ImageViewState
import com.davemorrissey.labs.subscaleview.SubsamplingScaleImageView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.BuildConfig
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.exceptions.resolve.ExceptionResolver
import org.koitharu.kotatsu.core.os.NetworkState
import org.koitharu.kotatsu.core.ui.list.lifecycle.LifecycleAwareViewHolder
import org.koitharu.kotatsu.core.util.ext.findActivity
import org.koitharu.kotatsu.core.util.ext.getDisplayMessage
import org.koitharu.kotatsu.core.util.ext.isLowRamDevice
import org.koitharu.kotatsu.core.util.ext.isPdfUri
import org.koitharu.kotatsu.core.util.ext.isSerializable
import org.koitharu.kotatsu.core.util.ext.observe
import org.koitharu.kotatsu.databinding.LayoutPageInfoBinding
import org.koitharu.kotatsu.parsers.util.ifZero
import org.koitharu.kotatsu.reader.domain.PageLoader
import org.koitharu.kotatsu.reader.domain.UpscaleEffect
import org.koitharu.kotatsu.reader.ui.config.ReaderSettings
import org.koitharu.kotatsu.reader.ui.pager.vm.PageState
import org.koitharu.kotatsu.reader.ui.pager.vm.PageViewModel
import org.koitharu.kotatsu.reader.ui.pager.webtoon.WebtoonHolder

abstract class BasePageHolder<B : ViewBinding>(
	protected val binding: B,
	loader: PageLoader,
	readerSettingsProducer: ReaderSettings.Producer,
	networkState: NetworkState,
	exceptionResolver: ExceptionResolver,
	lifecycleOwner: LifecycleOwner,
) : LifecycleAwareViewHolder(binding.root, lifecycleOwner), DefaultOnImageEventListener, ComponentCallbacks2 {

	protected val viewModel = PageViewModel(
		loader = loader,
		settingsProducer = readerSettingsProducer,
		networkState = networkState,
		exceptionResolver = exceptionResolver,
		isWebtoon = this is WebtoonHolder,
	)
	protected val bindingInfo = LayoutPageInfoBinding.bind(binding.root)
	protected abstract val ssiv: SubsamplingScaleImageView

	protected val settings: ReaderSettings
		get() = viewModel.settingsProducer.value

	val context: Context
		get() = itemView.context

	var boundData: ReaderPage? = null
		private set

	private var isProgressPending = false
	private var pdfLayer: PdfPageLayer? = null

	/** The page is being reloaded under a still of its last frame (see [holdFrame]). */
	private var isHoldingFrame = false

	init {
		lifecycleScope.launch(Dispatchers.Main) {
			ssiv.bindToLifecycle(this@BasePageHolder)
			ssiv.isEagerLoadingEnabled = !context.isLowRamDevice()
			ssiv.addOnImageEventListener(viewModel)
			ssiv.addOnImageEventListener(this@BasePageHolder)
		}
		val clickListener = View.OnClickListener { v ->
			when (v.id) {
				R.id.button_retry -> viewModel.retry(
					page = boundData?.toMangaPage() ?: return@OnClickListener,
					isFromUser = true,
				)

				R.id.button_copy -> viewModel.copyErrorToClipboard(v.context)
			}
		}
		bindingInfo.buttonRetry.setOnClickListener(clickListener)
		bindingInfo.buttonCopy.setOnClickListener(clickListener)
	}

	@CallSuper
	protected open fun onConfigChanged(settings: ReaderSettings) {
		settings.applyBackground(itemView)
		val data = boundData
		if (data != null && viewModel.isCropOutdated()) {
			// Cropping is applied while a page loads, so switching it reloads the page from its cached file.
			holdFrame()
			bind(data)
		} else if (settings.applyBitmapConfig(ssiv) || ssiv.orientation != pageOrientation()) {
			reloadImage()
		} else if (viewModel.state.value is PageState.Shown) {
			onReady()
		}
		ssiv.applyDownSampling(isResumed())
		applyUpscale()
	}

	fun reloadImage() {
		val source = (viewModel.state.value as? PageState.Shown)?.source ?: return
		settings.applyBitmapConfig(ssiv)
		ssiv.orientation = pageOrientation()
		ssiv.setImage(source)
	}

	/** Set before the image so the view lays it out rotated from the start. */
	protected open fun pageOrientation(): Int = SubsamplingScaleImageView.ORIENTATION_0

	/** Where the next loaded image opens instead of its default zoom; used once. */
	protected open fun takeInitialViewState(): ImageViewState? = null

	/** Which half of a wide page this holder shows; null shows it whole. Set before the page loads. */
	protected open fun splitSide(data: ReaderPage): PageViewModel.SplitSide? = null

	fun bind(data: ReaderPage) {
		if (boundData?.id != data.id) {
			clearUpscale()
			pdfLayer?.unbind()
		}
		boundData = data
		viewModel.splitSide = splitSide(data)
		viewModel.onBind(data.toMangaPage())
		onBind(data)
	}

	@CallSuper
	protected open fun onBind(data: ReaderPage) = Unit

	override fun onCreate() {
		super.onCreate()
		context.registerComponentCallbacks(this)
		viewModel.state.observe(this, ::onStateChanged)
		viewModel.settingsProducer.observe(this, ::onConfigChanged)
	}

	override fun onResume() {
		super.onResume()
		ssiv.applyDownSampling(isForeground = true)
		if (viewModel.state.value is PageState.Error && !viewModel.isLoading()) {
			boundData?.let { viewModel.retry(it.toMangaPage(), isFromUser = false) }
		}
	}

	override fun onPause() {
		super.onPause()
		ssiv.applyDownSampling(isForeground = false)
		pdfLayer?.clearSelection() // the page left the screen
	}

	override fun onDestroy() {
		context.unregisterComponentCallbacks(this)
		viewModel.onRecycle()
		super.onDestroy()
	}

	@CallSuper
	open fun onRecycled() {
		pdfLayer?.unbind()
		releaseFrame()
		hideProgress()
		clearUpscale()
		viewModel.onRecycle()
		ssiv.recycle()
	}

	override fun onTrimMemory(level: Int) {
		// TODO
	}

	override fun onConfigurationChanged(newConfig: Configuration) = Unit

	@Deprecated("Deprecated in Java")
	@Suppress("DEPRECATION")
	final override fun onLowMemory() = onTrimMemory(TRIM_MEMORY_COMPLETE)

	/**
	 * Decides the progress indicator's mode once per page, a moment after loading starts: real
	 * download progress when the server reported a content length by then, indeterminate otherwise.
	 * The mode is never changed while the indicator is on screen - Material forbids it, and the
	 * hide/re-show it forces looks like the progress rewinding and starting over.
	 */
	private val showProgressRunnable = Runnable {
		isProgressPending = false
		val bar = bindingInfo.progressBar
		val progress = (viewModel.state.value as? PageState.Loading)?.progress ?: -1
		if (bar.visibility != View.VISIBLE) {
			bar.isIndeterminate = progress !in 0..100
		}
		if (!bar.isIndeterminate && progress in 0..100) {
			bar.progress = progress
		}
		bar.show()
	}

	private fun showProgress(progress: Int) {
		val bar = bindingInfo.progressBar
		when {
			isProgressPending -> Unit // mode not decided yet, the runnable picks up the latest value
			bar.visibility != View.VISIBLE -> {
				isProgressPending = true
				bar.postDelayed(showProgressRunnable, PROGRESS_MODE_DELAY)
			}

			!bar.isIndeterminate && progress in 0..100 -> bar.setProgressCompat(progress, true)
		}
	}

	private fun hideProgress() {
		bindingInfo.progressBar.removeCallbacks(showProgressRunnable)
		isProgressPending = false
		bindingInfo.progressBar.hide()
	}

	/**
	 * Covers a reload of the same page with a still of what it shows now, so the swap doesn't blink or
	 * flash "Preparing". [releaseFrame] lifts it once the new image is in place.
	 */
	protected fun holdFrame() {
		if (isHoldingFrame) return // switched again before the reload finished
		val frame = if (ssiv.isReady && ssiv.getGlobalVisibleRect(Rect())) {
			runCatching { ssiv.drawToBitmap() }.getOrNull()
		} else {
			null
		}
		ssiv.foreground = frame?.toDrawable(context.resources)
		isHoldingFrame = frame != null
	}

	protected fun releaseFrame() {
		if (isHoldingFrame) {
			isHoldingFrame = false
			ssiv.foreground = null
		}
	}

	protected open fun onStateChanged(state: PageState) {
		if (state is PageState.Error) releaseFrame()
		bindingInfo.layoutError.isVisible = state is PageState.Error
		bindingInfo.layoutProgress.isGone = state.isFinalState() || isHoldingFrame
		when (state) {
			is PageState.Converting -> {
				bindingInfo.textViewStatus.setText(R.string.processing_)
				bindingInfo.textViewStatus.isVisible = true
			}

			is PageState.Empty -> {
				bindingInfo.textViewStatus.isVisible = false
			}

			is PageState.Error -> {
				val e = state.error
				bindingInfo.textViewError.text = e.getDisplayMessage(context.resources)
				bindingInfo.buttonRetry.setText(
					ExceptionResolver.getResolveStringId(e).ifZero { R.string.try_again },
				)
				bindingInfo.buttonCopy.isVisible = e.isSerializable()
				bindingInfo.layoutError.isVisible = true
				hideProgress()
			}

			is PageState.Loaded -> {
				bindingInfo.textViewStatus.setText(R.string.preparing_)
				bindingInfo.textViewStatus.isVisible = true
				settings.applyBitmapConfig(ssiv)
				ssiv.orientation = pageOrientation()
				ssiv.setImage(state.source, null, takeInitialViewState())
			}

			is PageState.Loading -> {
				bindingInfo.textViewStatus.isVisible = false
				showProgress(state.progress)
			}

			is PageState.Shown -> {
				ssiv.post { applyUpscale() }
				bindPdfLayer(state.source)
			}
		}
	}

	/** Links, text selection and highlights over a PDF page. */
	private fun bindPdfLayer(source: ImageSource) {
		val uri = (source as? ImageSource.Uri)?.uri
		val page = boundData
		if (uri == null || !uri.isPdfUri() || page == null) {
			pdfLayer?.unbind()
			return
		}
		val layer = pdfLayer ?: run {
			val host = context.findActivity() as? PdfPageLayer.Host ?: return
			PdfPageLayer(ssiv, lifecycleScope, host).also { layer ->
				pdfLayer = layer
				host.pdfHighlights.observe(this, layer::setHighlights)
				host.pdfSearchQuery.observe(this, layer::setSearchQuery)
			}
		}
		layer.bind(uri, source.region, page.chapterId, page.index)
	}

	private fun applyUpscale() {
		if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
			return
		}
		// gate on the page's native resolution vs screen, not the current zoom level,
		// so high-res pages never get processed no matter how far the user zooms in
		val fitScale = if (ssiv.isReady && ssiv.sWidth > 0) {
			ssiv.width / ssiv.shownWidth.toFloat()
		} else {
			0f
		}
		val isPowerSaveMode = context.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true
		val effect = if (settings.isUpscaleEnabled && !isPowerSaveMode && fitScale > UpscaleEffect.MIN_SCALE) {
			UpscaleEffect.create(fitScale)
		} else {
			null
		}
		boundData?.let { UpscaleEffect.registerView(it.id, ssiv) }
		ssiv.setRenderEffect(effect)
		boundData?.let { UpscaleEffect.setActive(it.id, effect != null) }
	}

	private fun clearUpscale() {
		if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
			return
		}
		ssiv.setRenderEffect(null)
		boundData?.let { UpscaleEffect.setActive(it.id, false) }
	}

	private companion object {

		const val PROGRESS_MODE_DELAY = 500L
	}

	// sWidth/sHeight ignore the view's rotation; these are the page's sizes as shown
	private val SubsamplingScaleImageView.isSideways: Boolean
		get() = orientation == SubsamplingScaleImageView.ORIENTATION_90 || orientation == SubsamplingScaleImageView.ORIENTATION_270

	protected val SubsamplingScaleImageView.shownWidth: Int
		get() = if (isSideways) sHeight else sWidth

	protected val SubsamplingScaleImageView.shownHeight: Int
		get() = if (isSideways) sWidth else sHeight

	protected fun SubsamplingScaleImageView.applyDownSampling(isForeground: Boolean) {
		downSampling = when {
			isForeground || !settings.isReaderOptimizationEnabled -> 1
			BuildConfig.DEBUG -> 32
			context.isLowRamDevice() -> 8
			else -> 4
		}
	}
}

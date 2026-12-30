package org.koitharu.kotatsu.image.ui

import android.Manifest
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.graphics.Insets
import androidx.core.graphics.drawable.toBitmap
import androidx.core.net.toUri
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.ImageLoader
import coil3.request.CachePolicy
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.lifecycle
import coil3.target.GenericViewTarget
import com.davemorrissey.labs.subscaleview.ImageSource
import com.davemorrissey.labs.subscaleview.SubsamplingScaleImageView
import com.google.android.material.snackbar.Snackbar
import dagger.hilt.android.AndroidEntryPoint
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.exceptions.resolve.SnackbarErrorObserver
import org.koitharu.kotatsu.core.image.CoilMemoryCacheKey
import org.koitharu.kotatsu.core.model.MangaSource
import org.koitharu.kotatsu.core.model.parcelable.ParcelableManga
import org.koitharu.kotatsu.core.nav.AppRouter
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.core.ui.BaseActivity
import org.koitharu.kotatsu.core.util.ShareHelper
import org.koitharu.kotatsu.core.util.ext.consumeAllSystemBarsInsets
import org.koitharu.kotatsu.core.util.ext.enqueueWith
import org.koitharu.kotatsu.core.util.ext.getParcelableExtraCompat
import org.koitharu.kotatsu.core.util.ext.isZipUri
import org.koitharu.kotatsu.core.util.ext.mangaSourceExtra
import org.koitharu.kotatsu.core.util.ext.observe
import org.koitharu.kotatsu.core.util.ext.observeEvent
import org.koitharu.kotatsu.core.util.ext.systemBarsInsets
import org.koitharu.kotatsu.core.util.ext.tryLaunch
import org.koitharu.kotatsu.databinding.ActivityProtectBinding
import org.koitharu.kotatsu.settings.compose.DropSauceTheme
import javax.inject.Inject

/** Full-screen cover viewer: hosts [ImageScreen] and runs the image request, the save picker and sharing. */
@AndroidEntryPoint
class ImageActivity : BaseActivity<ActivityProtectBinding>(), ImageRequest.Listener {

	@Inject
	lateinit var coil: ImageLoader

	private val viewModel: ImageViewModel by viewModels()
	private lateinit var imageView: SubsamplingScaleImageView
	private val bars = mutableStateOf(Insets.NONE)
	private val isImageLoading = mutableStateOf(true)
	private val error = mutableStateOf<Throwable?>(null)

	/** The decoded image currently on screen; save and share both write these exact pixels out. */
	private val loadedBitmap = mutableStateOf<Bitmap?>(null)

	/** Picked file still to be written: after a rotation in the picker it arrives before the image is loaded again. */
	private var pendingSaveUri: Uri? = null

	private val permissionLauncher = registerForActivityResult(
		ActivityResultContracts.RequestPermission(),
	) { isGranted ->
		if (isGranted) {
			pickSaveLocation()
		}
	}

	private val saveLauncher = registerForActivityResult(
		ActivityResultContracts.CreateDocument("image/png"),
	) { uri ->
		pendingSaveUri = uri
		savePending()
	}

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		setContentView(ActivityProtectBinding.inflate(layoutInflater))
		imageView = SubsamplingScaleImageView(this).apply {
			// Coil loads the picture at its original size into a view without a size of its own
			layoutParams = ViewGroup.LayoutParams(MATCH_PARENT, MATCH_PARENT)
		}
		val manga = intent.getParcelableExtraCompat<ParcelableManga>(AppRouter.KEY_MANGA)?.manga
		viewBinding.composeView.setViewCompositionStrategy(
			ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed,
		)
		viewBinding.composeView.setContent {
			DropSauceTheme {
				val isSaving by viewModel.isLoading.collectAsStateWithLifecycle()
				ImageScreen(
					imageView = imageView,
					bars = with(LocalDensity.current) {
						bars.value.run {
							PaddingValues.Absolute(left.toDp(), top.toDp(), right.toDp(), bottom.toDp())
						}
					},
					isLoading = isImageLoading.value,
					error = error.value,
					isSaveEnabled = !isSaving && loadedBitmap.value != null,
					onBack = ::dispatchNavigateUp,
					onRetry = ::loadImage,
					onSave = ::requestSave,
					onShare = { loadedBitmap.value?.let(viewModel::shareImage) },
					onEdit = manga?.let { { router.openMangaOverrideConfig(it) } },
				)
			}
		}
		viewModel.onError.observeEvent(this, SnackbarErrorObserver(viewBinding.root, null))
		viewModel.onImageSaved.observeEvent(this, ::onImageSaved)
		viewModel.onImageReadyToShare.observeEvent(this) { ShareHelper(this).shareImage(it) }
		viewModel.coverUrl.observe(this) { url ->
			// Edited cover: show the new one, and keep it if the screen is recreated.
			if (url.toUri() == intent.data) return@observe
			intent.data = url.toUri()
			intent.removeExtra(AppRouter.KEY_PREVIEW)
			loadImage()
		}
		loadImage()
	}

	override fun onError(request: ImageRequest, result: ErrorResult) {
		isImageLoading.value = false
		error.value = result.throwable
	}

	override fun onStart(request: ImageRequest) {
		isImageLoading.value = true
		error.value = null
	}

	override fun onSuccess(request: ImageRequest, result: SuccessResult) {
		isImageLoading.value = false
		error.value = null
	}

	override fun onApplyWindowInsets(v: View, insets: WindowInsetsCompat): WindowInsetsCompat {
		bars.value = insets.systemBarsInsets
		return insets.consumeAllSystemBarsInsets()
	}

	private fun loadImage() {
		ImageRequest.Builder(this)
			.data(intent.data)
			.memoryCacheKey(intent.getParcelableExtraCompat<CoilMemoryCacheKey>(AppRouter.KEY_PREVIEW)?.data)
			.memoryCachePolicy(CachePolicy.READ_ONLY)
			.lifecycle(this)
			.listener(this)
			.mangaSourceExtra(MangaSource(intent.getStringExtra(AppRouter.KEY_SOURCE)))
			.target(
				SsivTarget(imageView) { bitmap ->
					loadedBitmap.value = bitmap
					savePending()
				},
			)
			.enqueueWith(coil)
	}

	private fun requestSave() {
		if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
			permissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
		} else {
			pickSaveLocation()
		}
	}

	private fun pickSaveLocation() {
		val name = intent.data?.let {
			if (it.isZipUri()) {
				it.fragment
			} else {
				it.lastPathSegment
			}?.substringBeforeLast('.')?.plus(".png")
		}
		if (name == null || !saveLauncher.tryLaunch(name)) {
			Snackbar.make(viewBinding.root, R.string.operation_not_supported, Snackbar.LENGTH_SHORT).show()
		}
	}

	private fun savePending() {
		viewModel.saveImage(pendingSaveUri ?: return, loadedBitmap.value ?: return)
		pendingSaveUri = null
	}

	private fun onImageSaved(uri: Uri) {
		Snackbar.make(viewBinding.root, R.string.page_saved, Snackbar.LENGTH_LONG)
			.setAction(R.string.share) {
				ShareHelper(this).shareImage(uri)
			}.show()
	}

	private class SsivTarget(
		override val view: SubsamplingScaleImageView,
		private val onBitmapChanged: (Bitmap?) -> Unit,
	) : GenericViewTarget<SubsamplingScaleImageView>() {

		override var drawable: Drawable? = null
			set(value) {
				field = value
				setImageDrawable(value)
			}

		override fun equals(other: Any?): Boolean {
			return (this === other) || (other is SsivTarget && view == other.view)
		}

		override fun hashCode() = view.hashCode()

		override fun toString() = "SsivTarget(view=$view)"

		private fun setImageDrawable(drawable: Drawable?) {
			if (drawable != null) {
				val bitmap = drawable.toBitmap()
				// "Cached" keeps the view from recycling it: other pages can be drawing the same bitmap
				view.setImage(ImageSource.cachedBitmap(bitmap))
				onBitmapChanged(bitmap)
			} else {
				view.recycle()
				onBitmapChanged(null)
			}
		}
	}
}

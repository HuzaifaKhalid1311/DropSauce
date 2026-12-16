package org.koitharu.kotatsu.explore.ui

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.exceptions.resolve.SnackbarErrorObserver
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.main.ui.owners.BottomNavOwner
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import org.koitharu.kotatsu.settings.compose.DropSauceTheme

private const val TAG_PILL = "random_pill"

/** Opens whatever [find] picks. It can take a few seconds, so a small pill above the nav bar shows meanwhile. */
fun Fragment.openRandomManga(find: suspend () -> Manga) {
	val host = view ?: return
	val root = requireActivity().findViewById<ViewGroup>(android.R.id.content)
	if (root.findViewWithTag<View>(TAG_PILL) != null) return // already searching
	viewLifecycleOwner.lifecycleScope.launch {
		val job = coroutineContext.job
		val pill = root.showRandomPill((activity as? BottomNavOwner)?.snackbarAnchor, onCancel = { job.cancel() })
		try {
			runCatchingCancellable {
				withContext(Dispatchers.Default) { find() }
			}.onSuccess {
				if (isResumed) router.openDetails(it) // the user may have moved on to another screen
			}.onFailure {
				SnackbarErrorObserver(host, this@openRandomManga).emit(it)
			}
		} finally {
			pill.animate().alpha(0f).withEndAction { root.removeView(pill) }.start()
		}
	}
}

private fun ViewGroup.showRandomPill(anchor: View?, onCancel: () -> Unit): View {
	val density = resources.displayMetrics.density
	val bottom = if (anchor != null) {
		val rootTop = IntArray(2).also(::getLocationInWindow)[1]
		height - (IntArray(2).also(anchor::getLocationInWindow)[1] - rootTop)
	} else {
		ViewCompat.getRootWindowInsets(this)?.getInsets(WindowInsetsCompat.Type.systemBars())?.bottom ?: 0
	}
	val pill = ComposeView(context).apply {
		tag = TAG_PILL
		setContent {
			DropSauceTheme {
				RandomPill(onCancel)
			}
		}
		alpha = 0f
		translationY = 24 * density
	}
	addView(
		pill,
		FrameLayout.LayoutParams(
			ViewGroup.LayoutParams.WRAP_CONTENT,
			ViewGroup.LayoutParams.WRAP_CONTENT,
			Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
		).apply { bottomMargin = bottom },
	)
	pill.animate().alpha(1f).translationY(0f).start()
	return pill
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun RandomPill(onCancel: () -> Unit) {
	val colors = MaterialTheme.colorScheme
	Surface(
		shape = CircleShape,
		color = colors.primaryContainer,
		contentColor = colors.onPrimaryContainer,
		shadowElevation = 6.dp,
		border = BorderStroke(1.dp, colors.primary.copy(alpha = 0.22f)),
		modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp), // room for the shadow
	) {
		Row(
			modifier = Modifier.padding(start = 12.dp, end = 4.dp),
			verticalAlignment = Alignment.CenterVertically,
			horizontalArrangement = Arrangement.spacedBy(8.dp),
		) {
			LoadingIndicator(modifier = Modifier.size(28.dp), color = colors.onPrimaryContainer)
			Text(
				text = stringResource(R.string.random_searching),
				style = MaterialTheme.typography.labelLarge,
			)
			IconButton(onClick = onCancel) {
				Icon(
					painter = painterResource(R.drawable.ic_close),
					contentDescription = stringResource(android.R.string.cancel),
					modifier = Modifier.size(18.dp),
				)
			}
		}
	}
}

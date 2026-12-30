package org.koitharu.kotatsu.reader.ui

import android.content.Context
import android.content.Intent
import android.os.Build
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.WindowManager
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.contextmenu.builder.item
import androidx.compose.foundation.text.contextmenu.modifier.appendTextContextMenuComponents
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.text.selection.rememberSelectionState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.motionEventSpy
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.rememberNestedScrollInteropConnection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import dagger.Lazy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.ui.sheet.SheetContentPadding
import org.koitharu.kotatsu.core.util.ext.findActivity
import org.koitharu.kotatsu.settings.compose.DropSauceTheme

/** The word lookup sheet of the novel and PDF readers. */
object DictionarySheet {

	private const val DICTIONARY_URL = "https://api.dictionaryapi.dev/api/v2/entries/en"
	private const val MAX_MEANINGS = 4
	private const val MAX_DEFINITIONS_PER_MEANING = 3
	private const val MAX_SYNONYMS = 8

	private val WORD_PATTERN = Regex("[\\p{L}\\p{M}]+(?:['’\\-][\\p{L}\\p{M}]+)*")

	/** A single word, the only thing the dictionary can look up. */
	fun isWord(text: String) = text.matches(WORD_PATTERN)

	fun show(context: Context, scope: CoroutineScope, httpClient: Lazy<OkHttpClient>, word: String) {
		val dialog = BottomSheetDialog(context)
		// Long meanings open at half the screen at most; the user pulls the sheet up for the rest.
		dialog.behavior.peekHeight = context.resources.displayMetrics.heightPixels / 2
		var lookup by mutableStateOf<Lookup?>(null)
		var contentInsets by mutableStateOf(Insets.NONE)
		val composeView = ComposeView(context)
		composeView.setContent {
			val flickToClose = remember { FlickToCloseConnection(dialog.behavior, composeView) }
			DisposableEffect(flickToClose) { onDispose { flickToClose.recycle() } }
			DropSauceTheme {
				DictionaryContent(word, lookup, contentInsets, flickToClose, onClose = dialog::dismiss)
			}
		}
		dialog.setContentView(composeView)

		fun applyInsets(insets: WindowInsetsCompat) {
			val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
			val cutout = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
			contentInsets = Insets.of(cutout.left, 0, cutout.right, maxOf(bars.bottom, cutout.bottom))
		}
		ViewCompat.setOnApplyWindowInsetsListener(composeView) { _, insets ->
			applyInsets(insets)
			insets
		}
		val hostActivity = context.findActivity()
		val hostInsets = hostActivity?.window?.decorView?.let(ViewCompat::getRootWindowInsets)
		hostInsets?.let(::applyInsets)
		if (hostActivity is LifecycleOwner) {
			val observer = object : DefaultLifecycleObserver {
				override fun onDestroy(owner: LifecycleOwner) {
					if (dialog.isShowing) dialog.dismiss()
				}
			}
			hostActivity.lifecycle.addObserver(observer)
			dialog.setOnDismissListener { hostActivity.lifecycle.removeObserver(observer) }
		}

		val hideSystemBars = hostInsets?.isVisible(WindowInsetsCompat.Type.systemBars()) == false
		val dialogWindow = dialog.window
		if (dialogWindow != null) {
			WindowCompat.setDecorFitsSystemWindows(dialogWindow, false)
			if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
				dialogWindow.attributes = dialogWindow.attributes.apply {
					layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
				}
			}
			if (hideSystemBars) {
				// Prevent the dialog window from briefly flashing hidden fullscreen system bars on open.
				dialogWindow.setFlags(
					WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
					WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
				)
				WindowInsetsControllerCompat(dialogWindow, dialogWindow.decorView).apply {
					systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
					hide(WindowInsetsCompat.Type.systemBars())
				}
			}
		}

		dialog.show()
		if (hideSystemBars && dialogWindow != null) {
			dialogWindow.decorView.post {
				if (dialog.isShowing) {
					dialogWindow.clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
				}
			}
		}
		scope.launch {
			val result = runCatching {
				withContext(Dispatchers.IO) { load(httpClient, word) }
			}
			if (!dialog.isShowing) return@launch
			val entry = result.getOrNull()
			lookup = Lookup(
				text = when {
					result.isFailure -> AnnotatedString(context.getString(R.string.dictionary_error))
					entry == null -> AnnotatedString(context.getString(R.string.dictionary_not_found))
					else -> format(context, entry)
				},
				phonetic = entry?.phonetic.orEmpty(),
				isFound = entry != null,
			)
		}
	}

	private fun load(httpClient: Lazy<OkHttpClient>, word: String): Entry? {
		val url = DICTIONARY_URL.toHttpUrl().newBuilder().addPathSegment(word).build()
		val request = Request.Builder().url(url).build()
		val body = httpClient.get().newCall(request).execute().use { response ->
			if (response.code == 404) return null
			check(response.isSuccessful) { "Dictionary request failed: ${response.code}" }
			response.body.string()
		}
		return parse(body)
	}

	private fun parse(body: String): Entry? {
		val entry = Json.parseToJsonElement(body).jsonArray.firstOrNull()?.jsonObject ?: return null
		val meanings = entry["meanings"]?.jsonArray.orEmpty().mapNotNull { meaningElement ->
			val meaning = meaningElement.jsonObject
			val definitions = meaning["definitions"]?.jsonArray.orEmpty().mapNotNull { definitionElement ->
				val definition = definitionElement.jsonObject
				val text = definition["definition"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
				Definition(text, definition["example"]?.jsonPrimitive?.contentOrNull)
			}.take(MAX_DEFINITIONS_PER_MEANING)
			if (definitions.isEmpty()) return@mapNotNull null
			Meaning(
				partOfSpeech = meaning["partOfSpeech"]?.jsonPrimitive?.contentOrNull.orEmpty(),
				definitions = definitions,
				synonyms = meaning["synonyms"]?.jsonArray.orEmpty()
					.mapNotNull { it.jsonPrimitive.contentOrNull }.take(MAX_SYNONYMS),
			)
		}.take(MAX_MEANINGS)
		if (meanings.isEmpty()) return null
		return Entry(
			phonetic = entry["phonetic"]?.jsonPrimitive?.contentOrNull.orEmpty(),
			meanings = meanings,
		)
	}

	private fun format(context: Context, entry: Entry): AnnotatedString = buildAnnotatedString {
		entry.meanings.forEachIndexed { meaningIndex, meaning ->
			if (meaningIndex > 0) append("\n\n")
			withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) {
				append(meaning.partOfSpeech.ifBlank { context.getString(R.string.dictionary) })
			}
			meaning.definitions.forEachIndexed { index, definition ->
				append("\n${index + 1}. ${definition.text}")
				definition.example?.takeIf(String::isNotBlank)?.let {
					append("\n   ${context.getString(R.string.dictionary_example)}: “$it”")
				}
			}
			if (meaning.synonyms.isNotEmpty()) {
				append("\n${context.getString(R.string.dictionary_synonyms)}: ${meaning.synonyms.joinToString()}")
			}
		}
	}

	private data class Entry(val phonetic: String, val meanings: List<Meaning>)
	private data class Meaning(val partOfSpeech: String, val definitions: List<Definition>, val synonyms: List<String>)
	private data class Definition(val text: String, val example: String?)
}

/** What the sheet shows once the search is over: the definitions, or why there are none. */
private class Lookup(val text: AnnotatedString, val phonetic: String, val isFound: Boolean)

/**
 * Closes the sheet on a quick flick down. The sheet can't tell the speed of a drag that starts in
 * Compose, so its own rule for that is repeated here, after it has seen the end of the drag.
 */
private class FlickToCloseConnection(
	private val behavior: BottomSheetBehavior<*>,
	private val content: View,
) : NestedScrollConnection {

	private val tracker = VelocityTracker.obtain()
	private var velocity = 0f

	fun recycle() = tracker.recycle()

	/** Measured on the screen: seen from the sheet, which follows the finger, a drag hardly moves. */
	fun trackVelocity(event: MotionEvent) {
		if (event.actionMasked == MotionEvent.ACTION_DOWN) tracker.clear()
		val screenEvent = MotionEvent.obtain(event).apply { setLocation(event.rawX, event.rawY) }
		tracker.addMovement(screenEvent)
		screenEvent.recycle()
		tracker.computeCurrentVelocity(1000)
		velocity = tracker.yVelocity
	}

	override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
		// Zero at rest, negative below that.
		val offset = behavior.calculateSlideOffset()
		if (offset <= 0f && velocity > behavior.significantVelocityThreshold) {
			val pulledDown = -offset * minOf(behavior.peekHeight, content.height)
			if (pulledDown + velocity * behavior.hideFriction > behavior.peekHeight / 2f) {
				behavior.state = BottomSheetBehavior.STATE_HIDDEN
			}
		}
		return Velocity.Zero
	}
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun DictionaryContent(
	word: String,
	lookup: Lookup?,
	insets: Insets,
	flickToClose: FlickToCloseConnection,
	onClose: () -> Unit,
) {
	val density = LocalDensity.current
	val colors = MaterialTheme.colorScheme
	val typography = MaterialTheme.typography
	Column(
		modifier = Modifier
			.fillMaxWidth()
			.motionEventSpy(flickToClose::trackVelocity)
			.nestedScroll(flickToClose)
			.nestedScroll(rememberNestedScrollInteropConnection())
			// Nothing to scroll here, it only passes the drag on so the sheet can be pulled from anywhere.
			.scrollable(rememberScrollableState { 0f }, Orientation.Vertical)
			.absolutePadding(
				left = with(density) { insets.left.toDp() },
				right = with(density) { insets.right.toDp() },
				bottom = with(density) { insets.bottom.toDp() },
			)
			.padding(start = SheetContentPadding, top = 20.dp, end = SheetContentPadding, bottom = 24.dp),
	) {
		Row(verticalAlignment = Alignment.CenterVertically) {
			Column(modifier = Modifier.weight(1f)) {
				Text(text = word, style = typography.headlineSmall.byContent(), fontWeight = FontWeight.Normal)
				// Keeps its line while loading, so the definitions don't push the header around.
				if (lookup == null || lookup.phonetic.isNotBlank()) {
					Text(
						text = lookup?.phonetic.orEmpty(),
						style = typography.bodyMedium.byContent(),
						color = colors.onSurfaceVariant,
						modifier = Modifier.padding(top = 2.dp),
					)
				}
			}
			FilledTonalIconButton(
				onClick = onClose,
				shapes = IconButtonDefaults.shapes(),
				modifier = Modifier.size(40.dp),
			) {
				Icon(
					painter = painterResource(R.drawable.ic_close),
					contentDescription = stringResource(R.string.close),
				)
			}
		}
		if (lookup == null) {
			CircularProgressIndicator(
				modifier = Modifier
					.align(Alignment.CenterHorizontally)
					.padding(vertical = 43.dp)
					.size(42.dp),
			)
		} else {
			DefinitionText(
				text = lookup.text,
				modifier = Modifier
					.weight(1f, fill = false)
					.padding(top = 16.dp)
					.verticalScroll(rememberScrollState()),
			)
			if (lookup.isFound) {
				Text(
					text = stringResource(R.string.dictionary_source),
					style = typography.labelSmall.byContent(),
					color = colors.onSurfaceVariant,
					textAlign = TextAlign.End,
					modifier = Modifier
						.fillMaxWidth()
						.padding(top = 16.dp),
				)
			}
		}
	}
}

/** Selectable text, with the Share action Compose leaves out of its selection menu. */
@Composable
private fun DefinitionText(text: AnnotatedString, modifier: Modifier = Modifier) {
	val context = LocalContext.current
	val shareLabel = stringResource(R.string.share)
	val selection = rememberSelectionState()
	SelectionContainer(
		state = selection,
		modifier = modifier.appendTextContextMenuComponents {
			val selected = selection.selectedTexts.joinToString("\n")
			if (selected.isNotEmpty()) {
				item(key = R.string.share, label = shareLabel) {
					val intent = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, selected)
					context.startActivity(Intent.createChooser(intent, null))
					selection.clear()
					close()
				}
			}
		},
	) {
		Text(
			text = text,
			style = MaterialTheme.typography.bodyLarge.byContent(),
			modifier = Modifier.fillMaxWidth(),
		)
	}
}

/** English words keep their own direction when the app is in a right-to-left language. */
private fun TextStyle.byContent() = copy(textDirection = TextDirection.Content)

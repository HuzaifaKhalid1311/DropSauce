package org.koitharu.kotatsu.reader.ui.tts

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.prefs.AppSettings
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Speaks the text of the novel reader, sentence by sentence. The reader feeds it one chapter of
 * plain text and follows [position] to highlight and scroll; everything else (chunking, queueing,
 * the engine lifecycle) lives here so both the reader and the foreground service can drive it.
 */
@Singleton
class ReaderTts @Inject constructor(
	@ApplicationContext private val context: Context,
	private val settings: AppSettings,
) : TextToSpeech.OnInitListener {

	/** A sentence of the current chapter: [start] until [end] are offsets into the chapter text. */
	data class Position(val chapter: Int, val index: Int, val start: Int, val end: Int)

	/** Current spoken word/cursor range in chapter text coordinates, updated from `onRangeStart`. */
	data class SpokenPosition(val chapter: Int, val index: Int, val start: Int, val end: Int)

	sealed interface SleepTimer {
		data object Off : SleepTimer
		data object EndOfChapter : SleepTimer
		data class Countdown(val remainingSeconds: Long) : SleepTimer
	}

	private val timerScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
	private var sleepTimerJob: Job? = null

	private val lock = Any()
	private var tts: TextToSpeech? = null
	private var isInitialized = false
	private var chunks: List<TtsChunk> = emptyList()
	private var text: String = ""
	@Volatile
	private var chapter: Int = -1
	private var pendingPlayFrom: Int? = null
	private var generation: Long = 0L
	private var nextToQueue: Int = 0
	private var currentChunkIndex: Int = -1

	/** How much of the current sentence the engine has already spoken, in characters. */
	private var spokenOffset = 0

	/** Characters dropped from the front of the current utterance, which engine offsets exclude. */
	private var spokenPrefix = 0

	private val _isPlaying = MutableStateFlow(false)
	private val _isEngineReady = MutableStateFlow<Boolean?>(null)
	private val _position = MutableStateFlow<Position?>(null)
	private val _spokenPosition = MutableStateFlow<SpokenPosition?>(null)
	private val _chapterFinished = MutableSharedFlow<Int>(extraBufferCapacity = 1)
	private val _previewingVoice = MutableStateFlow<String?>(null)
	private val _sleepTimer = MutableStateFlow<SleepTimer>(SleepTimer.Off)

	val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()
	val isEngineReady: StateFlow<Boolean?> = _isEngineReady.asStateFlow()
	val position: StateFlow<Position?> = _position.asStateFlow()
	val spokenPosition: StateFlow<SpokenPosition?> = _spokenPosition.asStateFlow()
	val sleepTimer: StateFlow<SleepTimer> = _sleepTimer.asStateFlow()

	/** Emits the chapter index that just finished, so the reader can move on to the next one. */
	val chapterFinished: SharedFlow<Int> = _chapterFinished.asSharedFlow()

	/** Name of the voice whose sample is playing in the voice picker, if any. */
	val previewingVoice: StateFlow<String?> = _previewingVoice.asStateFlow()

	val isAttached: Boolean
		get() = chapter >= 0

	/**
	 * The voice the user linked to [slot] for what is being read, or null for the engine's own default
	 * voice. Nothing is picked automatically: engines list more voice names than they have voices, so
	 * only the user's ears can tell which ones are worth a slot.
	 */
	fun slotVoice(slot: Int): Voice? {
		val name = linkedVoiceName(slot) ?: return null
		return availableVoices().firstOrNull { it.name == name }
	}

	/** Every voice the engine has ready for the language being read, offline ones first, for the picker. */
	fun availableVoices(): List<Voice> {
		val all = engineVoices() ?: return emptyList()
		val spoken = spokenLocale()
		val country = Locale.getDefault().country
		return all
			// Google's "<lang>-language" entry is an alias of whichever voice is the engine default
			.filter { !it.isInstallRequired() && it.locale.isSameLanguage(spoken) && LEGACY_LANGUAGE_VOICE !in it.features.orEmpty() }
			.sortedWith(
				compareBy<Voice> { it.isNetworkConnectionRequired }
					.thenBy { !it.locale.country.equals(country, ignoreCase = true) }
					.thenBy { it.name },
			)
	}

	/** Name of the voice the user linked to [slot], or null when it is on the automatic pick. */
	fun linkedVoiceName(slot: Int): String? =
		settings.getTtsSlotVoices(spokenLocale().language).getOrNull(slot)?.takeIf { it.isNotEmpty() }

	/** Links [voice] to [slot] for the language being read; null puts the slot back on the automatic pick. */
	fun linkVoice(slot: Int, voice: Voice?) {
		settings.setTtsSlotVoice(spokenLocale().language, slot, voice?.name)
		if (slot == selectedVoiceIndex()) {
			selectVoice(slot)
		}
	}

	/** Speaks a line of the book in [voice] so it can be heard before linking it. Pauses the reading. */
	fun preview(voice: Voice) {
		val engine = synchronized(lock) { tts?.takeIf { isInitialized } } ?: return
		if (_isPlaying.value) {
			pause()
		}
		engine.setSpeechRate(settings.epubTtsSpeed)
		engine.setPitch(settings.epubTtsPitch)
		engine.voice = voice
		_previewingVoice.value = voice.name
		engine.speak(sampleText(), TextToSpeech.QUEUE_FLUSH, null, PREVIEW_UTTERANCE_PREFIX + voice.name)
	}

	fun stopPreview() {
		_previewingVoice.value = null
		if (!_isPlaying.value) {
			synchronized(lock) { tts }?.stop()
		}
		applySettings()
	}

	/** Opens the engine's own screen for downloading voices. */
	fun installVoicesIntent(): Intent = Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA)
		.setPackage(synchronized(lock) { tts }?.defaultEngine)

	/** Some engines throw or hand back null here instead of an empty set; either way there are no voices. */
	private fun engineVoices(): Set<Voice>? {
		val engine = synchronized(lock) { tts?.takeIf { isInitialized } } ?: return null
		return runCatching { engine.voices }.getOrNull()
	}

	/** A line or two from where the reader is, so a voice is judged on the book itself. */
	private fun sampleText(): String {
		val snapshot = synchronized(lock) { chunks }
		val from = _position.value?.index ?: 0
		val sample = StringBuilder()
		for (i in from..snapshot.lastIndex) {
			if (sample.length >= SAMPLE_LENGTH) break
			sample.append(snapshot[i].spoken.text).append(' ')
		}
		return sample.trim().takeIf { it.isNotEmpty() }?.toString()
			?: context.getString(R.string.tts_voice_sample)
	}

	fun selectedVoiceIndex(): Int = settings.epubTtsVoiceIndex.coerceIn(0, VOICE_SLOTS - 1)

	fun selectVoice(index: Int) {
		settings.epubTtsVoiceIndex = index
		applySettings()
		if (_isPlaying.value) {
			// The engine only picks up a new voice on the next utterance, so re-queue from here.
			play()
		}
	}

	/**
	 * Language of the text being read, guessed from its script so novels in other languages get
	 * their own voices instead of an English one mangling them.
	 */
	private fun spokenLocale(): Locale {
		val currentText = synchronized(lock) { text }
		return guessLocale(currentText) ?: Locale.getDefault()
	}

	/**
	 * Loads a chapter without starting playback. Re-loading the same chapter keeps the position so
	 * a style change that re-renders the reader doesn't restart the speech.
	 */
	fun setChapter(index: Int, chapterText: String) {
		val newChunks = splitTtsChunks(chapterText)
		val engineToStop = synchronized(lock) {
			if (chapter == index && text == chapterText) {
				return
			}
			generation++
			chapter = index
			text = chapterText
			chunks = newChunks
			currentChunkIndex = -1
			nextToQueue = 0
			spokenOffset = 0
			spokenPrefix = 0
			_position.value = null
			_spokenPosition.value = null
			tts
		}
		engineToStop?.stop()
	}

	/** Boots the TTS engine early so the settings panel can list voices before playback starts. */
	fun warmUp() {
		synchronized(lock) {
			ensureEngineLocked()
		}
	}

	/** Starts (or restarts) playback from the sentence containing [fromOffset] in the chapter text. */
	fun play(fromOffset: Int = _position.value?.start ?: 0) {
		val dispatch = synchronized(lock) {
			val index = chunks.indexOfFirst { fromOffset < it.end }.coerceAtLeast(0)
			if (!isInitialized) {
				pendingPlayFrom = index
				ensureEngineLocked()
				return
			}
			prepareSpeakLocked(index)
		}
		executeDispatch(dispatch)
	}

	fun pause() {
		val engine = synchronized(lock) {
			generation++
			_isPlaying.value = false
			tts
		}
		engine?.stop()
	}

	fun toggle() {
		if (_isPlaying.value) pause() else play()
	}

	/** Moves [delta] sentences and keeps speaking. */
	fun skip(delta: Int) {
		val dispatch = synchronized(lock) {
			if (chunks.isEmpty()) {
				return
			}
			val current = _position.value?.index ?: 0
			val target = (current + delta).coerceIn(0, (chunks.size - 1).coerceAtLeast(0))
			_position.value = positionAtLocked(target)
			_spokenPosition.value = null
			if (!_isPlaying.value && isInitialized) {
				return
			}
			if (!isInitialized) {
				pendingPlayFrom = target
				ensureEngineLocked()
				return
			}
			prepareSpeakLocked(target)
		}
		executeDispatch(dispatch)
	}

	fun stop() {
		cancelSleepTimer()
		val engine = synchronized(lock) {
			generation++
			val e = tts
			tts = null
			isInitialized = false
			pendingPlayFrom = null
			chapter = -1
			text = ""
			chunks = emptyList()
			currentChunkIndex = -1
			nextToQueue = 0
			spokenOffset = 0
			spokenPrefix = 0
			_position.value = null
			_spokenPosition.value = null
			_isPlaying.value = false
			_isEngineReady.value = null
			e
		}
		engine?.stop()
		engine?.shutdown()
	}

	fun setSleepTimerMinutes(minutes: Int) {
		sleepTimerJob?.cancel()
		sleepTimerJob = null
		if (minutes <= 0) {
			_sleepTimer.value = SleepTimer.Off
			return
		}
		val deadlineMs = SystemClock.elapsedRealtime() + minutes * 60_000L
		sleepTimerJob = timerScope.launch {
			while (isActive) {
				val remainingMs = deadlineMs - SystemClock.elapsedRealtime()
				if (remainingMs <= 0L) {
					_sleepTimer.value = SleepTimer.Off
					pause()
					break
				}
				_sleepTimer.value = SleepTimer.Countdown((remainingMs + 999L) / 1000L)
				delay(remainingMs.coerceAtMost(1000L))
			}
		}
	}

	fun setSleepTimerEndOfChapter() {
		sleepTimerJob?.cancel()
		sleepTimerJob = null
		_sleepTimer.value = SleepTimer.EndOfChapter
	}

	fun cancelSleepTimer() {
		sleepTimerJob?.cancel()
		sleepTimerJob = null
		_sleepTimer.value = SleepTimer.Off
	}

	/**
	 * Speed and pitch only reach the engine at speak() time, so a live change has to re-queue.
	 * Re-queues from the word currently being spoken instead of the start of the sentence, so the
	 * new value is heard right away and the listener does not lose their place.
	 */
	fun applyTuning() {
		applySettings()
		val dispatch = synchronized(lock) {
			if (!_isPlaying.value) return
			val index = currentChunkIndex.takeIf { it in chunks.indices } ?: _position.value?.index ?: 0
			prepareSpeakLocked(index, skipChars = spokenOffset)
		}
		executeDispatch(dispatch)
	}

	fun applySettings() {
		val engine = synchronized(lock) { tts?.takeIf { isInitialized } } ?: return
		applySettingsTo(engine)
	}

	private fun applySettingsTo(engine: TextToSpeech) {
		engine.setSpeechRate(settings.epubTtsSpeed)
		engine.setPitch(settings.epubTtsPitch)
		val voice = slotVoice(selectedVoiceIndex())
		if (voice != null) {
			engine.voice = voice
			return
		}
		// No voice linked to this slot: the voice picked in Android's text-to-speech settings. Asking for
		// the phone's region instead (say English India) ignored that pick (say an en-US voice).
		val spoken = spokenLocale()
		val phoneVoice = runCatching { engine.defaultVoice }.getOrNull()
		if (phoneVoice != null && phoneVoice.locale.isSameLanguage(spoken)) {
			engine.voice = phoneVoice
		} else {
			engine.language = spoken
		}
	}

	override fun onInit(status: Int) {
		val (engine, dispatch) = synchronized(lock) {
			if (status != TextToSpeech.SUCCESS) {
				isInitialized = false
				_isEngineReady.value = false
				pendingPlayFrom = null
				return
			}
			isInitialized = true
			_isEngineReady.value = true
			val e = tts ?: return
			val pending = pendingPlayFrom
			pendingPlayFrom = null
			e to pending?.let { prepareSpeakLocked(it) }
		}
		// Speak on the media stream: on the default stream the engine is mixed at notification
		// volume and ducked, which is most of why it sounds thin and quiet.
		engine.setAudioAttributes(
			AudioAttributes.Builder()
				.setUsage(AudioAttributes.USAGE_MEDIA)
				.setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
				.build(),
		)
		engine.setOnUtteranceProgressListener(ProgressListener())
		applySettingsTo(engine)
		if (dispatch != null) {
			executeDispatch(dispatch, alreadyConfigured = true)
		}
	}

	private fun ensureEngineLocked() {
		if (tts == null) {
			tts = TextToSpeech(context, this)
		}
	}

	private data class QueuedUtterance(val text: String, val queueMode: Int, val id: String)
	private data class SpeakDispatch(
		val engine: TextToSpeech,
		val gen: Long,
		val stopOnly: Boolean = false,
		val applySettings: Boolean = false,
		val utterances: List<QueuedUtterance> = emptyList(),
	)

	/**
	 * @param skipChars characters of the first sentence already spoken; they are dropped so a
	 * re-queue continues mid-sentence rather than repeating it.
	 */
	private fun prepareSpeakLocked(startIndex: Int, skipChars: Int = 0): SpeakDispatch? {
		val engine = tts ?: return null
		if (chunks.isEmpty()) {
			val gen = ++generation
			finishChapterLocked()
			return SpeakDispatch(engine = engine, gen = gen, stopOnly = true)
		}
		var idx = startIndex.coerceIn(0, chunks.lastIndex)
		var skip = skipChars.coerceAtLeast(0)
		// If tuning changed right at the end of a sentence, move cleanly to the next sentence
		// instead of feeding an empty string to the engine.
		while (idx <= chunks.lastIndex && skip >= chunks[idx].spoken.length) {
			idx++
			skip = 0
		}
		if (idx > chunks.lastIndex) {
			val gen = ++generation
			finishChapterLocked()
			return SpeakDispatch(engine = engine, gen = gen, stopOnly = true)
		}
		val gen = ++generation
		_isPlaying.value = true
		currentChunkIndex = idx
		spokenPrefix = skip
		spokenOffset = skip
		nextToQueue = idx
		val batch = collectQueueLocked(
			gen = gen,
			flushFirst = true,
			firstSkip = skip,
			targetLast = (idx + QUEUE_WINDOW - 1).coerceAtMost(chunks.lastIndex),
		)
		return SpeakDispatch(engine = engine, gen = gen, applySettings = true, utterances = batch)
	}

	private fun collectQueueLocked(
		gen: Long,
		flushFirst: Boolean,
		firstSkip: Int = 0,
		targetLast: Int,
	): List<QueuedUtterance> {
		val out = ArrayList<QueuedUtterance>(QUEUE_WINDOW)
		var first = flushFirst
		while (nextToQueue <= targetLast && nextToQueue <= chunks.lastIndex) {
			val i = nextToQueue++
			val raw = chunks[i].spoken.text
			val utterance = if (first && firstSkip > 0) raw.drop(firstSkip) else raw
			val queueMode = if (first) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
			first = false
			out.add(QueuedUtterance(utterance, queueMode, "$gen:$i"))
		}
		return out
	}

	private fun executeDispatch(dispatch: SpeakDispatch?, alreadyConfigured: Boolean = false) {
		if (dispatch == null) return
		if (dispatch.stopOnly) {
			dispatch.engine.stop()
			return
		}
		if (dispatch.applySettings && !alreadyConfigured) {
			if (synchronized(lock) { generation != dispatch.gen }) return
			applySettingsTo(dispatch.engine)
		}
		for (item in dispatch.utterances) {
			if (synchronized(lock) { generation != dispatch.gen }) return
			dispatch.engine.speak(item.text, item.queueMode, null, item.id)
		}
	}

	private fun finishChapterLocked() {
		_isPlaying.value = false
		_spokenPosition.value = null
		if (_sleepTimer.value is SleepTimer.EndOfChapter) {
			_sleepTimer.value = SleepTimer.Off
		} else if (chapter >= 0) {
			_chapterFinished.tryEmit(chapter)
		}
	}

	private fun positionAtLocked(index: Int): Position? = chunks.getOrNull(index)?.let {
		Position(chapter, index, it.start, it.end)
	}

	private fun spokenPositionAtLocked(index: Int, spokenStart: Int, spokenEnd: Int): SpokenPosition? {
		val chunk = chunks.getOrNull(index) ?: return null
		val range = chunk.spoken.sourceRangeFor(spokenStart, spokenEnd)
		return SpokenPosition(chapter, index, range.first, range.last)
	}

	private fun parseUtteranceId(utteranceId: String?): Pair<Long, Int>? {
		if (utteranceId == null) return null
		val sep = utteranceId.indexOf(':')
		if (sep <= 0) return null
		val gen = utteranceId.substring(0, sep).toLongOrNull() ?: return null
		val index = utteranceId.substring(sep + 1).toIntOrNull() ?: return null
		return gen to index
	}

	private inner class ProgressListener : UtteranceProgressListener() {

		/** A sample ending clears the picker's pause button, unless a newer sample already took over. */
		private fun onPreviewEnded(utteranceId: String?): Boolean {
			val name = utteranceId?.removePrefix(PREVIEW_UTTERANCE_PREFIX)?.takeIf { it != utteranceId } ?: return false
			_previewingVoice.compareAndSet(name, null)
			return true
		}

		override fun onStop(utteranceId: String?, interrupted: Boolean) {
			onPreviewEnded(utteranceId)
		}

		override fun onStart(utteranceId: String?) {
			val (gen, index) = parseUtteranceId(utteranceId) ?: return
			synchronized(lock) {
				if (gen != generation) return
				// Only the utterance a re-queue started mid-sentence carries a prefix; every one after
				// it is spoken whole.
				if (currentChunkIndex != index) {
					currentChunkIndex = index
					spokenPrefix = 0
				}
				spokenOffset = spokenPrefix
				_position.value = positionAtLocked(index)
				_spokenPosition.value = spokenPositionAtLocked(index, spokenOffset, spokenOffset)
			}
		}

		override fun onRangeStart(utteranceId: String?, start: Int, end: Int, frame: Int) {
			val (gen, index) = parseUtteranceId(utteranceId) ?: return
			synchronized(lock) {
				if (gen != generation || index != currentChunkIndex) return
				spokenOffset = spokenPrefix + start
				_spokenPosition.value = spokenPositionAtLocked(index, spokenPrefix + start, spokenPrefix + end)
			}
		}

		override fun onDone(utteranceId: String?) {
			if (onPreviewEnded(utteranceId)) return
			val (gen, index) = parseUtteranceId(utteranceId) ?: return
			val dispatch = synchronized(lock) {
				if (gen != generation || !_isPlaying.value) return
				if (index >= chunks.lastIndex) {
					finishChapterLocked()
					return
				}
				val engine = tts ?: return
				val desiredLast = (index + QUEUE_WINDOW).coerceAtMost(chunks.lastIndex)
				val batch = collectQueueLocked(gen, flushFirst = false, targetLast = desiredLast)
				if (batch.isEmpty()) null else SpeakDispatch(engine = engine, gen = gen, utterances = batch)
			}
			executeDispatch(dispatch)
		}

		@Deprecated("Deprecated in Java", ReplaceWith("onError(utteranceId, errorCode)"))
		override fun onError(utteranceId: String?) = Unit

		override fun onError(utteranceId: String?, errorCode: Int) {
			if (onPreviewEnded(utteranceId)) return
			val (gen, _) = parseUtteranceId(utteranceId) ?: return
			val engine = synchronized(lock) {
				if (gen != generation) return
				generation++
				_isPlaying.value = false
				_spokenPosition.value = null
				tts
			}
			engine?.stop()
		}
	}
}

internal const val VOICE_SLOTS = 4
private const val QUEUE_WINDOW = 4
private const val SAMPLE_LENGTH = 120
private const val PREVIEW_UTTERANCE_PREFIX = "preview:"
private const val LEGACY_LANGUAGE_VOICE = "legacySetLanguageVoice"

private fun Voice.isInstallRequired(): Boolean =
	features?.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) == true

/** Same language, also when an engine reports a 3-letter or retired code ("eng" for "en", "in" for "id"). */
private fun Locale.isSameLanguage(other: Locale): Boolean =
	language == other.language || runCatching { isO3Language == other.isO3Language }.getOrDefault(false)

/**
 * Engines don't expose gender, so read it off the name for the voice picker. Older Google builds and
 * Samsung tag it ("…#female_1-local", "en-US-SMTf00"); current Google voices only carry a speaker code.
 * shortcut: code table only covers Google's English speakers; other voices show no gender.
 */
internal fun Voice.isFemale(): Boolean? {
	val lower = name.lowercase(Locale.ROOT)
	return when {
		"#female" in lower || "smtf" in lower -> true
		"#male" in lower || "smtm" in lower -> false
		else -> when (speakerCode()) {
			in GOOGLE_FEMALE -> true
			in GOOGLE_MALE -> false
			else -> null
		}
	}
}

/** "en-us-x-tpc-local" → "tpc". */
internal fun Voice.speakerCode(): String? = name.lowercase(Locale.ROOT).split('-').getOrNull(3)

private val GOOGLE_FEMALE = setOf(
	"sfg", "iob", "iog", "tpc", "tpf", // en-US
	"gba", "gbc", "gbg", // en-GB
	"afh", "aua", "auc", // en-AU
	"ahp", "cxx", "ena", "enc", // en-IN
)
private val GOOGLE_MALE = setOf(
	"iol", "iom", "tpd", // en-US
	"gbb", "gbd", "rjs", // en-GB
	"aub", "aud", // en-AU
	"end", "ene", // en-IN
)


/**
 * Cheap script sniff. Only tells apart the scripts that map to a different voice; anything Latin
 * falls through to the device language, which is the right answer for it.
 */
private fun guessLocale(text: String): Locale? {
	val sample = text.take(2000)
	var hiragana = 0
	var hangul = 0
	var han = 0
	var cyrillic = 0
	var arabic = 0
	for (char in sample) {
		when (Character.UnicodeScript.of(char.code)) {
			Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA -> hiragana++
			Character.UnicodeScript.HANGUL -> hangul++
			Character.UnicodeScript.HAN -> han++
			Character.UnicodeScript.CYRILLIC -> cyrillic++
			Character.UnicodeScript.ARABIC -> arabic++
			else -> Unit
		}
	}
	return when {
		hiragana > 0 -> Locale.JAPANESE
		hangul > han -> Locale.KOREAN
		han > 0 -> Locale.CHINESE
		cyrillic > sample.length / 4 -> Locale.forLanguageTag("ru")
		arabic > sample.length / 4 -> Locale.forLanguageTag("ar")
		else -> null
	}
}

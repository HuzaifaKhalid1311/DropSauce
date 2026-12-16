package org.koitharu.kotatsu.main.ui

import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.plus
import org.koitharu.kotatsu.core.exceptions.EmptyHistoryException
import org.koitharu.kotatsu.core.github.AppUpdateRepository
import org.koitharu.kotatsu.core.github.AppVersion
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.prefs.observeAsFlow
import org.koitharu.kotatsu.core.prefs.observeAsStateFlow
import org.koitharu.kotatsu.core.ui.BaseViewModel
import org.koitharu.kotatsu.core.util.ext.MutableEventFlow
import org.koitharu.kotatsu.core.util.ext.call
import org.koitharu.kotatsu.extensions.install.ExtensionUpdateWorker
import org.koitharu.kotatsu.history.data.HistoryRepository
import org.koitharu.kotatsu.main.domain.ReadingResumeEnabledUseCase
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.settings.about.AppUpdateWorker
import org.koitharu.kotatsu.settings.sources.catalog.ExtensionStoreManager
import org.koitharu.kotatsu.tracker.domain.TrackingRepository
import javax.inject.Inject

@HiltViewModel
class MainViewModel @Inject constructor(
	private val historyRepository: HistoryRepository,
	private val appUpdateRepository: AppUpdateRepository,
	trackingRepository: TrackingRepository,
	private val settings: AppSettings,
	readingResumeEnabledUseCase: ReadingResumeEnabledUseCase,
	private val extensionStoreManager: ExtensionStoreManager,
	private val extensionUpdateScheduler: ExtensionUpdateWorker.Scheduler,
	private val appUpdateScheduler: AppUpdateWorker.Scheduler,
) : BaseViewModel() {

	val hasExtensionUpdates: StateFlow<Boolean> = extensionStoreManager.hasUpdates.onEach { hasUpdates ->
		if (hasUpdates && settings.isAutoUpdateExtensionsEnabled) {
			extensionUpdateScheduler.startNow()
		}
	}.flowOn(Dispatchers.IO)
		.stateIn(
			scope = viewModelScope + Dispatchers.IO,
			started = SharingStarted.WhileSubscribed(5000),
			initialValue = false
		)

	init {
		launchJob(Dispatchers.IO) {
			extensionStoreManager.initialize()
		}
	}

	val onOpenReader = MutableEventFlow<Manga>()
	val onOpenLastDetails = MutableEventFlow<Manga>()

	val isResumeEnabled = readingResumeEnabledUseCase()
		.withErrorHandling()
		.stateIn(
			scope = viewModelScope + Dispatchers.Default,
			started = SharingStarted.WhileSubscribed(5000),
			initialValue = false,
		)

	val appUpdate = appUpdateRepository.observeAvailableUpdate()

	/** An update that installs by itself isn't worth asking about. */
	fun shouldPromptUpdate(update: AppVersion): Boolean =
		update.name != settings.dismissedUpdateVersion && !appUpdateScheduler.isInstalledSilently(update)

	// A negative counter renders as a plain dot (see MainNavigationDelegate.setCounter), which is what
	// the "dot instead of a count" preference asks for.
	val feedCounter = combine(
		trackingRepository.observeUnreadUpdatesCount(),
		settings.observeAsFlow(AppSettings.KEY_FEED_COUNTER_DOT) { isFeedCounterAsDot },
	) { counter, asDot ->
		if (asDot && counter > 0) -1 else counter
	}
		.withErrorHandling()
		.stateIn(viewModelScope + Dispatchers.Default, SharingStarted.Lazily, 0)

	val isBottomNavPinned = settings.observeAsFlow(
		AppSettings.KEY_NAV_PINNED,
	) {
		isNavBarPinned
	}.flowOn(Dispatchers.Default)

	val isIncognitoModeEnabled = settings.observeAsStateFlow(
		scope = viewModelScope + Dispatchers.Default,
		key = AppSettings.KEY_INCOGNITO_MODE,
		valueProducer = { isIncognitoModeEnabled },
	)

	init {
		launchJob {
			val update = appUpdateRepository.fetchUpdate()
			if (update != null && appUpdateScheduler.isInstalledSilently(update)) {
				appUpdateScheduler.startNow()
			}
		}
	}

	fun openLastReader() {
		launchLoadingJob(Dispatchers.Default) {
			val manga = historyRepository.getLastOrNull() ?: throw EmptyHistoryException()
			onOpenReader.call(manga)
		}
	}

	fun openLastDetails() {
		launchLoadingJob(Dispatchers.Default) {
			val manga = historyRepository.getLastOrNull() ?: throw EmptyHistoryException()
			onOpenLastDetails.call(manga)
		}
	}

	fun setIncognitoMode(isEnabled: Boolean) {
		settings.isIncognitoModeEnabled = isEnabled
	}
}

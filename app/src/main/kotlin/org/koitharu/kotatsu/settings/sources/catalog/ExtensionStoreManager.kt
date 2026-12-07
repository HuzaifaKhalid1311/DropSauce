package org.koitharu.kotatsu.settings.sources.catalog

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.prefs.observeAsFlow
import org.koitharu.kotatsu.mihon.MihonExtensionLoader
import org.koitharu.kotatsu.mihon.MihonExtensionManager
import org.koitharu.kotatsu.mihon.model.MihonExtensionInfo
import java.net.URI
import javax.inject.Inject
import javax.inject.Singleton

enum class StoreHealth {
	CHECKING,
	AVAILABLE,
	UNAVAILABLE,
}

data class ExtensionStoreState(
	val store: ExtensionStoreRecord,
	val health: StoreHealth,
	val catalog: List<ExternalExtensionRepoEntry> = emptyList(),
	val error: Throwable? = null,
) {
	val catalogByPackage: Map<String, ExternalExtensionRepoEntry> by lazy(LazyThreadSafetyMode.PUBLICATION) {
		HashMap<String, ExternalExtensionRepoEntry>(catalog.size).apply {
			for (entry in catalog) {
				putIfAbsent(entry.packageName, entry)
			}
		}
	}

	val sourceIndex: Map<Long, Pair<String, String>> by lazy(LazyThreadSafetyMode.PUBLICATION) {
		HashMap<Long, Pair<String, String>>().apply {
			for (entry in catalog) {
				val fallbackName = extensionDisplayName(entry.name)
				for (src in entry.sources) {
					val sid = src.id.toLongOrNull() ?: continue
					putIfAbsent(sid, entry.packageName to src.name.ifBlank { fallbackName })
				}
			}
		}
	}
}

@Singleton
class ExtensionStoreManager @Inject constructor(
	@ApplicationContext private val context: Context,
	private val registry: ExtensionStoreRegistry,
	private val repository: ExternalExtensionRepoRepository,
	private val extensionLoader: MihonExtensionLoader,
	private val extensionManager: MihonExtensionManager,
	private val settings: AppSettings,
) {

	private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
	private val mutex = Mutex()
	private val mutableStates = MutableStateFlow<List<ExtensionStoreState>>(emptyList())
	private var initialized = false
	val states: StateFlow<List<ExtensionStoreState>> = mutableStates.asStateFlow()

	private val rawUpdates: SharedFlow<Pair<Set<String>, Boolean>> = combine(
		extensionManager.installedExtensions,
		states,
		settings.observeAsFlow(AppSettings.KEY_PRIVATE_INSTALLER) { isPrivateInstallEnabled },
	) { installed, stores, privateMode ->
		val hasCatalog = stores.any { it.health == StoreHealth.AVAILABLE }
		val packages = if (hasCatalog) updatablePackages(stores, privateMode) else emptySet()
		packages to (installed.isNotEmpty() && hasCatalog)
	}.distinctUntilChanged()
		.shareIn(
			scope = scope,
			started = SharingStarted.WhileSubscribed(stopTimeoutMillis = 5_000L, replayExpirationMillis = 0L),
			replay = 1,
		)

	/** Packages that have a newer build waiting in the store that owns them. Same rules as [hasUpdates]. */
	val packagesWithUpdates: Flow<Set<String>> = rawUpdates
		.map { it.first }
		.distinctUntilChanged()

	/**
	 * Single source of truth for the "extension updates available" indicator.
	 * Both the bottom-nav dot and the Explore "Manage" button badge observe this, so they
	 * can never disagree.
	 */
	val hasUpdates: Flow<Boolean> = rawUpdates
		.map { (packages, ready) -> if (ready) packages.isNotEmpty() else settings.hasExtensionUpdates }
		.distinctUntilChanged()
		.onEach { result ->
			if (settings.hasExtensionUpdates != result) {
				settings.hasExtensionUpdates = result
			}
		}
		.flowOn(Dispatchers.IO)

	fun hasUpdateFor(packageName: String): Flow<Boolean> = packagesWithUpdates
		.map { packageName in it }
		.distinctUntilChanged()

	private fun updatablePackages(stores: List<ExtensionStoreState>, privateMode: Boolean): Set<String> {
		val mode = if (privateMode) ExtensionInstallMode.SANDBOX else ExtensionInstallMode.SYSTEM
		val storesById = stores.associateBy { it.store.id }
		val installed = extensionLoader.getInstalledExtensions(context, privateMode)
		val out = HashSet<String>()
		// Read the installed list through the loader, not the load results: attributing an extension
		// to its store needs the APK's signing fingerprints, which only this list carries. Without
		// them a sideloaded extension had no nav-bar dot while Explore showed one for it.
		for (local in installed) {
			val owner = owner(mode, local) ?: continue
			if (!owner.enabled) continue
			val state = storesById[owner.id] ?: continue
			if (state.health != StoreHealth.AVAILABLE) continue
			if (state.catalog.any { it.packageName == local.pkgName && it.isNewerThan(local) }) {
				out.add(local.pkgName)
			}
		}
		return out
	}

	suspend fun initialize(forceRefresh: Boolean = false) = mutex.withLock {
		withContext(Dispatchers.IO) {
			val migrationPerformed = ensureMigrated()
			// Drive sync can add or remove stores behind our back.
			val isStale = registry.state.stores.map { it.id } != mutableStates.value.map { it.store.id }
			if (!initialized || forceRefresh || isStale) {
				refreshLocked(shouldForceStoreRefresh(forceRefresh, migrationPerformed))
				initialized = true
			}
		}
	}

	suspend fun refresh(forceRefresh: Boolean = true) = mutex.withLock {
		withContext(Dispatchers.IO) {
			val migrationPerformed = ensureMigrated()
			refreshLocked(shouldForceStoreRefresh(forceRefresh, migrationPerformed))
			initialized = true
		}
	}

	suspend fun validateAndAdd(indexUrl: String): Result<ExtensionStoreRecord> = mutex.withLock {
		withContext(Dispatchers.IO) {
			runCatching {
				val validated = repository.validateStore(indexUrl)
				val added = validated.store.copy(id = stableExtensionStoreId(validated.store.indexUrl))
				registry.add(added).getOrThrow()
				publishState(ExtensionStoreState(added, StoreHealth.AVAILABLE, validated.catalog))
				added
			}
		}
	}

	suspend fun editStore(storeId: String, indexUrl: String): Result<ExtensionStoreRecord> = mutex.withLock {
		withContext(Dispatchers.IO) {
			runCatching {
				val current = registry.findStore(storeId) ?: error("Store not found")
				val validated = repository.validateStore(indexUrl)
				val replacement = registry.edit(current.id, validated.store).getOrThrow()
				publishState(ExtensionStoreState(replacement, StoreHealth.AVAILABLE, validated.catalog))
				replacement
			}
		}
	}

	fun removeStore(storeId: String) {
		registry.removeStore(storeId)
		syncRecords()
	}

	fun moveStore(fromIndex: Int, toIndex: Int) {
		registry.move(fromIndex, toIndex)
		syncRecords()
	}

	fun stores(): List<ExtensionStoreRecord> = registry.state.stores

	fun containsStoreUrl(indexUrl: String): Boolean = registry.containsStoreUrl(indexUrl)

	fun state(storeId: String): ExtensionStoreState? = states.value.firstOrNull { it.store.id == storeId }

	fun owner(
		mode: ExtensionInstallMode,
		extension: MihonExtensionInfo,
	): ExtensionStoreRecord? = registry.owner(mode, extension.pkgName, extension.signatures)

	fun owner(mode: ExtensionInstallMode, packageName: String): ExtensionStoreRecord? =
		registry.owner(mode, packageName)

	fun setOwner(mode: ExtensionInstallMode, packageName: String, storeId: String) =
		registry.setOwner(mode, packageName, storeId)

	fun removeOwner(mode: ExtensionInstallMode, packageName: String) {
		registry.removeOwner(mode, packageName)
		syncRecords()
	}

	private fun ensureMigrated(): Boolean {
		val systemPackages = extensionLoader.getInstalledPackageNames(context, privateMode = false)
		val sandboxPackages = extensionLoader.getInstalledPackageNames(context, privateMode = true)
		val migrated = registry.ensureMigrated(systemPackages, sandboxPackages)
		registry.reconcileOwnerships(systemPackages, sandboxPackages)
		return migrated
	}

	private suspend fun refreshLocked(forceRefresh: Boolean) {
		val previousById = mutableStates.value.associateBy { it.store.id }
		mutableStates.value = registry.state.stores.map { store ->
			previousById[store.id]?.copy(store = store, health = StoreHealth.CHECKING, error = null)
				?: ExtensionStoreState(store, StoreHealth.CHECKING)
		}
		mutableStates.value = registry.state.stores.map { store ->
			val previous = previousById[store.id]
			val fresh = runCatching { repository.validateStore(store.indexUrl, forceRefresh) }
			val fallbackPrevious = if (fresh.isFailure) {
				val cached = runCatching { repository.getCachedExtensions(store.indexUrl) }.getOrNull()
				if (cached != null) ExtensionStoreState(store, StoreHealth.AVAILABLE, cached) else previous
			} else {
				previous
			}
			fresh.fold(
				onSuccess = { validated ->
					val refreshedStore = validated.store.copy(id = store.id)
					registry.replace(refreshedStore)
					ExtensionStoreState(refreshedStore, StoreHealth.AVAILABLE, validated.catalog)
				},
				onFailure = { error ->
					storeStateAfterRefresh(store, fallbackPrevious, Result.failure(error))
				},
			)
		}
	}

	private fun publishState(state: ExtensionStoreState) {
		val byId = mutableStates.value.associateByTo(LinkedHashMap()) { it.store.id }
		byId[state.store.id] = state
		val order = registry.state.stores.map { it.id }
		mutableStates.value = order.mapNotNull(byId::get)
	}

	private fun syncRecords() {
		val previous = mutableStates.value.associateBy { it.store.id }
		mutableStates.value = registry.state.stores.map { record ->
			previous[record.id]?.copy(
				store = record,
				health = previous[record.id]?.health ?: StoreHealth.CHECKING,
				catalog = previous[record.id]?.catalog.orEmpty(),
			) ?: ExtensionStoreState(
				store = record,
				health = StoreHealth.CHECKING,
			)
		}
	}
}

fun storeStateAfterRefresh(
	store: ExtensionStoreRecord,
	previous: ExtensionStoreState?,
	result: Result<List<ExternalExtensionRepoEntry>>,
): ExtensionStoreState = when {
	result.isSuccess -> ExtensionStoreState(store, StoreHealth.AVAILABLE, result.getOrThrow())
	else -> ExtensionStoreState(
		store = store,
		health = StoreHealth.UNAVAILABLE,
		catalog = previous?.catalog.orEmpty(),
		error = result.exceptionOrNull(),
	)
}

fun shouldForceStoreRefresh(forceRefresh: Boolean, migrationPerformed: Boolean): Boolean =
	forceRefresh || migrationPerformed

fun extensionStoreDisplayLabels(stores: List<ExtensionStoreRecord>): Map<String, String> {
	val duplicateNames = stores.groupingBy { it.displayName.lowercase() }.eachCount()
	return stores.associate { store ->
		val label = if (duplicateNames.getValue(store.displayName.lowercase()) > 1) {
			val host = runCatching { URI(store.indexUrl).host }.getOrNull()
			host?.let { "${store.displayName} · $it" } ?: store.displayName
		} else {
			store.displayName
		}
		store.id to label
	}
}

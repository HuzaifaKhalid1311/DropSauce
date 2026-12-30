package org.koitharu.kotatsu.scrobbling

import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.ElementsIntoSet
import okhttp3.Authenticator
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import org.koitharu.kotatsu.BuildConfig
import org.koitharu.kotatsu.core.db.MangaDatabase
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.network.BaseHttpClient
import org.koitharu.kotatsu.core.network.CloudFlareInterceptor
import org.koitharu.kotatsu.core.network.CurlLoggingInterceptor
import org.koitharu.kotatsu.scrobbling.anilist.data.AniListAuthenticator
import org.koitharu.kotatsu.scrobbling.anilist.data.AniListInterceptor
import org.koitharu.kotatsu.scrobbling.anilist.domain.AniListScrobbler
import org.koitharu.kotatsu.scrobbling.common.data.ScrobblerStorage
import org.koitharu.kotatsu.scrobbling.common.data.TrackerRateLimitInterceptor
import org.koitharu.kotatsu.scrobbling.common.data.TrackerRateLimitRegistry
import org.koitharu.kotatsu.scrobbling.common.domain.Scrobbler
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerService
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerType
import org.koitharu.kotatsu.scrobbling.kitsu.data.KitsuAuthenticator
import org.koitharu.kotatsu.scrobbling.kitsu.data.KitsuInterceptor
import org.koitharu.kotatsu.scrobbling.kitsu.data.KitsuRepository
import org.koitharu.kotatsu.scrobbling.kitsu.domain.KitsuScrobbler
import org.koitharu.kotatsu.scrobbling.mal.data.MALAuthenticator
import org.koitharu.kotatsu.scrobbling.comick.data.ComickAuthenticator
import org.koitharu.kotatsu.scrobbling.comick.data.ComickInterceptor
import org.koitharu.kotatsu.scrobbling.comick.domain.ComickScrobbler
import org.koitharu.kotatsu.scrobbling.mal.data.MALInterceptor
import org.koitharu.kotatsu.scrobbling.mal.domain.MALScrobbler
import org.koitharu.kotatsu.scrobbling.mangabaka.data.MangaBakaAuthenticator
import org.koitharu.kotatsu.scrobbling.mangabaka.data.MangaBakaInterceptor
import org.koitharu.kotatsu.scrobbling.mangabaka.domain.MangaBakaScrobbler
import org.koitharu.kotatsu.scrobbling.shikimori.data.ShikimoriAuthenticator
import org.koitharu.kotatsu.scrobbling.shikimori.data.ShikimoriInterceptor
import org.koitharu.kotatsu.scrobbling.shikimori.domain.ShikimoriScrobbler
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object ScrobblingModule {

	@Provides
	@Singleton
	@ScrobblerType(ScrobblerService.SHIKIMORI)
	fun provideShikimoriHttpClient(
		@BaseHttpClient baseHttpClient: OkHttpClient,
		authenticator: ShikimoriAuthenticator,
		@ScrobblerType(ScrobblerService.SHIKIMORI) storage: ScrobblerStorage,
		rateLimits: TrackerRateLimitRegistry,
	): OkHttpClient = baseHttpClient.newBuilder()
		.setupTracker(ScrobblerService.SHIKIMORI, authenticator, ShikimoriInterceptor(storage), rateLimits)
		.build()

	@Provides
	@Singleton
	@ScrobblerType(ScrobblerService.MAL)
	fun provideMALHttpClient(
		@BaseHttpClient baseHttpClient: OkHttpClient,
		authenticator: MALAuthenticator,
		@ScrobblerType(ScrobblerService.MAL) storage: ScrobblerStorage,
		rateLimits: TrackerRateLimitRegistry,
	): OkHttpClient = baseHttpClient.newBuilder()
		.setupTracker(ScrobblerService.MAL, authenticator, MALInterceptor(storage), rateLimits)
		.build()

	@Provides
	@Singleton
	@ScrobblerType(ScrobblerService.ANILIST)
	fun provideAniListHttpClient(
		@BaseHttpClient baseHttpClient: OkHttpClient,
		authenticator: AniListAuthenticator,
		@ScrobblerType(ScrobblerService.ANILIST) storage: ScrobblerStorage,
		rateLimits: TrackerRateLimitRegistry,
	): OkHttpClient = baseHttpClient.newBuilder()
		.setupTracker(ScrobblerService.ANILIST, authenticator, AniListInterceptor(storage), rateLimits)
		.build()

	@Provides
	@Singleton
	@ScrobblerType(ScrobblerService.MANGABAKA)
	fun provideMangaBakaHttpClient(
		@BaseHttpClient baseHttpClient: OkHttpClient,
		authenticator: MangaBakaAuthenticator,
		@ScrobblerType(ScrobblerService.MANGABAKA) storage: ScrobblerStorage,
		rateLimits: TrackerRateLimitRegistry,
	): OkHttpClient = baseHttpClient.newBuilder()
		.setupTracker(ScrobblerService.MANGABAKA, authenticator, MangaBakaInterceptor(storage), rateLimits)
		.build()

	@Provides
	@Singleton
	@ScrobblerType(ScrobblerService.COMICK)
	fun provideComickHttpClient(
		@BaseHttpClient baseHttpClient: OkHttpClient,
		authenticator: ComickAuthenticator,
		@ScrobblerType(ScrobblerService.COMICK) storage: ScrobblerStorage,
		rateLimits: TrackerRateLimitRegistry,
	): OkHttpClient = baseHttpClient.newBuilder()
		.setupTracker(ScrobblerService.COMICK, authenticator, ComickInterceptor(storage), rateLimits)
		.build()

	@Provides
	@Singleton
	fun provideKitsuRepository(
		@ScrobblerType(ScrobblerService.KITSU) storage: ScrobblerStorage,
		database: MangaDatabase,
		authenticator: KitsuAuthenticator,
		rateLimits: TrackerRateLimitRegistry,
		settings: AppSettings,
	): KitsuRepository {
		val okHttp = OkHttpClient.Builder()
			.setupTracker(ScrobblerService.KITSU, authenticator, KitsuInterceptor(storage), rateLimits)
			.apply {
				if (BuildConfig.DEBUG) {
					addInterceptor(CurlLoggingInterceptor())
				}
			}.build()
		return KitsuRepository({ okHttp }, storage, database, settings)
	}

	@Provides
	@Singleton
	@ScrobblerType(ScrobblerService.ANILIST)
	fun provideAniListStorage(
		@ApplicationContext context: Context,
	): ScrobblerStorage = ScrobblerStorage(context, ScrobblerService.ANILIST)

	@Provides
	@Singleton
	@ScrobblerType(ScrobblerService.SHIKIMORI)
	fun provideShikimoriStorage(
		@ApplicationContext context: Context,
	): ScrobblerStorage = ScrobblerStorage(context, ScrobblerService.SHIKIMORI)

	@Provides
	@Singleton
	@ScrobblerType(ScrobblerService.MAL)
	fun provideMALStorage(
		@ApplicationContext context: Context,
	): ScrobblerStorage = ScrobblerStorage(context, ScrobblerService.MAL)

	@Provides
	@Singleton
	@ScrobblerType(ScrobblerService.KITSU)
	fun provideKitsuStorage(
		@ApplicationContext context: Context,
	): ScrobblerStorage = ScrobblerStorage(context, ScrobblerService.KITSU)

	@Provides
	@Singleton
	@ScrobblerType(ScrobblerService.MANGABAKA)
	fun provideMangaBakaStorage(
		@ApplicationContext context: Context,
	): ScrobblerStorage = ScrobblerStorage(context, ScrobblerService.MANGABAKA)

	@Provides
	@Singleton
	@ScrobblerType(ScrobblerService.COMICK)
	fun provideComickStorage(
		@ApplicationContext context: Context,
	): ScrobblerStorage = ScrobblerStorage(context, ScrobblerService.COMICK)

	@Provides
	@ElementsIntoSet
	fun provideScrobblers(
		shikimoriScrobbler: ShikimoriScrobbler,
		aniListScrobbler: AniListScrobbler,
		malScrobbler: MALScrobbler,
		kitsuScrobbler: KitsuScrobbler,
		mangaBakaScrobbler: MangaBakaScrobbler,
		comickScrobbler: ComickScrobbler,
	): Set<@JvmSuppressWildcards Scrobbler> = setOf(
		shikimoriScrobbler,
		aniListScrobbler,
		malScrobbler,
		kitsuScrobbler,
		mangaBakaScrobbler,
		comickScrobbler,
	)

	/** Signs the requests in with [interceptor] and keeps them within the limits of [service]. */
	private fun OkHttpClient.Builder.setupTracker(
		service: ScrobblerService,
		authenticator: Authenticator,
		interceptor: Interceptor,
		rateLimits: TrackerRateLimitRegistry,
	) = authenticator(authenticator)
		.addInterceptor(interceptor)
		.addInterceptor(TrackerRateLimitInterceptor(rateLimits.limiter(service)))
		.addInterceptor(CloudFlareInterceptor())
}

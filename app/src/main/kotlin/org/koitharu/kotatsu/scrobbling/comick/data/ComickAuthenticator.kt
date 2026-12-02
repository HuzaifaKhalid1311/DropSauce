package org.koitharu.kotatsu.scrobbling.comick.data

import org.koitharu.kotatsu.scrobbling.common.data.ScrobblerAuthenticator
import org.koitharu.kotatsu.scrobbling.common.data.ScrobblerStorage
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerService
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerType
import javax.inject.Inject
import javax.inject.Provider

/** Comick access tokens last 15 minutes, so a 401 usually just means it's time to refresh. */
class ComickAuthenticator @Inject constructor(
	@ScrobblerType(ScrobblerService.COMICK) storage: ScrobblerStorage,
	repositoryProvider: Provider<ComickRepository>,
) : ScrobblerAuthenticator(storage, repositoryProvider)

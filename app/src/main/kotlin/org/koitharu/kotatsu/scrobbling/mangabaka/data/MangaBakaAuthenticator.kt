package org.koitharu.kotatsu.scrobbling.mangabaka.data

import org.koitharu.kotatsu.scrobbling.common.data.ScrobblerAuthenticator
import org.koitharu.kotatsu.scrobbling.common.data.ScrobblerStorage
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerService
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerType
import javax.inject.Inject
import javax.inject.Provider

class MangaBakaAuthenticator @Inject constructor(
	@ScrobblerType(ScrobblerService.MANGABAKA) storage: ScrobblerStorage,
	repositoryProvider: Provider<MangaBakaRepository>,
) : ScrobblerAuthenticator(storage, repositoryProvider)

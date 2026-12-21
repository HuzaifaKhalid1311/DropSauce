package org.koitharu.kotatsu.settings.discord

enum class TokenState {

	EMPTY, REQUIRED, INVALID, VALID, CHECKING,

	/** No token set, and the Discord app on this device can show the presence instead */
	NOT_REQUIRED,
}

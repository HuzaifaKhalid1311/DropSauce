package org.koitharu.kotatsu.scrobbling.kitsu.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.os.Bundle
import androidx.core.net.toUri
import org.koitharu.kotatsu.core.ui.compose.CollapsingComposeActivity
import org.koitharu.kotatsu.parsers.util.urlEncoded

class KitsuAuthActivity : CollapsingComposeActivity() {

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		setPageContent { bottomInset ->
			KitsuAuthScreen(bottomInset = bottomInset, onSignIn = ::continueAuth)
		}
	}

	@SuppressLint("UnsafeImplicitIntentLaunch")
	private fun continueAuth(email: String, password: String) {
		val url = "kotatsu://kitsu-auth?code=" + "$email;$password".urlEncoded()
		val intent = Intent(Intent.ACTION_VIEW, url.toUri())
		startActivity(intent)
		finishAfterTransition()
	}
}

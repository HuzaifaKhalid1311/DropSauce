package org.koitharu.kotatsu.scrobbling.mangaupdates.ui

import android.os.Bundle
import android.view.View
import android.widget.FrameLayout
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowInsetsCompat
import androidx.viewbinding.ViewBinding
import dagger.hilt.android.AndroidEntryPoint
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.ui.BaseActivity
import org.koitharu.kotatsu.core.util.ext.getDisplayMessage
import org.koitharu.kotatsu.core.util.ext.observeEvent
import org.koitharu.kotatsu.settings.compose.DropSauceTheme

/** MangaUpdates has no browser OAuth flow, so sign-in happens directly with username and password here. */
@AndroidEntryPoint
class MangaUpdatesAuthActivity : BaseActivity<ViewBinding>() {

	private val viewModel by viewModels<MangaUpdatesAuthViewModel>()

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		val composeView = ComposeView(this).apply {
			setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
			setContent {
				DropSauceTheme {
					val isLoading by viewModel.isLoading.collectAsState()
					val error by viewModel.error.collectAsState()
					val resources = LocalContext.current.resources
					MangaUpdatesAuthScreen(
						isLoading = isLoading,
						errorMessage = error?.getDisplayMessage(resources),
						onClearError = viewModel::clearError,
						onSignIn = viewModel::signIn,
						onClose = ::finish,
					)
				}
			}
		}
		// Wrap ComposeView so BaseActivity's root inset listener doesn't override Compose's own insets
		val container = FrameLayout(this).apply {
			addView(
				composeView,
				FrameLayout.LayoutParams(
					FrameLayout.LayoutParams.MATCH_PARENT,
					FrameLayout.LayoutParams.MATCH_PARENT,
				),
			)
		}
		setContentView(ViewBinding { container })
		viewModel.onSignedIn.observeEvent(this) {
			finishAfterTransition()
		}
	}

	override fun onApplyWindowInsets(v: View, insets: WindowInsetsCompat): WindowInsetsCompat = insets
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MangaUpdatesAuthScreen(
	isLoading: Boolean,
	errorMessage: String?,
	onClearError: () -> Unit,
	onSignIn: (username: String, password: String) -> Unit,
	onClose: () -> Unit,
) {
	var username by rememberSaveable { mutableStateOf("") }
	var password by rememberSaveable { mutableStateOf("") }
	var passwordVisible by rememberSaveable { mutableStateOf(false) }
	val passwordFocus = remember { FocusRequester() }
	val canSubmit = !isLoading && username.isNotBlank() && password.isNotEmpty()

	Scaffold(
		containerColor = MaterialTheme.colorScheme.background,
		topBar = {
			TopAppBar(
				title = {},
				navigationIcon = {
					IconButton(onClick = onClose, enabled = !isLoading) {
						Icon(
							painter = painterResource(R.drawable.ic_close),
							contentDescription = stringResource(android.R.string.cancel),
						)
					}
				},
				colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
			)
		},
	) { innerPadding ->
		Box(
			modifier = Modifier
				.fillMaxSize()
				.padding(innerPadding)
				.imePadding()
				.verticalScroll(rememberScrollState())
				.padding(horizontal = 24.dp, vertical = 16.dp),
			contentAlignment = Alignment.TopCenter,
		) {
			Column(
				modifier = Modifier
					.fillMaxWidth()
					.widthIn(max = 420.dp),
				horizontalAlignment = Alignment.CenterHorizontally,
			) {
				Icon(
					painter = painterResource(R.drawable.ic_mangaupdates),
					contentDescription = null,
					tint = MaterialTheme.colorScheme.primary,
					modifier = Modifier.size(44.dp),
				)
				Spacer(Modifier.height(16.dp))
				Text(
					text = stringResource(R.string.mangaupdates),
					style = MaterialTheme.typography.headlineSmall,
					fontWeight = FontWeight.SemiBold,
					color = MaterialTheme.colorScheme.onBackground,
					textAlign = TextAlign.Center,
				)
				Spacer(Modifier.height(8.dp))
				Text(
					text = stringResource(R.string.mangaupdates_login_hint),
					style = MaterialTheme.typography.bodyMedium,
					color = MaterialTheme.colorScheme.onSurfaceVariant,
					textAlign = TextAlign.Center,
				)
				Spacer(Modifier.height(28.dp))
				OutlinedTextField(
					value = username,
					onValueChange = {
						if (it.length <= FIELD_MAX_LENGTH) {
							username = it
							if (errorMessage != null) onClearError()
						}
					},
					modifier = Modifier.fillMaxWidth(),
					label = { Text(stringResource(R.string.username)) },
					singleLine = true,
					enabled = !isLoading,
					isError = errorMessage != null,
					shape = RoundedCornerShape(20.dp),
					keyboardOptions = KeyboardOptions(
						keyboardType = KeyboardType.Text,
						imeAction = ImeAction.Next,
					),
					keyboardActions = KeyboardActions(
						onNext = { passwordFocus.requestFocus() },
					),
				)
				Spacer(Modifier.height(12.dp))
				OutlinedTextField(
					value = password,
					onValueChange = {
						if (it.length <= FIELD_MAX_LENGTH) {
							password = it
							if (errorMessage != null) onClearError()
						}
					},
					modifier = Modifier
						.fillMaxWidth()
						.focusRequester(passwordFocus),
					label = { Text(stringResource(R.string.password)) },
					singleLine = true,
					enabled = !isLoading,
					isError = errorMessage != null,
					shape = RoundedCornerShape(20.dp),
					visualTransformation = if (passwordVisible) {
						VisualTransformation.None
					} else {
						PasswordVisualTransformation()
					},
					trailingIcon = {
						IconButton(onClick = { passwordVisible = !passwordVisible }) {
							Icon(
								painter = painterResource(
									if (passwordVisible) R.drawable.ic_visibility_off else R.drawable.ic_visibility,
								),
								contentDescription = null,
							)
						}
					},
					keyboardOptions = KeyboardOptions(
						keyboardType = KeyboardType.Password,
						imeAction = ImeAction.Done,
					),
					keyboardActions = KeyboardActions(
						onDone = {
							if (canSubmit) onSignIn(username, password)
						},
					),
				)
				if (errorMessage != null) {
					Spacer(Modifier.height(12.dp))
					Text(
						text = errorMessage,
						style = MaterialTheme.typography.bodySmall,
						color = MaterialTheme.colorScheme.error,
						modifier = Modifier.fillMaxWidth(),
					)
				}
				Spacer(Modifier.height(24.dp))
				Button(
					onClick = { onSignIn(username, password) },
					enabled = canSubmit,
					modifier = Modifier
						.fillMaxWidth()
						.height(52.dp),
				) {
					if (isLoading) {
						CircularProgressIndicator(
							modifier = Modifier.size(20.dp),
							strokeWidth = 2.dp,
							color = MaterialTheme.colorScheme.onSurfaceVariant,
						)
					} else {
						Text(stringResource(R.string.sign_in))
					}
				}
			}
		}
	}
}

private const val FIELD_MAX_LENGTH = 512

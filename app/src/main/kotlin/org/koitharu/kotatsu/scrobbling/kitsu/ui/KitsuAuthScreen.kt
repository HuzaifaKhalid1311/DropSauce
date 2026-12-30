package org.koitharu.kotatsu.scrobbling.kitsu.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.maxLength
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalAutofillManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.ui.list.fastscroll.ListMarginEnd
import org.koitharu.kotatsu.core.ui.list.fastscroll.ListMarginStart
import org.koitharu.kotatsu.core.ui.topbar.topBarScrollConnection
import com.google.android.material.R as materialR

private const val MAX_INPUT_LENGTH = 512
private val regexEmail = Regex("^[A-Z0-9._%+-]+@[A-Z0-9.-]+\\.[A-Z]{2,6}$", RegexOption.IGNORE_CASE)

/** The sign-in form. The button follows the fields, and stays above the keyboard when they don't all fit. */
@Composable
internal fun KitsuAuthScreen(
	bottomInset: Dp,
	isLoading: Boolean,
	onSignIn: (email: String, password: String) -> Unit,
) {
	val emailState = rememberTextFieldState()
	val passwordState = rememberTextFieldState()
	val autofillManager = LocalAutofillManager.current
	val email = emailState.text.trim().toString()
	val password = passwordState.text.trim().toString()
	val canSignIn = !isLoading && regexEmail.matches(email) && password.length >= 3

	fun signIn() {
		// Lets the password manager offer to save what was typed.
		autofillManager?.commit()
		onSignIn(email, password)
	}

	BoxWithConstraints(
		modifier = Modifier
			.fillMaxSize()
			.padding(bottom = bottomInset),
		contentAlignment = Alignment.TopCenter,
	) {
		// Beside a landscape keyboard a fixed button would leave no room for the fields.
		val isButtonFixed = maxHeight >= 200.dp
		Column(
			modifier = Modifier
				.widthIn(max = 448.dp)
				.padding(start = ListMarginStart, end = ListMarginEnd),
		) {
			Column(
				modifier = Modifier
					.weight(1f, fill = false)
					.nestedScroll(topBarScrollConnection())
					.verticalScroll(rememberScrollState())
					.padding(top = 8.dp),
				verticalArrangement = Arrangement.spacedBy(12.dp),
			) {
				Header()
				OutlinedTextField(
					state = emailState,
					enabled = !isLoading,
					label = { Text(stringResource(R.string.email)) },
					inputTransformation = InputTransformation.maxLength(MAX_INPUT_LENGTH),
					keyboardOptions = KeyboardOptions(
						autoCorrectEnabled = false,
						keyboardType = KeyboardType.Email,
						imeAction = ImeAction.Next,
					),
					lineLimits = TextFieldLineLimits.SingleLine,
					shape = RoundedCornerShape(20.dp),
					modifier = Modifier
						.fillMaxWidth()
						.semantics { contentType = ContentType.Username + ContentType.EmailAddress },
				)
				var isPasswordVisible by rememberSaveable { mutableStateOf(false) }
				// Tells autofill by itself that it holds a password.
				OutlinedSecureTextField(
					state = passwordState,
					enabled = !isLoading,
					label = { Text(stringResource(R.string.password)) },
					trailingIcon = {
						IconToggleButton(
							checked = isPasswordVisible,
							onCheckedChange = { isPasswordVisible = it },
						) {
							Icon(
								painter = painterResource(
									if (isPasswordVisible) R.drawable.ic_visibility_off else R.drawable.ic_visibility,
								),
								contentDescription = stringResource(materialR.string.password_toggle_content_description),
							)
						}
					},
					inputTransformation = InputTransformation.maxLength(MAX_INPUT_LENGTH),
					textObfuscationMode = if (isPasswordVisible) {
						TextObfuscationMode.Visible
					} else {
						TextObfuscationMode.System
					},
					keyboardOptions = KeyboardOptions(
						autoCorrectEnabled = false,
						keyboardType = KeyboardType.Password,
						imeAction = ImeAction.Done,
					),
					onKeyboardAction = { hideKeyboard -> if (canSignIn) signIn() else hideKeyboard() },
					shape = RoundedCornerShape(20.dp),
					modifier = Modifier.fillMaxWidth(),
				)
				if (!isButtonFixed) SignInButton(canSignIn, isLoading, ::signIn)
			}
			if (isButtonFixed) SignInButton(canSignIn, isLoading, ::signIn)
		}
	}
}

@Composable
private fun Header() {
	Row(
		modifier = Modifier.padding(start = 8.dp, end = 8.dp, bottom = 4.dp),
		horizontalArrangement = Arrangement.spacedBy(16.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		Icon(
			painter = painterResource(R.drawable.ic_kitsu),
			contentDescription = null,
			tint = MaterialTheme.colorScheme.primary,
			modifier = Modifier.size(36.dp),
		)
		Text(
			text = stringResource(R.string.email_password_enter_hint),
			style = MaterialTheme.typography.bodyLarge,
			color = MaterialTheme.colorScheme.onSurfaceVariant,
		)
	}
}

@Composable
private fun SignInButton(isEnabled: Boolean, isLoading: Boolean, onClick: () -> Unit) {
	Button(
		onClick = onClick,
		enabled = isEnabled,
		shape = RoundedCornerShape(28.dp),
		modifier = Modifier
			.padding(top = 12.dp, bottom = 16.dp)
			.fillMaxWidth()
			.heightIn(min = 56.dp),
	) {
		if (isLoading) {
			CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
		} else {
			Text(
				text = stringResource(R.string.sign_in),
				style = MaterialTheme.typography.titleMedium,
			)
		}
	}
}

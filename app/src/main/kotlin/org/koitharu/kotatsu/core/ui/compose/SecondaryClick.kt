package org.koitharu.kotatsu.core.ui.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput

/** A mouse's right click, for items that otherwise react to being held. */
@Composable
fun Modifier.onSecondaryClick(key: Any?, onClick: () -> Unit): Modifier {
	val currentOnClick by rememberUpdatedState(onClick)
	return pointerInput(key) {
		awaitPointerEventScope {
			while (true) {
				val event = awaitPointerEvent()
				if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed) {
					event.changes.forEach { it.consume() }
					currentOnClick()
				}
			}
		}
	}
}

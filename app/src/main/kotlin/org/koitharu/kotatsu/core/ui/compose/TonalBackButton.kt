package org.koitharu.kotatsu.core.ui.compose

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.ui.util.PRESSED_SCALE
import org.koitharu.kotatsu.core.ui.util.SPRING_DAMPING
import org.koitharu.kotatsu.core.ui.util.SPRING_STIFFNESS
import org.koitharu.kotatsu.core.ui.util.goHome
import org.koitharu.kotatsu.core.util.ext.HapticEffect
import org.koitharu.kotatsu.core.util.ext.hapticFeedback
import androidx.appcompat.R as appcompatR

/**
 * Every top bar's back button. It magnifies while pressed, like the popups' corner button. Holding it for
 * the long-press timeout gives a firm haptic and turns the arrow into a home icon; releasing after that
 * goes to the home screen, and sliding off cancels. A plain tap still navigates up.
 */
@Composable
fun TonalBackButton(
	onClick: () -> Unit,
	modifier: Modifier = Modifier,
	@DrawableRes icon: Int = R.drawable.ic_arrow_back,
	@StringRes label: Int = appcompatR.string.abc_action_bar_up_description,
	containerColor: Color = MaterialTheme.colorScheme.surfaceContainer,
) {
	val view = LocalView.current
	var isPressed by remember { mutableStateOf(false) }
	var isArmed by remember { mutableStateOf(false) }
	val scale by animateFloatAsState(
		targetValue = if (isPressed) PRESSED_SCALE else 1f,
		animationSpec = spring(SPRING_DAMPING, SPRING_STIFFNESS),
		label = "backButtonScale",
	)
	Box(
		contentAlignment = Alignment.Center,
		modifier = modifier
			.size(46.dp)
			.graphicsLayer {
				scaleX = scale
				scaleY = scale
			}
			.clip(CircleShape)
			.background(containerColor)
			.pointerInput(view) {
				awaitEachGesture {
					awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
					isPressed = true
					try {
						val isTapOver = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
							waitForUpOrCancellation(PointerEventPass.Initial)
							true
						}
						if (isTapOver == null) {
							isArmed = true
							view.hapticFeedback(HapticEffect.HEAVY_PRESS)
							waitForUpOrCancellation(PointerEventPass.Initial)?.let {
								// Consumed, so the release doesn't also count as an ordinary click
								it.consume()
								view.goHome()
							}
						}
					} finally {
						isPressed = false
						isArmed = false
					}
				}
			}
			.clickable(role = Role.Button, onClick = onClick),
	) {
		Icon(
			painter = painterResource(if (isArmed) R.drawable.ic_back_home else icon),
			contentDescription = stringResource(label),
			tint = topBarIconColor(),
			modifier = Modifier.size(22.dp),
		)
	}
}

/** Between a top bar's buttons and the screen edge. Tablets get 8dp more. */
@Composable
fun topBarSidePadding(): Dp = if (LocalConfiguration.current.smallestScreenWidthDp >= 600) 24.dp else 16.dp

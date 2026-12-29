package org.koitharu.kotatsu.list.ui.compose

import android.content.res.Configuration
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.util.ext.getDisplayMessage
import org.koitharu.kotatsu.list.ui.model.ButtonFooter
import org.koitharu.kotatsu.list.ui.model.EmptyState
import org.koitharu.kotatsu.list.ui.model.ErrorFooter
import org.koitharu.kotatsu.list.ui.model.ErrorState
import org.koitharu.kotatsu.list.ui.model.ListModel
import org.koitharu.kotatsu.list.ui.model.LoadingFooter
import org.koitharu.kotatsu.list.ui.model.TipModel

@Composable
fun ExpressiveTipCard(
	tip: TipModel,
	onDismiss: () -> Unit,
	modifier: Modifier = Modifier,
	onPrimaryClick: (() -> Unit)? = null,
	onSecondaryClick: (() -> Unit)? = null,
) {
	val colors = MaterialTheme.colorScheme
	val hasButtons = (tip.primaryButtonText != 0 && onPrimaryClick != null) ||
		(tip.secondaryButtonText != 0 && onSecondaryClick != null)
	Surface(
		shape = MaterialTheme.shapes.extraLarge,
		color = colors.surfaceContainerHigh,
		modifier = modifier.fillMaxWidth(),
	) {
		Column(
			modifier = Modifier.padding(
				start = 16.dp,
				end = if (tip.isClosable) 8.dp else 16.dp,
				top = if (tip.isClosable) 8.dp else 16.dp,
				bottom = if (hasButtons) 10.dp else 16.dp,
			),
		) {
			Row(
				modifier = Modifier.fillMaxWidth(),
				verticalAlignment = Alignment.CenterVertically,
			) {
				if (tip.icon != 0) {
					Icon(
						painter = painterResource(tip.icon),
						contentDescription = null,
						tint = colors.onSurface,
						modifier = Modifier.size(24.dp),
					)
					Spacer(Modifier.width(12.dp))
				}
				Text(
					text = stringResource(tip.title),
					style = MaterialTheme.typography.titleMedium,
					fontWeight = FontWeight.SemiBold,
					color = colors.onSurface,
					modifier = Modifier.weight(1f),
				)
				if (tip.isClosable) {
					IconButton(
						onClick = onDismiss,
						modifier = Modifier.size(40.dp),
					) {
						Icon(
							painter = painterResource(R.drawable.ic_close),
							contentDescription = stringResource(R.string.close),
							tint = colors.onSurfaceVariant,
							modifier = Modifier.size(20.dp),
						)
					}
				}
			}
			Spacer(Modifier.height(if (tip.isClosable) 2.dp else 6.dp))
			Text(
				text = stringResource(tip.text),
				style = MaterialTheme.typography.bodyMedium,
				color = colors.onSurfaceVariant,
				modifier = Modifier.padding(end = if (tip.isClosable) 8.dp else 0.dp),
			)
			if (hasButtons) {
				Spacer(Modifier.height(8.dp))
				Row(
					modifier = Modifier
						.fillMaxWidth()
						.padding(end = if (tip.isClosable) 8.dp else 0.dp),
					horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
					verticalAlignment = Alignment.CenterVertically,
				) {
					if (tip.secondaryButtonText != 0 && onSecondaryClick != null) {
						TextButton(onClick = onSecondaryClick) {
							Text(text = stringResource(tip.secondaryButtonText))
						}
					}
					if (tip.primaryButtonText != 0 && onPrimaryClick != null) {
						FilledTonalButton(onClick = onPrimaryClick) {
							Text(text = stringResource(tip.primaryButtonText))
						}
					}
				}
			}
		}
	}
}

@Composable
fun ExpressiveEmptyState(
	state: EmptyState,
	onActionClick: () -> Unit,
	modifier: Modifier = Modifier,
) {
	val colors = MaterialTheme.colorScheme
	val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
	val showButton = state.actionStringRes != 0

	if (isLandscape) {
		Row(
			modifier = modifier.padding(horizontal = 24.dp, vertical = 16.dp),
			horizontalArrangement = Arrangement.Center,
			verticalAlignment = Alignment.CenterVertically,
		) {
			if (state.icon != 0) {
				Image(
					painter = painterResource(state.icon),
					contentDescription = null,
					modifier = Modifier.size(168.dp),
				)
				Spacer(Modifier.width(24.dp))
			}
			Column(modifier = Modifier.widthIn(max = 320.dp)) {
				Text(
					text = stringResource(state.textPrimary),
					style = MaterialTheme.typography.titleLarge,
					color = colors.onSurface,
				)
				if (state.textSecondary != 0) {
					Spacer(Modifier.height(12.dp))
					Text(
						text = stringResource(state.textSecondary),
						style = MaterialTheme.typography.bodyMedium,
						color = colors.onSurfaceVariant,
					)
				}
				if (showButton) {
					Spacer(Modifier.height(16.dp))
					FilledTonalButton(onClick = onActionClick) {
						Text(text = stringResource(state.actionStringRes))
					}
				}
			}
		}
	} else {
		Column(
			modifier = modifier.padding(horizontal = 32.dp, vertical = 24.dp),
			horizontalAlignment = Alignment.CenterHorizontally,
			verticalArrangement = Arrangement.Center,
		) {
			if (state.icon != 0) {
				Image(
					painter = painterResource(state.icon),
					contentDescription = null,
					modifier = Modifier.size(192.dp),
				)
				Spacer(Modifier.height(16.dp))
			}
			Text(
				text = stringResource(state.textPrimary),
				style = MaterialTheme.typography.titleLarge,
				color = colors.onSurface,
				textAlign = TextAlign.Center,
			)
			if (state.textSecondary != 0) {
				Spacer(Modifier.height(16.dp))
				Text(
					text = stringResource(state.textSecondary),
					style = MaterialTheme.typography.bodyMedium,
					color = colors.onSurfaceVariant,
					textAlign = TextAlign.Center,
				)
			}
			if (showButton) {
				Spacer(Modifier.height(20.dp))
				FilledTonalButton(onClick = onActionClick) {
					Text(text = stringResource(state.actionStringRes))
				}
			}
		}
	}
}

@Composable
fun ExpressiveErrorState(
	state: ErrorState,
	modifier: Modifier = Modifier,
	onRetryClick: (() -> Unit)? = null,
	onSecondaryClick: (() -> Unit)? = null,
) {
	val context = LocalContext.current
	val colors = MaterialTheme.colorScheme
	Column(
		modifier = modifier.padding(horizontal = 32.dp, vertical = 24.dp),
		horizontalAlignment = Alignment.CenterHorizontally,
		verticalArrangement = Arrangement.Center,
	) {
		if (state.icon != 0) {
			Icon(
				painter = painterResource(state.icon),
				contentDescription = null,
				tint = colors.onSurfaceVariant,
				modifier = Modifier.size(64.dp),
			)
			Spacer(Modifier.height(16.dp))
		}
		Text(
			text = state.exception.getDisplayMessage(context.resources),
			style = MaterialTheme.typography.bodyLarge,
			color = colors.onSurface,
			textAlign = TextAlign.Center,
		)
		if (state.canRetry && state.buttonText != 0 && onRetryClick != null) {
			Spacer(Modifier.height(16.dp))
			FilledTonalButton(onClick = onRetryClick) {
				Text(text = stringResource(state.buttonText))
			}
		}
		if (state.secondaryButtonText != 0 && onSecondaryClick != null) {
			TextButton(onClick = onSecondaryClick) {
				Text(text = stringResource(state.secondaryButtonText))
			}
		}
	}
}

/** Same look as History's date headers, without the folding. */
@Composable
internal fun MangaSectionLabel(text: String, modifier: Modifier = Modifier) {
	Text(
		text = text,
		style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp, lineHeight = 20.sp),
		fontWeight = FontWeight.SemiBold,
		color = MaterialTheme.colorScheme.primary,
		maxLines = 1,
		overflow = TextOverflow.Ellipsis,
		modifier = modifier
			.fillMaxWidth()
			.padding(horizontal = 10.dp, vertical = 10.dp),
	)
}

/** What follows the last card: the next page loading, its error (tap to retry) or a button. */
@Composable
internal fun MangaListFooter(footer: ListModel, onRetryClick: () -> Unit, onButtonClick: () -> Unit) {
	val colors = MaterialTheme.colorScheme
	Box(
		modifier = Modifier
			.fillMaxWidth()
			.padding(top = 6.dp),
		contentAlignment = Alignment.Center,
	) {
		when (footer) {
			is LoadingFooter -> LoadingIndicator()

			is ErrorFooter -> Column(
				modifier = Modifier
					.fillMaxWidth()
					.clip(RoundedCornerShape(CardOuterCorner))
					.clickable(onClick = onRetryClick)
					.padding(horizontal = 16.dp, vertical = 12.dp),
				horizontalAlignment = Alignment.CenterHorizontally,
			) {
				Text(
					text = footer.exception.getDisplayMessage(LocalContext.current.resources),
					style = MaterialTheme.typography.titleSmall,
					color = colors.onSurface,
					textAlign = TextAlign.Center,
				)
				Text(
					text = stringResource(R.string.tap_to_try_again),
					style = MaterialTheme.typography.bodySmall,
					color = colors.onSurfaceVariant,
				)
			}

			is ButtonFooter -> FilledTonalButton(onClick = onButtonClick, modifier = Modifier.fillMaxWidth()) {
				Text(text = stringResource(footer.textResId))
			}

			else -> Unit
		}
	}
}

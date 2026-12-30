package org.koitharu.kotatsu.image.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.davemorrissey.labs.subscaleview.SubsamplingScaleImageView
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.util.ext.getDisplayIcon
import org.koitharu.kotatsu.core.util.ext.getDisplayMessage

private val PanelShape = RoundedCornerShape(28.dp)

/** The zoomable [imageView] with its buttons floating on top, kept clear of the system [bars]. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ImageScreen(
	imageView: SubsamplingScaleImageView,
	bars: PaddingValues,
	isLoading: Boolean,
	error: Throwable?,
	isSaveEnabled: Boolean,
	onBack: () -> Unit,
	onRetry: () -> Unit,
	onSave: () -> Unit,
	onShare: () -> Unit,
	onEdit: (() -> Unit)?,
) {
	Box(Modifier.fillMaxSize()) {
		AndroidView(
			factory = { imageView },
			modifier = Modifier.fillMaxSize(),
			onRelease = { it.recycle() },
		)
		if (isLoading) {
			ContainedLoadingIndicator(Modifier.align(Alignment.Center))
		}
		if (error != null) {
			ErrorMessage(error, onRetry)
		}
		Box(
			Modifier
				.fillMaxSize()
				.padding(bars)
				.padding(16.dp),
		) {
			BackButton(onBack, Modifier.align(Alignment.TopStart))
			Row(
				modifier = Modifier
					.align(Alignment.BottomCenter)
					.shadow(1.dp, PanelShape)
					.background(MaterialTheme.colorScheme.surfaceContainer, PanelShape)
					.padding(horizontal = 8.dp, vertical = 6.dp),
				horizontalArrangement = Arrangement.spacedBy(8.dp),
				verticalAlignment = Alignment.CenterVertically,
			) {
				Button(
					onClick = onSave,
					shapes = ButtonDefaults.shapes(),
					enabled = isSaveEnabled,
					contentPadding = ButtonDefaults.SmallContentPadding,
				) {
					ButtonLabel(R.drawable.ic_save, R.string.save)
				}
				Button(
					onClick = onShare,
					shapes = ButtonDefaults.shapes(),
					enabled = isSaveEnabled,
					contentPadding = ButtonDefaults.SmallContentPadding,
				) {
					ButtonLabel(R.drawable.ic_share, R.string.share)
				}
				if (onEdit != null) {
					OutlinedButton(
						onClick = onEdit,
						shapes = ButtonDefaults.shapes(),
						contentPadding = ButtonDefaults.SmallContentPadding,
					) {
						ButtonLabel(R.drawable.ic_edit, R.string.edit)
					}
				}
			}
		}
	}
}

@Composable
private fun ButtonLabel(@DrawableRes icon: Int, @StringRes text: Int) {
	Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(ButtonDefaults.SmallIconSize))
	Spacer(Modifier.width(ButtonDefaults.IconSpacing))
	Text(stringResource(text))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BackButton(onClick: () -> Unit, modifier: Modifier) {
	val label = stringResource(R.string.back)
	TooltipBox(
		positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Below),
		tooltip = { PlainTooltip { Text(label) } },
		state = rememberTooltipState(),
		modifier = modifier,
	) {
		Surface(
			onClick = onClick,
			shape = CircleShape,
			color = MaterialTheme.colorScheme.surface,
			shadowElevation = 1.dp,
			modifier = Modifier
				.size(48.dp)
				.semantics { role = Role.Button },
		) {
			Box(contentAlignment = Alignment.Center) {
				Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = label)
			}
		}
	}
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ErrorMessage(error: Throwable, onRetry: () -> Unit) {
	Column(
		modifier = Modifier
			.fillMaxSize()
			.padding(16.dp),
		horizontalAlignment = Alignment.CenterHorizontally,
		verticalArrangement = Arrangement.Center,
	) {
		Image(painterResource(error.getDisplayIcon()), contentDescription = null)
		Spacer(Modifier.height(12.dp))
		Text(
			text = error.getDisplayMessage(LocalResources.current),
			style = MaterialTheme.typography.bodyMedium,
			textAlign = TextAlign.Center,
		)
		Spacer(Modifier.height(16.dp))
		FilledTonalButton(
			onClick = onRetry,
			shapes = ButtonDefaults.shapes(),
			contentPadding = ButtonDefaults.SmallContentPadding,
		) {
			Text(stringResource(R.string.try_again))
		}
	}
}

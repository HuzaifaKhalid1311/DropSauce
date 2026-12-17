package org.koitharu.kotatsu.settings.about

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.rememberNestedScrollInteropConnection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.list.ui.compose.ExpressiveErrorState
import org.koitharu.kotatsu.list.ui.model.ErrorState
import org.koitharu.kotatsu.settings.about.changelog.ReleaseNotes
import org.koitharu.kotatsu.settings.about.changelog.releaseSections
import org.koitharu.kotatsu.settings.compose.asHero
import kotlin.math.roundToInt

private enum class UpdateActionState {
	READY,
	DOWNLOADING,
	INSTALL,
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun AppUpdateContent(
	release: ReleaseNotes?,
	currentVersion: String,
	apkSizeText: String,
	isDownloading: Boolean,
	fetchError: ErrorState?,
	bottomInset: Dp,
	onRetryFetch: () -> Unit,
) {
	Box(
		modifier = Modifier
			.fillMaxSize()
			.nestedScroll(rememberNestedScrollInteropConnection()),
		contentAlignment = Alignment.TopCenter,
	) {
		when {
			fetchError != null && release == null -> ExpressiveErrorState(
				state = fetchError,
				modifier = Modifier.align(Alignment.Center),
				onRetryClick = onRetryFetch,
			)

			release == null -> LoadingIndicator(
				modifier = Modifier
					.align(Alignment.Center)
					.size(64.dp),
			)

			else -> {
				val dockReserve = if (isDownloading) 140.dp else 112.dp
				LazyColumn(
					modifier = Modifier
						.widthIn(max = 720.dp)
						.fillMaxSize()
						.padding(horizontal = 16.dp)
						.clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)),
					contentPadding = PaddingValues(top = 8.dp, bottom = bottomInset + dockReserve),
				) {
					item(key = "hero", contentType = "hero") {
						UpdateHero(
							release = release,
							currentVersion = currentVersion,
							apkSizeText = apkSizeText,
						)
					}
					releaseSections(release)
				}
			}
		}
	}
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun UpdateHero(
	release: ReleaseNotes,
	currentVersion: String,
	apkSizeText: String,
) {
	val colors = MaterialTheme.colorScheme
	Surface(
		shape = RoundedCornerShape(32.dp),
		color = colors.secondaryContainer,
		contentColor = colors.onSecondaryContainer,
		modifier = Modifier.fillMaxWidth(),
	) {
		Box {
			val decor = colors.onSecondaryContainer.copy(alpha = 0.12f)
			Box(
				modifier = Modifier
					.align(Alignment.CenterEnd)
					.offset(x = 32.dp, y = 12.dp)
					.size(168.dp)
					.rotate(-10f)
					.background(decor, MaterialShapes.SoftBurst.toShape()),
			)
			Icon(
				painter = painterResource(R.drawable.ic_app_update),
				contentDescription = null,
				modifier = Modifier
					.align(Alignment.CenterEnd)
					.padding(end = 24.dp)
					.offset(y = 6.dp)
					.size(60.dp),
			)
			Column(Modifier.padding(start = 24.dp, end = 120.dp, top = 28.dp, bottom = 28.dp)) {
				Text(
					text = "$currentVersion \u2192",
					style = MaterialTheme.typography.titleMedium,
					color = colors.onSecondaryContainer.copy(alpha = 0.8f),
				)
				Text(
					text = release.version,
					style = MaterialTheme.typography.displayLarge.asHero(),
					modifier = Modifier.semantics { heading() },
				)
				val meta = listOf(release.date, apkSizeText)
					.filter { it.isNotEmpty() }
					.joinToString(" \u00B7 ")
				if (meta.isNotEmpty()) {
					Text(
						text = meta,
						style = MaterialTheme.typography.bodyMedium,
						color = colors.onSecondaryContainer.copy(alpha = 0.85f),
						modifier = Modifier.padding(top = 6.dp),
					)
				}
			}
		}
	}
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun UpdateActionDock(
	isDownloading: Boolean,
	downloadProgress: Float,
	isReadyToInstall: Boolean,
	errorMessage: String?,
	bottomInset: Dp,
	onUpdateClick: () -> Unit,
	onCancelDownload: () -> Unit,
	modifier: Modifier = Modifier,
) {
	val colors = MaterialTheme.colorScheme
	val motion = MaterialTheme.motionScheme
	val actionState = when {
		isDownloading -> UpdateActionState.DOWNLOADING
		isReadyToInstall -> UpdateActionState.INSTALL
		else -> UpdateActionState.READY
	}
	Box(
		modifier = modifier
			.fillMaxWidth()
			.background(
				Brush.verticalGradient(
					0.0f to Color.Transparent,
					0.32f to colors.background.copy(alpha = 0.92f),
					1.0f to colors.background,
				),
			),
		contentAlignment = Alignment.BottomCenter,
	) {
		Column(
			modifier = Modifier
				.widthIn(max = 720.dp)
				.fillMaxWidth()
				.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = bottomInset + 16.dp),
			verticalArrangement = Arrangement.spacedBy(10.dp),
		) {
			AnimatedVisibility(
				visible = !errorMessage.isNullOrBlank(),
				enter = fadeIn(motion.fastEffectsSpec()) + expandVertically(motion.fastSpatialSpec()),
				exit = fadeOut(motion.fastEffectsSpec()) + shrinkVertically(motion.fastSpatialSpec()),
			) {
				Surface(
					shape = RoundedCornerShape(18.dp),
					color = colors.errorContainer,
					contentColor = colors.onErrorContainer,
					modifier = Modifier.fillMaxWidth(),
				) {
					Text(
						text = errorMessage.orEmpty(),
						style = MaterialTheme.typography.bodyMedium,
						modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
					)
				}
			}

			AnimatedContent(
				targetState = actionState,
				transitionSpec = {
					fadeIn(motion.defaultEffectsSpec()) togetherWith fadeOut(motion.fastEffectsSpec())
				},
				label = "updateActionState",
			) { state ->
				when (state) {
					UpdateActionState.READY -> {
						Button(
							onClick = onUpdateClick,
							shape = CircleShape,
							contentPadding = PaddingValues(horizontal = 24.dp, vertical = 16.dp),
							modifier = Modifier
								.fillMaxWidth()
								.height(56.dp),
						) {
							Icon(
								painter = painterResource(R.drawable.ic_download),
								contentDescription = null,
								modifier = Modifier.size(20.dp),
							)
							Spacer(Modifier.width(10.dp))
							Text(
								text = stringResource(R.string.update),
								style = MaterialTheme.typography.titleMedium,
								fontWeight = FontWeight.SemiBold,
							)
						}
					}

					UpdateActionState.DOWNLOADING -> {
						Surface(
							shape = RoundedCornerShape(28.dp),
							color = colors.surfaceContainerHigh,
							contentColor = colors.onSurface,
							modifier = Modifier.fillMaxWidth(),
						) {
							Column(
								modifier = Modifier
									.fillMaxWidth()
									.padding(start = 20.dp, end = 12.dp, top = 12.dp, bottom = 18.dp),
								verticalArrangement = Arrangement.spacedBy(10.dp),
							) {
								Row(
									modifier = Modifier.fillMaxWidth(),
									verticalAlignment = Alignment.CenterVertically,
								) {
									Text(
										text = stringResource(R.string.manga_downloading_),
										style = MaterialTheme.typography.titleSmall,
										fontWeight = FontWeight.SemiBold,
										modifier = Modifier.weight(1f),
									)
									if (downloadProgress > 0f) {
										Text(
											text = "${(downloadProgress.coerceIn(0f, 1f) * 100f).roundToInt()}%",
											style = MaterialTheme.typography.labelLarge.copy(
												fontFeatureSettings = "tnum",
											),
											color = colors.primary,
											fontWeight = FontWeight.SemiBold,
											modifier = Modifier.padding(end = 8.dp),
										)
									}
									FilledTonalIconButton(
										onClick = onCancelDownload,
										modifier = Modifier.size(36.dp),
									) {
										Icon(
											painter = painterResource(R.drawable.ic_close),
											contentDescription = stringResource(android.R.string.cancel),
											modifier = Modifier.size(18.dp),
										)
									}
								}
								if (downloadProgress > 0f) {
									val animatedProgress by animateFloatAsState(
										targetValue = downloadProgress.coerceIn(0f, 1f),
										animationSpec = motion.slowSpatialSpec(),
										label = "updateDownloadProgress",
									)
									LinearWavyProgressIndicator(
										progress = { animatedProgress.coerceIn(0f, 1f) },
										color = colors.primary,
										trackColor = colors.primary.copy(alpha = 0.2f),
										modifier = Modifier
											.fillMaxWidth()
											.padding(end = 8.dp),
									)
								} else {
									LinearWavyProgressIndicator(
										color = colors.primary,
										trackColor = colors.primary.copy(alpha = 0.2f),
										modifier = Modifier
											.fillMaxWidth()
											.padding(end = 8.dp),
									)
								}
							}
						}
					}

					UpdateActionState.INSTALL -> {
						Button(
							onClick = onUpdateClick,
							shape = CircleShape,
							colors = ButtonDefaults.buttonColors(
								containerColor = colors.primary,
								contentColor = colors.onPrimary,
							),
							contentPadding = PaddingValues(horizontal = 24.dp, vertical = 16.dp),
							modifier = Modifier
								.fillMaxWidth()
								.height(56.dp),
						) {
							Icon(
								painter = painterResource(R.drawable.ic_app_update),
								contentDescription = null,
								modifier = Modifier.size(20.dp),
							)
							Spacer(Modifier.width(10.dp))
							Text(
								text = stringResource(R.string.install),
								style = MaterialTheme.typography.titleMedium,
								fontWeight = FontWeight.SemiBold,
							)
						}
					}
				}
			}
		}
	}
}

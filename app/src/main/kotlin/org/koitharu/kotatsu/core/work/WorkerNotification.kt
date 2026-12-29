package org.koitharu.kotatsu.core.work

import android.app.Notification
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.PendingIntentCompat
import androidx.work.ForegroundInfo
import org.koitharu.kotatsu.R

/**
 * The quiet "working on it" notification of a background job, with a button to its notification settings.
 *
 * @param settingsRequestCode keeps the button's intent apart from the other jobs' ones
 * @param configure anything the job adds, placed before the settings button
 */
fun Context.workerForegroundInfo(
	channelId: String,
	notificationId: Int,
	title: String,
	contentIntent: Intent,
	settingsRequestCode: Int,
	configure: NotificationCompat.Builder.() -> Unit = {},
): ForegroundInfo {
	val channel = NotificationChannelCompat.Builder(channelId, NotificationManagerCompat.IMPORTANCE_LOW)
		.setName(title)
		.setShowBadge(true)
		.setVibrationEnabled(false)
		.setSound(null, null)
		.setLightsEnabled(true)
		.build()
	NotificationManagerCompat.from(this).createNotificationChannel(channel)

	val notification = NotificationCompat.Builder(this, channelId)
		.setContentTitle(title)
		.setContentIntent(PendingIntentCompat.getActivity(this, 0, contentIntent, 0, false))
		.setPriority(NotificationCompat.PRIORITY_MIN)
		.setCategory(NotificationCompat.CATEGORY_SERVICE)
		.setDefaults(0)
		.setOngoing(false)
		.setSilent(true)
		.setProgress(0, 0, true)
		.setSmallIcon(R.drawable.general_notification)
		.setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_DEFERRED)
		.apply(configure)
	val settingsIntent = Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
		.putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
		.putExtra(Settings.EXTRA_CHANNEL_ID, channelId)
	notification.addAction(
		R.drawable.ic_settings,
		getString(R.string.notifications_settings),
		PendingIntentCompat.getActivity(this, settingsRequestCode, settingsIntent, 0, false),
	)
	return dataSyncForegroundInfo(notificationId, notification.build())
}

/** A channel that never makes a sound, vibrates or blinks. */
fun Context.createQuietChannel(channelId: String, name: String, importance: Int, showBadge: Boolean = false) {
	val channel = NotificationChannelCompat.Builder(channelId, importance)
		.setName(name)
		.setShowBadge(showBadge)
		.setVibrationEnabled(false)
		.setSound(null, null)
		.setLightsEnabled(false)
		.build()
	NotificationManagerCompat.from(this).createNotificationChannel(channel)
}

/** Android 10 and up also wants to know what kind of work runs in the foreground. */
fun dataSyncForegroundInfo(notificationId: Int, notification: Notification): ForegroundInfo =
	if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
		ForegroundInfo(notificationId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
	} else {
		ForegroundInfo(notificationId, notification)
	}

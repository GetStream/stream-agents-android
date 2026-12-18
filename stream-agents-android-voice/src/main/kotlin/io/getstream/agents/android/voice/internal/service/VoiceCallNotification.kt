/*
 * Copyright (c) 2014-2026 Stream.io Inc. All rights reserved.
 *
 * Licensed under the Stream License;
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *    https://github.com/GetStream/stream-agents-android/blob/main/LICENSE
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package io.getstream.agents.android.voice.internal.service

import android.app.ActivityManager
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import io.getstream.agents.android.voice.R

/** The notification [VoiceCallService] shows while a call runs, and the channel it posts in. */
internal object VoiceCallNotification {
    /** The id the notification is shown under. */
    const val ID: Int = 0x5A6E7401

    /** The notification channel, made the first time a call starts. */
    const val CHANNEL_ID: String = "stream_agents_voice_call"

    /**
     * The ongoing call's notification, titled [title] (or a generic title when empty), which opens
     * the app when tapped. Makes the channel first if it is not there yet.
     */
    fun build(context: Context, title: String): Notification {
        ensureChannel(context)
        return NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.stream_agents_ic_call)
            .setContentTitle(
                title.ifEmpty { context.getString(R.string.stream_ai_voice_call_title) }
            )
            .setContentText(context.getString(R.string.stream_ai_voice_call_text))
            .setContentIntent(openApp(context))
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setOngoing(true)
            .setSilent(true)
            .build()
    }

    /** Quiet: the call is already on the screen when it starts, and needs no sound to say so. */
    private fun ensureChannel(context: Context) {
        val channel =
            NotificationChannelCompat.Builder(CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_LOW)
                .setName(context.getString(R.string.stream_ai_voice_call_channel))
                .setShowBadge(false)
                .build()
        NotificationManagerCompat.from(context).createNotificationChannel(channel)
    }

    /**
     * The app as it is, brought back to the front, or none if the app has nothing to show.
     *
     * Android brings a task forward untouched only for the intent the task was started with. The
     * launcher's intent is that one for an app opened from its icon, and for one opened any other
     * way, such as from a link or another app, it would put a second copy of the activity on top of
     * the call. So the intent is the one the app's task has, and the launcher's only when the app
     * has no task.
     */
    private fun openApp(context: Context): PendingIntent? {
        val running =
            try {
                context
                    .getSystemService(ActivityManager::class.java)
                    ?.appTasks
                    ?.firstOrNull()
                    ?.taskInfo
                    ?.baseIntent
            } catch (_: RuntimeException) {
                // The task went away while it was read.
                null
            }
        val open =
            running?.let { Intent(it) }
                ?: context.packageManager.getLaunchIntentForPackage(context.packageName)
        return open?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)?.let {
            PendingIntent.getActivity(
                context,
                0,
                it,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        }
    }
}

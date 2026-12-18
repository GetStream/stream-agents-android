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

import android.Manifest
import android.app.ActivityManager
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow

/** The call's microphone foreground service, its notification and its manifest entry. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VoiceCallServiceTest {

    private val app: Application = RuntimeEnvironment.getApplication()

    /** How many starts the test made, each of which [stopAll] matches with a stop. */
    private var starts = 0

    @After
    fun stopAll() {
        repeat(starts) { VoiceCallService.stop(app) }
    }

    @Test
    fun startsWhenTheMicrophoneMayBeUsed() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)

        starts++
        VoiceCallService.start(app, "Juno")

        val started = assertNotNull(shadowOf(app).nextStartedService)
        assertEquals(VoiceCallService::class.java.name, started.component?.className)
        Robolectric.buildService(VoiceCallService::class.java, started).create().startCommand(0, 1)
    }

    @Test
    fun startsNothingWithoutTheMicrophonePermission() {
        shadowOf(app).denyPermissions(Manifest.permission.RECORD_AUDIO)

        starts++
        VoiceCallService.start(app, "Juno")

        assertNull(shadowOf(app).nextStartedService)
    }

    @Test
    fun runsInTheForegroundAsAMicrophoneServiceWithTheCallsNotification() {
        val service =
            Robolectric.buildService(VoiceCallService::class.java, started("Juno"))
                .create()
                .startCommand(0, 1)
                .get()

        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE, service.foregroundServiceType)
        val shadow = shadowOf(service)
        assertFalse(shadow.isForegroundStopped)
        assertEquals(VoiceCallNotification.ID, shadow.lastForegroundNotificationId)
        val notification = assertNotNull(shadow.lastForegroundNotification)
        assertEquals(
            "Juno",
            notification.extras.getCharSequence(Notification.EXTRA_TITLE).toString(),
        )
        assertEquals(VoiceCallNotification.CHANNEL_ID, notification.channelId)
        assertTrue((notification.flags and Notification.FLAG_ONGOING_EVENT) != 0)

        val manager = app.getSystemService(NotificationManager::class.java)
        val channel =
            assertNotNull(manager.getNotificationChannel(VoiceCallNotification.CHANNEL_ID))
        assertEquals(NotificationManager.IMPORTANCE_LOW, channel.importance)
    }

    @Test
    fun anEmptyTitleShowsTheGenericOne() {
        val service =
            Robolectric.buildService(VoiceCallService::class.java, started(""))
                .create()
                .startCommand(0, 1)
                .get()

        val notification = assertNotNull(shadowOf(service).lastForegroundNotification)
        assertEquals(
            "Voice call",
            notification.extras.getCharSequence(Notification.EXTRA_TITLE).toString(),
        )
    }

    @Test
    fun stopsItselfWhenTheForegroundIsRefused() {
        val controller = Robolectric.buildService(VoiceCallService::class.java, started("Juno"))
        val service = controller.create().get()
        shadowOf(service).setThrowInStartForeground(SecurityException("refused"))

        controller.startCommand(0, 1)

        assertTrue(shadowOf(service).isStoppedBySelf)
    }

    @Test
    fun aStopBeforeTheServiceIsInTheForegroundWaitsForIt() {
        val controller = Robolectric.buildService(VoiceCallService::class.java, started("Juno"))

        stopOne()

        // Stopped now, Android would kill the app for a foreground service that never showed.
        assertNull(shadowOf(app).nextStoppedService)
        val service = controller.create().startCommand(0, 1).get()
        assertNotNull(shadowOf(service).lastForegroundNotification)
        assertTrue(shadowOf(service).isStoppedBySelf)
    }

    @Test
    fun aStopOnceInTheForegroundStopsTheService() {
        val service =
            Robolectric.buildService(VoiceCallService::class.java, started("Juno"))
                .create()
                .startCommand(0, 1)
                .get()

        stopOne()

        assertFalse(shadowOf(service).isStoppedBySelf)
        assertNotNull(shadowOf(app).nextStoppedService)
    }

    @Test
    fun aCallBeingLeftDoesNotStopTheServiceOfTheNextOne() {
        Robolectric.buildService(VoiceCallService::class.java, started("Juno"))
            .create()
            .startCommand(0, 1)
        Robolectric.buildService(VoiceCallService::class.java, started("Juno"))
            .create()
            .startCommand(0, 2)

        stopOne()
        assertNull(shadowOf(app).nextStoppedService)

        stopOne()
        assertNotNull(shadowOf(app).nextStoppedService)
    }

    @Test
    fun aStartAfterAStopKeepsTheService() {
        started("Juno")
        stopOne()
        val controller = Robolectric.buildService(VoiceCallService::class.java, started("Juno"))

        val service = controller.create().startCommand(0, 1).get()

        assertFalse(shadowOf(service).isStoppedBySelf)
    }

    @Test
    fun theAppSwipedAwayTellsTheCallsThatHoldTheService() {
        var told = 0
        val listener: () -> Unit = { told++ }
        VoiceCallService.whenTaskRemoved += listener
        val service =
            Robolectric.buildService(VoiceCallService::class.java, started("Juno"))
                .create()
                .startCommand(0, 1)
                .get()

        service.onTaskRemoved(null)
        assertEquals(1, told)

        VoiceCallService.whenTaskRemoved -= listener
        service.onTaskRemoved(null)
        assertEquals(1, told)
    }

    @Test
    fun theNotificationOpensTheAppsTaskAsItWasStartedAndAddsNoActivity() {
        // Started by its component, as from a link or another app, not from the launcher's icon.
        val started = Intent().setComponent(ComponentName(app, "com.example.CallActivity"))
        val task = Shadow.newInstanceOf(ActivityManager.AppTask::class.java)
        shadowOf(task).setTaskInfo(ActivityManager.RecentTaskInfo().apply { baseIntent = started })
        shadowOf(app.getSystemService(ActivityManager::class.java)).setAppTasks(listOf(task))

        val opens = assertNotNull(VoiceCallNotification.build(app, "").contentIntent)

        val intent = shadowOf(opens).savedIntent
        assertTrue(intent.filterEquals(started), "not the task's own intent: $intent")
        assertTrue(intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
        assertTrue(opens.isImmutable)
        assertTrue(shadowOf(opens).isActivityIntent)
    }

    @Test
    fun stopStopsTheService() {
        VoiceCallService.stop(app)

        val stopped = assertNotNull(shadowOf(app).nextStoppedService)
        assertEquals(VoiceCallService::class.java.name, stopped.component?.className)
    }

    @Test
    fun theManifestDeclaresAPrivateMicrophoneService() {
        val info =
            app.packageManager.getServiceInfo(ComponentName(app, VoiceCallService::class.java), 0)
        assertFalse(info.exported)
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE, info.foregroundServiceType)

        val requested =
            app.packageManager
                .getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS)
                .requestedPermissions
                .orEmpty()
                .toSet()
        assertTrue(Manifest.permission.FOREGROUND_SERVICE in requested)
        assertTrue(Manifest.permission.FOREGROUND_SERVICE_MICROPHONE in requested)
    }

    /** One stop, for one of the test's starts. */
    private fun stopOne() {
        starts--
        VoiceCallService.stop(app)
    }

    /** The intent [VoiceCallService.start] starts the service with, for [title]. */
    private fun started(title: String): Intent {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        starts++
        VoiceCallService.start(app, title)
        return assertNotNull(shadowOf(app).nextStartedService)
    }
}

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

@file:OptIn(InternalAgentsApi::class)

package io.getstream.agents.android.ui

import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import io.getstream.agents.android.core.InternalAgentsApi
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
internal class RememberCallDurationTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `a new connectedAt never shows the previous call's time`() {
        val earlier = SystemClock.elapsedRealtime() - 60_000L
        var connectedAt by mutableLongStateOf(earlier)
        val seen = mutableListOf<Pair<Long, Duration>>()
        compose.mainClock.autoAdvance = false
        compose.setContent {
            val at = connectedAt
            val duration = rememberCallDuration(at).value
            seen += at to duration
        }
        compose.waitForIdle()

        val now = SystemClock.elapsedRealtime()
        compose.runOnUiThread {
            connectedAt = now
            Snapshot.sendApplyNotifications()
        }
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()

        val forNewCall = seen.filter { it.first == now }.map { it.second }
        assertTrue("never composed with the new call", forNewCall.isNotEmpty())
        assertTrue(
            "showed $forNewCall for a call just connected",
            forNewCall.all { it < 1.seconds },
        )
    }
}

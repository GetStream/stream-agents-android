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

package io.getstream.agents.android.voice

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import io.getstream.agents.android.core.InternalAgentsApi
import io.getstream.agents.android.core.StreamAgents
import io.getstream.agents.android.core.User
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val SESSION =
    """{"id":"s1","call_id":"s1","call_type":"agent","user_id":"john","agent_id":"a1","state":"live","modality":"voice","created_at":"2026-09-24T04:03:19Z","text":false}"""

/** The camera preview draws only while the camera is on, which it never is off a call. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VoiceCameraPreviewTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val router = TestRouter().apply { answer = { Reply(200, SESSION) } }
    private val agents = StreamAgents(url = router.url, customerId = "acme", apiKey = "key")

    @After
    fun stop() {
        agents.close()
        router.close()
    }

    @OptIn(InternalAgentsApi::class)
    @Test
    fun drawsNothingWhileTheCameraIsOff() {
        agents.setUser(User("john"), "token")
        val voice = runBlocking { VoiceSession.resume(compose.activity, agents, "s1") }
        // Not joined: turning the camera on does nothing, and the agent is shown no frames.
        voice.setCameraEnabled(true)
        assertFalse(voice.isCameraEnabled.value)
        assertNull(voice.session.cameraFrames)

        compose.setContent {
            Box(Modifier.size(200.dp).testTag("box")) {
                VoiceCameraPreview(voice, Modifier.fillMaxSize().testTag("preview"))
            }
        }

        compose.onNodeWithTag("box").assertExists()
        compose.onNodeWithTag("preview").assertDoesNotExist()
        runBlocking { voice.session.close() }
    }
}

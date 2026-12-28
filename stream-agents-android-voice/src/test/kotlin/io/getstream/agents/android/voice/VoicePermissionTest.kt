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

import android.Manifest
import android.app.Application
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.core.app.ActivityOptionsCompat
import kotlin.test.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Asking for the microphone before a call: straight through, or through the dialog. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VoicePermissionTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val app: Application = RuntimeEnvironment.getApplication()
    private val registry = RecordingRegistry()
    private var granted = 0
    private var denied = 0
    private lateinit var request: () -> Unit

    @Before
    fun noMicrophone() {
        shadowOf(app).denyPermissions(Manifest.permission.RECORD_AUDIO)
    }

    @Test
    fun `with the microphone granted the request goes straight through`() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        show()

        compose.runOnIdle { request() }

        compose.runOnIdle { assertEquals(1 to 0, granted to denied) }
        compose.onNode(hasText("Continue")).assertDoesNotExist()
        assertEquals(emptyList(), registry.launched)
    }

    @Test
    fun `without it the dialog shows its title body and both buttons`() {
        show()

        compose.onNode(hasText("Talk to Assistant")).assertDoesNotExist()
        compose.runOnIdle { request() }

        compose.onNode(hasText("Talk to Assistant")).assertExists()
        compose
            .onNode(
                hasText(
                    "Allow microphone access so the agent can hear you. Audio is only used " +
                        "during the call."
                )
            )
            .assertExists()
        compose.onNode(hasText("Continue") and hasClickAction()).assertExists()
        compose.onNode(hasText("Not now") and hasClickAction()).assertExists()
        compose.runOnIdle { assertEquals(0 to 0, granted to denied) }
    }

    @Test
    fun `a title names the agent`() {
        show(title = "Talk to Juno")

        compose.runOnIdle { request() }

        compose.onNode(hasText("Talk to Juno")).assertExists()
        compose.onNode(hasText("Talk to Assistant")).assertDoesNotExist()
    }

    @Test
    fun `Not now calls onDenied and closes the dialog`() {
        show()
        compose.runOnIdle { request() }

        compose.onNode(hasText("Not now") and hasClickAction()).performClick()

        compose.onNode(hasText("Talk to Assistant")).assertDoesNotExist()
        compose.runOnIdle { assertEquals(0 to 1, granted to denied) }
        assertEquals(emptyList(), registry.launched)
    }

    @Test
    fun `Continue asks the system for the microphone`() {
        show()
        compose.runOnIdle { request() }

        compose.onNode(hasText("Continue") and hasClickAction()).performClick()

        compose.onNode(hasText("Talk to Assistant")).assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(listOf<Any?>(Manifest.permission.RECORD_AUDIO), registry.inputs)
            assertEquals(0 to 0, granted to denied)
            registry.dispatchResult(registry.launched.single(), true)
        }
        compose.runOnIdle { assertEquals(1 to 0, granted to denied) }
    }

    @Test
    fun `a refusal from the system calls onDenied`() {
        show()
        compose.runOnIdle { request() }
        compose.onNode(hasText("Continue") and hasClickAction()).performClick()

        compose.runOnIdle { registry.dispatchResult(registry.launched.single(), false) }

        compose.runOnIdle { assertEquals(0 to 1, granted to denied) }
    }

    private fun show(title: String? = null) {
        val owner =
            object : ActivityResultRegistryOwner {
                override val activityResultRegistry: ActivityResultRegistry = registry
            }
        compose.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                request =
                    if (title == null) {
                        rememberVoicePermissionRequest(
                            onGranted = { granted++ },
                            onDenied = { denied++ },
                        )
                    } else {
                        rememberVoicePermissionRequest(
                            onGranted = { granted++ },
                            onDenied = { denied++ },
                            title = title,
                        )
                    }
            }
        }
    }

    /** Stands in for the system: records what was asked, and the test answers it. */
    private class RecordingRegistry : ActivityResultRegistry() {
        val launched = mutableListOf<Int>()
        val inputs = mutableListOf<Any?>()

        override fun <I, O> onLaunch(
            requestCode: Int,
            contract: ActivityResultContract<I, O>,
            input: I,
            options: ActivityOptionsCompat?,
        ) {
            launched += requestCode
            inputs += input
        }
    }
}

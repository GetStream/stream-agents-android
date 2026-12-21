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

package io.getstream.agents.android.ui

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class FollowEngineTest {

    @Test
    fun theToolStepsFlagFollowsTheEngine() = runTest {
        val engineFlag = MutableStateFlow(false)
        val followed = Followed()
        followed.follow(engine(latestCarriesToolSteps = engineFlag), backgroundScope)
        testScheduler.runCurrent()
        assertFalse(followed.latestCarriesToolSteps.value)

        engineFlag.value = true
        testScheduler.runCurrent()
        assertTrue(followed.latestCarriesToolSteps.value)

        engineFlag.value = false
        testScheduler.runCurrent()
        assertFalse(followed.latestCarriesToolSteps.value)
    }

    @Test
    fun aPageOfOlderMessagesOnItsWayIsStillFollowed() = runTest {
        val engineLoading = MutableStateFlow(false)
        val followed = Followed()
        followed.follow(engine(isLoadingOlderMessages = engineLoading), backgroundScope)
        testScheduler.runCurrent()
        assertFalse(followed.isLoadingOlderMessages.value)

        engineLoading.value = true
        testScheduler.runCurrent()
        assertTrue(followed.isLoadingOlderMessages.value)

        engineLoading.value = false
        testScheduler.runCurrent()
        assertFalse(followed.isLoadingOlderMessages.value)
    }

    @Test
    fun anEngineNoLongerFollowedLeavesNeitherFlagSet() = runTest {
        val engineLoading = MutableStateFlow(true)
        val engineFlag = MutableStateFlow(true)
        val followed = Followed()
        val following =
            CoroutineScope(
                backgroundScope.coroutineContext + Job(backgroundScope.coroutineContext[Job])
            )
        followed.follow(
            engine(isLoadingOlderMessages = engineLoading, latestCarriesToolSteps = engineFlag),
            following,
        )
        testScheduler.runCurrent()
        assertTrue(followed.isLoadingOlderMessages.value)
        assertTrue(followed.latestCarriesToolSteps.value)

        following.cancel()
        forgetEngine(
            isLoadingOlderMessages = followed.isLoadingOlderMessages,
            latestCarriesToolSteps = followed.latestCarriesToolSteps,
        )
        testScheduler.runCurrent()
        assertFalse(followed.isLoadingOlderMessages.value)
        assertFalse(followed.latestCarriesToolSteps.value)
    }

    /** The flows a session's state shows, as its controller holds them. */
    private class Followed {
        val status = MutableStateFlow<ThinkingStatus>(ThinkingStatus.Idle)
        val hasOlderMessages = MutableStateFlow(false)
        val isLoadingOlderMessages = MutableStateFlow(false)
        val latestCarriesToolSteps = MutableStateFlow(false)

        fun follow(engine: ChatEngine, scope: CoroutineScope) {
            followEngine(
                engine = engine,
                scope = scope,
                onMessages = {},
                status = status,
                hasOlderMessages = hasOlderMessages,
                isLoadingOlderMessages = isLoadingOlderMessages,
                latestCarriesToolSteps = latestCarriesToolSteps,
            )
        }
    }

    private fun engine(
        isLoadingOlderMessages: MutableStateFlow<Boolean> = MutableStateFlow(false),
        latestCarriesToolSteps: MutableStateFlow<Boolean> = MutableStateFlow(false),
    ): ChatEngine =
        ChatEngine(
            messages = MutableStateFlow(emptyList()),
            status = MutableStateFlow<ThinkingStatus>(ThinkingStatus.Idle),
            hasOlderMessages = MutableStateFlow(false),
            send = { _, _, _ -> },
            stop = {},
            retry = {},
            clearError = {},
            loadOlderMessages = {},
            decideTool = { _, _ -> },
            connectTool = { _, _ -> },
            declineToolAuthorization = {},
            isLoadingOlderMessages = isLoadingOlderMessages,
            latestCarriesToolSteps = latestCarriesToolSteps,
        )
}

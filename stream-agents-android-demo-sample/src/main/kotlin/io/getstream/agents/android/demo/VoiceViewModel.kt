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

package io.getstream.agents.android.demo

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.getstream.agents.android.core.AgentsException
import io.getstream.agents.android.core.SessionOptions
import io.getstream.agents.android.core.SessionSocketState
import io.getstream.agents.android.voice.VoiceSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * A spoken conversation, held for as long as the app is open.
 *
 * Talking does two things: the router starts a session, which puts the agent on a call, and this
 * device joins it as the user `setUser` named, with the same token. The transcript comes off the
 * session socket rather than out of the call. A tool that asks first asks here, over the call, and
 * the agent waits for the answer.
 */
class VoiceViewModel(application: Application) : AndroidViewModel(application) {
    private val current = MutableStateFlow<VoiceSession?>(null)
    private val starting = MutableStateFlow(false)
    private val failed = MutableStateFlow<String?>(null)
    private var watching: Job? = null

    /** The call in progress, or null before one starts and after it ends. */
    val voice: StateFlow<VoiceSession?> = current.asStateFlow()

    val isStarting: StateFlow<Boolean> = starting.asStateFlow()

    /** Why the last call could not start, or null. */
    val failure: StateFlow<String?> = failed.asStateFlow()

    fun start() {
        if (starting.value || current.value != null) return
        starting.value = true
        failed.value = null
        viewModelScope.launch {
            try {
                val voice =
                    VoiceSession.start(
                        getApplication(),
                        Demo.agents,
                        SessionOptions(agent = Demo.AGENT_NAME, tools = Demo.tools),
                    )
                current.value = voice
                voice.join()
                // The agent leaving is the call being over, and so is the call failing, as it is
                // joined or any time after: let go of it, which takes the agent off it, and offer
                // to start another rather than leaving dead controls on screen.
                watching = launch {
                    val over =
                        voice.session.socketState
                            .filter { it.state == SessionSocketState.State.Ended }
                            .map { null }
                    val lost = merge(over, voice.failure.filterNotNull()).first()
                    // A session that ended says so as a failure too, and is not one.
                    val ended =
                        voice.session.socketState.value.state == SessionSocketState.State.Ended
                    if (lost != null && !ended) failed.value = lost.message
                    hangUp()
                }
            } catch (e: AgentsException) {
                failed.value = e.message
            } finally {
                starting.value = false
            }
        }
    }

    fun setMuted(muted: Boolean) {
        current.value?.setMuted(muted)
    }

    fun hangUp() {
        val voice = current.value ?: return
        current.value = null
        watching?.cancel()
        viewModelScope.launch { withContext(NonCancellable) { voice.end() } }
    }

    override fun onCleared() {
        val voice = current.value ?: return
        // The screen's scope is gone by now, and ending tells the router the call is over.
        CoroutineScope(Dispatchers.IO).launch { withContext(NonCancellable) { voice.end() } }
    }
}

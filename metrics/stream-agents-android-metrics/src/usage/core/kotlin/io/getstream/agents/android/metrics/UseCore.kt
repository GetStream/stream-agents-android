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

package io.getstream.agents.android.metrics

import androidx.activity.ComponentActivity
import io.getstream.agents.android.core.SessionOptions
import io.getstream.agents.android.core.StreamAgents
import io.getstream.agents.android.core.User
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch

/** Signs in, opens a session and sends a message, as an app without the UI module would. */
internal fun useCore(activity: ComponentActivity): StreamAgents {
    val agents = StreamAgents(apiKey = "key", context = activity)
    agents.setUser(User(id = "metrics"), token = "token")
    MainScope().launch {
        val session = agents.agent("metrics").sessions.create(SessionOptions())
        session.start()
        session.responses.create("Hello")
        session.conversation.collect { conversation -> println(conversation) }
    }
    return agents
}

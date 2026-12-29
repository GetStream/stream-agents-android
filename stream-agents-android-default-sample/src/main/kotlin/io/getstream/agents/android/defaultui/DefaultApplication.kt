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

package io.getstream.agents.android.defaultui

import android.app.Application
import io.getstream.agents.android.core.StreamAgents
import io.getstream.agents.android.core.User

class DefaultApplication : Application() {
    lateinit var agents: StreamAgents
        private set

    override fun onCreate() {
        super.onCreate()
        agents =
            StreamAgents(
                apiKey = BuildConfig.STREAM_API_KEY.ifBlank { "demo-key" },
                context = applicationContext,
                calls = true,
            )
        if (BuildConfig.STREAM_USER_TOKEN.isNotBlank()) {
            agents.setUser(
                user = User(id = BuildConfig.STREAM_USER_ID),
                token = BuildConfig.STREAM_USER_TOKEN,
            )
        }
    }
}

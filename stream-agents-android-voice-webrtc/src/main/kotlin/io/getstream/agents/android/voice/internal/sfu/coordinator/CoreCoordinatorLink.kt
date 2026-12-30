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

package io.getstream.agents.android.voice.internal.sfu.coordinator

import io.getstream.agents.android.core.Backend
import io.getstream.agents.android.core.InternalAgentsApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow

/**
 * The app's Stream Chat socket, when [backend] has one connected for video, as [Backend.calls] has
 * it. Read once, as the call is joined: a join never waits for a socket, and one opened later is
 * not followed. The call's end is heard from the SFU.
 */
@OptIn(InternalAgentsApi::class)
internal class CoreCoordinatorLink(backend: Backend) : CoordinatorLink {
    override val connectionId: StateFlow<String?> =
        MutableStateFlow(backend.coordinatorConnectionId()).asStateFlow()

    override val callEnded: Flow<Unit> = emptyFlow()
}

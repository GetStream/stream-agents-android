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

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow

/**
 * What the SFU client reads from a socket to Stream's coordinator: the connection id a join names
 * itself with, and the call ending. The socket is the app's one Stream client, connected for video
 * too when the app has calls, so this client opens none of its own.
 */
internal interface CoordinatorLink {
    /** The socket's connection id while it is connected, else null. */
    val connectionId: StateFlow<String?>

    /** One item each time the coordinator says the call this device is on ended. */
    val callEnded: Flow<Unit>
}

/** No coordinator socket: a join names no connection, and the call's end is heard from the SFU. */
internal object NoCoordinatorLink : CoordinatorLink {
    override val connectionId: StateFlow<String?> = MutableStateFlow<String?>(null).asStateFlow()
    override val callEnded: Flow<Unit> = emptyFlow()
}

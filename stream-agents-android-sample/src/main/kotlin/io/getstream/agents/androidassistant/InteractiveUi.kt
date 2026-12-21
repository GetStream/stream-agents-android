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

package io.getstream.agents.androidassistant

import android.content.Context

/**
 * Whether this phone's new conversations are told the agent's UI instructions.
 *
 * Off leaves them out, so the agent is expected to answer in text whatever the reply format. A
 * conversation keeps what it was started with.
 */
internal object InteractiveUi {
    private const val PREFERENCES = "juno"
    private const val KEY = "interactive_ui"

    /** The choice kept on this phone, on until it is turned off. */
    fun stored(context: Context): Boolean =
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).getBoolean(KEY, true)

    fun store(context: Context, on: Boolean) {
        context
            .getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY, on)
            .apply()
    }
}

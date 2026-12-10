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

package io.getstream.agents.android.openui.generativeui

import io.getstream.agents.android.openui.lang.OpenUIObject
import io.getstream.agents.android.openui.lang.OpenUIValue
import io.getstream.agents.android.openui.lang.ToolProvider
import io.getstream.agents.android.ui.AIUIHost

/**
 * Runs the tools of `Query()` and `Mutation()` with the host's tools, on the device. A `Query` runs
 * by itself as the UI shows, so it runs only a read-only tool; a `Mutation`, from a tap, runs any
 * of the host's. A tool the host has none of, that may not run, or that fails, throws
 * `AIUIToolException`, which the query or mutation reports.
 */
internal class HostToolProvider(private val host: AIUIHost) : ToolProvider {
    override suspend fun callTool(name: String, arguments: OpenUIObject): OpenUIValue =
        callTool(name, arguments, userInitiated = false)

    override suspend fun callTool(
        name: String,
        arguments: OpenUIObject,
        userInitiated: Boolean,
    ): OpenUIValue = openUIValue(host.runTool(name, arguments.plainValue, userInitiated))
}

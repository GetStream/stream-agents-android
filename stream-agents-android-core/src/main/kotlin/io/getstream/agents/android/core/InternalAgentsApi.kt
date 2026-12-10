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

package io.getstream.agents.android.core

/**
 * Marks internal SPI used by companion Stream Agents modules (`stream-agents-android-voice`,
 * `stream-agents-android-ui`). Not part of the stable public API for application code.
 */
@RequiresOptIn(
    level = RequiresOptIn.Level.ERROR,
    message =
        "Internal Stream Agents API for companion SDK modules. Do not call from application code.",
)
@Retention(AnnotationRetention.BINARY)
public annotation class InternalAgentsApi

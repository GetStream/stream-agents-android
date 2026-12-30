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

import kotlin.math.min

/** The [voiceLevel] above which the agent counts as speaking. */
internal const val AGENT_AUDIBLE = 0.04f

/** The [voiceLevel] above which the person counts as speaking. */
internal const val PERSON_AUDIBLE = 0.02f

/** The level from 0 to 1 the voice UI draws, for audio of [rms] from 0 to 1. */
internal fun voiceLevel(rms: Float): Float = min(1f, rms * 4.2f)

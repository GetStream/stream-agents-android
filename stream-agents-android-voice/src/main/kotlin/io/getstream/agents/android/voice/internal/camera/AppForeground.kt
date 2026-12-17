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

package io.getstream.agents.android.voice.internal.camera

import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner

/**
 * Calls [onBackground] when the app goes to the background: `ProcessLifecycleOwner`'s `ON_STOP`,
 * which it sends 700 ms after the last activity stops, so turning the screen does not count. The
 * camera is turned off there, since Android takes it from an app in the background anyway. Main
 * thread only.
 */
internal class AppForeground(private val onBackground: () -> Unit) {
    private val observer =
        object : DefaultLifecycleObserver {
            override fun onStop(owner: LifecycleOwner) = onBackground()
        }

    /** Starts listening. Starting again changes nothing. */
    fun start() {
        ProcessLifecycleOwner.get().lifecycle.addObserver(observer)
    }

    /** Stops listening. Stopping again changes nothing. */
    fun stop() {
        ProcessLifecycleOwner.get().lifecycle.removeObserver(observer)
    }
}

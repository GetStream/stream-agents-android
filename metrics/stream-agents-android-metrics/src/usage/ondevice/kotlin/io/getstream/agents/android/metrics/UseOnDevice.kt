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
import io.getstream.agents.android.ondevice.LocalModelTurn
import io.getstream.agents.android.ondevice.OnDeviceModel
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch

/** Downloads the on-device model when it can, then answers a question with it. */
internal fun useOnDevice(activity: ComponentActivity) {
    val model = OnDeviceModel(activity)
    MainScope().launch {
        if (model.status() == OnDeviceModel.Status.Downloadable) {
            model.download().collect { download -> println(download) }
        }
        model.reply("Answer briefly.", listOf(LocalModelTurn.user("Hello"))).collect { answer ->
            println(answer)
        }
        model.close()
    }
}

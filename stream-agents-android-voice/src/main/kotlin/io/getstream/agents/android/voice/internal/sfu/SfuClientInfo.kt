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

@file:OptIn(InternalAgentsApi::class)

package io.getstream.agents.android.voice.internal.sfu

import android.os.Build
import io.getstream.agents.android.core.AGENTS_SDK_VERSION
import io.getstream.agents.android.core.InternalAgentsApi
import io.getstream.agents.android.voice.internal.sfu.proto.models.ClientDetails
import io.getstream.agents.android.voice.internal.sfu.proto.models.Device
import io.getstream.agents.android.voice.internal.sfu.proto.models.OS
import io.getstream.agents.android.voice.internal.sfu.proto.models.Sdk
import io.getstream.agents.android.voice.internal.sfu.proto.models.SdkType

/**
 * Who this SDK says it is to Stream Video's servers: `stream-agents-android` and its release.
 *
 * Twirp requests carry the short [twirpHeader]; the SFU socket and the coordinator's REST carry
 * [longHeader], which adds the device. The SFU's `ClientDetails` names no SDK type
 * (`SDK_TYPE_UNSPECIFIED`): the version and the headers say who it is.
 */
internal object SfuClientInfo {
    const val PRODUCT: String = "stream-agents-android"

    /** `stream-agents-android-v<release>`. */
    fun twirpHeader(): String = "$PRODUCT-v$AGENTS_SDK_VERSION"

    /** `stream-agents-android-v<release>|os=Android <release>|api_version=<n>|device_model=<m>`. */
    fun longHeader(): String =
        longHeader(
            os = "Android ${Build.VERSION.RELEASE.orEmpty()}",
            apiLevel = Build.VERSION.SDK_INT,
            deviceModel = "${Build.MANUFACTURER.orEmpty()} ${Build.MODEL.orEmpty()}",
        )

    /**
     * [longHeader] for the device described. A field keeps printable ASCII only, since OkHttp
     * refuses any other character in a header, and no `|`, which separates the fields.
     */
    fun longHeader(os: String, apiLevel: Int, deviceModel: String): String =
        twirpHeader() +
            "|os=" +
            field(os) +
            "|api_version=" +
            apiLevel +
            "|device_model=" +
            field(deviceModel)

    /** The `client_details` of a `JoinRequest`, with the WebRTC release this module is built on. */
    fun clientDetails(webrtcVersion: String = WEBRTC_VERSION): ClientDetails {
        val (major, minor, patch) = versionParts(AGENTS_SDK_VERSION)
        return ClientDetails(
            sdk =
                Sdk(
                    type = SdkType.SDK_TYPE_UNSPECIFIED,
                    major = major,
                    minor = minor,
                    patch = patch,
                ),
            os = OS(name = "Android", version = Build.VERSION.SDK_INT.toString()),
            device =
                Device(name = "${Build.MANUFACTURER.orEmpty()} : ${Build.MODEL.orEmpty()}".trim()),
            webrtc_version = webrtcVersion,
        )
    }

    /**
     * The major, minor and patch numbers of [version], such as `0.9.3` or `0.9.4-SNAPSHOT`, with
     * anything after a number's digits left out and a missing number as `0`.
     */
    fun versionParts(version: String): Triple<String, String, String> {
        val parts =
            version.split('.').map { part -> part.takeWhile { it.isDigit() }.ifEmpty { "0" } }
        return Triple(
            parts.getOrElse(0) { "0" },
            parts.getOrElse(1) { "0" },
            parts.getOrElse(2) { "0" },
        )
    }

    private fun field(raw: String): String =
        raw.map { if (it in ' '..'~' && it != '|') it else '_' }
            .joinToString("")
            .trim()
            .ifEmpty { "unknown" }
}

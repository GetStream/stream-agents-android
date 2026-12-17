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

package io.getstream.agents.android.voice.internal.sfu.rtc

/**
 * One m-section of a session description: its media [kind] (`audio`, `video`, ...), [port] (0 is a
 * rejected section), `a=mid`, direction attribute, and the `a=msid` stream and track ids.
 */
internal data class SdpMedia(
    val kind: String,
    val port: Int?,
    val mid: String?,
    val direction: String?,
    val msidStream: String?,
    val msidTrack: String?,
) {
    /** Whether this section sends media: not rejected, and `sendonly` or `sendrecv`. */
    val sends: Boolean
        get() = port != 0 && (direction == "sendonly" || direction == "sendrecv")
}

/** Reads the m-sections of a session description. Pure: SDP text in, values out. */
internal object SdpTracks {
    fun media(sdp: String): List<SdpMedia> =
        Sdp.parse(sdp).sections.map { lines ->
            val mLine = lines.first().removePrefix("m=").split(' ')
            val msid =
                lines.firstOrNull { it.startsWith("a=msid:") }?.removePrefix("a=msid:")?.split(' ')
            SdpMedia(
                kind = mLine.getOrElse(0) { "" },
                port = mLine.getOrNull(1)?.substringBefore('/')?.toIntOrNull(),
                mid = lines.firstOrNull { it.startsWith("a=mid:") }?.removePrefix("a=mid:"),
                direction =
                    lines.firstOrNull { it.removePrefix("a=") in DIRECTIONS }?.removePrefix("a="),
                msidStream = msid?.getOrNull(0),
                msidTrack = msid?.getOrNull(1),
            )
        }

    /** The audio sections this side sends from, in order. */
    fun sentAudio(sdp: String): List<SdpMedia> =
        media(sdp).filter { it.kind == "audio" && it.sends }

    /** Whether any section carries video, accepted or not. */
    fun hasVideo(sdp: String): Boolean = media(sdp).any { it.kind == "video" }

    private val DIRECTIONS = setOf("sendrecv", "sendonly", "recvonly", "inactive")
}

/**
 * A session description cut into its session part and m-sections, as lines without their separator,
 * so a change to one line can be written back with the separator and the trailing one it had.
 */
internal class Sdp
private constructor(
    val session: List<String>,
    val sections: List<List<String>>,
    private val separator: String,
    private val trailing: Boolean,
) {
    fun write(sections: List<List<String>> = this.sections): String {
        val text = (session + sections.flatten()).joinToString(separator)
        return if (trailing) text + separator else text
    }

    companion object {
        fun parse(sdp: String): Sdp {
            val separator = if ("\r\n" in sdp) "\r\n" else "\n"
            val trailing = sdp.endsWith(separator)
            val lines = sdp.removeSuffix(separator).split(separator)
            val session = lines.takeWhile { !it.startsWith("m=") }
            val sections = mutableListOf<MutableList<String>>()
            for (line in lines.drop(session.size)) {
                if (line.startsWith("m=")) sections += mutableListOf(line)
                else sections.last() += line
            }
            return Sdp(session, sections, separator, trailing)
        }
    }
}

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
 * Asks for stereo in the subscriber's answer where the SFU offered it. WebRTC answers Opus in mono
 * even to a `stereo=1` offer, so the answer's Opus `a=fmtp` gets `stereo=1` in each audio section
 * whose mid the offer had it in. Nothing else changes.
 */
internal object StereoSdp {
    fun enable(offer: String, answer: String): String {
        val stereoMids =
            Sdp.parse(offer)
                .sections
                .filter { it.isAudio() && it.opusFmtp().any { line -> line.hasStereo() } }
                .mapNotNull { it.mid() }
                .toSet()
        if (stereoMids.isEmpty()) return answer

        val parsed = Sdp.parse(answer)
        var changed = false
        val sections =
            parsed.sections.map { section ->
                val mid = section.mid()
                if (!section.isAudio() || mid == null || mid !in stereoMids) return@map section
                val opus = section.opusPayloads()
                section.map { line ->
                    if (line.isFmtpOf(opus) && !line.hasStereo()) {
                        changed = true
                        if (line.substringAfter(' ', "").isEmpty()) "$line stereo=1"
                        else "$line;stereo=1"
                    } else {
                        line
                    }
                }
            }
        return if (changed) parsed.write(sections) else answer
    }

    private fun List<String>.isAudio() = first().startsWith("m=audio")

    private fun List<String>.mid() = firstOrNull { it.startsWith("a=mid:") }?.removePrefix("a=mid:")

    private fun List<String>.opusPayloads(): Set<String> =
        filter { it.startsWith("a=rtpmap:") }
            .filter { it.substringAfter(' ').startsWith("opus/", ignoreCase = true) }
            .map { it.removePrefix("a=rtpmap:").substringBefore(' ') }
            .toSet()

    private fun List<String>.opusFmtp(): List<String> {
        val opus = opusPayloads()
        return filter { it.isFmtpOf(opus) }
    }

    private fun String.isFmtpOf(payloads: Set<String>): Boolean =
        startsWith("a=fmtp:") && removePrefix("a=fmtp:").substringBefore(' ') in payloads

    private fun String.hasStereo(): Boolean =
        substringAfter(' ', "").split(';').any { it.trim() == "stereo=1" }
}

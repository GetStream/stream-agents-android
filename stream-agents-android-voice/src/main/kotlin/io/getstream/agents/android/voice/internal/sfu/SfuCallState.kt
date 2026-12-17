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

package io.getstream.agents.android.voice.internal.sfu

import io.getstream.agents.android.voice.internal.sfu.proto.event.SfuEvent
import io.getstream.agents.android.voice.internal.sfu.proto.models.Participant
import io.getstream.agents.android.voice.internal.sfu.proto.models.TrackType

/** Where an [SfuCall] is with the SFU. */
internal sealed interface SfuConnection {
    /** Not joined yet. */
    data object Idle : SfuConnection

    /** Asking the coordinator for an SFU, then joining it. */
    data object Joining : SfuConnection

    /** On the call: the SFU answered the join and the microphone is offered. */
    data object Connected : SfuConnection

    /**
     * The SFU was lost and is being reached again, as the same session; [attempt] counts from 1.
     */
    data class Reconnecting(val attempt: Int) : SfuConnection

    /** The join failed, or reconnecting gave up, for [cause]. */
    data class Failed(val cause: Throwable) : SfuConnection

    /** This device left, or the call ended. */
    data object Left : SfuConnection
}

/**
 * Somebody on the call, as the SFU describes them: who ([userId]), which session ([sessionId]), the
 * prefix of the media streams they send ([trackLookupPrefix]), whether they send audio, and how
 * loud they are. [isLocal] is this device.
 */
internal data class SfuParticipant(
    val sessionId: String,
    val userId: String,
    val trackLookupPrefix: String,
    val publishesAudio: Boolean,
    val audioLevel: Float,
    val isSpeaking: Boolean,
    val isLocal: Boolean,
)

/**
 * What an audio call knows: its [connection], this device's session id once it joined, and who is
 * on it, by session id.
 */
internal data class SfuCallState(
    val connection: SfuConnection = SfuConnection.Idle,
    val localSessionId: String? = null,
    val participants: Map<String, SfuParticipant> = emptyMap(),
) {
    /**
     * This state after [event]. Pure. The join's answer replaces who is on the call; participants
     * joining, changing, leaving, publishing or unpublishing audio, and audio levels update it; the
     * call ending leaves it. Every other event, video ones included, changes nothing.
     */
    fun reduce(event: SfuEvent): SfuCallState {
        event.join_response?.let { response ->
            val everyone = response.call_state?.participants.orEmpty()
            return copy(participants = everyone.associate { it.session_id to toParticipant(it) })
        }
        event.participant_joined?.participant?.let {
            return withParticipant(it)
        }
        event.participant_updated?.participant?.let {
            return withParticipant(it)
        }
        event.participant_left?.participant?.let {
            return copy(participants = participants - it.session_id)
        }
        event.track_published?.let { published ->
            if (published.type != TrackType.TRACK_TYPE_AUDIO) return this
            published.participant?.let {
                return withParticipant(it)
            }
            return audio(published.session_id, publishes = true)
        }
        event.track_unpublished?.let { unpublished ->
            if (unpublished.type != TrackType.TRACK_TYPE_AUDIO) return this
            unpublished.participant?.let {
                return withParticipant(it)
            }
            return audio(unpublished.session_id, publishes = false)
        }
        event.audio_level_changed?.let { changed ->
            var next = participants
            for (level in changed.audio_levels) {
                val known = next[level.session_id] ?: continue
                next =
                    next +
                        (level.session_id to
                            known.copy(audioLevel = level.level, isSpeaking = level.is_speaking))
            }
            return copy(participants = next)
        }
        if (event.call_ended != null) return copy(connection = SfuConnection.Left)
        return this
    }

    private fun withParticipant(participant: Participant): SfuCallState =
        copy(participants = participants + (participant.session_id to toParticipant(participant)))

    private fun audio(sessionId: String, publishes: Boolean): SfuCallState {
        val known = participants[sessionId] ?: return this
        return copy(
            participants =
                participants +
                    (sessionId to
                        known.copy(
                            publishesAudio = publishes,
                            audioLevel = if (publishes) known.audioLevel else 0f,
                            isSpeaking = publishes && known.isSpeaking,
                        ))
        )
    }

    private fun toParticipant(participant: Participant): SfuParticipant =
        SfuParticipant(
            sessionId = participant.session_id,
            userId = participant.user_id,
            trackLookupPrefix = participant.track_lookup_prefix,
            publishesAudio = TrackType.TRACK_TYPE_AUDIO in participant.published_tracks,
            audioLevel = participant.audio_level,
            isSpeaking = participant.is_speaking,
            isLocal = participant.session_id == localSessionId,
        )
}

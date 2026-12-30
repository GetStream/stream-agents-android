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

import io.getstream.agents.android.voice.internal.sfu.proto.event.AudioLevel
import io.getstream.agents.android.voice.internal.sfu.proto.event.AudioLevelChanged
import io.getstream.agents.android.voice.internal.sfu.proto.event.CallEnded
import io.getstream.agents.android.voice.internal.sfu.proto.event.ChangePublishQuality
import io.getstream.agents.android.voice.internal.sfu.proto.event.DominantSpeakerChanged
import io.getstream.agents.android.voice.internal.sfu.proto.event.JoinResponse
import io.getstream.agents.android.voice.internal.sfu.proto.event.ParticipantJoined
import io.getstream.agents.android.voice.internal.sfu.proto.event.ParticipantLeft
import io.getstream.agents.android.voice.internal.sfu.proto.event.ParticipantUpdated
import io.getstream.agents.android.voice.internal.sfu.proto.event.SfuEvent
import io.getstream.agents.android.voice.internal.sfu.proto.event.TrackPublished
import io.getstream.agents.android.voice.internal.sfu.proto.event.TrackUnpublished
import io.getstream.agents.android.voice.internal.sfu.proto.models.CallState
import io.getstream.agents.android.voice.internal.sfu.proto.models.Participant
import io.getstream.agents.android.voice.internal.sfu.proto.models.TrackType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class SfuCallStateTest {
    private val agent =
        Participant(
            user_id = "agent",
            session_id = "agent-session",
            track_lookup_prefix = "agentprefix",
            published_tracks = listOf(TrackType.TRACK_TYPE_AUDIO),
        )
    private val me =
        Participant(user_id = "juno-owner", session_id = "me", track_lookup_prefix = "meprefix")

    private val joined =
        SfuCallState(connection = SfuConnection.Connected, localSessionId = "me")
            .reduce(
                SfuEvent(
                    join_response =
                        JoinResponse(call_state = CallState(participants = listOf(agent, me)))
                )
            )

    @Test
    fun `the join's answer says who is on the call, and which of them is this device`() {
        assertEquals(setOf("agent-session", "me"), joined.participants.keys)
        val agent = assertNotNull(joined.participants["agent-session"])
        assertEquals("agent", agent.userId)
        assertEquals("agentprefix", agent.trackLookupPrefix)
        assertTrue(agent.publishesAudio)
        assertFalse(agent.isLocal)
        assertTrue(assertNotNull(joined.participants["me"]).isLocal)
        assertFalse(assertNotNull(joined.participants["me"]).publishesAudio)
        assertEquals(SfuConnection.Connected, joined.connection)
    }

    @Test
    fun `a later join answer replaces who is on the call`() {
        val again =
            joined.reduce(
                SfuEvent(
                    join_response = JoinResponse(call_state = CallState(participants = listOf(me)))
                )
            )

        assertEquals(setOf("me"), again.participants.keys)
    }

    @Test
    fun `participants join, change and leave`() {
        val other = Participant(user_id = "other", session_id = "other-session")
        val withOther =
            joined.reduce(SfuEvent(participant_joined = ParticipantJoined(participant = other)))
        assertEquals("other", withOther.participants["other-session"]?.userId)

        val renamed =
            withOther.reduce(
                SfuEvent(
                    participant_updated =
                        ParticipantUpdated(participant = other.copy(user_id = "renamed"))
                )
            )
        assertEquals("renamed", renamed.participants["other-session"]?.userId)

        val left = renamed.reduce(SfuEvent(participant_left = ParticipantLeft(participant = other)))
        assertFalse("other-session" in left.participants)
    }

    @Test
    fun `audio levels say who is speaking, and unknown sessions are skipped`() {
        val speaking =
            joined.reduce(
                SfuEvent(
                    audio_level_changed =
                        AudioLevelChanged(
                            audio_levels =
                                listOf(
                                    AudioLevel(
                                        session_id = "agent-session",
                                        level = 0.7f,
                                        is_speaking = true,
                                    ),
                                    AudioLevel(
                                        session_id = "nobody",
                                        level = 0.9f,
                                        is_speaking = true,
                                    ),
                                )
                        )
                )
            )

        val agent = assertNotNull(speaking.participants["agent-session"])
        assertTrue(agent.isSpeaking)
        assertEquals(0.7f, agent.audioLevel)
        assertFalse("nobody" in speaking.participants)
        assertFalse(assertNotNull(speaking.participants["me"]).isSpeaking)
    }

    @Test
    fun `audio published and unpublished is followed, and other tracks are not`() {
        val published =
            joined.reduce(
                SfuEvent(
                    track_published =
                        TrackPublished(session_id = "me", type = TrackType.TRACK_TYPE_AUDIO)
                )
            )
        assertTrue(assertNotNull(published.participants["me"]).publishesAudio)

        val unpublished =
            joined.reduce(
                SfuEvent(
                    track_unpublished =
                        TrackUnpublished(
                            session_id = "agent-session",
                            type = TrackType.TRACK_TYPE_AUDIO,
                        )
                )
            )
        assertFalse(assertNotNull(unpublished.participants["agent-session"]).publishesAudio)

        val video =
            joined.reduce(
                SfuEvent(
                    track_published =
                        TrackPublished(session_id = "me", type = TrackType.TRACK_TYPE_VIDEO)
                )
            )
        assertSame(joined, video)
    }

    @Test
    fun `the call ending leaves it`() {
        val ended = joined.reduce(SfuEvent(call_ended = CallEnded()))

        assertEquals(SfuConnection.Left, ended.connection)
    }

    @Test
    fun `events about video and speakers change nothing`() {
        assertSame(joined, joined.reduce(SfuEvent(change_publish_quality = ChangePublishQuality())))
        assertSame(
            joined,
            joined.reduce(
                SfuEvent(
                    dominant_speaker_changed = DominantSpeakerChanged(session_id = "agent-session")
                )
            ),
        )
        assertSame(joined, joined.reduce(SfuEvent()))
    }
}

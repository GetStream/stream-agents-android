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

import io.getstream.agents.android.core.ActiveVoiceCall
import io.getstream.agents.android.core.AgentsException
import io.getstream.agents.android.core.VoiceCallRecord.Outcome
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow

class VoiceCallRecorderTest {
    private val endedAt = Instant.fromEpochMilliseconds(1_700_000_000_000L)

    private fun call(connectedAt: Long) =
        ActiveVoiceCall(connectedAt, MutableStateFlow(false), onSetMuted = {}, onHangUp = {})

    @Test
    fun `a call left after connecting is recorded as ended with its length`() {
        val recorder = VoiceCallRecorder()
        recorder.connected(at = 1_000L, ::call)

        val record = assertNotNull(recorder.left(endedAt, now = 43_000L))

        assertEquals(Outcome.Ended, record.outcome)
        assertEquals(42.seconds, record.duration)
        assertEquals(endedAt, record.endedAt)
    }

    @Test
    fun `a call left while connecting is recorded as cancelled with no length`() {
        val record = assertNotNull(VoiceCallRecorder().left(endedAt, now = 5_000L))

        assertEquals(Outcome.Cancelled, record.outcome)
        assertNull(record.duration)
    }

    @Test
    fun `a failed call is recorded once as failed, and leaving it afterwards adds nothing`() {
        val recorder = VoiceCallRecorder()

        val record = assertNotNull(recorder.failed(IOException("no route"), endedAt, 2_000L).record)
        assertEquals(Outcome.Failed, record.outcome)
        assertNull(record.duration)

        assertNull(recorder.failed(IOException("again"), endedAt, 3_000L).record)
        assertNull(recorder.left(endedAt, 4_000L))
    }

    @Test
    fun `a rejoin keeps the first connection time`() {
        val recorder = VoiceCallRecorder()
        val first = assertNotNull(recorder.connected(at = 1_000L, ::call))

        assertNull(recorder.connected(at = 9_000L, ::call), "a rejoin made a second call")
        assertEquals(1_000L, first.connectedAt)
        assertEquals(20.seconds, recorder.left(endedAt, now = 21_000L)?.duration)
    }

    @Test
    fun `a connected call that the agent or another device ended is recorded as ended with its length`() {
        val recorder = VoiceCallRecorder()
        recorder.connected(at = 1_000L, ::call)

        val ending =
            recorder.failed(AgentsException.Configuration("the call has ended"), endedAt, 11_000L)

        val record = assertNotNull(ending.record)
        assertEquals(Outcome.Ended, record.outcome)
        assertEquals(10.seconds, record.duration)
    }

    @Test
    fun `a connected call whose socket or connection was lost is recorded as failed`() {
        val lost =
            listOf(
                AgentsException.Transport(IOException("call lost")),
                AgentsException.SocketClosed(1006, ""),
            )
        for (cause in lost) {
            val recorder = VoiceCallRecorder()
            recorder.connected(at = 1_000L, ::call)

            val record = assertNotNull(recorder.failed(cause, endedAt, 6_000L).record)

            assertEquals(Outcome.Failed, record.outcome, "$cause")
            assertEquals(5.seconds, record.duration, "$cause")
        }
    }

    @Test
    fun `a call that ended before it connected is recorded as failed`() {
        val ending =
            VoiceCallRecorder()
                .failed(AgentsException.Configuration("this session has ended"), endedAt, 1_000L)

        assertEquals(Outcome.Failed, ending.record?.outcome)
        assertNull(ending.record?.duration)
    }

    @Test
    fun `leaving takes the call off at once, and a join after it shows nothing`() {
        val recorder = VoiceCallRecorder()
        val shown = assertNotNull(recorder.connected(at = 1_000L, ::call))

        assertSame(shown, recorder.leaving())
        assertNull(recorder.leaving(), "the call was taken off twice")
        assertNull(recorder.connected(at = 2_000L, ::call), "a call was shown after the leave")
        assertEquals(Outcome.Ended, recorder.left(endedAt, 3_000L)?.outcome)
    }

    @Test
    fun `a failure takes the call off and nothing is shown after it`() {
        val recorder = VoiceCallRecorder()
        val shown = assertNotNull(recorder.connected(at = 1_000L, ::call))

        val ending =
            recorder.failed(AgentsException.Transport(IOException("lost")), endedAt, 2_000L)

        assertSame(shown, ending.detach)
        assertNull(recorder.connected(at = 3_000L, ::call))
        assertNull(recorder.leaving())
    }

    @Test
    fun `a failure once the leave began is left to the leave to record`() {
        val recorder = VoiceCallRecorder()
        recorder.connected(at = 1_000L, ::call)
        recorder.leaving()

        assertNull(recorder.failed(IOException("lost"), endedAt, 2_000L).record)
        assertEquals(Outcome.Ended, recorder.left(endedAt, 3_000L)?.outcome)
    }

    @Test
    fun `each start's record has its own id`() {
        val first = assertNotNull(VoiceCallRecorder().left(endedAt, 1_000L))
        val second = assertNotNull(VoiceCallRecorder().left(endedAt, 1_000L))

        assertNotEquals(first.id, second.id)
    }
}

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

import io.getstream.agents.android.voice.internal.sfu.coordinator.CoordinatorJoin
import io.getstream.agents.android.voice.internal.sfu.coordinator.JoinCredentials
import io.getstream.agents.android.voice.internal.sfu.coordinator.SfuJoinException
import io.getstream.piccolo.RemoteMute
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class PiccoloLinkTest {
    @Test
    fun `addresses prefer the socket and strip scheme path and query`() {
        val cases =
            mapOf(
                "ws://127.0.0.1/ws" to "127.0.0.1:80",
                "wss://edge.example/ws?key=value" to "edge.example:443",
                "http://edge.example" to "edge.example:80",
                "https://edge.example" to "edge.example:443",
                "wss://127.0.0.1:8443/ws" to "127.0.0.1:8443",
                "wss://[2001:db8::1]:7443/ws" to "[2001:db8::1]:7443",
                "ws://[::1]" to "[::1]:80",
                "" to "fallback:443",
                "not a URL" to "fallback:443",
                "wss://:123" to "fallback:443",
            )
        for ((url, expected) in cases) {
            assertEquals(expected, credentials(url).piccoloAddress())
        }
        assertFailsWith<SfuJoinException> { credentials("ws://", "/path").piccoloAddress() }
    }

    @Test
    fun `a join waits for media and remembers a mute before startup`() {
        runTest {
            val audio = TestConnection {}
            val link = link(audio)
            link.setMuted(true)
            val joining = launch { link.start() }
            runCurrent()
            assertTrue(audio.isMuted)
            assertTrue(joining.isActive)
            assertEquals(SfuConnection.Joining, link.phase)
            assertEquals("credential", audio.token())
            assertEquals("credential", audio.token())
            val events = audio.events
            events.attached(mediaCapable = true)
            joining.join()
            assertEquals(SfuConnection.Connected, link.phase)
            link.leave()
            assertEquals("", audio.token())
            assertTrue(audio.isClosed)
        }
    }

    @Test
    fun `an attachment without media is retryable`() {
        runTest {
            val audio = TestConnection { events -> events.attached(mediaCapable = false) }
            val failure = assertFailsWith<IOException> { link(audio).start() }
            assertFalse(failure is SfuJoinException)
            assertTrue(audio.isClosed)
        }
    }

    @Test
    fun `a silent SFU times out and releases the connection`() {
        runTest {
            val audio = TestConnection {}
            val link = link(audio)
            assertFailsWith<IOException> { link.start() }
            assertEquals(10_000L, currentTime)
            assertTrue(audio.isClosed)
            link.leave()
        }
    }

    @Test
    fun `abandon leave and cancellation all stop a pending attachment`() {
        runTest {
            for (action in listOf("abandon", "leave", "cancel")) {
                val audio = TestConnection {}
                val link = link(audio)
                val joining = launch { link.start() }
                runCurrent()
                when (action) {
                    "abandon" -> link.abandon()
                    "leave" -> link.leave()
                    else -> joining.cancelAndJoin()
                }
                joining.join()
                assertEquals(action == "cancel", joining.isCancelled)
                assertTrue(audio.isClosed)
                assertEquals(0L, currentTime)
                val events = audio.events
                events.attached(mediaCapable = true)
                assertEquals(SfuConnection.Left, link.phase)
                link.leave()
            }
        }
    }

    @Test
    fun `a constructor failure cannot leave a client running`() {
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val link =
                PiccoloLink(TestCoordinator(), "socket", dispatcher) { _, _, _, _ ->
                    throw UnsatisfiedLinkError("missing native library")
                }
            val failure = assertFailsWith<SfuJoinException> { link.start() }
            assertFalse(failure.isRetryable)
            assertIs<UnsatisfiedLinkError>(failure.cause)
            link.leave()
            assertEquals(SfuConnection.Left, link.phase)
        }
    }

    @Test
    fun `a native startup failure leaves no live connection`() {
        runTest {
            val audio = TestConnection { throw IllegalStateException("startup failed") }
            val link = link(audio)
            assertFailsWith<IllegalStateException> { link.start() }
            assertTrue(audio.isClosed)
            link.leave()
        }
    }

    @Test
    fun `terminal closes and device errors refuse a join or end the connected call`() {
        runTest {
            val closes =
                listOf(
                    "leave",
                    "call_ended",
                    "kicked",
                    "forbidden",
                    "unauthorized",
                    "call_full",
                    "e2ee_required",
                    "replaced",
                    "invalid",
                )
            val errors =
                listOf(
                    "e2ee_unsupported",
                    "mic_permission_denied",
                    "audio_error",
                    "audio_start_failed",
                )
            for (code in closes + errors) {
                val stop: (PiccoloEvents) -> Unit = { events ->
                    if (code in closes) {
                        events.closed(code)
                    } else {
                        events.error(code)
                    }
                }
                val rejected = TestConnection(stop)
                val failure = assertFailsWith<SfuJoinException> { link(rejected).start() }
                assertFalse(failure.isRetryable, code)
                assertTrue(rejected.isClosed)
                val audio = TestConnection()
                val link = link(audio)
                link.start()
                val events = audio.events
                stop(events)
                events.closed("unavailable")
                link.awaitEnd()
                assertNull(withTimeoutOrNull(1) { link.awaitRejoin() }, code)
                link.leave()
            }
        }
    }

    @Test
    fun `transient failures request exactly one fresh join and migrations name the edge`() {
        runTest {
            val closes =
                listOf("resume_expired", "unavailable", "stale_generation", "unspecified", "drain")
            val errors =
                listOf(
                    "media_unavailable",
                    "subscribe_failed",
                    "transport_failed",
                    "migrate_host_denied",
                )
            for (code in closes + errors) {
                val audio = TestConnection()
                val link = link(audio)
                link.start()
                val events = audio.events
                if (code in closes) {
                    events.closed(code)
                } else {
                    events.error(code)
                }
                val signal = link.awaitRejoin()
                assertIs<IOException>(signal.cause)
                val migrations = setOf("drain", "migrate_host_denied")
                assertEquals("edge-a".takeIf { code in migrations }, signal.migratingFrom, code)
                events.closed("leave")
                assertNull(withTimeoutOrNull(1) { link.awaitEnd() })
                link.leave()
            }
        }
    }

    @Test
    fun `a new token after attach retires the link even before collection starts`() {
        runTest {
            val audio = TestConnection()
            val link = link(audio)
            link.start()
            assertEquals("", audio.token())
            assertEquals("", audio.token())
            val events = audio.events
            events.closed("unauthorized")
            val signal = link.awaitRejoin()
            assertEquals("edge-a", signal.migratingFrom)
            assertNull(withTimeoutOrNull(1) { link.awaitEnd() })
            link.leave()
        }
    }

    @Test
    fun `the next join passes the draining edge to the coordinator`() {
        runTest {
            val audio = TestConnection()
            val previous = link(audio)
            previous.start()
            val events = audio.events
            events.closed("drain")
            val signal = previous.awaitRejoin()
            previous.leave()

            val coordinator = TestCoordinator()
            val next = link(TestConnection(), coordinator)
            next.join(
                callType = "agent",
                callId = "one",
                create = true,
                muted = false,
                migratingFrom = signal.migratingFrom,
            )
            assertEquals("edge-a", coordinator.previousEdge)
            next.leave()
        }
    }

    @Test
    fun `a slow mute is serialized with the latest requested state`() {
        runTest {
            val audio = TestConnection()
            val link = link(audio)
            link.start()
            audio.gate = CompletableDeferred()
            link.setMuted(true)
            runCurrent()
            link.setMuted(false)
            link.setMuted(true)
            link.setMuted(false)
            runCurrent()
            assertEquals(listOf(true), audio.changes)
            val gate = audio.gate
            gate.complete(Unit)
            runCurrent()
            assertEquals(listOf(true, false), audio.changes)
            assertFalse(audio.isMuted)
            link.leave()
        }
    }

    @Test
    fun `a remote mute overrides an unmute in flight`() {
        runTest {
            val audio = TestConnection()
            val link = link(audio)
            link.start(muted = true)
            audio.gate = CompletableDeferred()
            link.setMuted(false)
            runCurrent()
            val events = audio.events
            events.muted(RemoteMute(trackId = 1, reason = 0))
            val gate = audio.gate
            gate.complete(Unit)
            runCurrent()
            assertTrue(audio.isMuted)
            assertEquals(listOf(false, true), audio.changes)
            link.leave()
        }
    }

    @Test
    fun `a local unmute after a remote mute during startup wins`() {
        runTest {
            val audio = TestConnection {}
            val link = link(audio)
            val joining = launch { link.start() }
            runCurrent()
            val events = audio.events
            events.muted(RemoteMute(trackId = 0, reason = 0))
            runCurrent()
            assertTrue(audio.isMuted)
            link.setMuted(false)
            events.muted(RemoteMute(trackId = 2, reason = 0))
            events.attached(mediaCapable = true)
            joining.join()
            assertFalse(audio.isMuted)
            link.leave()
        }
    }

    @Test
    fun `levels and participants agree on silence speech and mute`() {
        runTest {
            val audio = TestConnection()
            val link = link(audio)
            link.start()
            audio.agentRms = 0.04f
            audio.personRms = 0.02f
            assertNull(link.agentLevel())
            assertNull(link.personLevel())
            audio.agentRms = 0.5f
            audio.personRms = 0.03f
            advanceTimeBy(101)
            assertEquals(0.5f, link.agentLevel())
            assertEquals(0.03f, link.personLevel())
            assertEquals(setOf(true, false), link.speaking())
            link.setMuted(true)
            audio.agentRms = 0f
            advanceTimeBy(101)
            assertNull(link.personLevel())
            assertEquals(emptySet(), link.speaking())
            link.leave()
            assertNull(link.agentLevel())
            val finalState = link.snapshot
            assertEquals(emptyMap(), finalState.participants)
        }
    }

    private fun TestScope.link(
        audio: TestConnection,
        coordinator: CoordinatorJoin = TestCoordinator(),
    ): PiccoloLink {
        val dispatcher = StandardTestDispatcher(testScheduler)
        return PiccoloLink(coordinator, "socket", dispatcher) { address, cid, muted, token ->
            assertEquals("edge-a:443", address)
            assertEquals("agent:one", cid)
            audio.isMuted = muted
            audio.token = token
            audio
        }
    }

    private suspend fun VoiceCall.start(muted: Boolean = false) {
        join(callType = "agent", callId = "one", create = true, muted = muted)
    }
}

private suspend fun VoiceCall.awaitEnd() {
    ended.first()
}

private suspend fun VoiceCall.awaitRejoin(): RejoinSignal = needsRejoin.first()

private val VoiceCall.snapshot: SfuCallState
    get() = state.value

private val VoiceCall.phase: SfuConnection
    get() = snapshot.connection

private fun VoiceCall.speaking(): Set<Boolean> {
    val participants = snapshot.participants
    val speakers = participants.values
    val active = speakers.filter { it.isSpeaking }
    return active.mapTo(mutableSetOf()) { it.isLocal }
}

private fun credentials(socket: String, url: String = "https://fallback/twirp") =
    JoinCredentials(
        sfuUrl = url,
        wsEndpoint = socket,
        edgeName = "edge-a",
        token = "credential",
        iceServers = emptyList(),
    )

private class TestCoordinator : CoordinatorJoin {
    var previousEdge: String? = null

    override suspend fun join(
        callType: String,
        callId: String,
        create: Boolean,
        connectionId: String?,
        migratingFrom: String?,
    ): JoinCredentials {
        previousEdge = migratingFrom
        assertEquals("socket", connectionId)
        return credentials("wss://edge-a/ws")
    }
}

private class TestConnection(
    private val start: (PiccoloEvents) -> Unit = { events -> events.attached(mediaCapable = true) }
) : PiccoloConnection {
    override var isMuted = false
    override var agentRms = 0f
    override var personRms = 0f
    lateinit var token: () -> String
    lateinit var events: PiccoloEvents
    var isClosed = false
    var gate = CompletableDeferred(Unit)
    val changes = mutableListOf<Boolean>()

    override suspend fun join(events: PiccoloEvents) {
        this.events = events
        start(events)
    }

    override suspend fun setMuted(muted: Boolean) {
        changes += muted
        gate.await()
        isMuted = muted
    }

    override suspend fun close() {
        check(!isClosed)
        isClosed = true
    }
}

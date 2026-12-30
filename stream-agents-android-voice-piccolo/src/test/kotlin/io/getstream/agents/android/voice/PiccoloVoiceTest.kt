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

package io.getstream.agents.android.voice

import io.getstream.agents.android.core.AgentsException
import io.getstream.agents.android.core.InternalAgentsApi
import io.getstream.agents.android.core.StreamAgents
import io.getstream.agents.android.core.User
import io.getstream.agents.android.voice.internal.VoiceTransports
import io.getstream.agents.android.voice.internal.sfu.PiccoloLink
import io.getstream.agents.android.voice.internal.sfu.PiccoloTransport
import io.getstream.agents.android.voice.internal.sfu.TestConnection
import io.getstream.agents.android.voice.internal.sfu.TestCoordinator
import io.getstream.agents.android.voice.transport.SfuJoinException
import io.getstream.agents.android.voice.transport.VoiceCall
import io.getstream.agents.android.voice.transport.VoiceCallRequest
import io.getstream.agents.android.voice.transport.VoiceTransport
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

private const val VOICE_SESSION =
    """{"id":"s1","call_id":"s1","call_type":"agent","user_id":"john","agent_id":"a1","state":"live","modality":"voice","created_at":"2026-09-24T04:03:19Z","text":false}"""

/** Whole voice sessions over Piccolo, on a faked device and native client. */
@OptIn(ExperimentalCoroutinesApi::class)
class PiccoloVoiceTest {
    private val router = TestRouter().apply { answer = { Reply(200, VOICE_SESSION) } }
    private val agents = StreamAgents(url = router.url, customerId = "acme", apiKey = "key")

    /** Where a join runs that outlasts the step of the test that started it. */
    private val joins = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @AfterTest
    fun stop() {
        joins.cancel()
        agents.close()
        router.close()
    }

    @Test
    fun `Piccolo is the transport this artifact brings, and takes the microphone alone`() {
        val transport = assertIs<PiccoloTransport>(VoiceTransports.installed())
        assertTrue(transport.needsMicrophoneAlone)
    }

    @Test
    fun `unavailable Piccolo reports the native failure and releases the device for retry`() =
        runBlocking {
            val missing = TestConnection { throw UnsatisfiedLinkError() }
            val device = PiccoloDevice(missing, TestConnection())
            val voice = onDevice(device)
            try {
                voice.join()
                val failure = assertIs<SfuJoinException>(voice.failure.value?.cause)
                assertFalse(failure.isRetryable)
                assertEquals("Piccolo is unavailable", failure.message)
                assertTrue(missing.isClosed)
                assertFalse(device.running)
                voice.join()
                assertNull(voice.failure.value)
                assertTrue(device.running)
            } finally {
                voice.leave()
            }
            assertFalse(device.running)
        }

    @Test
    fun `a replacement ignores the old link and uses the latest draining edge`() = runBlocking {
        val first = TestConnection()
        val draining = TestConnection { it.closed("drain") }
        val next = TestConnection()
        val device = PiccoloDevice(first, draining, next)
        val voice = onDevice(device)
        try {
            voice.join()
            first.events.error("transport_failed")
            until { device.links.size == 3 && !next.isMuted }
            assertTrue(first.isClosed && draining.isClosed)
            assertEquals(listOf(null, null, "edge-a"), device.hints)
            first.events.closed("kicked")
            device.links.first().onRemoteMute()
            assertFalse(voice.isMuted.value)
            assertNull(voice.failure.value)
            next.events.muted(1)
            assertTrue(voice.isMuted.value)
            next.events.closed("forbidden")
            until { !device.running }
            val refusal = assertIs<SfuJoinException>(voice.failure.value?.cause)
            assertFalse(refusal.isRetryable)
            assertEquals("The call ended (forbidden)", refusal.message)
        } finally {
            voice.leave()
        }
    }

    @Test
    fun `leaves during join wait for audio and service cleanup`() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        val audio = TestConnection {
            entered.complete(Unit)
            withContext(NonCancellable) { gate.await() }
        }
        val device = PiccoloDevice(audio)
        val voice = onDevice(device)
        val joining = launch { voice.join() }
        try {
            withTimeout(5.seconds) { entered.await() }
            val leave = launch(start = CoroutineStart.UNDISPATCHED) { voice.leave() }
            val end = launch(start = CoroutineStart.UNDISPATCHED) { voice.end() }
            assertTrue(leave.isActive && end.isActive)
            assertTrue(device.running)
            voice.setMuted(false)
            gate.complete(Unit)
            withTimeout(5.seconds) {
                leave.join()
                end.join()
                joining.join()
            }
        } finally {
            gate.complete(Unit)
        }
        assertTrue(audio.isClosed)
        assertFalse(device.running)
        assertNull(voice.failure.value)
    }

    @Test
    fun `a first Piccolo join without an answer is tried again on a new link`() = runBlocking {
        val failed = TestConnection { it.closed("unavailable") }
        val draining = TestConnection { it.closed("drain") }
        val device = PiccoloDevice(failed, draining, TestConnection())
        val voice = onDevice(device)
        try {
            voice.setMuted(true)
            voice.join()
            assertNull(voice.failure.value)
            until { voice.isJoined.value }
            assertTrue(failed.isClosed && draining.isClosed)
            assertEquals(listOf(null, null, "edge-a"), device.hints)
            assertTrue(voice.isMuted.value)
        } finally {
            voice.leave()
        }
    }

    @Test
    fun `a first Piccolo join that was refused or could not close is not tried again`() =
        runBlocking {
            val refused = TestConnection { it.closed("forbidden") }
            val stuck =
                TestConnection { it.closed("unavailable") }
                    .apply { closeFailure = IOException("close failed") }
            for (audio in listOf(refused, stuck)) {
                val device = PiccoloDevice(audio, TestConnection())
                val voice = onDevice(device)
                voice.join()
                assertNotNull(voice.failure.value)
                assertEquals(1, device.links.size)
                assertFalse(device.running)
                voice.leave()
            }
        }

    @Test
    fun `leaving between two tries of a first Piccolo join starts no other`() = runBlocking {
        val failed = TestConnection { it.closed("unavailable") }
        val device = PiccoloDevice(failed, TestConnection())
        val voice = onDevice(device)
        val joining = joins.launch { voice.join() }
        until { failed.isClosed }
        assertTrue(joining.isActive)
        withTimeout(400.milliseconds) { voice.leave() }
        withTimeout(1.seconds) { joining.join() }
        assertEquals(1, device.links.size)
        assertNull(voice.failure.value)
        assertFalse(device.running)
    }

    @Test
    fun `a failed session drops a lost offline link without waiting for the network`() =
        runBlocking {
            val audio = TestConnection()
            val device = PiccoloDevice(audio)
            val voice = onDevice(device)
            try {
                voice.join()
                router.script.send(Script.Close(1012, "restart"))
                until { voice.session.failure.value != null }
                device.online = false
                audio.events.closed("unavailable")
                until { !device.running }
                assertTrue(audio.isClosed)
                assertEquals(1, device.links.size)
            } finally {
                voice.leave()
            }
        }

    @Test
    fun `a recorder that failed to close prevents a replacement`() = runBlocking {
        val failure = IOException("close failed")
        val audio = TestConnection().apply { closeFailure = failure }
        val device = PiccoloDevice(audio)
        val voice = onDevice(device)
        try {
            voice.join()
            audio.events.closed("unavailable")
            until { !device.running }
            val closeFailure = assertIs<IOException>(voice.failure.value?.cause?.cause)
            assertEquals(failure.message, closeFailure.message)
            assertEquals(1, device.links.size)
        } finally {
            voice.leave()
        }
    }

    @Test
    fun `voice stopping during a replacement releases both links`() = runBlocking {
        val first = TestConnection()
        val entered = CompletableDeferred<Unit>()
        val next = TestConnection { entered.complete(Unit) }
        val device = PiccoloDevice(first, next)
        val voice = onDevice(device)
        try {
            voice.join()
            first.events.closed("drain")
            withTimeout(5.seconds) { entered.await() }
            router.script.send(
                Script.Send("""{"type":"joined","at":"2026-10-02T17:00:00Z","on_call":false}""")
            )
            until { !voice.session.isOnCall }
            next.events.attached(true)
            until { !device.running }
            assertTrue(next.isClosed && first.isClosed)
            assertFalse(next.changes.contains(false))
            assertIs<AgentsException.Transport>(voice.failure.value)
        } finally {
            voice.leave()
        }
    }

    @Test
    fun `a permanent audio refusal reports start failure with its cause`() = runBlocking {
        val router = TestRouter().apply { answer = { Reply(200, VOICE_SESSION) } }
        val agents = StreamAgents(url = router.url, customerId = "acme", apiKey = "key")
        agents.setUser(User("john"), "token")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val device = PiccoloDevice(TestConnection { it.error("audio_start_failed") })
            val voice = device.voice(agents.sessions.resume("s1"))
            val state = VoiceState.create(scope) { voice }
            state.start()
            until { state.phase.value == CallConnectionState.Failed }
            assertEquals(VoiceTrouble.StartFailed, state.error.value)
            val failure = assertIs<SfuJoinException>(voice.failure.value?.cause)
            assertFalse(failure.isRetryable)
            state.close()
        } finally {
            scope.cancel()
            agents.close()
            router.close()
        }
    }

    @Test
    fun `a mid-call Piccolo close reports the server reason instead of start failure`() =
        runBlocking {
            val router = TestRouter().apply { answer = { Reply(200, VOICE_SESSION) } }
            val agents = StreamAgents(url = router.url, customerId = "acme", apiKey = "key")
            agents.setUser(User("john"), "token")
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val connection = TestConnection()
                val device = PiccoloDevice(connection)
                val voice = device.voice(agents.sessions.resume("s1"))
                val state = VoiceState.create(scope) { voice }
                state.start()
                until { state.phase.value == CallConnectionState.Ready }
                connection.events.closed("kicked")
                until { state.phase.value == CallConnectionState.Failed }
                assertEquals(VoiceTrouble.Custom("The call ended (kicked)"), state.error.value)
                state.close()
            } finally {
                scope.cancel()
                agents.close()
                router.close()
            }
        }

    @Test
    fun `retry followed immediately by hang up leaves previous session and frees capture`() =
        runBlocking {
            val router = TestRouter().apply { answer = { Reply(200, VOICE_SESSION) } }
            val agents = StreamAgents(url = router.url, customerId = "acme", apiKey = "key")
            agents.setUser(User("john"), "token")
            val paused = StandardTestDispatcher()
            val scope = CoroutineScope(SupervisorJob() + paused)
            try {
                val first = TestConnection()
                val device = PiccoloDevice(first, TestConnection())
                val chat = agents.sessions.resume("s1")
                val voice = device.voice(chat)
                val state = VoiceState.create(scope) { voice }
                state.start()
                paused.scheduler.runCurrent()
                until {
                    paused.scheduler.runCurrent()
                    state.phase.value == CallConnectionState.Ready
                }
                // Router restart fails the session while the Piccolo audio link stays active.
                router.script.send(Script.Close(1012, "restart"))
                until {
                    paused.scheduler.runCurrent()
                    state.phase.value == CallConnectionState.Failed
                }

                // Do not advance paused: the lazy replacement job cannot start before hangUp.
                state.start()
                state.hangUp()
                until { !device.running && first.isClosed }

                val second = device.voice(agents.sessions.resume("s1"))
                second.join()
                assertTrue(device.running)
                second.leave()
                until { !device.running }
                state.close()
            } finally {
                scope.cancel()
                agents.close()
                router.close()
            }
        }

    private suspend fun onDevice(device: PiccoloDevice): VoiceSession {
        agents.setUser(User("john"), "token")
        return device.voice(agents.sessions.resume("s1"))
    }
}

/** A device whose Piccolo calls connect with each of [audio] in turn. */
private class PiccoloDevice(vararg audio: TestConnection) : TestVoiceDevice(PiccoloTransport()) {
    private val connections = audio.iterator()
    val links = CopyOnWriteArrayList<PiccoloLink>()
    val hints = CopyOnWriteArrayList<String?>()

    override val transport =
        object : VoiceTransport by PiccoloTransport() {
            override fun call(request: VoiceCallRequest): VoiceCall {
                val link =
                    PiccoloLink(
                        coordinator = TestCoordinator { hints.add(it) },
                        connectionId = request.connectionId,
                        mainDispatcher = Dispatchers.Default,
                        network = request.network,
                    ) { _, _, _ ->
                        connections.next()
                    }
                link.onRemoteMute = { request.onRemoteMute(link) }
                links += link
                return link
            }
        }
}

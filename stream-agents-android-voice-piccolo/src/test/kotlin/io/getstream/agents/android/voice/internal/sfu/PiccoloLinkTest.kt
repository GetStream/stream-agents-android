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

import android.util.Log
import io.getstream.agents.android.core.InternalAgentsApi
import io.getstream.agents.android.voice.transport.CoordinatorJoin
import io.getstream.agents.android.voice.transport.DrainingEdgeException
import io.getstream.agents.android.voice.transport.JoinCredentials
import io.getstream.agents.android.voice.transport.NetworkSignal
import io.getstream.agents.android.voice.transport.RejoinSignal
import io.getstream.agents.android.voice.transport.SfuJoinException
import io.getstream.agents.android.voice.transport.VoiceCall
import io.getstream.piccolo.AudioTap
import io.getstream.piccolo.CallEvent
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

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
                "ws://edge:1" to "edge:1",
                "https://edge:65535" to "edge:65535",
                "ws://edge:0" to "fallback:443",
                "wss://edge:65536" to "fallback:443",
                "ftp://edge:443" to "fallback:443",
                "//edge" to "fallback:443",
                "wss://user@edge" to "fallback:443",
                "wss://bad:" to "fallback:443",
                "ws://[fe80::1%25en0]" to "fallback:443",
                "" to "fallback:443",
                "not a URL" to "fallback:443",
                "wss://:123" to "fallback:443",
            )
        for ((url, expected) in cases) {
            assertEquals(expected, credentials(url).piccoloAddress())
        }
        assertEquals("[::1]:443", credentials("ftp://bad", "https://[::1]/twirp").piccoloAddress())
        val invalid =
            assertFailsWith<SfuJoinException> { credentials("ws://", "/path").piccoloAddress() }
        assertFalse(invalid.isRetryable)
    }

    @Test
    fun `a join waits for media and remembers a mute before startup`() = runTest {
        val audio = TestConnection {}
        val link = link(audio)
        link.setMuted(true)
        val joining = launch { link.start() }
        runCurrent()
        assertTrue(audio.isMuted)
        assertTrue(joining.isActive)
        assertEquals(PiccoloPhase.Joining, audio.events.phase)
        assertEquals("credential", audio.token())
        val events = audio.events
        events.attached(mediaCapable = true)
        joining.join()
        assertEquals(PiccoloPhase.Connected, audio.events.phase)
        link.leave()
        assertEquals("", audio.token())
        assertTrue(audio.isClosed)
    }

    @Test
    fun `an attachment without media is retryable`() = runTest {
        val audio = TestConnection { events -> events.attached(mediaCapable = false) }
        val failure = assertFailsWith<IOException> { link(audio).start() }
        assertFalse(failure is SfuJoinException)
        assertTrue(audio.isClosed)
    }

    @Test
    fun `a silent SFU times out and releases the connection`() = runTest {
        val audio = TestConnection {}
        val link = link(audio)
        assertFailsWith<IOException> { link.start() }
        assertEquals(10_000L, currentTime)
        assertTrue(audio.isClosed)
        link.leave()
    }

    @Test
    fun `abandon leave and cancellation all stop a pending attachment`() = runTest {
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
            assertEquals(PiccoloPhase.Left, audio.events.phase)
            link.leave()
        }
    }

    @Test
    fun `a constructor failure cannot leave a client running`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val link =
            PiccoloLink(TestCoordinator(), "socket", dispatcher, network = NoNetworkSignal) {
                _,
                _,
                _ ->
                throw UnsatisfiedLinkError("missing native library")
            }
        val failure = assertFailsWith<SfuJoinException> { link.start() }
        assertFalse(failure.isRetryable)
        assertIs<UnsatisfiedLinkError>(failure.cause)
        link.leave()
    }

    @Test
    fun `a native startup failure leaves no live connection`() = runTest {
        val audio = TestConnection { throw IllegalStateException("startup failed") }
        val link = link(audio)
        assertFailsWith<IllegalStateException> { link.start() }
        assertTrue(audio.isClosed)
        link.leave()
    }

    @Test
    fun `terminal closes and device errors refuse a join or end the connected call`() = runTest {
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
        val errors = listOf("e2ee_unsupported", "mic_permission_denied", "audio_start_failed")
        for (code in closes + errors) {
            val stop = signal(code, closes)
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
            val cause = link.ended.first()
            if (code == "leave" || code == "call_ended") {
                assertNull(cause)
            } else {
                val refusal = assertIs<SfuJoinException>(cause)
                assertFalse(refusal.isRetryable)
                assertEquals("The call ended ($code)", refusal.message)
            }
            link.assertDrained()
            link.leave()
        }
    }

    @Test
    fun `audio_error does not end a call while audio_start_failed still refuses it`() = runTest {
        val joiningAudio = TestConnection {}
        val joiningLink = link(joiningAudio)
        val joining = launch { joiningLink.start() }
        runCurrent()
        val beforeJoinError = Log.logged.size
        joiningAudio.events.error("audio_error")
        assertEquals(PiccoloPhase.Joining, joiningAudio.events.phase)
        assertEquals(1, Log.logged.drop(beforeJoinError).count { it.isPiccoloWarning() })
        joiningAudio.events.attached(mediaCapable = true)
        joining.join()
        assertEquals(PiccoloPhase.Connected, joiningAudio.events.phase)

        val beforeActiveError = Log.logged.size
        joiningAudio.events.error("audio_error")
        assertEquals(PiccoloPhase.Connected, joiningAudio.events.phase)
        val warnings = Log.logged.drop(beforeActiveError).filter { it.isPiccoloWarning() }
        assertEquals(1, warnings.size)
        assertTrue(warnings.single().message.orEmpty().contains("code=audio_error"))
        joiningLink.assertDrained()

        joiningAudio.events.error("audio_start_failed")
        val refusal = assertIs<SfuJoinException>(joiningLink.ended.first())
        assertFalse(refusal.isRetryable)
        assertEquals("The call ended (audio_start_failed)", refusal.message)
        joiningLink.assertDrained()
        joiningLink.leave()
    }

    @Test
    fun `audio that stops for good or loses the microphone requests one fresh join`() = runTest {
        val failures =
            listOf<Pair<String, (PiccoloEvents) -> Unit>>(
                "audio_stopped" to { it.audio("stopped") },
                "microphone_stopped" to { it.audio("started", hasMicrophone = false) },
            )
        for ((code, fail) in failures) {
            val audio = TestConnection()
            val link = link(audio)
            link.start()
            audio.events.audio("started", hasMicrophone = true)
            audio.events.error("audio_error")
            fail(audio.events)
            val signal = link.awaitRejoin()
            assertTrue(signal.cause.message.orEmpty().contains(code), code)
            assertNull(signal.migratingFrom)
            audio.events.audio("stopped")
            link.assertDrained()
            link.leave()
        }
    }

    @Test
    fun `a call that starts without a microphone is refused`() = runTest {
        val audio = TestConnection { events ->
            events.error("audio_error")
            events.audio("started", hasMicrophone = false)
            events.attached(mediaCapable = true)
        }
        val link = link(audio)
        val refusal = assertFailsWith<SfuJoinException> { link.start() }
        assertFalse(refusal.isRetryable)
        assertEquals("The call ended (microphone_unavailable)", refusal.message)
        assertTrue(audio.isClosed)
        link.assertDrained()
    }

    @Test
    fun `audio that restarts or stops with the call requests no join`() = runTest {
        val audio = TestConnection()
        val link = link(audio)
        link.start()
        val events = audio.events
        events.audio("started", hasMicrophone = true)
        events.error("audio_error")
        events.audio("started", hasMicrophone = true)
        events.audio("route")
        assertEquals(PiccoloPhase.Connected, events.phase)
        link.assertDrained()

        // Piccolo stops its audio before it says why the call closed.
        events.audio("stopped", isClosed = true)
        events.closed("kicked")
        assertIs<SfuJoinException>(link.ended.first())
        link.assertDrained()
        link.leave()
    }

    @Test
    fun `transient failures request exactly one fresh join and migrations name the edge`() =
        runTest {
            val closes =
                listOf("resume_expired", "unavailable", "stale_generation", "unspecified", "drain")
            val errors =
                listOf(
                    "media_unavailable",
                    "subscribe_failed",
                    "transport_failed",
                    "unknown",
                    "migrate_host_denied",
                )
            for (code in closes + errors) {
                val audio = TestConnection()
                val link = link(audio)
                link.start()
                val events = audio.events
                signal(code, closes)(events)
                val signal = link.awaitRejoin()
                assertIs<IOException>(signal.cause)
                val migrations = setOf("drain", "migrate_host_denied")
                assertEquals("edge-a".takeIf { code in migrations }, signal.migratingFrom, code)
                events.closed("leave")
                link.assertDrained()
                link.leave()
            }
        }

    @Test
    fun `only the initial token is returned and refresh follows a queued attachment`() = runTest {
        val audio = TestConnection {}
        val link = link(audio)
        val joining = launch { link.start() }
        runCurrent()
        assertEquals("credential", audio.token())
        launch { audio.events.attached(true) }
        assertEquals("", audio.token())
        assertEquals("", audio.token())
        joining.join()
        val signal = link.awaitRejoin()
        assertNull(signal.migratingFrom)
        assertTrue(signal.cause.message.orEmpty().contains("token refresh"))
        audio.events.closed("unauthorized")
        link.assertDrained()
        link.leave()
    }

    @Test
    fun `a refresh while joining fails promptly without reusing the token`() = runTest {
        val audio = TestConnection {}
        val link = link(audio)
        val joining = launch { assertFailsWith<IOException> { link.start() } }
        runCurrent()
        assertEquals("credential", audio.token())
        assertEquals("", audio.token())
        joining.join()
        assertEquals(0L, currentTime)
        assertTrue(audio.isClosed)
        link.assertDrained()
    }

    @Test
    fun `a cold drain names the new edge and an unknown error fails immediately`() = runTest {
        val drain = TestConnection { it.closed("drain") }
        val failure = assertFailsWith<DrainingEdgeException> { link(drain).start() }
        assertEquals("edge-a", failure.edge)
        val unknown = TestConnection { it.error("unknown") }
        val error = assertFailsWith<IOException> { link(unknown).start() }
        assertFalse(error is SfuJoinException)
        assertEquals(0L, currentTime)
    }

    @Test
    fun `a remote mute overtakes a queued unmute without transmitting`() = runTest {
        val audio = TestConnection()
        val link = link(audio)
        link.start(muted = true)
        link.setMuted(false)
        audio.events.muted(1)
        runCurrent()
        assertTrue(audio.changes.isEmpty())
        assertTrue(audio.isMuted)
        link.leave()
    }

    @Test
    fun `repeated and conflated requests reconcile the actual mute`() = runTest {
        val audio = TestConnection()
        val link = link(audio)
        link.start()
        runCurrent()
        audio.driverMuted = true
        link.setMuted(false)
        link.setMuted(true)
        link.setMuted(false)
        runCurrent()
        assertFalse(audio.isMuted)
        audio.driverMuted = true
        link.setMuted(false)
        runCurrent()
        assertEquals(listOf(false, false, false), audio.changes)
        link.leave()
    }

    @Test
    fun `a local unmute after remote mute during startup applies inline at attach`() = runTest {
        val audio = TestConnection {}
        val link = link(audio)
        val joining = launch { link.start() }
        runCurrent()
        val events = audio.events
        events.muted(0)
        link.setMuted(false)
        events.muted(2)
        assertTrue(audio.isMuted)
        events.attached(true)
        assertTrue(audio.isMuted)
        joining.join()
        runCurrent()
        assertFalse(audio.isMuted)
        link.leave()
    }

    @Test
    fun `overflow silences audio before requesting a fresh join`() = runTest {
        val audio = TestConnection()
        val link = link(audio)
        link.start()
        audio.events.error("event_overflow")
        assertTrue(audio.isMuted)
        assertNull(link.awaitRejoin().migratingFrom)
        link.setMuted(false)
        runCurrent()
        assertTrue(audio.isMuted)
        link.assertDrained()
        link.leave()
    }

    @Test
    fun `an overflow that lost no mute asks for a fresh join and leaves the person unmuted`() =
        runTest {
            val audio = TestConnection()
            val link = link(audio)
            var remoteMutes = 0
            link.onRemoteMute = { remoteMutes++ }
            link.start()
            audio.events.error("event_overflow", mayHideMute = false)
            assertEquals(0, remoteMutes)
            assertNull(link.awaitRejoin().migratingFrom)
            link.assertDrained()
            link.leave()
        }

    @Test
    fun `only an overflow known to have kept every critical event cannot hide a mute`() {
        val lossless = "event queue overflowed; fetch snapshot to resync state"
        val critical =
            "event queue overflowed (1 critical event(s) dropped); fetch snapshot to resync state"
        fun overflow(message: String, raw: String) = CallEvent.Error("event_overflow", message, raw)
        assertFalse(overflow(lossless, "{}").mayHideMute())
        assertTrue(overflow(critical, "{}").mayHideMute())
        // The Kotlin queue says the same words, without JSON, once it dropped a critical event.
        assertTrue(overflow(lossless, "").mayHideMute())
        assertTrue(overflow("reworded", "{}").mayHideMute())
    }

    @Test
    fun `offline probes share a deadline until the next attachment`() = runTest {
        val audio = TestConnection()
        val network =
            object : NetworkSignal by NoNetworkSignal {
                override fun isOnline() = false
            }
        val link = link(audio, network)
        link.start()
        val events = audio.events
        events.stateChanged("reconnecting")
        advanceTimeBy(20_000)
        events.attached(true)
        events.stateChanged("reconnecting")
        advanceTimeBy(20_000)
        events.stateChanged("reconnecting")
        val signal = link.awaitRejoin()
        assertEquals(50_000L, currentTime)
        assertEquals(0L, signal.networkWaitMs)
        assertNull(signal.migratingFrom)
        link.assertDrained()
        link.leave()
    }

    @Test
    fun `a network lost after the reconnect began is bounded too`() = runTest {
        val audio = TestConnection()
        var online = true
        val network =
            object : NetworkSignal by NoNetworkSignal {
                override fun isOnline() = online
            }
        val link = link(audio, network)
        link.start()
        audio.events.stateChanged("reconnecting")
        advanceTimeBy(20_000)
        online = false
        val signal = assertNotNull(withTimeoutOrNull(60_000) { link.awaitRejoin() })
        assertEquals(50_000L, currentTime)
        assertEquals(0L, signal.networkWaitMs)
        assertTrue(signal.dropConnections)
        link.assertDrained()
        link.leave()
    }

    @Test
    fun `loss clears both speakers and stops polling loud levels`() = runTest {
        val audio = TestConnection()
        val link = link(audio)
        link.start()
        advanceTimeBy(1)
        audio.play(0.009f)
        audio.speak(0.004f)
        assertNull(link.agentLevel())
        assertNull(link.personLevel())
        audio.play(0.03f)
        audio.speak(0.05f, times = 10)
        advanceTimeBy(101)
        assertEquals(0.126f, assertNotNull(link.agentLevel()), 0.0001f)
        assertEquals(0.21f, assertNotNull(link.personLevel()), 0.0001f)
        assertEquals(listOf(false, true), link.speakers.value)
        link.setMuted(true)
        advanceTimeBy(101)
        assertNull(link.personLevel())
        assertEquals(listOf(false), link.speakers.value)
        link.setMuted(false)
        audio.events.closed("unavailable")
        assertNull(link.agentLevel())
        assertNull(link.personLevel())
        assertTrue(link.speakers.value.isEmpty())
        advanceUntilIdle()
        assertTrue(currentTime < 400)
        link.leave()
    }

    @Test
    fun `each side of the call is metered by itself`() = runTest {
        val audio = TestConnection()
        val link = link(audio)
        link.start()
        advanceTimeBy(1)
        audio.play(0.1f)
        assertNull(link.personLevel())
        assertEquals(0.42f, assertNotNull(link.agentLevel()), 0.0001f)
        audio.speak(0.05f)
        assertEquals(0.21f, assertNotNull(link.personLevel()), 0.0001f)
        assertEquals(0f, link.agentLevel())
        link.leave()
    }

    @Test
    fun `finding who speaks leaves the levels for the voice UI`() = runTest {
        val audio = TestConnection()
        val link = link(audio)
        link.start()
        advanceTimeBy(1)
        audio.play(0.1f)
        audio.speak(0.05f, times = 10)
        advanceTimeBy(501)
        assertEquals(listOf(false, true), link.speakers.value)
        assertEquals(0.42f, assertNotNull(link.agentLevel()), 0.0001f)
        assertEquals(0.21f, assertNotNull(link.personLevel()), 0.0001f)
        advanceTimeBy(101)
        assertEquals(listOf(false, true), link.speakers.value)
        link.leave()
    }

    @Test
    fun `a noise shows its level but is not the person speaking`() = runTest {
        val audio = TestConnection()
        val link = link(audio)
        link.start()
        advanceTimeBy(1)
        audio.speak(0.2f)
        advanceTimeBy(101)
        assertTrue(link.speakers.value.isEmpty())
        assertEquals(0.84f, assertNotNull(link.personLevel()), 0.0001f)
        audio.speak(0.1f, times = 10)
        advanceTimeBy(101)
        assertEquals(listOf(true), link.speakers.value)
        link.leave()
    }

    @Test
    fun `a mute silences the person at once, and what came before it stays forgotten`() = runTest {
        val audio = TestConnection()
        val link = link(audio)
        link.start()
        advanceTimeBy(1)
        audio.speak(0.05f, times = 10)
        link.setMuted(true)
        assertNull(link.personLevel())
        // The driver is not muted yet, so the microphone is still heard.
        assertFalse(audio.isMuted)
        audio.speak(0.05f, times = 10)
        link.setMuted(false)
        assertNull(link.personLevel())
        advanceTimeBy(101)
        assertTrue(link.speakers.value.isEmpty())
        audio.speak(0.1f)
        assertEquals(0.42f, assertNotNull(link.personLevel()), 0.0001f)
        link.leave()
    }

    @Test
    fun `the tap stays through a reconnect and is gone before the client closes`() = runTest {
        val audio = TestConnection()
        val link = link(audio)
        link.start()
        audio.events.stateChanged("reconnecting")
        audio.events.attached(true)
        audio.play(0.1f)
        assertNotNull(link.agentLevel())
        link.leave()
        assertTrue(audio.isClosed)
        assertNull(audio.tap)
    }

    @Test
    fun `abandon during a coordinator reply skips native setup`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val coordinator = TestCoordinator { withContext(NonCancellable) { gate.await() } }
        val testDispatcher = StandardTestDispatcher(testScheduler)
        val link =
            PiccoloLink(
                coordinator = coordinator,
                connectionId = null,
                dispatcher = testDispatcher,
                mainDispatcher = testDispatcher,
                network = NoNetworkSignal,
            ) { _, _, _ ->
                error("connected after abandon")
            }
        val joining = launch { link.start() }
        runCurrent()
        link.abandon()
        gate.complete(Unit)
        joining.join()
        assertFalse(joining.isCancelled)
    }

    @Test
    fun `abandon during blocking setup closes without joining`() = runTest {
        val entered = CompletableDeferred<Unit>()
        val gate = CountDownLatch(1)
        val audio = TestConnection { error("joined after abandon") }
        val link =
            PiccoloLink(
                coordinator = TestCoordinator(),
                connectionId = null,
                dispatcher = Dispatchers.IO,
                mainDispatcher = Dispatchers.IO,
                network = NoNetworkSignal,
            ) { _, _, _ ->
                entered.complete(Unit)
                check(gate.await(5, TimeUnit.SECONDS))
                audio
            }
        val joining = launch { link.start() }
        try {
            withContext(Dispatchers.IO) { withTimeout(5000) { entered.await() } }
            link.abandon()
        } finally {
            gate.countDown()
        }
        joining.join()
        assertTrue(audio.isClosed)
    }

    @Test
    fun `cancellation in native join closes the connection`() = runTest {
        val entered = CompletableDeferred<Unit>()
        val audio = TestConnection {
            entered.complete(Unit)
            awaitCancellation()
        }
        val link = link(audio)
        val joining = launch { link.start() }
        entered.await()
        joining.cancelAndJoin()
        assertTrue(audio.isClosed)
    }

    @Test
    fun `a linkage error during native join is a permanent refusal`() = runTest {
        val audio = TestConnection { throw UnsatisfiedLinkError() }
        val failure = assertFailsWith<SfuJoinException> { link(audio).start() }
        assertFalse(failure.isRetryable)
        assertEquals("Piccolo is unavailable", failure.message)
        assertIs<UnsatisfiedLinkError>(failure.cause)
        assertTrue(audio.isClosed)
    }

    private fun signal(code: String, closes: List<String>): (PiccoloEvents) -> Unit = { events ->
        if (code in closes) {
            events.closed(code)
        } else {
            events.error(code)
        }
    }

    private suspend fun VoiceCall.assertDrained() {
        assertNull(withTimeoutOrNull(1) { ended.map { Unit }.first() })
        assertNull(withTimeoutOrNull(1) { needsRejoin.first() })
    }

    private fun TestScope.link(
        audio: TestConnection,
        network: NetworkSignal = NoNetworkSignal,
    ): PiccoloLink {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val link =
            PiccoloLink(
                coordinator = TestCoordinator(),
                connectionId = "socket",
                dispatcher = dispatcher,
                mainDispatcher = dispatcher,
                network = network,
            ) { address, cid, token ->
                assertEquals("edge-a:443", address)
                assertEquals("agent:one", cid)
                audio.token = token
                audio
            }
        // A test that fails before leaving would otherwise spin on the link's timers for good.
        backgroundScope.coroutineContext.job.invokeOnCompletion { link.abandon() }
        return link
    }

    @Test
    fun `closed unavailable marks network failure and cancel preserves primary exception`() =
        runTest {
            val audio = TestConnection()
            val link = link(audio)
            link.start()
            audio.events.closed("unavailable")
            assertTrue(link.awaitRejoin().dropConnections)
            link.leave()

            val failing = TestConnection {}.apply { closeFailure = IOException("close failed") }
            val cancelling = link(failing)
            val joining = launch { cancelling.start() }
            runCurrent()
            joining.cancel()
            joining.join()
            assertTrue(joining.isCancelled)
            assertTrue(failing.isClosed)
        }

    @Test
    fun `retired events do not log warnings and racing closures log only once`() = runTest {
        val abandonedAudio = TestConnection()
        val abandoned = link(abandonedAudio)
        abandoned.start()
        runCurrent()
        assertFalse(abandonedAudio.isMuted)
        var remoteMutes = 0
        abandoned.onRemoteMute = { remoteMutes++ }
        val afterStart = Log.logged.size
        abandoned.abandon()
        abandonedAudio.events.muted(1)
        abandonedAudio.events.error("event_overflow")
        abandonedAudio.events.closed("unavailable")
        abandonedAudio.events.closed("kicked")
        abandonedAudio.events.error("audio_error")
        assertEquals(0, remoteMutes)
        assertFalse(abandonedAudio.isMuted)
        assertTrue(Log.logged.drop(afterStart).none { it.isPiccoloWarning() })
        abandoned.assertDrained()
        abandoned.leave()

        val executor = Executors.newFixedThreadPool(2)
        try {
            repeat(200) {
                val lostAudio = TestConnection()
                val lostLink = link(lostAudio)
                lostLink.start()
                val beforeLost = Log.logged.size
                runTogether(
                    executor,
                    { lostAudio.events.closed("unavailable") },
                    { lostAudio.events.closed("resume_expired") },
                )
                assertEquals(1, Log.logged.drop(beforeLost).count { it.isPiccoloWarning() })
                lostLink.awaitRejoin()
                lostLink.assertDrained()
                lostLink.leave()

                val refusedAudio = TestConnection()
                val refusedLink = link(refusedAudio)
                refusedLink.start()
                val beforeRefused = Log.logged.size
                runTogether(
                    executor,
                    { refusedAudio.events.closed("kicked") },
                    { refusedAudio.events.error("audio_start_failed") },
                )
                assertEquals(1, Log.logged.drop(beforeRefused).count { it.isPiccoloWarning() })
                assertIs<SfuJoinException>(refusedLink.ended.first())
                refusedLink.assertDrained()
                refusedLink.leave()
            }
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun `drain racing with abandon matches warning and attachment outcome`() = runTest {
        val executor = Executors.newFixedThreadPool(2)
        try {
            repeat(200) {
                val audio = TestConnection {}
                val link = link(audio)
                val joining = launch { runCatching { link.start() } }
                runCurrent()
                val before = Log.logged.size
                runTogether(executor, { link.abandon() }, { audio.events.closed("drain") })
                joining.join()
                val warnings = Log.logged.drop(before).count { it.isPiccoloWarning() }
                assertEquals(PiccoloPhase.Left, audio.events.phase)
                if (audio.events.attachment.isCompleted) {
                    assertEquals(1, warnings)
                    val failure = runCatching { audio.events.attachment.await() }.exceptionOrNull()
                    assertIs<DrainingEdgeException>(failure)
                    assertEquals("edge-a", failure.edge)
                } else {
                    assertEquals(0, warnings)
                }
                link.leave()
            }
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun `cancelled deadline does not fire offline loss after attachment`() = runTest {
        val audio = TestConnection()
        var attachedOnLimit = false
        val network =
            object : NetworkSignal by NoNetworkSignal {
                override fun isOnline(): Boolean {
                    if (!attachedOnLimit && currentTime >= VoiceCall.OFFLINE_LIMIT_MS) {
                        attachedOnLimit = true
                        audio.events.attached(true)
                        // A second reconnect installs a newer deadline that must not be killed.
                        audio.events.stateChanged("reconnecting")
                        return false
                    }
                    return attachedOnLimit
                }
            }
        val link = link(audio, network)
        link.start()
        val before = Log.logged.size
        audio.events.stateChanged("reconnecting")
        advanceTimeBy(VoiceCall.OFFLINE_LIMIT_MS)
        runCurrent()
        assertTrue(attachedOnLimit)
        assertEquals(PiccoloPhase.Connected, audio.events.phase)
        assertTrue(Log.logged.drop(before).none { it.isPiccoloWarning() })
        link.assertDrained()
        link.leave()
    }

    @Test
    fun `attached without media releases the events lock before reporting loss`() = runTest {
        val audio = TestConnection()
        var lockHeld: Boolean? = null
        audio.readTransport = {
            lockHeld = Thread.holdsLock(audio.events)
            "quic"
        }
        val link = link(audio)
        link.start()
        val before = Log.logged.size
        audio.events.attached(mediaCapable = false)
        assertEquals(false, lockHeld)
        assertEquals(1, Log.logged.drop(before).count { it.isPiccoloWarning() })
        val signal = link.awaitRejoin()
        assertTrue(signal.cause.message.orEmpty().contains("media unavailable"))
        link.assertDrained()
        link.leave()
    }

    private fun Log.Entry.isPiccoloWarning(): Boolean =
        priority == Log.WARN && message?.startsWith("Piccolo ") == true

    private fun runTogether(
        executor: java.util.concurrent.ExecutorService,
        first: () -> Unit,
        second: () -> Unit,
    ) {
        val barrier = CyclicBarrier(2)
        val done = CountDownLatch(2)
        val a =
            executor.submit {
                try {
                    barrier.await(5, TimeUnit.SECONDS)
                    first()
                } finally {
                    done.countDown()
                }
            }
        val b =
            executor.submit {
                try {
                    barrier.await(5, TimeUnit.SECONDS)
                    second()
                } finally {
                    done.countDown()
                }
            }
        check(done.await(5, TimeUnit.SECONDS))
        a.get(5, TimeUnit.SECONDS)
        b.get(5, TimeUnit.SECONDS)
    }

    private suspend fun VoiceCall.start(muted: Boolean = false) {
        join(callType = "agent", callId = "one", create = true, muted = muted)
        commit()
    }
}

private fun PiccoloEvents.audio(
    event: String,
    hasMicrophone: Boolean = false,
    isClosed: Boolean = false,
) = audioChanged(event, hasMicrophone = hasMicrophone, isClosed = isClosed)

private suspend fun VoiceCall.awaitRejoin(): RejoinSignal = needsRejoin.first()

internal class TestCoordinator(private val before: suspend (String?) -> Unit = {}) :
    CoordinatorJoin {
    override suspend fun join(
        callType: String,
        callId: String,
        create: Boolean,
        connectionId: String?,
        migratingFrom: String?,
    ): JoinCredentials {
        before(migratingFrom)
        return credentials("wss://edge-a/ws")
    }
}

internal class TestConnection(
    private val start: suspend (PiccoloEvents) -> Unit = { events ->
        events.attached(mediaCapable = true)
    }
) : PiccoloConnection {
    @Volatile var driverMuted = true
    override val isMuted: Boolean
        get() = driverMuted

    var readTransport: (() -> String?)? = null
    override val transport: String?
        get() = readTransport?.invoke()

    @Volatile override var tap: AudioTap? = null

    /** Plays 10 ms of the agent at [rms]. */
    fun play(rms: Float) = tap?.process(true, FloatArray(480) { rms }, 480)

    /** Records 10 ms at [rms], [times] over. The driver hands it on only while it is not muted. */
    fun speak(rms: Float, times: Int = 1) {
        repeat(times) { if (!driverMuted) tap?.process(false, FloatArray(480) { rms }, 480) }
    }

    lateinit var token: () -> String
    lateinit var events: PiccoloEvents

    @Volatile var isClosed = false
    val changes = mutableListOf<Boolean>()
    var closeFailure: IOException? = null

    override suspend fun join(events: PiccoloEvents) {
        this.events = events
        start(events)
    }

    override fun setMuted(muted: Boolean) {
        changes += muted
        driverMuted = muted
    }

    override suspend fun close() {
        check(!isClosed)
        check(tap == null) { "closed with its tap on" }
        isClosed = true
        closeFailure?.let { throw it }
    }
}

private fun credentials(socket: String, url: String = "https://fallback/twirp") =
    JoinCredentials(
        sfuUrl = url,
        wsEndpoint = socket,
        edgeName = "edge-a",
        token = "credential",
        iceServers = emptyList(),
    )

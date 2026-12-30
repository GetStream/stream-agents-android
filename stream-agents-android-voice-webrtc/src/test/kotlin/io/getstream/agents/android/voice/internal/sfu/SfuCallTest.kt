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

import io.getstream.agents.android.core.InternalAgentsApi
import io.getstream.agents.android.voice.internal.sfu.coordinator.NoCoordinatorLink
import io.getstream.agents.android.voice.internal.sfu.proto.event.AudioLevel
import io.getstream.agents.android.voice.internal.sfu.proto.event.AudioLevelChanged
import io.getstream.agents.android.voice.internal.sfu.proto.event.CallEnded
import io.getstream.agents.android.voice.internal.sfu.proto.event.Error as ErrorEvent
import io.getstream.agents.android.voice.internal.sfu.proto.event.ICERestart
import io.getstream.agents.android.voice.internal.sfu.proto.event.SfuEvent
import io.getstream.agents.android.voice.internal.sfu.proto.event.SubscriberOffer
import io.getstream.agents.android.voice.internal.sfu.proto.event.TrackPublished
import io.getstream.agents.android.voice.internal.sfu.proto.models.Error as SfuError
import io.getstream.agents.android.voice.internal.sfu.proto.models.ErrorCode
import io.getstream.agents.android.voice.internal.sfu.proto.models.ICETrickle
import io.getstream.agents.android.voice.internal.sfu.proto.models.PeerType
import io.getstream.agents.android.voice.internal.sfu.proto.models.TrackType
import io.getstream.agents.android.voice.internal.sfu.proto.models.WebsocketReconnectStrategy
import io.getstream.agents.android.voice.internal.sfu.proto.signal.ICERestartRequest
import io.getstream.agents.android.voice.internal.sfu.proto.signal.SendAnswerRequest
import io.getstream.agents.android.voice.internal.sfu.proto.signal.SetPublisherRequest
import io.getstream.agents.android.voice.internal.sfu.proto.signal.UpdateMuteStatesRequest
import io.getstream.agents.android.voice.internal.sfu.rtc.IceCandidateInit
import io.getstream.agents.android.voice.internal.sfu.rtc.IceCandidates
import io.getstream.agents.android.voice.internal.sfu.rtc.IceState
import io.getstream.agents.android.voice.internal.sfu.rtc.RtcException
import io.getstream.agents.android.voice.internal.sfu.rtc.ScriptedPeerFactory
import io.getstream.agents.android.voice.internal.sfu.rtc.SdpKind
import io.getstream.agents.android.voice.internal.sfu.socket.SfuDisconnect
import io.getstream.agents.android.voice.internal.sfu.socket.SfuSocketClosed
import io.getstream.agents.android.voice.transport.CoordinatorJoin
import io.getstream.agents.android.voice.transport.JoinCredentials
import io.getstream.agents.android.voice.transport.NetworkSignal
import io.getstream.agents.android.voice.transport.SfuJoinException
import io.getstream.agents.android.voice.transport.VoiceCall
import io.getstream.agents.android.voice.until
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient

/** [SfuCall] against a whole SFU on 127.0.0.1, with peer connections that have no WebRTC behind. */
class SfuCallTest {
    private val sfu = FakeSfu()
    private val peers = ScriptedPeerFactory()
    private val network = FakeNetwork()
    private val http = OkHttpClient()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val call = SfuCall(scope, dependencies(sfu.coordinator))

    @AfterTest
    fun tearDown() {
        runBlocking { withTimeoutOrNull(5.seconds) { call.leave() } }
        scope.cancel()
        sfu.close()
        http.dispatcher.executorService.shutdown()
        http.connectionPool.evictAll()
    }

    @Test
    fun `a join gets an SFU, joins it with audio-only offers and offers the microphone`() =
        runBlocking<Unit> {
            call.join("agent", "call-1", create = true, muted = false)

            assertEquals(SfuConnection.Connected, call.state.value.connection)
            assertEquals(1, sfu.coordinatorJoins.get())
            val join = sfu.joins.single()
            assertEquals(FakeSfu.TOKEN, join.token)
            assertTrue(join.session_id.isNotEmpty())
            assertEquals(join.session_id, call.state.value.localSessionId)
            assertTrue("m=audio" in join.publisher_sdp)
            assertFalse("m=video" in join.publisher_sdp)
            assertFalse("m=video" in join.subscriber_sdp)
            assertNotNull(join.client_details)
            assertNull(join.reconnect_details)

            val offered = sfu.await<SetPublisherRequest>("SetPublisher").single()
            assertEquals(join.session_id, offered.session_id)
            assertEquals(listOf(TrackType.TRACK_TYPE_AUDIO), offered.tracks.map { it.track_type })
            val publisher = peers.publishers.single()
            assertEquals(1, publisher.tracks.size)
            assertEquals(SdpKind.ANSWER, publisher.remote?.first)
        }

    @Test
    fun `a join builds the call's WebRTC off the thread it was called on`() {
        val caller = Executors.newSingleThreadExecutor()
        try {
            val calledOn =
                runBlocking(caller.asCoroutineDispatcher()) {
                    call.join("agent", "call-1", create = true, muted = true)
                    Thread.currentThread()
                }

            assertEquals(SfuConnection.Connected, call.state.value.connection)
            assertTrue(peers.builtOn.isNotEmpty())
            assertFalse(calledOn in peers.builtOn, "WebRTC was built on the caller's thread")
        } finally {
            caller.shutdown()
        }
    }

    @Test
    fun `who is on the call comes from the join and its audio levels`() =
        runBlocking<Unit> {
            call.join("agent", "call-1", create = true, muted = false)
            until { "agent-session" in call.state.value.participants }
            val me = call.state.value.localSessionId
            assertEquals(true, call.state.value.participants[me]?.isLocal)
            assertEquals(false, call.state.value.participants["agent-session"]?.isLocal)

            sfu.send(
                SfuEvent(
                    audio_level_changed =
                        AudioLevelChanged(
                            audio_levels =
                                listOf(
                                    AudioLevel(
                                        user_id = "agent",
                                        session_id = "agent-session",
                                        level = 0.5f,
                                        is_speaking = true,
                                    )
                                )
                        )
                )
            )

            until { call.state.value.participants["agent-session"]?.isSpeaking == true }

            // Followed from outside the call, as the session does: a left call has no speakers.
            val speakers = call.speakers.stateIn(scope, SharingStarted.Eagerly, emptyList())
            until { speakers.value == listOf(false) }
            call.leave("rejoin")
            until { speakers.value.isEmpty() }
        }

    @Test
    fun `the SFU's offer is answered, with a candidate that came before it`() =
        runBlocking<Unit> {
            call.join("agent", "call-1", create = true, muted = false)
            val candidate = IceCandidateInit("0", 0, CANDIDATE)

            sfu.send(
                SfuEvent(
                    ice_trickle =
                        ICETrickle(
                            peer_type = PeerType.PEER_TYPE_SUBSCRIBER,
                            ice_candidate = IceCandidates.encode(candidate),
                        )
                )
            )
            sfu.send(SfuEvent(subscriber_offer = SubscriberOffer(sdp = REMOTE_OFFER)))

            val answer = sfu.await<SendAnswerRequest>("SendAnswer").single()
            assertEquals(PeerType.PEER_TYPE_SUBSCRIBER, answer.peer_type)
            assertEquals(sfu.joins.single().session_id, answer.session_id)
            val subscriber = peers.subscribers.single()
            assertEquals(SdpKind.OFFER, subscriber.remote?.first)
            assertEquals(listOf(candidate), subscriber.applied)
        }

    @Test
    fun `this device's candidates go to the SFU with its session and peer`() =
        runBlocking<Unit> {
            call.join("agent", "call-1", create = true, muted = false)

            peers.publishers.single().gather(IceCandidateInit("0", 0, CANDIDATE))

            val trickle = sfu.await<ICETrickle>("IceTrickle").single()
            assertEquals(PeerType.PEER_TYPE_PUBLISHER_UNSPECIFIED, trickle.peer_type)
            assertEquals(sfu.joins.single().session_id, trickle.session_id)
            assertEquals(CANDIDATE, IceCandidates.decode(trickle.ice_candidate)?.candidate)
        }

    @Test
    fun `a mute silences the track and the device, and tells the SFU`() =
        runBlocking<Unit> {
            call.join("agent", "call-1", create = true, muted = false)

            call.setMuted(true)

            val mute = sfu.await<UpdateMuteStatesRequest>("UpdateMuteStates").last()
            assertEquals(sfu.joins.single().session_id, mute.session_id)
            assertEquals(TrackType.TRACK_TYPE_AUDIO, mute.mute_states.single().track_type)
            assertTrue(mute.mute_states.single().muted)
            assertFalse(peers.publishers.single().tracks.single().isEnabled)
            assertTrue(peers.micMuted)

            call.setMuted(false)

            until {
                sfu.sent<UpdateMuteStatesRequest>("UpdateMuteStates")
                    .lastOrNull()
                    ?.mute_states
                    ?.single()
                    ?.muted == false
            }
            assertTrue(peers.publishers.single().tracks.single().isEnabled)
            assertFalse(peers.micMuted)
        }

    @Test
    fun `a mute before the audio device records is told to the SFU again when it does`() =
        runBlocking<Unit> {
            call.join("agent", "call-1", create = true, muted = false)

            // Joined, and the audio device has not started recording yet.
            call.setMuted(true)
            sfu.await<UpdateMuteStatesRequest>("UpdateMuteStates")
            peers.startRecording()

            val told = sfu.await<UpdateMuteStatesRequest>("UpdateMuteStates", count = 2)
            assertTrue(told.all { it.mute_states.single().muted })
            assertFalse(peers.publishers.single().tracks.single().isEnabled)
            assertTrue(peers.micMuted)
        }

    @Test
    fun `the SFU is told the mute again when the microphone's audio starts to flow`() =
        runBlocking<Unit> {
            call.join("agent", "call-1", create = true, muted = false)
            call.setMuted(true)
            sfu.await<UpdateMuteStatesRequest>("UpdateMuteStates")

            peers.publishers.single().ice(IceState.CONNECTED)

            val told = sfu.await<UpdateMuteStatesRequest>("UpdateMuteStates", count = 2)
            assertTrue(told.last().mute_states.single().muted)
        }

    @Test
    fun `an unmute before the audio flows is told to the SFU again when it does`() =
        runBlocking<Unit> {
            call.join("agent", "call-1", create = true, muted = true)
            sfu.await<UpdateMuteStatesRequest>("UpdateMuteStates")

            call.setMuted(false)
            until { sfu.sent<UpdateMuteStatesRequest>("UpdateMuteStates").size == 2 }
            peers.startRecording()

            val told = sfu.await<UpdateMuteStatesRequest>("UpdateMuteStates", count = 3)
            assertFalse(told.last().mute_states.single().muted)
            assertTrue(peers.publishers.single().tracks.single().isEnabled)
            assertFalse(peers.micMuted)
        }

    @Test
    fun `an SFU that says this device's microphone is on while it is muted is told again`() =
        runBlocking<Unit> {
            call.join("agent", "call-1", create = true, muted = false)
            call.setMuted(true)
            sfu.await<UpdateMuteStatesRequest>("UpdateMuteStates")
            val me = sfu.joins.single().session_id

            // Somebody else's microphone is not this device's to mute.
            sfu.send(
                SfuEvent(
                    track_published =
                        TrackPublished(
                            session_id = "agent-session",
                            type = TrackType.TRACK_TYPE_AUDIO,
                        )
                )
            )
            delay(300)
            assertEquals(1, sfu.sent<UpdateMuteStatesRequest>("UpdateMuteStates").size)

            sfu.send(
                SfuEvent(
                    track_published =
                        TrackPublished(session_id = me, type = TrackType.TRACK_TYPE_AUDIO)
                )
            )

            val told = sfu.await<UpdateMuteStatesRequest>("UpdateMuteStates", count = 2)
            assertTrue(told.last().mute_states.single().muted)
            assertEquals(me, told.last().session_id)
        }

    @Test
    fun `a mute before the microphone exists outranks how the join was told to start`() =
        runBlocking<Unit> {
            val gate = CompletableDeferred<Unit>()
            val waiting = SfuCall(scope, dependencies(coordinator { gate.await() }))
            val join =
                launch(Dispatchers.IO) {
                    waiting.join("agent", "call-1", create = true, muted = false)
                }
            delay(300)

            waiting.setMuted(true)
            gate.complete(Unit)
            join.join()

            assertFalse(peers.publishers.single().tracks.single().isEnabled)
            assertTrue(peers.micMuted)
            val offered = sfu.await<SetPublisherRequest>("SetPublisher").single()
            assertTrue(offered.tracks.single().muted)
            val told = sfu.await<UpdateMuteStatesRequest>("UpdateMuteStates")
            assertTrue(told.last().mute_states.single().muted)
            waiting.leave()
        }

    @Test
    fun `abandoning a pending offer immediately silences its microphone`() =
        runBlocking<Unit> {
            val gate = CompletableDeferred<Unit>()
            peers.holdPublisherOffers = gate
            val joining =
                launch(Dispatchers.IO) {
                    call.join("agent", "call-1", create = true, muted = false)
                }
            try {
                until { peers.publishers.singleOrNull()?.offering == true }
                call.abandon()
                assertFalse(peers.publishers.single().tracks.single().isEnabled)
                assertTrue(peers.micMuted)
            } finally {
                gate.complete(Unit)
            }
            joining.join()
            assertTrue(peers.disposed)
            call.setMuted(false)
            assertFalse(peers.publishers.single().tracks.single().isEnabled)
        }

    @Test
    fun `of a mute, an unmute and a mute while the call joins, the last one stands`() =
        runBlocking<Unit> {
            val gate = CompletableDeferred<Unit>()
            peers.holdPublisherOffers = gate
            val join =
                launch(Dispatchers.IO) {
                    call.join("agent", "call-1", create = true, muted = false)
                }
            until { peers.publishers.singleOrNull()?.offering == true }

            call.setMuted(true)
            call.setMuted(false)
            call.setMuted(true)
            gate.complete(Unit)
            join.join()

            assertFalse(peers.publishers.single().tracks.single().isEnabled)
            assertTrue(peers.micMuted)
            until {
                sfu.sent<UpdateMuteStatesRequest>("UpdateMuteStates")
                    .lastOrNull()
                    ?.mute_states
                    ?.single()
                    ?.muted == true
            }
            delay(300)
            assertTrue(
                sfu.sent<UpdateMuteStatesRequest>("UpdateMuteStates")
                    .last()
                    .mute_states
                    .single()
                    .muted
            )
        }

    @Test
    fun `of an unmute, a mute and an unmute while a muted call joins, the last one stands`() =
        runBlocking<Unit> {
            val gate = CompletableDeferred<Unit>()
            peers.holdPublisherOffers = gate
            val join =
                launch(Dispatchers.IO) { call.join("agent", "call-1", create = true, muted = true) }
            until { peers.publishers.singleOrNull()?.offering == true }

            call.setMuted(false)
            call.setMuted(true)
            call.setMuted(false)
            gate.complete(Unit)
            join.join()

            assertTrue(peers.publishers.single().tracks.single().isEnabled)
            assertFalse(peers.micMuted)
            until {
                sfu.sent<UpdateMuteStatesRequest>("UpdateMuteStates")
                    .lastOrNull()
                    ?.mute_states
                    ?.single()
                    ?.muted == false
            }
        }

    @Test
    fun `a call joined muted starts muted`() =
        runBlocking<Unit> {
            call.join("agent", "call-1", create = true, muted = true)

            val mute = sfu.await<UpdateMuteStatesRequest>("UpdateMuteStates").single()
            assertTrue(mute.mute_states.single().muted)
            val offered = sfu.await<SetPublisherRequest>("SetPublisher").single()
            assertTrue(offered.tracks.single().muted, "the offer announces the track muted")
            assertFalse(peers.publishers.single().tracks.single().isEnabled)
            assertTrue(peers.micMuted)
        }

    @Test
    fun `microphone samples of the call's WebRTC are the person's level`() {
        assertNull(call.personLevel())
        val samples = ByteBuffer.allocateDirect(4).order(ByteOrder.nativeOrder())
        samples.putShort(3_276).putShort(3_276).flip()

        checkNotNull(peers.micSamples)(samples, 48_000, 1)

        assertEquals(0.42f, assertNotNull(call.personLevel()), absoluteTolerance = 0.001f)
        assertNull(call.agentLevel())
    }

    @Test
    fun `a lost socket reconnects fast as the same session and restarts ICE on both sides`() =
        runBlocking<Unit> {
            call.join("agent", "call-1", create = true, muted = false)
            val first = sfu.joins.single()

            sfu.kill()

            until(10) { sfu.joins.size == 2 }
            val again = sfu.joins[1]
            assertEquals(first.session_id, again.session_id)
            assertEquals(FakeSfu.TOKEN, again.token)
            val details = assertNotNull(again.reconnect_details)
            assertEquals(
                WebsocketReconnectStrategy.WEBSOCKET_RECONNECT_STRATEGY_FAST,
                details.strategy,
            )
            assertEquals(1, details.reconnect_attempt)
            assertEquals(FakeSfu.EDGE, details.from_sfu_id)
            assertEquals(
                listOf(TrackType.TRACK_TYPE_AUDIO),
                details.announced_tracks.map { it.track_type },
            )
            assertTrue(details.subscriptions.isEmpty())

            val offers = sfu.await<SetPublisherRequest>("SetPublisher", count = 2)
            assertTrue("ufrag1" in offers[1].sdp, "the publisher's offer restarts ICE")
            val restart = sfu.await<ICERestartRequest>("IceRestart").single()
            assertEquals(PeerType.PEER_TYPE_SUBSCRIBER, restart.peer_type)
            assertEquals(first.session_id, restart.session_id)
            until { call.state.value.connection == SfuConnection.Connected }
            assertEquals(1, sfu.coordinatorJoins.get())
        }

    @Test
    fun `a reconnect while muted offers the microphone as muted`() =
        runBlocking<Unit> {
            call.join("agent", "call-1", create = true, muted = false)
            call.setMuted(true)
            sfu.await<UpdateMuteStatesRequest>("UpdateMuteStates")

            sfu.kill()

            val offers = sfu.await<SetPublisherRequest>("SetPublisher", count = 2)
            assertFalse(offers[0].tracks.single().muted)
            assertTrue(offers[1].tracks.single().muted, "the new offer says unmuted")
            assertTrue(
                assertNotNull(sfu.joins[1].reconnect_details).announced_tracks.single().muted
            )
        }

    @Test
    fun `an ICE restart the SFU asks for while muted offers the microphone as muted`() =
        runBlocking<Unit> {
            call.join("agent", "call-1", create = true, muted = false)
            call.setMuted(true)
            sfu.await<UpdateMuteStatesRequest>("UpdateMuteStates")

            sfu.send(
                SfuEvent(
                    ice_restart = ICERestart(peer_type = PeerType.PEER_TYPE_PUBLISHER_UNSPECIFIED)
                )
            )

            val offers = sfu.await<SetPublisherRequest>("SetPublisher", count = 2)
            assertTrue(offers[1].tracks.single().muted)
        }

    @Test
    fun `a socket lost while the call joins is reconnected once it has joined`() =
        runBlocking<Unit> {
            val gate = CompletableDeferred<Unit>()
            peers.holdPublisherOffers = gate
            val joining =
                launch(Dispatchers.IO) {
                    call.join("agent", "call-1", create = true, muted = false)
                }
            until { peers.publishers.singleOrNull()?.offering == true }

            sfu.kill()
            // Long enough for the call to see its socket end while it still joins.
            delay(500)
            gate.complete(Unit)
            joining.join()

            until(10) { sfu.joins.size == 2 }
            assertNotNull(sfu.joins[1].reconnect_details)
            until { call.state.value.connection == SfuConnection.Connected }
        }

    @Test
    fun `a socket lost while the call reconnects is reconnected again`() =
        runBlocking<Unit> {
            call.join("agent", "call-1", create = true, muted = false)
            val gate = CompletableDeferred<Unit>()
            val publisher = peers.publishers.single()
            publisher.holdOffers = gate
            sfu.kill()
            until(10) { sfu.joins.size == 2 && publisher.offering }

            sfu.kill()
            delay(500)
            gate.complete(Unit)

            until(15) { sfu.joins.size == 3 }
            assertEquals(2, sfu.joins[2].reconnect_details?.reconnect_attempt)
            until { call.state.value.connection == SfuConnection.Connected }
        }

    @Test
    fun `an offer of the SFU's that could not be answered reconnects, which asks for it again`() =
        runBlocking<Unit> {
            call.join("agent", "call-1", create = true, muted = false)
            peers.subscribers.single().failNextSet = "the description was refused"

            sfu.send(SfuEvent(subscriber_offer = SubscriberOffer(sdp = REMOTE_OFFER)))

            until(10) { sfu.joins.size == 2 }
            assertNotNull(sfu.joins[1].reconnect_details)
            sfu.await<ICERestartRequest>("IceRestart")
            assertTrue(sfu.sent<SendAnswerRequest>("SendAnswer").isEmpty())
            until { call.state.value.connection == SfuConnection.Connected }
        }

    @Test
    fun `an offer that could not be answered while the call reconnects is asked for again`() =
        runBlocking<Unit> {
            call.join("agent", "call-1", create = true, muted = false)
            val gate = CompletableDeferred<Unit>()
            val publisher = peers.publishers.single()
            val subscriber = peers.subscribers.single()
            publisher.holdOffers = gate
            sfu.kill()
            until(10) { sfu.joins.size == 2 && publisher.offering }

            subscriber.failNextSet = "the description was refused"
            sfu.send(SfuEvent(subscriber_offer = SubscriberOffer(sdp = REMOTE_OFFER)))
            until { subscriber.failNextSet == null }
            gate.complete(Unit)

            until(15) { sfu.joins.size == 3 }
            assertEquals(2, sfu.joins[2].reconnect_details?.reconnect_attempt)
            sfu.await<ICERestartRequest>("IceRestart", count = 2)
            until { call.state.value.connection == SfuConnection.Connected }
        }

    @Test
    fun `offers that keep failing ask for a rejoin`() =
        runBlocking<Unit> {
            call.join("agent", "call-1", create = true, muted = false)
            val subscriber = peers.subscribers.single()

            repeat(3) { round ->
                subscriber.failNextSet = "the description was refused"
                sfu.send(SfuEvent(subscriber_offer = SubscriberOffer(sdp = REMOTE_OFFER)))
                if (round < 2) {
                    until(10) { sfu.joins.size == round + 2 }
                    until { call.state.value.connection == SfuConnection.Connected }
                }
            }

            val requests = call.needsRejoin
            val signal = withTimeout(10.seconds) { requests.first() }
            assertIs<RtcException>(signal.cause)
            assertNull(signal.migratingFrom)
            assertEquals(0L, signal.networkWaitMs)
            assertIs<SfuConnection.Failed>(call.state.value.connection)
        }

    @Test
    fun `with no network a reconnect waits for one, and spends no try meanwhile`() =
        runBlocking<Unit> {
            call.join("agent", "call-1", create = true, muted = false)
            network.online = false

            sfu.kill()
            until { call.state.value.connection is SfuConnection.Reconnecting }
            // Longer than three tries over no network took before they gave the session up.
            delay(7_000)

            assertIs<SfuConnection.Reconnecting>(call.state.value.connection)
            assertEquals(1, sfu.joins.size)
            network.online = true

            until(10) { sfu.joins.size == 2 }
            val details = assertNotNull(sfu.joins[1].reconnect_details)
            assertEquals(1, details.reconnect_attempt)
            assertEquals(sfu.joins[0].session_id, sfu.joins[1].session_id)
            until { call.state.value.connection == SfuConnection.Connected }
        }

    @Test
    fun `a network back after the SFU let go of the session asks for a rejoin at once`() =
        runBlocking<Unit> {
            sfu.fastReconnectDeadlineSeconds = 1
            call.join("agent", "call-1", create = true, muted = false)
            network.online = false

            sfu.kill()
            until { call.state.value.connection is SfuConnection.Reconnecting }
            delay(2_000)
            assertNull(withTimeoutOrNull(500) { call.needsRejoin.first() })
            network.online = true

            val requests = call.needsRejoin
            val cause = withTimeout(5.seconds) { requests.first() }.cause
            assertIs<SfuLostTooLong>(cause)
            assertIs<SfuConnection.Failed>(call.state.value.connection)
            assertEquals(1, sfu.joins.size, "no fast reconnect the SFU would refuse")
        }

    @Test
    fun `a network that never comes back gives the session up after the limit`() =
        runBlocking<Unit> {
            val patient = SfuCall(scope, dependencies(sfu.coordinator, offlineLimitMs = 1_500))
            patient.join("agent", "call-1", create = true, muted = false)
            network.online = false

            sfu.kill()

            assertNull(withTimeoutOrNull(1_000) { patient.needsRejoin.first() })
            val requests = patient.needsRejoin
            val cause = withTimeout(5.seconds) { requests.first() }.cause
            assertIs<SfuLostTooLong>(cause)
            assertIs<SfuConnection.Failed>(patient.state.value.connection)
            assertEquals(1, sfu.joins.size)
            patient.leave()
        }

    @Test
    fun `a reconnect asks the SFU over new connections, not ones from before the loss`() =
        runBlocking<Unit> {
            call.join("agent", "call-1", create = true, muted = false)
            sfu.await<SetPublisherRequest>("SetPublisher")
            val before = sfu.rpcPorts.toSet()

            sfu.kill()

            sfu.await<SetPublisherRequest>("SetPublisher", count = 2)
            sfu.await<ICERestartRequest>("IceRestart")
            val after = sfu.rpcPorts.drop(before.size).toSet()
            assertTrue(after.isNotEmpty())
            assertTrue(
                after.none { it in before },
                "a signalling call went over a connection kept from before the loss",
            )
        }

    @Test
    fun `a reconnect whose socket opens and is never answered is given up for the next`() =
        runBlocking<Unit> {
            val quick = SfuCall(scope, dependencies(sfu.coordinator, reconnectAnswerMs = 1_000))
            quick.join("agent", "call-1", create = true, muted = false)
            sfu.stallJoins.set(1)

            sfu.kill()

            // One second for the socket that says nothing, two before the next try: well under
            // the ten a first join waits for its answer.
            until(6) { sfu.joins.size == 3 }
            assertEquals(
                listOf(1, 2),
                sfu.joins.drop(1).map { it.reconnect_details?.reconnect_attempt },
            )
            until { quick.state.value.connection == SfuConnection.Connected }
            quick.leave()
        }

    @Test
    fun `three failed fast reconnects ask for a rejoin`() =
        runBlocking<Unit> {
            call.join("agent", "call-1", create = true, muted = false)
            sfu.refuseJoins.set(3)

            sfu.kill()

            val requests = call.needsRejoin
            val cause = withTimeout(30.seconds) { requests.first() }.cause
            assertIs<SfuSocketClosed>(cause)
            assertIs<SfuConnection.Failed>(call.state.value.connection)
            assertEquals(4, sfu.joins.size)
            assertEquals(
                listOf(1, 2, 3),
                sfu.joins.drop(1).map { it.reconnect_details?.reconnect_attempt },
            )
        }

    @Test
    fun `an SFU asking for a rejoin gets one without a fast reconnect`() =
        runBlocking<Unit> {
            call.join("agent", "call-1", create = true, muted = false)

            sfu.send(
                SfuEvent(
                    error =
                        ErrorEvent(
                            error =
                                SfuError(
                                    code = ErrorCode.ERROR_CODE_UNSPECIFIED,
                                    message = "go elsewhere",
                                ),
                            reconnect_strategy =
                                WebsocketReconnectStrategy.WEBSOCKET_RECONNECT_STRATEGY_REJOIN,
                        )
                )
            )

            val requests = call.needsRejoin
            val cause = withTimeout(5.seconds) { requests.first() }.cause
            assertIs<SfuSocketClosed>(cause)
            assertEquals(1, sfu.joins.size)
        }

    @Test
    fun `an SFU that disconnects this device ends the call, with no reconnect and no rejoin`() =
        runBlocking<Unit> {
            call.join("agent", "call-1", create = true, muted = false)

            sfu.send(
                SfuEvent(
                    error =
                        ErrorEvent(
                            error =
                                SfuError(
                                    code = ErrorCode.ERROR_CODE_UNSPECIFIED,
                                    message = "removed from the call",
                                ),
                            reconnect_strategy =
                                WebsocketReconnectStrategy.WEBSOCKET_RECONNECT_STRATEGY_DISCONNECT,
                        )
                )
            )

            withTimeout(5.seconds) { call.ended.first() }
            assertIs<SfuConnection.Failed>(call.state.value.connection)
            assertNull(withTimeoutOrNull(1.seconds) { call.needsRejoin.first() })
            assertEquals(1, sfu.joins.size)
        }

    @Test
    fun `the SFU ending the call is heard and does not reconnect`() =
        runBlocking<Unit> {
            call.join("agent", "call-1", create = true, muted = false)

            sfu.send(SfuEvent(call_ended = CallEnded()))

            withTimeout(5.seconds) { call.ended.first() }
            assertEquals(SfuConnection.Left, call.state.value.connection)
            sfu.kill()
            assertNull(withTimeoutOrNull(1.seconds) { until { sfu.joins.size > 1 } })
        }

    @Test
    fun `leaving tells the SFU and frees the call's WebRTC, once`() =
        runBlocking<Unit> {
            call.join("agent", "call-1", create = true, muted = false)
            val session = sfu.joins.single().session_id

            call.leave("done")

            until { sfu.requests.any { it.leave_call_request != null } }
            val leave = sfu.requests.first { it.leave_call_request != null }.leave_call_request
            assertEquals(session, leave?.session_id)
            assertEquals("done", leave?.reason)
            assertTrue(peers.publishers.single().closed)
            assertTrue(peers.subscribers.single().closed)
            assertTrue(peers.disposed)
            assertEquals(SfuConnection.Left, call.state.value.connection)
            assertTrue(call.state.value.participants.isEmpty())

            call.leave("again")
            assertEquals(1, sfu.requests.count { it.leave_call_request != null })
        }

    @Test
    fun `leaving waits for a call into WebRTC before it frees the peer connections`() =
        runBlocking<Unit> {
            call.join("agent", "call-1", create = true, muted = false)
            val subscriber = peers.subscribers.single()
            val gate = CountDownLatch(1)
            val leaving =
                try {
                    subscriber.holdNextRemote = gate
                    sfu.send(SfuEvent(subscriber_offer = SubscriberOffer(sdp = REMOTE_OFFER)))
                    assertTrue(subscriber.inWebRtc.await(5, TimeUnit.SECONDS))

                    val job = launch(Dispatchers.IO) { call.leave("done") }
                    until { sfu.requests.any { it.leave_call_request != null } }
                    assertFalse(subscriber.closed, "closed under a call into WebRTC")
                    job
                } finally {
                    gate.countDown()
                }
            leaving.join()

            assertTrue(subscriber.closed)
            assertFalse(subscriber.closedWhileBusy)
            assertTrue(peers.disposed)
        }

    @Test
    fun `a first join the SFU did not answer is tried again, as a new session`() =
        runBlocking<Unit> {
            sfu.refuseJoins.set(2)

            call.join("agent", "call-1", create = true, muted = false)

            assertEquals(SfuConnection.Connected, call.state.value.connection)
            assertEquals(3, sfu.joins.size)
            assertEquals(3, sfu.joins.map { it.session_id }.toSet().size)
            assertTrue(sfu.joins.all { it.reconnect_details == null })
            assertEquals(sfu.joins.last().session_id, call.state.value.localSessionId)
            // Each try is the whole join: the coordinator may hand out another SFU.
            assertEquals(3, sfu.coordinatorJoins.get())
            val offered = sfu.await<SetPublisherRequest>("SetPublisher").single()
            assertEquals(sfu.joins.last().session_id, offered.session_id)
        }

    @Test
    fun `a first join the SFU never answers fails after three tries`() =
        runBlocking<Unit> {
            sfu.refuseJoins.set(5)

            assertFailsWith<SfuSocketClosed> {
                call.join("agent", "call-1", create = true, muted = false)
            }

            assertIs<SfuConnection.Failed>(call.state.value.connection)
            assertEquals(3, sfu.joins.size)
            assertTrue(peers.disposed)
        }

    @Test
    fun `a first join the SFU refused with an error is not tried again`() =
        runBlocking<Unit> {
            sfu.errorJoins.set(1)

            val refused =
                assertFailsWith<SfuSocketClosed> {
                    call.join("agent", "call-1", create = true, muted = false)
                }

            assertIs<SfuDisconnect.Refused>(refused.disconnect)
            assertEquals(1, sfu.joins.size)
            assertIs<SfuConnection.Failed>(call.state.value.connection)
        }

    @Test
    fun `a refused join fails the call and frees what it built`() =
        runBlocking<Unit> {
            val refusing =
                object : CoordinatorJoin {
                    override suspend fun join(
                        callType: String,
                        callId: String,
                        create: Boolean,
                        connectionId: String?,
                        migratingFrom: String?,
                    ): JoinCredentials = throw SfuJoinException(403, 17, "the join was refused")
                }
            val failing = SfuCall(scope, dependencies(refusing))

            assertFailsWith<SfuJoinException> {
                failing.join("agent", "call-1", create = true, muted = false)
            }

            assertIs<SfuConnection.Failed>(failing.state.value.connection)
            assertTrue(peers.disposed)
            assertTrue(sfu.joins.isEmpty())
        }

    @Test
    fun `a join the coordinator refused is asked for once`() =
        runBlocking<Unit> {
            val asked = AtomicInteger()
            val refusing = coordinator {
                asked.set(it)
                throw SfuJoinException(404, 16, "no such call")
            }
            val failing = SfuCall(scope, dependencies(refusing))

            val refused =
                assertFailsWith<SfuJoinException> {
                    failing.join("agent", "call-1", create = true, muted = false)
                }

            assertEquals(404, refused.httpStatus)
            assertEquals(1, asked.get())
        }

    @Test
    fun `a network lost while the coordinator is asked is waited for, and the join goes on`() =
        runBlocking<Unit> {
            val flapping = coordinator { asked ->
                if (asked == 1) {
                    network.online = false
                    throw SfuJoinException(null, null, "the join had no answer", IOException())
                }
            }
            val joining = SfuCall(scope, dependencies(flapping))
            val join =
                launch(Dispatchers.IO) {
                    joining.join("agent", "call-1", create = true, muted = false)
                }
            delay(1_500)
            assertTrue(join.isActive, "the join gave up while the network was away")
            assertTrue(sfu.joins.isEmpty())

            network.online = true
            join.join()

            assertEquals(SfuConnection.Connected, joining.state.value.connection)
            assertEquals(1, sfu.joins.size)
            joining.leave()
        }

    @Test
    fun `a network lost while the SFU is joined is waited for, and the join goes on`() =
        runBlocking<Unit> {
            sfu.refuseJoins.set(1)
            // The network goes as the coordinator has answered, so the SFU's socket fails over
            // none.
            val flapping = coordinator { asked -> if (asked == 1) network.online = false }
            val joining = SfuCall(scope, dependencies(flapping))
            val join =
                launch(Dispatchers.IO) {
                    joining.join("agent", "call-1", create = true, muted = false)
                }
            until { sfu.joins.size == 1 }
            delay(1_500)
            assertTrue(join.isActive, "the join gave up while the network was away")
            assertEquals(1, sfu.joins.size)

            network.online = true
            join.join()

            assertEquals(SfuConnection.Connected, joining.state.value.connection)
            assertEquals(2, sfu.joins.size)
            assertTrue(sfu.joins.all { it.reconnect_details == null })
            joining.leave()
        }

    @Test
    fun `a join started with no network joins when there is one`() =
        runBlocking<Unit> {
            network.online = false
            val join =
                launch(Dispatchers.IO) {
                    call.join("agent", "call-1", create = true, muted = false)
                }
            // Longer than a join with no network took to fail.
            delay(3_000)
            assertTrue(join.isActive)
            assertEquals(0, sfu.coordinatorJoins.get())

            network.online = true
            join.join()

            assertEquals(SfuConnection.Connected, call.state.value.connection)
            assertEquals(1, sfu.coordinatorJoins.get())
            assertEquals(1, sfu.joins.size)
        }

    @Test
    fun `a join with no network past its limit fails once, and says there was none`() =
        runBlocking<Unit> {
            network.online = false
            val limited = SfuCall(scope, dependencies(sfu.coordinator, joinLimitMs = 1_500))

            val failure =
                assertFailsWith<SfuJoinException> {
                    limited.join("agent", "call-1", create = true, muted = false)
                }

            assertEquals("the device had no network", failure.message)
            assertNull(failure.httpStatus)
            assertIs<SfuConnection.Failed>(limited.state.value.connection)
            assertEquals(0, sfu.coordinatorJoins.get())
            assertTrue(peers.disposed)
        }

    @Test
    fun `a join cancelled while it waits for a network leaves no call and nothing behind`() =
        runBlocking<Unit> {
            network.online = false
            val join =
                launch(Dispatchers.IO) {
                    call.join("agent", "call-1", create = true, muted = false)
                }
            delay(700)

            withTimeout(2.seconds) { join.cancelAndJoin() }

            assertEquals(SfuConnection.Left, call.state.value.connection)
            assertTrue(peers.disposed)
            assertTrue(peers.publishers.isEmpty())
            network.online = true
            delay(700)
            assertEquals(0, sfu.coordinatorJoins.get())
        }

    @Test
    fun `abandon cancels an in-flight join inside coordinator immediately`() =
        runBlocking<Unit> {
            val entered = CompletableDeferred<Unit>()
            val blocked = CompletableDeferred<Unit>()
            val abandoning =
                SfuCall(
                    scope,
                    dependencies(
                        coordinator {
                            entered.complete(Unit)
                            blocked.await()
                        },
                        joinLimitMs = 30_000,
                    ),
                )
            val join =
                launch(Dispatchers.IO) {
                    abandoning.join("agent", "call-1", create = true, muted = false)
                }
            entered.await()
            abandoning.abandon()
            withTimeout(2.seconds) { join.join() }
            assertEquals(SfuConnection.Left, abandoning.state.value.connection)
            assertTrue(peers.disposed)
        }

    @Test
    fun `cancelling join waits for in-flight attempt to exit before disposing peers`() =
        runBlocking<Unit> {
            val entered = CountDownLatch(1)
            val release = CountDownLatch(1)
            var disposedBeforeExit = true
            val slow =
                SfuCall(
                    scope,
                    dependencies(
                        coordinator {
                            entered.countDown()
                            release.await(5, TimeUnit.SECONDS)
                            disposedBeforeExit = peers.disposed
                            throw IOException("stopped")
                        },
                        joinLimitMs = 30_000,
                    ),
                )
            val join =
                launch(Dispatchers.IO) {
                    slow.join("agent", "call-1", create = true, muted = false)
                }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            join.cancel()
            assertNull(withTimeoutOrNull(150) { join.join() })
            assertFalse(peers.disposed)
            release.countDown()
            withTimeout(2.seconds) { join.join() }
            assertFalse(disposedBeforeExit)
            assertTrue(peers.disposed)
            assertEquals(SfuConnection.Left, slow.state.value.connection)
        }

    @Test
    fun `join stopped before launch or during failure sets state to Left`() =
        runBlocking<Unit> {
            call.abandon()
            call.join("agent", "call-1", create = true, muted = false)
            assertEquals(SfuConnection.Left, call.state.value.connection)
            assertTrue(peers.disposed)

            val freshPeers = ScriptedPeerFactory()
            lateinit var failing: SfuCall
            failing =
                SfuCall(
                    scope,
                    SfuDependencies(
                        http = http,
                        join =
                            coordinator {
                                failing.abandon()
                                throw IOException("boom")
                            },
                        link = NoCoordinatorLink,
                        peers = freshPeers,
                        clientHeaderLong = "test-long",
                        clientHeaderShort = "test-short",
                        network = network,
                        joinLimitMs = 30_000,
                    ),
                )
            failing.join("agent", "call-1", create = true, muted = false)
            assertEquals(SfuConnection.Left, failing.state.value.connection)
            assertTrue(freshPeers.disposed)
        }

    @Test
    fun `a join given up while it waits for a network returns at once with nothing joined`() =
        runBlocking<Unit> {
            network.online = false
            val join =
                launch(Dispatchers.IO) {
                    call.join("agent", "call-1", create = true, muted = false)
                }
            delay(700)

            call.abandon()

            withTimeout(2.seconds) { join.join() }
            assertFalse(join.isCancelled)
            assertTrue(peers.disposed)
            assertEquals(0, sfu.coordinatorJoins.get())
        }

    @Test
    fun `another network coming and going leaves the socket the call is on alone`() =
        runBlocking<Unit> {
            network.default = "mobile"
            call.join("agent", "call-1", create = true, muted = false)

            // Wi-Fi comes back and becomes the default, then goes again: the socket is on mobile
            // data all along.
            network.moveTo("wifi")
            delay(500)
            network.gone += "wifi"
            network.moveTo("mobile")
            delay(1_000)

            assertEquals(1, sfu.joins.size)
            assertEquals(SfuConnection.Connected, call.state.value.connection)
        }

    @Test
    fun `the network the socket is on going reconnects at once, over the one that is left`() =
        runBlocking<Unit> {
            network.default = "wifi"
            call.join("agent", "call-1", create = true, muted = false)

            network.gone += "wifi"
            network.moveTo("mobile")

            until(3) { sfu.joins.size == 2 }
            assertNotNull(sfu.joins[1].reconnect_details)
            until { call.state.value.connection == SfuConnection.Connected }

            // The socket is on mobile data now: Wi-Fi back is no reason to replace it.
            network.moveTo("wifi")
            delay(1_000)
            assertEquals(2, sfu.joins.size)
        }

    private fun dependencies(
        join: CoordinatorJoin,
        offlineLimitMs: Long = VoiceCall.OFFLINE_LIMIT_MS,
        reconnectAnswerMs: Long = SfuCall.RECONNECT_ANSWER_MS,
        joinLimitMs: Long = SfuCall.JOIN_LIMIT_MS,
    ) =
        SfuDependencies(
            http = http,
            join = join,
            link = NoCoordinatorLink,
            peers = peers,
            clientHeaderLong =
                "stream-agents-android-v0|os=Android 14|api_version=34|device_model=test",
            clientHeaderShort = "stream-agents-android-v0",
            network = network,
            offlineLimitMs = offlineLimitMs,
            reconnectAnswerMs = reconnectAnswerMs,
            joinLimitMs = joinLimitMs,
        )

    /** The device's network, which a test takes away and gives back. */
    private class FakeNetwork : NetworkSignal {
        @Volatile var online = true

        /** The default network, by name, which a socket opened now is on. */
        @Volatile var default: String = "wifi"

        /** The networks that are no longer there. */
        val gone: MutableSet<String> = ConcurrentHashMap.newKeySet()

        private val moved = MutableSharedFlow<Unit>(extraBufferCapacity = 16)

        override val changes: Flow<Unit> = moved

        override fun current(): Any = default

        override fun isGone(network: Any): Boolean = network in gone

        override fun isOnline(): Boolean = online

        /** The default network becomes [network], as the platform would say. */
        suspend fun moveTo(network: String) {
            withTimeout(5.seconds) { moved.subscriptionCount.first { it > 0 } }
            default = network
            gone -= network
            moved.tryEmit(Unit)
        }
    }

    /** A coordinator that runs [before] each time it is asked, then answers as [sfu]'s does. */
    private fun coordinator(before: suspend (asked: Int) -> Unit): CoordinatorJoin {
        val asked = AtomicInteger()
        return object : CoordinatorJoin {
            override suspend fun join(
                callType: String,
                callId: String,
                create: Boolean,
                connectionId: String?,
                migratingFrom: String?,
            ): JoinCredentials {
                before(asked.incrementAndGet())
                val coordinator = sfu.coordinator
                return coordinator.join(
                    callType = callType,
                    callId = callId,
                    create = create,
                    connectionId = connectionId,
                    migratingFrom = migratingFrom,
                )
            }
        }
    }

    private companion object {
        const val CANDIDATE = "candidate:1 1 udp 2122260223 10.0.0.1 50000 typ host"

        const val REMOTE_OFFER =
            "v=0\r\no=- 5 2 IN IP4 127.0.0.1\r\ns=-\r\nt=0 0\r\n" +
                "m=audio 9 UDP/TLS/RTP/SAVPF 111\r\na=mid:0\r\na=sendonly\r\n" +
                "a=msid:agentprefix:TRACK_TYPE_AUDIO track-1\r\n" +
                "a=rtpmap:111 opus/48000/2\r\na=fmtp:111 minptime=10;stereo=1;useinbandfec=1\r\n"
    }
}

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

package io.getstream.agents.android.voice.internal.sfu.rtc

import android.util.Log
import io.getstream.agents.android.core.InternalAgentsApi
import io.getstream.agents.android.voice.transport.IceServerDto
import java.nio.ByteBuffer
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import org.webrtc.AudioTrack

/** Which half of an offer/answer exchange a session description is. */
internal enum class SdpKind {
    OFFER,
    ANSWER,
}

/** A peer connection's ICE connection state, one to one with WebRTC's. */
internal enum class IceState {
    NEW,
    CHECKING,
    CONNECTED,
    COMPLETED,
    DISCONNECTED,
    FAILED,
    CLOSED,
}

/**
 * One peer connection to the SFU, audio only. Session descriptions are SDP text; ICE candidates are
 * the JSON the SFU carries in `ICETrickle.ice_candidate`.
 *
 * Every suspending call throws [RtcException] when WebRTC refuses it.
 */
internal interface RtcPeer {
    val iceState: StateFlow<IceState>

    /**
     * The candidates this side gathers, as `ICETrickle.ice_candidate` JSON. One collector: what is
     * gathered before it starts collecting is kept for it.
     */
    val localCandidates: Flow<String>

    suspend fun createOffer(iceRestart: Boolean = false): String

    suspend fun createAnswer(): String

    suspend fun setLocal(kind: SdpKind, sdp: String)

    /** Sets the remote description, then adds the candidates that came before it. */
    suspend fun setRemote(kind: SdpKind, sdp: String)

    /** Adds a remote candidate, or keeps it until a remote description is set. */
    suspend fun addRemoteCandidate(json: String)

    fun close()
}

/** The peer connection that sends the microphone. */
internal interface PublisherPeer : RtcPeer {
    /** Adds [track] on a send-only audio transceiver. */
    fun addAudio(track: LocalAudio)
}

/** The peer connection that receives the other participants' audio. */
internal interface SubscriberPeer : RtcPeer {
    /** Remote audio as it comes and goes. One collector, as [localCandidates]. */
    val remoteAudio: Flow<RemoteAudioEvent>
}

/**
 * A remote audio track arriving or leaving, by its media stream id. The SFU names a stream `<track
 * lookup prefix>:<track type>`, which says whose it is.
 */
internal sealed interface RemoteAudioEvent {
    val streamId: String

    data class Added(override val streamId: String, val track: AudioTrack) : RemoteAudioEvent

    data class Removed(override val streamId: String) : RemoteAudioEvent
}

/** Builds the peer connections and the microphone of one call, and frees them in [dispose]. */
internal interface PeerFactory {
    fun publisher(ice: List<IceServerDto>): PublisherPeer

    fun subscriber(ice: List<IceServerDto>): SubscriberPeer

    /**
     * The offer a peer connection with a single audio transceiver makes (send-only for the
     * [publisher], receive-only otherwise), for the join request's capabilities. Never video.
     */
    suspend fun throwawayOffer(publisher: Boolean): String

    /** A new microphone track. Muting it sends silence: [LocalAudio.setEnabled] false. */
    fun localAudio(): LocalAudio

    /** Mutes the microphone at the audio device, so nothing is recorded while muted. */
    fun setMicMuted(muted: Boolean)

    /** What the microphone records, as 16-bit PCM, or null to stop listening. */
    fun onMicSamples(listener: ((ByteBuffer, sampleRate: Int, channels: Int) -> Unit)?)

    /** Called each time the audio device starts recording, or null to stop being told. */
    fun onRecordingStarted(listener: (() -> Unit)?)

    fun dispose()
}

/** WebRTC refused an operation; [message] is WebRTC's own reason. */
internal class RtcException(message: String) : Exception(message)

private const val TAG = "StreamAgents"

/**
 * Writes to logcat at warn level. Never a session description, a candidate or a URL: both carry
 * addresses.
 */
internal fun rtcWarn(message: String) {
    Log.w(TAG, message)
}

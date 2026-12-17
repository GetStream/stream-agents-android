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

package io.getstream.agents.android.voice.internal.sfu.proto

import com.squareup.wire.FieldEncoding
import com.squareup.wire.ProtoWriter
import io.getstream.agents.android.voice.internal.sfu.proto.event.JoinRequest
import io.getstream.agents.android.voice.internal.sfu.proto.event.LeaveCallRequest
import io.getstream.agents.android.voice.internal.sfu.proto.event.SfuEvent
import io.getstream.agents.android.voice.internal.sfu.proto.event.SfuRequest
import io.getstream.agents.android.voice.internal.sfu.proto.event.SubscriberOffer
import io.getstream.agents.android.voice.internal.sfu.proto.models.ClientDetails
import io.getstream.agents.android.voice.internal.sfu.proto.models.Error as SfuError
import io.getstream.agents.android.voice.internal.sfu.proto.models.ErrorCode
import io.getstream.agents.android.voice.internal.sfu.proto.models.ICETrickle
import io.getstream.agents.android.voice.internal.sfu.proto.models.Sdk
import io.getstream.agents.android.voice.internal.sfu.proto.models.SdkType
import io.getstream.agents.android.voice.internal.sfu.proto.signal.SetPublisherRequest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import okio.Buffer
import okio.ByteString.Companion.encodeUtf8

/** The generated SFU protocol: where it lives, and what it does with what it doesn't know. */
class ProtoWireTest {

    @Test
    fun `the generated classes live under this SDK's package, not Stream Video's`() {
        val root = "io.getstream.agents.android.voice.internal.sfu.proto"
        assertEquals("$root.event", SfuEvent::class.java.packageName)
        assertEquals("$root.event", SfuRequest::class.java.packageName)
        assertEquals("$root.models", ICETrickle::class.java.packageName)
        assertEquals("$root.signal", SetPublisherRequest::class.java.packageName)
    }

    @Test
    fun `a join request survives the wire`() {
        val request =
            SfuRequest(
                join_request =
                    JoinRequest(
                        token = "t",
                        session_id = "session-1",
                        subscriber_sdp = "v=0 sub",
                        publisher_sdp = "v=0 pub",
                        client_details =
                            ClientDetails(
                                sdk =
                                    Sdk(
                                        type = SdkType.SDK_TYPE_UNSPECIFIED,
                                        major = "0",
                                        minor = "9",
                                        patch = "3",
                                    ),
                                webrtc_version = "156.0.7",
                            ),
                    )
            )

        val decoded = SfuRequest.ADAPTER.decode(request.encode())

        assertEquals(request, decoded)
        assertNull(decoded.leave_call_request)
        assertEquals(
            LeaveCallRequest("session-1", "user"),
            SfuRequest.ADAPTER.decode(
                    SfuRequest(leave_call_request = LeaveCallRequest("session-1", "user")).encode()
                )
                .leave_call_request,
        )
    }

    @Test
    fun `an event survives the wire`() {
        val event =
            SfuEvent(subscriber_offer = SubscriberOffer(sdp = "v=0 offer", negotiation_id = 2))

        val decoded = SfuEvent.ADAPTER.decode(event.encode())

        assertEquals("v=0 offer", decoded.subscriber_offer?.sdp)
        assertEquals(2, decoded.subscriber_offer?.negotiation_id)
    }

    @Test
    fun `an event this client does not know decodes to nothing it knows, not a failure`() {
        val buffer = Buffer()
        // A oneof member the SFU added after these protos were copied.
        ProtoWriter(buffer).apply {
            writeTag(999, FieldEncoding.LENGTH_DELIMITED)
            writeVarint32(3)
            writeBytes("new".encodeUtf8())
        }

        val decoded = SfuEvent.ADAPTER.decode(buffer.readByteArray())

        assertNull(decoded.subscriber_offer)
        assertNull(decoded.join_response)
        assertNull(decoded.error)
        assertNull(decoded.call_ended)
        assertTrue(decoded.unknownFields.size > 0)
    }

    @Test
    fun `an error code this client does not know reads as unspecified, not a failure`() {
        val buffer = Buffer()
        ProtoWriter(buffer).apply {
            writeTag(1, FieldEncoding.VARINT)
            writeVarint32(9_999)
            writeTag(3, FieldEncoding.VARINT)
            writeVarint32(1)
        }

        val decoded = SfuError.ADAPTER.decode(buffer.readByteArray())

        assertEquals(ErrorCode.ERROR_CODE_UNSPECIFIED, decoded.code)
        assertTrue(decoded.should_retry)
        assertTrue(decoded.unknownFields.size > 0)
    }
}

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

package io.getstream.agents.android.ui

import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MessageListTest {

    @Test
    fun anAttachmentWhoseReadGrantIsGoneIsNotOpenedAndDoesNotCrash() {
        val asked = mutableListOf<Intent>()
        // As after a restart: the grant to read a picked file is gone, so handing it on is refused.
        val context =
            object : ContextWrapper(RuntimeEnvironment.getApplication()) {
                override fun startActivity(intent: Intent) {
                    asked += intent
                    throw SecurityException("Permission Denial: reading content://media/picker/0/1")
                }
            }
        val intent =
            attachmentViewIntent(MessageAttachment.image(Uri.parse("content://media/picker/0/1")))!!

        openAttachment(context, intent)

        assertEquals(1, asked.size)
    }

    @Test
    fun anAttachmentOpensAsItsTypeOrAWildcardForItsKind() {
        assertEquals(
            "application/pdf",
            attachmentViewType(MessageAttachment.Kind.File, "application/pdf", scheme = "content"),
        )
        assertEquals(
            "image/*",
            attachmentViewType(MessageAttachment.Kind.Image, mimeType = null, scheme = "content"),
        )
        assertEquals(
            "video/*",
            attachmentViewType(MessageAttachment.Kind.Video, mimeType = null, scheme = "file"),
        )
        assertEquals(
            "audio/*",
            attachmentViewType(MessageAttachment.Kind.Audio, mimeType = "", scheme = "content"),
        )
        assertEquals(
            "*/*",
            attachmentViewType(MessageAttachment.Kind.File, mimeType = "pdf", scheme = "content"),
        )
    }

    @Test
    fun aWebAttachmentOpensAsALinkWithoutAType() {
        assertNull(attachmentViewType(MessageAttachment.Kind.Image, "image/png", scheme = "https"))
        assertNull(
            attachmentViewType(MessageAttachment.Kind.File, mimeType = null, scheme = "HTTP")
        )
    }
}

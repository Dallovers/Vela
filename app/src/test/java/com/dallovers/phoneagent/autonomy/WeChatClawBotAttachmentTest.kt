package com.dallovers.phoneagent.autonomy

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

/** v10: official iLink Bot CDN download + AES-128-ECB / PKCS#7 attachment decryption. */
class WeChatClawBotAttachmentTest {
    companion object {
        private const val NIST_KEY_HEX = "2b7e151628aed2a6abf7158809cf4f3c"
        private const val NIST_PLAIN_16 = "6bc1bee22e409f96e93d7e117393172a"
        private const val NIST_CIPHER_16 = "3ad77bb40d7a3660a89ecaf32466ef97"
    }

    private class FakeBinaryTransport(
        private val response: ClawBotBinaryResponse,
    ) : ClawBotBinaryTransport {
        val requests = mutableListOf<ClawBotHttpRequest>()
        override fun download(request: ClawBotHttpRequest): ClawBotBinaryResponse {
            requests.add(request)
            return response
        }
    }

    private fun clientOf(
        response: ClawBotBinaryResponse,
    ): Pair<WeChatClawBotClient, FakeBinaryTransport> {
        val binary = FakeBinaryTransport(response)
        val textTransport = object : ClawBotHttpTransport {
            override fun request(request: ClawBotHttpRequest) = ClawBotHttpResponse(200, "{}")
        }
        return WeChatClawBotClient(textTransport, binaryTransport = binary) to binary
    }

    private fun hexToBytes(hex: String): ByteArray {
        val out = ByteArray(hex.length / 2)
        for (i in out.indices) {
            out[i] = ((Character.digit(hex[i * 2], 16) shl 4) or Character.digit(hex[i * 2 + 1], 16)).toByte()
        }
        return out
    }

    private fun bytesToHex(bytes: ByteArray): String =
        bytes.joinToString("") { "%02x".format(it.toInt() and 0xFF) }

    private fun encryptWithJdk(plain: ByteArray, keyHex: String): ByteArray {
        val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(hexToBytes(keyHex), "AES"))
        return cipher.doFinal(plain)
    }

    private fun base64OfHexKey(hexKey: String): String =
        Base64.getEncoder().encodeToString(hexKey.toByteArray(StandardCharsets.US_ASCII))

    @Test
    fun aes128EcbPkcs5MatchesNistSp80038aVector() {
        val plaintext = hexToBytes(NIST_PLAIN_16)
        val ciphertext = encryptWithJdk(plaintext, NIST_KEY_HEX)
        assertEquals(NIST_CIPHER_16, bytesToHex(ciphertext.copyOfRange(0, 16)))
        assertArrayEquals(plaintext, WeChatClawBotClient.decryptAesEcbPkcs5(ciphertext, NIST_KEY_HEX))
        assertArrayEquals(ciphertext, WeChatClawBotClient.encryptAesEcbPkcs5(plaintext, NIST_KEY_HEX))
    }

    @Test
    fun decodeAesKeySupportsHexRawBase64AndBase64OfHex() {
        val expected = hexToBytes(NIST_KEY_HEX)
        assertArrayEquals(expected, WeChatClawBotClient.decodeAesKey(NIST_KEY_HEX))
        assertArrayEquals(expected, WeChatClawBotClient.decodeAesKey(Base64.getEncoder().encodeToString(expected)))
        assertArrayEquals(expected, WeChatClawBotClient.decodeAesKey(base64OfHexKey(NIST_KEY_HEX)))
        assertNull(WeChatClawBotClient.decodeAesKey(""))
        assertNull(WeChatClawBotClient.decodeAesKey("short"))
        assertNull(WeChatClawBotClient.decodeAesKey("!!!not-base64!!!"))
    }

    @Test
    fun fetchAttachmentDecryptsPdfFromCdnWithFileNameAndMime() {
        val pdf = "%PDF-1.4\n高数第2章讲义\n%%EOF".toByteArray(Charsets.UTF_8)
        val cipherBytes = encryptWithJdk(pdf, NIST_KEY_HEX)
        val (client, binary) = clientOf(ClawBotBinaryResponse(200, cipherBytes))
        val message = ClawBotInboundMessage(
            msgId = "p1", fromUserId = "u1", kind = ClawBotMessageKind.FILE,
            media = ClawBotMedia(
                encryptQueryParam = "enc+pdf/param",
                aesKey = base64OfHexKey(NIST_KEY_HEX),
                encryptType = 1,
                fileName = "高数第2章讲义.pdf",
                fileSizeText = pdf.size.toString(),
            ),
        )
        val result = client.fetchAttachment(message)
        assertTrue(result.success)
        assertArrayEquals(pdf, result.attachment!!.bytes)
        assertEquals("高数第2章讲义.pdf", result.attachment.fileName)
        assertEquals("application/pdf", result.attachment.mimeType)
        assertEquals(pdf.size, result.attachment.sizeBytes)
        assertTrue(binary.requests.single().url.contains("encrypted_query_param=enc%2Bpdf%2Fparam"))
    }

    @Test
    fun fetchAttachmentPrefersImageItemAesKeyHex() {
        val image = "PNG-BYTES".toByteArray(Charsets.UTF_8)
        val cipherBytes = encryptWithJdk(image, NIST_KEY_HEX)
        val (client, _) = clientOf(ClawBotBinaryResponse(200, cipherBytes))
        val message = ClawBotInboundMessage(
            msgId = "i1", fromUserId = "u1", kind = ClawBotMessageKind.IMAGE,
            media = ClawBotMedia(
                aesKeyHex = NIST_KEY_HEX,
                aesKey = base64OfHexKey("00000000000000000000000000000000"),
                fullUrl = "https://cdn.invalid/image",
            ),
        )
        val result = client.fetchAttachment(message)
        assertTrue(result.success)
        assertArrayEquals(image, result.attachment!!.bytes)
        assertEquals("图片.png", result.attachment.fileName)
        assertEquals("image/png", result.attachment.mimeType)
    }

    @Test
    fun unencryptedImageFallsBackToPlaintextBytes() {
        val raw = "PLAIN_PNG".toByteArray(Charsets.UTF_8)
        val (client, _) = clientOf(ClawBotBinaryResponse(200, raw))
        val message = ClawBotInboundMessage(
            msgId = "i2", fromUserId = "u1", kind = ClawBotMessageKind.IMAGE,
            media = ClawBotMedia(encryptQueryParam = "p", fileName = "photo.jpg"),
        )
        val result = client.fetchAttachment(message)
        assertTrue(result.success)
        assertArrayEquals(raw, result.attachment!!.bytes)
        assertEquals("image/jpeg", result.attachment.mimeType)
    }

    @Test
    fun fetchAttachmentUsesFullUrlWhenProvided() {
        val (client, binary) = clientOf(ClawBotBinaryResponse(200, "PLAIN".toByteArray(Charsets.UTF_8)))
        client.fetchAttachment(
            ClawBotInboundMessage(
                msgId = "i3", fromUserId = "u1", kind = ClawBotMessageKind.IMAGE,
                media = ClawBotMedia(fullUrl = "https://cdn.invalid/full-image"),
            ),
        )
        assertEquals("https://cdn.invalid/full-image", binary.requests.single().url)
    }

    @Test
    fun fetchAttachmentRejectsMissingKeyForFileVoiceAndVideo() {
        for (kind in listOf(ClawBotMessageKind.FILE, ClawBotMessageKind.VOICE, ClawBotMessageKind.VIDEO)) {
            val (client, _) = clientOf(ClawBotBinaryResponse(200, "SOME_BYTES".toByteArray(Charsets.UTF_8)))
            val result = client.fetchAttachment(
                ClawBotInboundMessage(msgId = "m", fromUserId = "u", kind = kind, media = ClawBotMedia(encryptQueryParam = "p")),
            )
            assertFalse(result.success)
            assertEquals("这个文件的信息不全，暂时打不开", result.errorMessage)
        }
    }

    @Test
    fun fetchAttachmentRejectsBadPaddingAndNonBlockAlignedCiphertext() {
        val (badPad, _) = clientOf(ClawBotBinaryResponse(200, ByteArray(16)))
        val message = ClawBotInboundMessage(
            msgId = "m", fromUserId = "u", kind = ClawBotMessageKind.FILE,
            media = ClawBotMedia(encryptQueryParam = "p", aesKeyHex = NIST_KEY_HEX, fileName = "a.pdf"),
        )
        val r1 = badPad.fetchAttachment(message)
        assertFalse(r1.success)
        assertEquals("文件解不开，可能已经过期", r1.errorMessage)

        val (shortBlock, _) = clientOf(ClawBotBinaryResponse(200, ByteArray(15)))
        assertFalse(shortBlock.fetchAttachment(message).success)
    }

    @Test
    fun fetchAttachmentRejectsHttpFailureEmptyAndOversize() {
        val message = ClawBotInboundMessage(
            msgId = "m", fromUserId = "u", kind = ClawBotMessageKind.FILE,
            media = ClawBotMedia(encryptQueryParam = "p", aesKeyHex = NIST_KEY_HEX, fileName = "a.pdf"),
        )
        val (httpFail, _) = clientOf(ClawBotBinaryResponse(500, ByteArray(0)))
        assertFalse(httpFail.fetchAttachment(message).success)
        val (empty, _) = clientOf(ClawBotBinaryResponse(200, ByteArray(0)))
        assertFalse(empty.fetchAttachment(message).success)
        val (tooBig, _) = clientOf(ClawBotBinaryResponse(200, ByteArray(32)))
        assertFalse(tooBig.fetchAttachment(message, maxBytes = 16).success)
    }

    @Test
    fun fetchAttachmentRejectsTextMessagesAndMissingMedia() {
        val (client, binary) = clientOf(ClawBotBinaryResponse(200, ByteArray(0)))
        assertFalse(client.fetchAttachment(ClawBotInboundMessage(msgId = "t", fromUserId = "u", kind = ClawBotMessageKind.TEXT, text = "hi")).success)
        assertFalse(client.fetchAttachment(ClawBotInboundMessage(msgId = "n", fromUserId = "u", kind = ClawBotMessageKind.FILE)).success)
        assertTrue(binary.requests.isEmpty())
    }

    @Test
    fun safeFileNameStripsPathsAndControlChars() {
        assertEquals("高数讲义.pdf", WeChatClawBotClient.safeFileName("C:\\Users\\me\\高数讲义.pdf"))
        assertEquals("notes.docx", WeChatClawBotClient.safeFileName("../../notes.docx"))
        assertEquals("文件.bin", WeChatClawBotClient.safeFileName("   "))
        assertFalse(WeChatClawBotClient.safeFileName("a\r\nb.pdf").contains("\n"))
        assertEquals(120, WeChatClawBotClient.safeFileName("x".repeat(300)).length)
    }

    @Test
    fun mimeTypeForCommonAttachments() {
        assertEquals("application/pdf", WeChatClawBotClient.mimeTypeFor("a.PDF"))
        assertEquals("image/png", WeChatClawBotClient.mimeTypeFor("a.png"))
        assertEquals("video/mp4", WeChatClawBotClient.mimeTypeFor("a.mp4"))
        assertEquals("audio/amr", WeChatClawBotClient.mimeTypeFor("a.amr"))
        assertEquals("application/vnd.openxmlformats-officedocument.wordprocessingml.document", WeChatClawBotClient.mimeTypeFor("a.docx"))
        assertEquals("application/octet-stream", WeChatClawBotClient.mimeTypeFor("a.unknownext"))
    }

    @Test
    fun defaultFileNameByMessageKind() {
        assertEquals("图片.png", WeChatClawBotClient.defaultFileName(ClawBotMessageKind.IMAGE))
        assertEquals("语音.amr", WeChatClawBotClient.defaultFileName(ClawBotMessageKind.VOICE))
        assertEquals("视频.mp4", WeChatClawBotClient.defaultFileName(ClawBotMessageKind.VIDEO))
        assertEquals("文件.bin", WeChatClawBotClient.defaultFileName(ClawBotMessageKind.FILE))
    }

    @Test
    fun jdkBinaryTransportRejectsPlainHttp() {
        val result = runCatching {
            JdkClawBotHttpTransport().download(ClawBotHttpRequest("GET", "http://cdn.invalid/file"))
        }
        assertTrue(result.isFailure)
    }

    @Test
    fun toProactiveSignalNeverLeaksMediaKey() {
        val signal = ClawBotInboundMessage(
            msgId = "k1", fromUserId = "u1", kind = ClawBotMessageKind.FILE,
            text = "帮忙保存",
            media = ClawBotMedia(fileName = "课件.pdf", aesKeyHex = NIST_KEY_HEX, aesKey = base64OfHexKey(NIST_KEY_HEX)),
        ).toProactiveSignal()
        assertEquals("转发来的文件：课件.pdf", signal.title)
        assertFalse(signal.content.contains(NIST_KEY_HEX))
        assertFalse(signal.content.contains(base64OfHexKey(NIST_KEY_HEX)))
    }
}

package com.dallovers.phoneagent.autonomy

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.zip.Deflater
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

/** v15: WeChat CDN attachment decryption compatibility and encoding/garble guards. */
class WeChatAttachmentHardeningTest {
    private class FakeBinary(private val bytes: ByteArray, private val status: Int = 200) : ClawBotBinaryTransport {
        override fun download(request: ClawBotHttpRequest): ClawBotBinaryResponse =
            ClawBotBinaryResponse(status, bytes)
    }

    private fun clientOf(bytes: ByteArray): WeChatClawBotClient = WeChatClawBotClient(
        object : ClawBotHttpTransport {
            override fun request(request: ClawBotHttpRequest) = ClawBotHttpResponse(200, "{}")
        },
        binaryTransport = FakeBinary(bytes),
    )

    private fun encrypt(plain: ByteArray, keyHex: String): ByteArray {
        val key = ByteArray(16) { keyHex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
        val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"))
        return cipher.doFinal(plain)
    }

    private fun pdfBytes(text: String): ByteArray =
        ("%PDF-1.4\n1 0 obj<</Type/Page>>endobj\nBT ($text) Tj ET\n%%EOF").toByteArray(StandardCharsets.ISO_8859_1)

    private val keyA = "00112233445566778899aabbccddeeff"
    private val keyB = "ffeeddccbbaa99887766554433221100"

    @Test
    fun encryptTypeZeroWithoutKeyReturnsRawPdfVerbatim() {
        val pdf = pdfBytes("高等数学讲义")
        val result = clientOf(pdf).fetchAttachment(
            ClawBotInboundMessage(
                msgId = "m1", fromUserId = "u", kind = ClawBotMessageKind.FILE,
                media = ClawBotMedia(encryptQueryParam = "p", encryptType = 0, fileName = "高数.pdf"),
            ),
        )
        assertTrue(result.success)
        assertArrayEquals(pdf, result.attachment!!.bytes)
        assertEquals("application/pdf", result.attachment.mimeType)
    }

    @Test
    fun encryptTypeZeroWithoutKeyReturnsRawOfficeAndPng() {
        val zip = byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x14, 0x00, 0x00, 0x00)
        val docx = clientOf(zip).fetchAttachment(
            ClawBotInboundMessage(msgId = "m2", fromUserId = "u", kind = ClawBotMessageKind.FILE,
                media = ClawBotMedia(encryptQueryParam = "p", fileName = "通知.docx")),
        )
        assertTrue(docx.success)
        assertArrayEquals(zip, docx.attachment!!.bytes)
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x01)
        val image = clientOf(png).fetchAttachment(
            ClawBotInboundMessage(msgId = "m3", fromUserId = "u", kind = ClawBotMessageKind.IMAGE,
                media = ClawBotMedia(encryptQueryParam = "p", fileName = "图.png")),
        )
        assertTrue(image.success)
        assertEquals("image/png", image.attachment!!.mimeType)
    }

    @Test
    fun encryptTypeZeroNoKeyStillRejectsPayloadWithoutRecognizableMagic() {
        val result = clientOf("SOME_BYTES".toByteArray(StandardCharsets.UTF_8)).fetchAttachment(
            ClawBotInboundMessage(msgId = "m4", fromUserId = "u", kind = ClawBotMessageKind.FILE,
                media = ClawBotMedia(encryptQueryParam = "p", encryptType = 0, fileName = "a.bin")),
        )
        assertFalse(result.success)
        assertEquals("这个文件的信息不全，暂时打不开", result.errorMessage)
    }

    @Test
    fun decryptsWithRaw16ByteBase64Key() {
        val pdf = pdfBytes("考试安排")
        val rawKey = ByteArray(16) { keyA.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
        val cipher = encrypt(pdf, keyA)
        val result = clientOf(cipher).fetchAttachment(
            ClawBotInboundMessage(msgId = "m5", fromUserId = "u", kind = ClawBotMessageKind.FILE,
                media = ClawBotMedia(encryptQueryParam = "p", aesKey = Base64.getEncoder().encodeToString(rawKey), fileName = "考试.pdf")),
        )
        assertTrue(result.success)
        assertArrayEquals(pdf, result.attachment!!.bytes)
    }

    @Test
    fun decryptsWithBase64Of32HexAsciiKey() {
        val pdf = pdfBytes("选课通知")
        val encoded = Base64.getEncoder().encodeToString(keyA.toByteArray(StandardCharsets.US_ASCII))
        val result = clientOf(encrypt(pdf, keyA)).fetchAttachment(
            ClawBotInboundMessage(msgId = "m6", fromUserId = "u", kind = ClawBotMessageKind.FILE,
                media = ClawBotMedia(encryptQueryParam = "p", aesKey = encoded, fileName = "选课.pdf")),
        )
        assertTrue(result.success)
        assertArrayEquals(pdf, result.attachment!!.bytes)
    }

    @Test
    fun keyCandidatesCoverHexRawBase64AndBase64OfHex() {
        val rawKey = ByteArray(16) { keyA.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
        val candidates = WeChatClawBotClient.keyCandidates(keyA)
        assertTrue(candidates.any { it.contentEquals(rawKey) })
        assertTrue(WeChatClawBotClient.keyCandidates(Base64.getEncoder().encodeToString(rawKey)).any { it.contentEquals(rawKey) })
        val b64Hex = Base64.getEncoder().encodeToString(keyA.toByteArray(StandardCharsets.US_ASCII))
        assertTrue(WeChatClawBotClient.keyCandidates(b64Hex).any { it.contentEquals(rawKey) })
    }

    @Test
    fun magicCheckSelectsCorrectlyDecryptedPlaintextAmongKeyCandidates() {
        val pdf = pdfBytes("正确的文件")
        val payload = encrypt(pdf, keyB)
        // Wrong key listed first: valid padding on wrong key must not beat the correct PDF magic.
        val joinedKey = "$keyA $keyB"
        val plain = WeChatClawBotClient.resolvePlainBytes(payload, joinedKey, "正确.pdf")
        assertArrayEquals(pdf, plain)
        assertEquals("PDF", WeChatClawBotClient.detectFileMagic(plain!!))
        assertEquals("ZIP", WeChatClawBotClient.fileMagicForName("a.docx"))
        assertEquals("PNG", WeChatClawBotClient.fileMagicForName("a.png"))
    }

    @Test
    fun badPaddingAndNonBlockAlignedCiphertextStillRejected() {
        val result = clientOf(ByteArray(16)).fetchAttachment(
            ClawBotInboundMessage(msgId = "m7", fromUserId = "u", kind = ClawBotMessageKind.FILE,
                media = ClawBotMedia(encryptQueryParam = "p", aesKeyHex = keyA, fileName = "a.pdf")),
        )
        assertFalse(result.success)
        assertEquals("文件解不开，可能已经过期", result.errorMessage)
        assertFalse(clientOf(ByteArray(15)).fetchAttachment(
            ClawBotInboundMessage(msgId = "m8", fromUserId = "u", kind = ClawBotMessageKind.FILE,
                media = ClawBotMedia(encryptQueryParam = "p", aesKeyHex = keyA, fileName = "a.pdf")),
        ).success)
    }

    @Test
    fun gb18030RareChineseCharacterIsDecoded() {
        val text = "高等数学镕铸讲义与期末安排"
        val bytes = text.toByteArray(Charset.forName("GB18030"))
        val r = AttachmentContentExtractor().extract(bytes, "讲义.txt")
        assertEquals(ExtractionStatus.OK, r.status)
        assertTrue(r.text.contains("镕铸"))
    }

    @Test
    fun pdfFlateDecodeCompressedTextIsExtracted() {
        val stream = "BT (12月28日 高等数学期末考试) Tj ET".toByteArray(Charsets.UTF_8)
        val compressor = Deflater()
        compressor.setInput(stream)
        compressor.finish()
        val out = ByteArrayOutputStream()
        val buf = ByteArray(512)
        while (!compressor.finished()) out.write(buf, 0, compressor.deflate(buf))
        compressor.end()
        val compressed = String(out.toByteArray(), Charsets.ISO_8859_1)
        val pdf = ("%PDF-1.4\n3 0 obj<</Length 99/Filter/FlateDecode>>stream\n" +
            compressed + "\nendstream\nendobj\n%%EOF").toByteArray(Charsets.ISO_8859_1)
        val r = AttachmentContentExtractor().extract(pdf, "压缩.pdf")
        assertTrue("应抽出压缩流正文：status=${r.status} text=${r.text} err=${r.errorMessage}", r.text.contains("12月28日"))
        assertTrue(r.status == ExtractionStatus.OK || r.status == ExtractionStatus.NEEDS_OCR_OR_MODEL)
    }

    @Test
    fun binaryGarbageReturnsUnreadableInsteadOfOk() {
        val garbage = ByteArray(512) { (it * 73 + 191).toByte() }
        val r = AttachmentContentExtractor().extract(garbage, "乱码.txt")
        assertEquals(ExtractionStatus.UNREADABLE, r.status)
        assertFalse(r.usable)
        assertTrue(r.errorMessage.contains("乱码"))
        assertFalse(r.errorMessage.contains("com."))
    }

    @Test
    fun normalTextAndDocxStillReturnOk() {
        val text = AttachmentContentExtractor().extract("明天下午三点在求实楼开会".toByteArray(Charsets.UTF_8), "a.txt")
        assertEquals(ExtractionStatus.OK, text.status)
        assertTrue(text.text.contains("求实楼"))
    }
}

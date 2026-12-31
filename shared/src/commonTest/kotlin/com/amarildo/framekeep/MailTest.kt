package com.amarildo.framekeep

import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import okio.FileSystem
import kotlin.random.Random

class MailTest {
    @Test
    fun outboxAlertClearsAfterTheLastClipIsSent() {
        val clip = WaitingClip("clip.mp4", "Clip", 0, 1000, "Pending")
        val pending = QueueState(clips = listOf(clip))
        assertEquals("Outbox (1)", pending.outboxAlert)
        assertEquals("Sending…", pending.copy(sending = clip.name).outboxAlert)
        assertEquals("Send failed", pending.copy(problem = "Connection failed").outboxAlert)
        assertEquals(null, QueueState(sent = true).outboxAlert)
    }

    @Test
    fun transcriptionErrorsAreRetriedAndSuccessfulResultsAreCached() {
        val fs = FileSystem.SYSTEM
        val directory = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "outbox-${Random.nextLong()}"
        try {
            fs.createDirectories(directory)
            val file = directory / "clip.mp4"
            fs.write(file) { writeUtf8("video") }
            val outbox = Outbox(directory.toString())
            outbox.enqueue(file, 1000, "Clip")
            val clip = outbox.entries().single()
            kotlin.test.assertFailsWith<IllegalStateException> {
                outbox.transcription(clip, Transcriber { error("Decoder failed") })
            }
            assertEquals("Città", outbox.transcription(clip, Transcriber { " Città " }))
            val restored = Outbox(directory.toString())
            val retry = restored.move(restored.entries().single(), Stage.RETRY)
            assertEquals("Città", restored.transcription(retry, Transcriber { error("Repeated transcription") }))
            restored.remove(retry)
            assertTrue(fs.list(directory).isEmpty())
            fs.write(file) { writeUtf8("silent video") }
            outbox.enqueue(file, 1000, "Silent")
            val silent = outbox.entries().single()
            assertEquals("Nessun parlato rilevato", outbox.transcription(silent, Transcriber { "" }))
            assertEquals("Nessun parlato rilevato", restored.transcription(silent, Transcriber { error("Repeated transcription") }))
        } finally {
            fs.deleteRecursively(directory)
        }
    }

    @Test
    fun queuedVideoSurvivesReopeningAndIsSentToTheConfiguredAddress() {
        val fs = FileSystem.SYSTEM
        val directory = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "outbox-${Random.nextLong()}"
        val subject = "[Frame Keep] Lezione · 04:30–05:30"
        val bytes = ByteArray(17001) { it.toByte() }
        try {
            fs.createDirectories(directory)
            val file = directory / "clip.mp4"
            fs.write(file) { write(bytes) }
            Outbox(directory.toString()).enqueue(file, 60000, subject)
            val outbox = Outbox(directory.toString())
            val clip = outbox.entries().single()
            assertEquals(subject, clip.subject)
            val replies = listOf("220 ready", "250 AUTH PLAIN", "235 ok", "250 ok", "250 ok",
                "354 data", "250 accepted").iterator()
            val wire = StringBuilder()
            val channel = object : SmtpChannel {
                override fun secure() = Unit
                override fun line() = replies.next()
                override fun write(text: String) { wire.append(text) }
                override fun close() = Unit
            }
            val settings = MailSettings(true, "me@example.org", "smtp.gmail.com", 465,
                false, "me@example.org", "test")
            SmtpSender().send(channel, unpack(settings.pack()), outbox.video(clip), clip.id, clip.subject, "Città\r\n.\r\nFine")
            val message = wire.toString()
            assertTrue("RCPT TO:<me@example.org>" in message)
            assertTrue("Content-Type: video/mp4" in message)
            val encoded = message.substringAfter("Subject: ").substringBefore("\r\nMessage-ID:")
            val decoded = encoded.split("\r\n ").joinToString("") {
                Base64.decode(it.removePrefix("=?UTF-8?B?").removeSuffix("?=")).decodeToString()
            }
            assertEquals(subject, decoded)
            val body = message.substringAfter("Content-Transfer-Encoding: base64\r\n\r\n")
                .substringBefore("\r\n--").replace("\r\n", "")
            assertEquals("Video clip from Frame Keep.\r\nVideo size: 17.0 KB\r\n\r\nCittà\r\n.\r\nFine",
                Base64.decode(body).decodeToString())
            val payload = message.substringAfterLast("Content-Transfer-Encoding: base64\r\n\r\n")
                .substringBefore("\r\n--").replace("\r\n", "")
            assertContentEquals(bytes, Base64.decode(payload))
        } finally {
            fs.deleteRecursively(directory)
        }
    }
}

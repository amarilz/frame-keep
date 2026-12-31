package com.amarildo.framekeep

import kotlin.io.encoding.Base64
import kotlin.time.Clock

interface SmtpChannel {
    @Throws(Exception::class)
    fun secure()
    @Throws(Exception::class)
    fun line(): String
    @Throws(Exception::class)
    fun write(text: String)
    fun close()
}

class MailSettings(
    val gmail: Boolean, val address: String, val host: String, val port: Int,
    val startTls: Boolean, val username: String, val password: String
) {
    fun validate() {
        require(address.matches(Regex("[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+")))
        require(host.isNotBlank() && host.none { it.isWhitespace() } && port in 1..65535)
        require(username.isNotBlank() && password.isNotEmpty())
        require('\u0000' !in username && '\u0000' !in password)
    }
}

internal class SmtpUploadInterrupted : Exception()
internal class SmtpTlsFailure : Exception()
internal class SmtpAuthUnavailable : Exception()
internal class SmtpRejection(val code: Int, val authenticating: Boolean, val status: String?) : Exception()

interface SmtpConnectionFactory {
    @Throws(Exception::class)
    fun connect(settings: MailSettings): SmtpChannel
}

private val enhancedStatus = Regex("""^([45]\.[0-9]{1,3}\.[0-9]{1,3})(?:\s|$)""")

/** Formats decimal kilobytes (1 KB = 1000 bytes), rounded to one decimal place. */
internal fun videoSize(bytes: Long): String {
    val tenths = (bytes + 50) / 100
    return "${tenths / 10}.${tenths % 10} KB"
}

class SmtpSender {
    /** Blocking operation. The caller opens the connection on a worker thread. */
    @Throws(Exception::class)
    fun send(channel: SmtpChannel, settings: MailSettings, video: ByteArray, id: String, subject: String, transcription: String) {
        deliver(channel, settings, video, id, subject, transcription, transmitted = {}, accepted = {})
    }

    internal fun deliver(channel: SmtpChannel, settings: MailSettings, video: ByteArray, id: String,
                         subject: String, transcription: String, transmitted: () -> Unit, accepted: () -> Unit) {
        try {
            require(transcription.isNotBlank())
            settings.validate()
            require(id.matches(Regex("[a-zA-Z0-9-]{1,80}")))
            fun reply(code: Int, authenticating: Boolean = false): List<String> {
                val lines = mutableListOf<String>()
                repeat(100) {
                    val line = channel.line()
                    val actual = line.take(3).toIntOrNull() ?: error("Invalid SMTP reply")
                    if (actual in 400..599) throw SmtpRejection(actual, authenticating,
                        enhancedStatus.find(line.drop(4))?.groupValues?.get(1))
                    check(actual == code) { "Unexpected SMTP reply" }
                    lines += line.drop(4).uppercase()
                    if (line.length == 3 || line.getOrNull(3) == ' ') return lines
                    check(line.getOrNull(3) == '-')
                }
                error("Too many SMTP reply lines")
            }
            fun command(text: String, code: Int): List<String> {
                channel.write(text + "\r\n")
                return reply(code)
            }

            fun secure() {
                try { channel.secure() } catch (_: Exception) { throw SmtpTlsFailure() }
            }
            if (!settings.startTls) secure()
            reply(220)
            var extensions = command("EHLO framekeep.local", 250)
            if (settings.startTls) {
                if ("STARTTLS" !in extensions) throw SmtpTlsFailure()
                command("STARTTLS", 220)
                secure()
                extensions = command("EHLO framekeep.local", 250)
            }
            if (extensions.none { it.startsWith("AUTH ") && "PLAIN" in it.split(' ') }) throw SmtpAuthUnavailable()
            val password = if (settings.gmail) settings.password.filterNot(Char::isWhitespace) else settings.password
            val auth = "\u0000${settings.username}\u0000${password}".encodeToByteArray()
            channel.write("AUTH PLAIN " + Base64.encode(auth) + "\r\n")
            reply(235, authenticating = true)
            command("MAIL FROM:<${settings.address}>", 250)
            command("RCPT TO:<${settings.address}>", 250)
            command("DATA", 354)
            val boundary = "framekeep-$id"
            val filename = "clip_$id.mp4"
            val now = Clock.System.now().toString()
            val months = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun",
                "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
            val month = months[now.substring(5, 7).toInt() - 1]
            val date = "${now.substring(8, 10)} $month ${now.take(4)} ${now.substring(11, 19)} +0000"
            val headers = listOf(
                "Date: $date",
                "From: ${settings.address}", "To: ${settings.address}",
                "Subject: ${encodedSubject(subject)}",
                "Message-ID: <$id@framekeep.local>", "MIME-Version: 1.0",
                "Content-Type: multipart/mixed; boundary=\"$boundary\"", "",
                "--$boundary", "Content-Type: text/plain; charset=UTF-8",
                "Content-Transfer-Encoding: base64", "",
                Base64.encode(("Video clip from Frame Keep.\r\nVideo size: ${videoSize(video.size.toLong())}" +
                    "\r\n\r\n$transcription").encodeToByteArray()).chunked(76).joinToString("\r\n"),
                "--$boundary",
                "Content-Type: video/mp4", "Content-Disposition: attachment; filename=\"$filename\"",
                "Content-Transfer-Encoding: base64", ""
            )
            try {
                channel.write(headers.joinToString("\r\n", postfix = "\r\n"))
                for (offset in video.indices step 57 * 128) {
                    val end = minOf(video.size, offset + 57 * 128)
                    channel.write(Base64.encode(video, offset, end).chunked(76).joinToString("\r\n"))
                    if (end < video.size) channel.write("\r\n")
                }
                channel.write("\r\n--$boundary--\r\n.\r\n")
            } catch (_: Exception) {
                throw SmtpUploadInterrupted()
            }
            transmitted()
            reply(250)
            accepted()
        } finally {
            try { channel.close() } catch (_: Exception) { /* The SMTP outcome is already known. */ }
        }
    }
}

interface SettingsVault {
    @Throws(Exception::class)
    fun read(): String
    @Throws(Exception::class)
    fun save(value: String)
}

// Keep each RFC 2047 encoded word below 75 characters, without splitting UTF-8 characters.
private fun encodedSubject(subject: String): String {
    val words = mutableListOf<String>()
    var part = ""
    for (character in subject) {
        if ((part + character).encodeToByteArray().size > 42 && !character.isLowSurrogate()) {
            words.add(part)
            part = ""
        }
        part += character
    }
    words.add(part)
    return words.joinToString("\r\n ") { "=?UTF-8?B?${Base64.encode(it.encodeToByteArray())}?=" }
}

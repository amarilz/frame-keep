package com.amarildo.framekeep

import androidx.test.platform.app.InstrumentationRegistry
import java.security.KeyStore
import java.security.cert.CertificateFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import kotlin.io.encoding.Base64
import org.junit.Test
import java.io.File
import okio.Path.Companion.toOkioPath
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

class SmtpIntegrationTest {
    private fun vault() = AndroidSettingsVault(InstrumentationRegistry.getInstrumentation().targetContext)

    @Test
    fun savesSyntheticSetting() {
        vault().save(requireNotNull(InstrumentationRegistry.getArguments().getString("token")))
    }

    @Test
    fun sendsVideoWithBothTlsModes() {
        val args = InstrumentationRegistry.getArguments()
        fun arg(name: String) = requireNotNull(args.getString(name))
        val password = vault().read()
        check(password == arg("token")) { "Saved setting did not survive process restart" }
        val root = CertificateFactory.getInstance("X.509")
            .generateCertificate(Base64.decode(arg("root")).inputStream())
        val trust = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null)
            setCertificateEntry("smtp-fixture", root)
        }
        val managers = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
            .apply { init(trust) }
        val factory = SSLContext.getInstance("TLS").apply { init(null, managers.trustManagers, null) }.socketFactory
        for (mode in listOf("implicit", "starttls")) {
            val settings = MailSettings(false, "note@example.test", "localhost", arg(mode).toInt(),
                mode == "starttls", "note@example.test", password)
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            val directory = File(instrumentation.targetContext.cacheDir, java.util.UUID.randomUUID().toString())
            check(directory.mkdir())
            val video = Base64.decode(arg("video"))
            val outbox = Outbox(directory.path)
            for (index in 1..2) {
                val clip = File(directory, "draft.mp4")
                clip.writeBytes(video)
                outbox.enqueue(clip.toOkioPath(), 1000, "[Frame Keep] Clip $index · 00:00–00:01")
            }
            val store = vault()
            store.save(settings.pack())
            val queue = DeliveryQueue(directory.path, store, object : SmtpConnectionFactory {
                override fun connect(settings: MailSettings) = AndroidSmtpChannel(settings.host, settings.port, factory)
            })
            runBlocking {
                withContext(Dispatchers.Main) { queue.setForeground(true) }
                val stopped = withTimeout(45000) { queue.state.first { it.problem.isNotEmpty() } }
                check(stopped.problem == if (mode == "implicit") "Server confirmation missing" else "Message rejected by server") { stopped.problem }
                check(stopped.clips.size == 2)
                withContext(Dispatchers.Main) { queue.retry() }
                withTimeout(20000) { queue.state.first { it.sent && it.clips.isEmpty() } }
                check(directory.list()!!.isEmpty())
            }
        }
    }
}

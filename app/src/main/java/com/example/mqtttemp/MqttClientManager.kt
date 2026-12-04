package com.example.mqtttemp

import android.content.Context
import com.hivemq.client.mqtt.MqttClient
import com.hivemq.client.mqtt.MqttGlobalPublishFilter
import com.hivemq.client.mqtt.datatypes.MqttQos
import com.hivemq.client.mqtt.mqtt3.Mqtt3AsyncClient
import com.hivemq.client.mqtt.mqtt3.Mqtt3ClientBuilder
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.util.UUID
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/**
 * Read-only MQTT client.
 *  - port 1883       -> plain TCP (public brokers like broker.hivemq.com)
 *  - port 8884       -> secure WebSocket  (wss://host:8884/mqtt, same as the browser)
 *  - port 8000       -> plain WebSocket   (ws://host:8000/mqtt)
 *  - any other port  -> TLS (uses assets/ca.crt if present, else the phone's trusted CAs)
 *  - username blank  -> no login is sent
 *  - connects over IPv4 when the host has an IPv4 address (many mobile networks refuse IPv6)
 */
class MqttClientManager(
    private val context: Context,
    private val host: String,
    private val port: Int,
    val base: String,
    private val username: String,
    private val password: String
) {
    private val useWs = port == 8884 || port == 8000
    private val useTls = port != 1883 && port != 8000

    @Volatile private var client: Mqtt3AsyncClient? = null
    private var wanted = emptySet<String>()
    private var subscribed = emptySet<String>()

    /** Trusts the phone's normal CAs plus assets/ca.crt (if present). */
    private fun customTrust(): TrustManagerFactory? {
        val ks = KeyStore.getInstance(KeyStore.getDefaultType())
        ks.load(null, null)
        var n = 0
        TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
            .apply { init(null as KeyStore?) }
            .trustManagers.filterIsInstance<X509TrustManager>()
            .forEach { tm -> tm.acceptedIssuers.forEach { ks.setCertificateEntry("sys-${n++}", it) } }
        try {
            context.assets.open("ca.crt").use {
                ks.setCertificateEntry("custom-ca", CertificateFactory.getInstance("X.509").generateCertificate(it))
            }
        } catch (e: Exception) {
            // no custom CA bundled: system CAs only
        }
        return TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(ks) }
    }

    /** Must run off the main thread (does a DNS lookup). */
    private fun buildClient(): Mqtt3AsyncClient {
        // keep the hostname on the address so the TLS certificate check still works
        val v4 = try {
            InetAddress.getAllByName(host).firstOrNull { it is Inet4Address }
                ?.let { InetAddress.getByAddress(host, it.address) }
        } catch (e: Exception) {
            null
        }

        var b: Mqtt3ClientBuilder = MqttClient.builder()
            .useMqttVersion3()
            .identifier("android-" + UUID.randomUUID())
        b = if (v4 != null) b.serverAddress(InetSocketAddress(v4, port))
        else b.serverHost(host).serverPort(port)

        if (useWs) b = b.webSocketConfig().serverPath("mqtt").applyWebSocketConfig()

        if (useTls) {
            val tmf = customTrust()
            b = if (tmf != null) b.sslConfig().trustManagerFactory(tmf).applySslConfig()
            else b.sslWithDefaultConfig()
        }
        return b.buildAsync()
    }

    fun connect(
        onMessage: (String, String) -> Unit,
        onStatus: (Boolean, String) -> Unit
    ) {
        val finished = java.util.concurrent.atomic.AtomicBoolean(false)

        // watchdog: never stay on "connecting" forever
        Thread {
            Thread.sleep(20_000)
            if (!finished.get()) onStatus(false, "Timed out after 20 s: $host:$port not reachable from this network")
        }.start()

        Thread {
            try {
                onStatus(false, "Resolving $host…")
                val c = buildClient()
                client = c
                onStatus(false, "Connecting to $host:$port…")

                c.publishes(MqttGlobalPublishFilter.ALL) {
                    onMessage(it.topic.toString(), String(it.payloadAsBytes))
                }

                var cb = c.connectWith().cleanSession(true).keepAlive(30)
                if (username.isNotBlank()) {
                    cb = cb.simpleAuth()
                        .username(username)
                        .password(password.toByteArray(Charsets.UTF_8))
                        .applySimpleAuth()
                }
                cb.send().whenComplete { _, error ->
                    finished.set(true)
                    if (error != null) {
                        onStatus(false, error.message ?: "Connection failed")
                        return@whenComplete
                    }
                    onStatus(true, "Connected to $host:$port" +
                            if (useWs) " (WebSocket${if (useTls) ", TLS" else ""})" else if (useTls) " (TLS)" else "")
                    synchronized(this) {
                        subscribed = emptySet()
                        sync()
                    }
                }
            } catch (t: Throwable) {
                finished.set(true)
                onStatus(false, "Error: ${t.javaClass.simpleName}: ${t.message}")
            }
        }.start()
    }

    /** Called whenever the page, group or search changes. */
    fun setTags(tags: Collection<String>) = synchronized(this) {
        wanted = tags.map { "$base/$it" }.toSet()
        sync()
    }

    private fun sync() {
        val c = client ?: return
        if (!c.state.isConnected) return

        (subscribed - wanted).forEach { c.unsubscribeWith().topicFilter(it).send() }
        (wanted - subscribed).forEach {
            c.subscribeWith().topicFilter(it).qos(MqttQos.AT_MOST_ONCE).send()
        }
        subscribed = wanted
    }

    fun disconnect() {
        client?.disconnect()
    }
}
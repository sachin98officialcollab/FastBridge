package com.fastbridge

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import com.hivemq.client.mqtt.MqttClient
import com.hivemq.client.mqtt.MqttGlobalPublishFilter
import com.hivemq.client.mqtt.datatypes.MqttQos
import com.hivemq.client.mqtt.mqtt5.Mqtt5BlockingClient
import org.json.JSONObject
import org.webrtc.*
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class P2PModule(private val ctx: Context) {

    private var factory: PeerConnectionFactory? = null
    private var pc: PeerConnection? = null
    private var dc: DataChannel? = null
    private var mqtt: Mqtt5BlockingClient? = null
    private var room: String = ""
    private val main = Handler(Looper.getMainLooper())
    private val signal = Executors.newSingleThreadExecutor { r -> Thread(r, "p2p-signal") }
    private val fileWorker = Executors.newSingleThreadExecutor { r -> Thread(r, "p2p-file") }

    var onStatus: ((String) -> Unit)? = null
    var onProgress: ((Long, Long) -> Unit)? = null
    var onDone: ((Boolean) -> Unit)? = null

    private class Pending(val uri: Uri, val name: String, val size: Long)
    private val queue = ArrayDeque<Pending>()
    @Volatile private var sending = false
    private var pendingName = ""
    private var pendingSize = 0L
    @Volatile private var resumeOffset = 0L
    @Volatile private var remoteReady = false
    private val pendingIce = mutableListOf<IceCandidate>()
    private var resumeLatch = CountDownLatch(1)
    private val topic get() = "fastbridge/v1/$room"

    private fun postStatus(s: String) = main.post { onStatus?.invoke(s) }
    private fun postProgress(sent: Long, total: Long) = main.post { onProgress?.invoke(sent, total) }

    fun stop() {
        try { dc?.close() } catch (_: Exception) {}
        try { pc?.close() } catch (_: Exception) {}
        try { mqtt?.disconnect() } catch (_: Exception) {}
        dc = null; pc = null; mqtt = null; remoteReady = false
        queue.clear(); sending = false
    }

    fun start(roomCode: String) {
        stop()
        room = roomCode.uppercase().filter { it.isLetterOrDigit() }.take(6)
        if (room.length < 4) { postStatus("Enter 6-char room code"); return }
        postStatus("Connecting signaling…")

        signal.execute {
            try {
                initWebRtc()
                val m = MqttClient.builder()
                    .useMqttVersion5()
                    .identifier("fb_phone_" + UUID.randomUUID().toString().take(8))
                    .serverHost("broker.emqx.io")
                    .serverPort(8883)
                    .sslWithDefaultConfig()
                    .buildBlocking()
                m.connect()
                mqtt = m
                m.subscribeWith().topicFilter(topic).qos(MqttQos.AT_LEAST_ONCE).send()

                val publishes = m.publishes(MqttGlobalPublishFilter.ALL)
                Thread {
                    while (true) {
                        try {
                            val pub = publishes.receive()
                            val arr = pub.payloadAsBytes
                            signal.execute { handleSignal(String(arr)) }
                        } catch (_: Exception) {
                            try { Thread.sleep(150) } catch (_: InterruptedException) {}
                        }
                    }
                }.apply { isDaemon = true }.start()

                createPeer()
                createChannelAndOffer()
                postStatus("Room $room • waiting for Mac receiver…")
            } catch (e: Exception) {
                postStatus("P2P error: ${e.message}")
            }
        }
    }

    private fun initWebRtc() {
        if (factory != null) return
        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions.builder(ctx)
                .setEnableInternalTracer(false)
                .createInitializationOptions()
        )
        factory = PeerConnectionFactory.builder().createPeerConnectionFactory()
    }

    private fun iceServers(): List<PeerConnection.IceServer> = listOf(
        PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer(),
        PeerConnection.IceServer.builder("stun:stun1.l.google.com:19302").createIceServer(),
        PeerConnection.IceServer.builder(listOf(
            "turn:openrelay.metered.ca:80",
            "turn:openrelay.metered.ca:443",
            "turns:openrelay.metered.ca:443?transport=tcp"
        )).setUsername("openrelayproject").setPassword("openrelayproject").createIceServer()
    )

    private fun createPeer() {
        val cfg = PeerConnection.RTCConfiguration(iceServers()).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
        }
        val observer = object : PeerConnection.Observer {
            override fun onIceCandidate(c: IceCandidate) {
                val o = JSONObject().put("type", "ice")
                    .put("candidate", JSONObject()
                        .put("candidate", c.sdp)
                        .put("sdpMid", c.sdpMid)
                        .put("sdpMLineIndex", c.sdpMLineIndex))
                publish(o.toString())
            }
            override fun onIceCandidatesRemoved(c: Array<IceCandidate>) {}
            override fun onSignalingChange(s: PeerConnection.SignalingState) {}
            override fun onIceConnectionChange(s: PeerConnection.IceConnectionState) {
                postStatus("ICE: $s")
            }
            override fun onIceConnectionReceivingChange(b: Boolean) {}
            override fun onIceGatheringChange(s: PeerConnection.IceGatheringState) {}
            override fun onAddStream(s: MediaStream) {}
            override fun onRemoveStream(s: MediaStream) {}
            override fun onDataChannel(d: DataChannel) {}
            override fun onRenegotiationNeeded() {}
            override fun onAddTrack(r: RtpReceiver, s: Array<MediaStream>) {}
        }
        pc = factory!!.createPeerConnection(cfg, MediaConstraints(), observer)
    }

    private fun createChannelAndOffer() {
        val init = DataChannel.Init().apply { ordered = true }
        dc = pc!!.createDataChannel("file", init)
        dc!!.registerObserver(object : DataChannel.Observer {
            override fun onBufferedAmountChange(p: Long) {}
            override fun onStateChange() {
                val st = dc!!.state()
                postStatus("Channel: $st")
                if (st == DataChannel.State.OPEN) fileWorker.execute { nextFile() }
            }
            override fun onMessage(b: DataChannel.Buffer) {
                val arr = ByteArray(b.data.remaining()); b.data.get(arr)
                try {
                    val j = JSONObject(String(arr))
                    when (j.optString("type")) {
                        "resume" -> {
                            resumeOffset = j.optLong("offset", 0L)
                            resumeLatch.countDown()
                        }
                        "ack" -> postProgress(j.optLong("offset", 0L), pendingSize)
                        "done" -> {
                            postStatus("Transfer complete ✓")
                            main.post { onDone?.invoke(true) }
                        }
                        "error" -> postStatus("Receiver error: ${j.optString("message")}")
                    }
                } catch (_: Exception) {}
            }
        })

        val c = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "false"))
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", "false"))
        }
        pc!!.createOffer(object : SdpObserver {
            override fun onCreateSuccess(desc: SessionDescription) {
                pc!!.setLocalDescription(object : SdpObserver {
                    override fun onSetSuccess() {
                        val o = JSONObject().put("type", "offer")
                            .put("sdp", JSONObject().put("type", "offer").put("sdp", desc.description))
                        publish(o.toString())
                    }
                    override fun onSetFailure(e: String?) {}
                    override fun onCreateSuccess(p0: SessionDescription?) {}
                    override fun onCreateFailure(p0: String?) {}
                }, desc)
            }
            override fun onCreateFailure(e: String?) { postStatus("Offer failed: $e") }
            override fun onSetSuccess() {}
            override fun onSetFailure(p0: String?) {}
        }, c)
    }

    private fun handleSignal(text: String) {
        try {
            val j = JSONObject(text)
            when (j.optString("type")) {
                "answer" -> {
                    val desc = SessionDescription(
                        SessionDescription.Type.ANSWER,
                        j.getJSONObject("sdp").getString("sdp")
                    )
                    pc?.setRemoteDescription(object : SdpObserver {
                        override fun onSetSuccess() {
                            remoteReady = true
                            postStatus("Answer set • connecting…")
                            for (c in pendingIce) pc?.addIceCandidate(c)
                            pendingIce.clear()
                        }
                        override fun onSetFailure(e: String?) { postStatus("Answer failed: $e") }
                        override fun onCreateSuccess(p0: SessionDescription?) {}
                        override fun onCreateFailure(p0: String?) {}
                    }, desc)
                }
                "ice" -> {
                    val c = j.getJSONObject("candidate")
                    val cand = IceCandidate(
                        c.optString("sdpMid"),
                        c.optInt("sdpMLineIndex"),
                        c.getString("candidate")
                    )
                    if (remoteReady) pc?.addIceCandidate(cand) else pendingIce.add(cand)
                }
            }
        } catch (_: Exception) {}
    }

    private fun publish(json: String) {
        try {
            mqtt?.publishWith()?.topic(topic)?.payload(json.toByteArray())?.send()
        } catch (_: Exception) {}
    }

    fun send(uri: Uri, name: String, size: Long) {
        queue.addLast(Pending(uri, name, size))
        fileWorker.execute { nextFile() }
    }

    private fun nextFile() {
        if (sending) return
        val p = queue.removeFirstOrNull() ?: return
        if (dc?.state() != DataChannel.State.OPEN) {
            queue.addFirst(p)
            postStatus("Waiting for channel to open…")
            return
        }
        sending = true
        pendingName = p.name; pendingSize = p.size
        resumeOffset = 0L
        resumeLatch = CountDownLatch(1)
        try {
            val hello = JSONObject()
                .put("type", "hello")
                .put("name", p.name)
                .put("size", p.size)
                .put("chunk", 16384)
                .toString()
            sendText(hello)
            resumeLatch.await(1500, TimeUnit.MILLISECONDS)

            var sent = resumeOffset
            val ins = ctx.contentResolver.openInputStream(p.uri)
                ?: throw Exception("Cannot open file")
            ins.use { input ->
                var skipped = 0L
                while (skipped < resumeOffset) {
                    val n = input.skip(resumeOffset - skipped)
                    if (n <= 0) break
                    skipped += n
                }
                val buf = ByteArray(16384)
                while (true) {
                    while ((dc?.bufferedAmount() ?: 0L) > 512 * 1024L) {
                        Thread.sleep(4)
                    }
                    val n = input.read(buf)
                    if (n <= 0) break
                    val chunk = if (n == buf.size) buf else buf.copyOf(n)
                    sendBinary(chunk)
                    sent += n
                    postProgress(sent, p.size)
                }
            }
            sendText(JSONObject().put("type", "done").toString())
            postStatus("Sent ${p.name}. Waiting receiver save…")
        } catch (e: Exception) {
            postStatus("Send error: ${e.message}")
        } finally {
            sending = false
            fileWorker.execute { try { Thread.sleep(120) } catch (_: Exception) {}; nextFile() }
        }
    }

    private fun sendFrame(b: ByteArray, binary: Boolean) {
        val d = dc ?: return
        while (true) {
            val buf = DataChannel.Buffer(ByteBuffer.wrap(b), binary)
            if (d.send(buf)) return
            try { Thread.sleep(2) } catch (_: Exception) {}
        }
    }

    private fun sendText(s: String) = sendFrame(s.toByteArray(Charsets.UTF_8), false)
    private fun sendBinary(b: ByteArray) = sendFrame(b, true)
}

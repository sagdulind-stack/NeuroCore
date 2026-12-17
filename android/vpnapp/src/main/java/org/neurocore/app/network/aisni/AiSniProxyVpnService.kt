package org.neurocore.app.network.aisni

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.content.pm.ServiceInfo
import androidx.core.app.NotificationCompat
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.io.DataInputStream
import java.io.DataOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

class AiSniProxyVpnService : VpnService() {
    private var tun: ParcelFileDescriptor? = null
    private val active = AtomicBoolean(false)
    private val sessionId = AtomicLong(0L)
    private var proxyAddress = DomainListRepository.DEFAULT_PROXY_IP
    @Volatile private var domains: Set<String> = emptySet()

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopProxy()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_RELOAD && active.get()) {
            proxyAddress = DomainListRepository.proxyIp(this)
            domains = runCatching { DomainListRepository.snapshot(this).domains }.getOrElse { domains }
            return START_STICKY
        }
        if (active.get()) return START_STICKY
        proxyAddress = DomainListRepository.proxyIp(this)
        domains = runCatching { DomainListRepository.snapshot(this).domains }.getOrElse { emptySet() }
        if (domains.size < 20 || !DomainListRepository.isValidIpv4(proxyAddress)) {
            stopSelf()
            return START_NOT_STICKY
        }
        startProxyForeground()
        val established = runCatching {
            Builder()
                .setSession("AI SNI VPN AI SNI Proxy")
                .setMtu(1500)
                .addAddress(VPN_INTERFACE_ADDRESS, 32)
                .addDnsServer(VPN_DNS_ADDRESS)
                .addRoute(VPN_DNS_ADDRESS, 32)
                .setBlocking(true)
                .establish()
        }.getOrNull()
        if (established == null) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        tun = established
        val currentSession = sessionId.incrementAndGet()
        active.set(true)
        isRunning = true
        thread(name = "AI SNI VPN-AISNI-list-refresh", isDaemon = true) {
            runCatching { domains = DomainListRepository.refresh(this).domains }
        }
        thread(name = "AI SNI VPN-AISNI-DNS", isDaemon = true) { packetLoop(established, currentSession) }
        return START_STICKY
    }

    private fun startProxyForeground() {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "AI SNI Proxy", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val stopIntent = PendingIntent.getService(
            this, 31, Intent(this, AiSniProxyVpnService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("AI SNI VPN: AI SNI Proxy включён")
            .setContentText("Через прокси направляются DNS-запросы выбранных доменов.")
            .setOngoing(true)
            .addAction(android.R.drawable.ic_media_pause, "Отключить", stopIntent)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun packetLoop(descriptor: ParcelFileDescriptor, currentSession: Long) {
        val input = FileInputStream(descriptor.fileDescriptor)
        val output = FileOutputStream(descriptor.fileDescriptor)
        val buffer = ByteArray(32767)
        try {
            while (active.get() && sessionId.get() == currentSession) {
                val count = input.read(buffer)
                if (count <= 0) continue
                val packet = buffer.copyOf(count)
                val parsed = Ipv4UdpPacket.parseDns(packet) ?: continue
                val response = try {
                    handleDns(parsed.dnsPayload)
                } catch (_: Exception) {
                    DnsPacketCodec.servfail(parsed.dnsPayload)
                }
                val replies = Ipv4UdpPacket.buildReply(parsed, response)
                if (replies != null && active.get()) {
                    runCatching {
                        replies.forEach { reply -> if (active.get()) output.write(reply) }
                        output.flush()
                    }
                }
            }
        } catch (_: Exception) {
            // Closing the TUN descriptor is the normal way to stop the blocking read.
        } finally {
            runCatching { input.close() }
            runCatching { output.close() }
            if (sessionId.compareAndSet(currentSession, currentSession + 1L)) {
                active.set(false)
                isRunning = false
                if (tun === descriptor) tun = null
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    private fun handleDns(query: ByteArray): ByteArray {
        val question = DnsPacketCodec.question(query, query.size) ?: return DnsPacketCodec.servfail(query)
        if (question.clazz == 1 && domains.contains(question.name)) {
            if (question.type == 1) {
                val ip = proxyAddress.split('.').map { it.toInt().toByte() }.toByteArray()
                return DnsPacketCodec.addressResponse(query, question, ip)
            }
            if (question.type == 28) {
                // The configured entry is IPv4-only. Return NODATA for AAAA so
                // the resolver can use the A record rather than a broken IPv6 route.
                return DnsPacketCodec.addressResponse(query, question, null)
            }
        }
        return forwardDns(query)
    }

    private fun forwardDns(query: ByteArray): ByteArray {
        val servers = listOf("1.1.1.1", "8.8.8.8")
        for (server in servers) {
            val socket = DatagramSocket(null)
            try {
                if (!protect(socket)) continue
                socket.soTimeout = 2_500
                socket.receiveBufferSize = 4096
                socket.sendBufferSize = 4096
                socket.bind(null)
                val address = InetAddress.getByName(server)
                socket.connect(address, 53)
                socket.send(DatagramPacket(query, query.size))
                val bytes = ByteArray(4096)
                val response = DatagramPacket(bytes, bytes.size)
                socket.receive(response)
                if (response.length >= 12 && bytes[0] == query[0] && bytes[1] == query[1]) {
                    val udpResponse = bytes.copyOf(response.length)
                    if ((DnsPacketCodec.u16(udpResponse, 2) and 0x0200) != 0) {
                        val tcpResponse = forwardDnsTcp(query, address)
                        if (tcpResponse != null) return tcpResponse
                    }
                    return udpResponse
                }
            } catch (_: Exception) {
                // Try the secondary resolver.
            } finally {
                socket.close()
            }
        }
        return DnsPacketCodec.servfail(query)
    }

    private fun forwardDnsTcp(query: ByteArray, address: InetAddress): ByteArray? {
        val socket = Socket()
        try {
            if (!protect(socket)) return null
            socket.connect(InetSocketAddress(address, 53), 2_500)
            socket.soTimeout = 2_500
            val output = DataOutputStream(socket.getOutputStream())
            output.writeShort(query.size)
            output.write(query)
            output.flush()
            val input = DataInputStream(socket.getInputStream())
            val length = input.readUnsignedShort()
            if (length < 12) return null
            val response = ByteArray(length)
            input.readFully(response)
            if (response[0] == query[0] && response[1] == query[1]) return response
        } catch (_: Exception) {
            // Fall back to the next resolver if TCP DNS is unavailable.
        } finally {
            runCatching { socket.close() }
        }
        return null
    }

    private fun stopProxy() {
        sessionId.incrementAndGet()
        active.set(false)
        isRunning = false
        runCatching { tun?.close() }
        tun = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onRevoke() {
        stopProxy()
        super.onRevoke()
    }

    override fun onDestroy() {
        stopProxy()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "org.neurocore.app.aisni.START"
        const val ACTION_STOP = "org.neurocore.app.aisni.STOP"
        const val ACTION_RELOAD = "org.neurocore.app.aisni.RELOAD"
        private const val CHANNEL_ID = "neurocore_ai_sni_proxy"
        private const val NOTIFICATION_ID = 7402
        private const val VPN_INTERFACE_ADDRESS = "10.111.0.1"
        private const val VPN_DNS_ADDRESS = "10.111.0.2"
        @Volatile var isRunning: Boolean = false
            private set
    }
}

internal object Ipv4UdpPacket {
    data class Parsed(
        val packet: ByteArray,
        val ipHeaderLength: Int,
        val sourceAddress: ByteArray,
        val destinationAddress: ByteArray,
        val sourcePort: Int,
        val dnsPayload: ByteArray,
        val identification: Int
    )

    fun parseDns(packet: ByteArray): Parsed? {
        if (packet.size < 28 || (packet[0].toInt() ushr 4 and 0xF) != 4) return null
        val ihl = (packet[0].toInt() and 0xF) * 4
        if (ihl < 20 || packet.size < ihl + 8) return null
        val total = u16(packet, 2)
        if (total > packet.size || total < ihl + 8 || packet[9].toInt() != 17) return null
        val fragment = u16(packet, 6)
        if ((fragment and 0x1FFF) != 0) return null
        val udpLength = u16(packet, ihl + 4)
        if (udpLength < 8 || ihl + udpLength > total || u16(packet, ihl + 2) != 53) return null
        val dnsLength = udpLength - 8
        if (dnsLength < 12) return null
        return Parsed(
            packet.copyOf(total), ihl,
            packet.copyOfRange(12, 16), packet.copyOfRange(16, 20),
            u16(packet, ihl), packet.copyOfRange(ihl + 8, ihl + 8 + dnsLength),
            u16(packet, 4)
        )
    }

    fun buildReply(request: Parsed, dns: ByteArray): List<ByteArray>? {
        if (dns.size < 12 || dns.size > 65_507) return null
        // Build one UDP datagram, then fragment it into IPv4 packets that fit
        // the TUN MTU. This avoids forcing Android's resolver to retry DNS/TCP.
        val udp = ByteArray(8 + dns.size)
        DnsPacketCodec.put16(udp, 0, 53)
        DnsPacketCodec.put16(udp, 2, request.sourcePort)
        DnsPacketCodec.put16(udp, 4, udp.size)
        DnsPacketCodec.put16(udp, 6, 0) // IPv4 permits an omitted UDP checksum.
        dns.copyInto(udp, 8)

        val maxFragmentPayload = 1472 // 1500-byte MTU minus 20-byte IPv4 header, rounded to 8 bytes.
        val result = ArrayList<ByteArray>()
        var offset = 0
        while (offset < udp.size) {
            val chunkLength = minOf(maxFragmentPayload, udp.size - offset)
            val moreFragments = offset + chunkLength < udp.size
            val packet = ByteArray(20 + chunkLength)
            packet[0] = 0x45
            packet[1] = 0
            DnsPacketCodec.put16(packet, 2, packet.size)
            DnsPacketCodec.put16(packet, 4, request.identification)
            val fragmentField = (offset / 8) or (if (moreFragments) 0x2000 else 0)
            DnsPacketCodec.put16(packet, 6, fragmentField)
            packet[8] = 64
            packet[9] = 17
            request.destinationAddress.copyInto(packet, 12)
            request.sourceAddress.copyInto(packet, 16)
            DnsPacketCodec.put16(packet, 10, checksum(packet, 0, 20))
            udp.copyInto(packet, 20, offset, offset + chunkLength)
            result.add(packet)
            offset += chunkLength
        }
        return result
    }

    private fun u16(data: ByteArray, offset: Int): Int = DnsPacketCodec.u16(data, offset)

    private fun checksum(data: ByteArray, offset: Int, length: Int): Int {
        var sum = 0L
        var i = offset
        while (i < offset + length) {
            val high = data[i].toInt() and 0xFF
            val low = if (i + 1 < offset + length) data[i + 1].toInt() and 0xFF else 0
            sum += (high shl 8) or low
            i += 2
        }
        while ((sum ushr 16) != 0L) sum = (sum and 0xFFFF) + (sum ushr 16)
        return sum.inv().toInt() and 0xFFFF
    }
}

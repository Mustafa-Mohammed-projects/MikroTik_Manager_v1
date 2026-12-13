package com.mikrotik.manager.domain.model

data class Router(
    val id: Long = 0,
    val name: String,
    val host: String,
    val port: Int = 8728,
    val username: String,
    val password: String,
    val useSsl: Boolean = false,
    val trustSelfSigned: Boolean = true
)

data class SystemResource(
    val identity: String = "",
    val version: String = "",
    val board: String = "",
    val cpuLoad: Int = 0,
    val freeMemory: Long = 0,
    val totalMemory: Long = 0,
    val freeHdd: Long = 0,
    val totalHdd: Long = 0,
    val uptime: String = ""
) {
    val memoryUsedPct: Int
        get() = if (totalMemory > 0) ((totalMemory - freeMemory) * 100 / totalMemory).toInt() else 0
    val hddUsedPct: Int
        get() = if (totalHdd > 0) ((totalHdd - freeHdd) * 100 / totalHdd).toInt() else 0
}

data class TrafficSample(val rxBps: Long, val txBps: Long)

data class RouterInterface(val name: String, val type: String, val running: Boolean)

/** bytesIn = uploaded by the client, bytesOut = downloaded by the client. */
data class ActiveSession(
    val id: String,
    val user: String,
    val address: String,
    val mac: String,
    val bytesIn: Long,
    val bytesOut: Long,
    val uptime: String,
    val timeLeft: String
)

data class HotspotUser(
    val id: String,
    val name: String,
    val password: String,
    val profile: String,
    val uptime: String,
    val limitUptime: String,
    val limitBytes: Long,
    val bytesIn: Long,
    val bytesOut: Long,
    val disabled: Boolean,
    val comment: String
)

data class HotspotProfile(
    val id: String = "",
    val name: String,
    val rateLimit: String = "",
    val sessionTimeout: String = "",
    val idleTimeout: String = "",
    val sharedUsers: Int = 1,
    val keepalive: String = "",
    val price: Double = 0.0
)

data class IpBinding(
    val id: String,
    val mac: String,
    val address: String,
    val type: String,
    val comment: String,
    val disabled: Boolean
)

data class WalledGardenEntry(val id: String, val host: String, val action: String, val comment: String)

data class LogEntry(val time: String, val topics: String, val message: String)

data class ServiceInfo(val id: String, val name: String, val port: String, val disabled: Boolean)

enum class VoucherMode { PIN_ONLY, USER_PASS }

enum class CharSet(val chars: String) {
    NUMERIC("0123456789"),
    LOWER("abcdefghjkmnpqrstuvwxyz23456789"),
    UPPER("ABCDEFGHJKLMNPQRSTUVWXYZ23456789")
}

data class VoucherRequest(
    val routerId: Long,
    val count: Int,
    val length: Int,
    val charSet: CharSet,
    val prefix: String,
    val mode: VoucherMode,
    val profile: String,
    val limitUptime: String,
    val limitBytes: Long,
    val price: Double
)

data class Voucher(val username: String, val password: String)

data class VoucherBatch(
    val id: Long = 0,
    val routerId: Long,
    val tag: String,
    val createdAt: Long,
    val profile: String,
    val count: Int,
    val price: Double,
    val mode: VoucherMode,
    val limitUptime: String,
    val limitBytes: Long
) {
    /** The comment written on every hotspot user of this batch (used to delete / count them). */
    val routerComment: String get() = "mtm:$tag"
}

data class CardTemplate(
    val id: Long = 0,
    val name: String,
    val columns: Int = 2,
    val rows: Int = 5,
    val networkName: String = "",
    val supportPhone: String = "",
    val showPrice: Boolean = true,
    val showQr: Boolean = true,
    val loginHost: String = "",
    val logoPath: String? = null,
    val accent: Long = 0xFF0A6C9B
)

data class SecurityOptions(
    val blockDnsOnWan: Boolean,
    val wanInterface: String,
    val disableTelnet: Boolean,
    val disableFtp: Boolean,
    val disableDnsRemote: Boolean
)

data class BatchReport(
    val batch: VoucherBatch,
    val used: Int
) {
    val issuedValue: Double get() = batch.count * batch.price
    val soldValue: Double get() = used * batch.price
}

package com.mikrotik.manager.domain.repository

import com.mikrotik.manager.domain.model.*
import kotlinx.coroutines.flow.Flow

interface RouterRepository {
    fun observeAll(): Flow<List<Router>>
    suspend fun get(id: Long): Router?
    suspend fun save(router: Router): Long
    suspend fun delete(id: Long)
}

interface VoucherRepository {
    fun observeBatches(routerId: Long): Flow<List<VoucherBatch>>
    suspend fun batches(routerId: Long): List<VoucherBatch>
    suspend fun getBatch(id: Long): VoucherBatch?
    suspend fun vouchers(batchId: Long): List<Voucher>
    suspend fun saveBatch(batch: VoucherBatch, vouchers: List<Voucher>): Long
    suspend fun deleteBatch(id: Long)

    fun observeTemplates(): Flow<List<CardTemplate>>
    suspend fun getTemplate(id: Long): CardTemplate?
    suspend fun saveTemplate(template: CardTemplate): Long
    suspend fun deleteTemplate(id: Long)

    suspend fun prices(routerId: Long): Map<String, Double>
    suspend fun setPrice(routerId: Long, profile: String, price: Double)
    suspend fun deletePrice(routerId: Long, profile: String)
}

/** Everything that talks to the connected MikroTik router. */
interface MikroTikRepository {
    // monitor
    suspend fun resource(): SystemResource
    suspend fun counts(): Pair<Int, Int>               // active sessions, total hotspot users
    suspend fun interfaces(): List<RouterInterface>
    suspend fun traffic(iface: String): TrafficSample
    suspend fun reboot()
    suspend fun logs(limit: Int = 300): List<LogEntry>

    // sessions & users
    suspend fun activeSessions(): List<ActiveSession>
    suspend fun kick(sessionId: String)
    suspend fun hotspotUsers(): List<HotspotUser>
    suspend fun setUserDisabled(name: String, disabled: Boolean)
    suspend fun resetCounters(name: String)
    suspend fun removeUser(name: String)
    suspend fun blockDevice(mac: String, label: String, sessionId: String?)
    suspend fun bypassDevice(mac: String, label: String, sessionId: String?)

    // profiles
    suspend fun profiles(): List<HotspotProfile>
    suspend fun saveProfile(profile: HotspotProfile)
    suspend fun deleteProfile(id: String)

    // vouchers
    suspend fun addHotspotUser(
        name: String, password: String, profile: String,
        limitUptime: String, limitBytes: Long, comment: String
    )
    suspend fun removeUsersByComment(comment: String): Int
    suspend fun usedCountByComment(): Map<String, Int>

    // admin tools
    suspend fun bindings(): List<IpBinding>
    suspend fun addBinding(mac: String, address: String, type: String, comment: String)
    suspend fun removeBinding(id: String)
    suspend fun walledGarden(): List<WalledGardenEntry>
    suspend fun addWalledGarden(host: String, comment: String)
    suspend fun removeWalledGarden(id: String)
    suspend fun ping(address: String, count: Int): List<String>
    suspend fun traceroute(address: String): List<String>
    suspend fun backupOnRouter(name: String)
    suspend fun exportOnRouter(name: String)
    suspend fun buildRsc(): String

    // security
    suspend fun services(): List<ServiceInfo>
    suspend fun setServiceDisabled(name: String, disabled: Boolean)
    suspend fun setDnsRemoteRequests(allow: Boolean)
    suspend fun ensureDnsWanRules(wanInterface: String): Int
}

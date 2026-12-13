package com.mikrotik.manager.data.remote

import com.mikrotik.manager.data.api.MikroTikApiClient
import com.mikrotik.manager.data.api.MikroTikTrapException
import com.mikrotik.manager.data.api.Row
import com.mikrotik.manager.domain.model.*
import com.mikrotik.manager.domain.repository.MikroTikRepository
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MikroTikRepositoryImpl(private val conn: ConnectionManager) : MikroTikRepository {

    private var identityRouterId: Long = -1
    private var identityCache: String = ""

    private suspend fun <T> api(retry: Boolean = true, block: suspend (MikroTikApiClient) -> T): T =
        conn.withClient(retry, block)

    private fun Row.s(k: String): String = this[k] ?: ""
    private fun Row.l(k: String): Long = this[k]?.toLongOrNull() ?: 0L
    private fun Row.b(k: String): Boolean = this[k] == "true" || this[k] == "yes"

    // ------------------------------------------------------------------ monitor

    override suspend fun resource(): SystemResource = api { c ->
        val r = c.print("/system/resource").firstOrNull() ?: emptyMap()
        val rid = conn.currentRouter?.id ?: -1
        if (rid != identityRouterId) {
            identityCache = c.print("/system/identity").firstOrNull()?.s("name") ?: ""
            identityRouterId = rid
        }
        SystemResource(
            identity = identityCache,
            version = r.s("version"),
            board = r.s("board-name"),
            cpuLoad = r["cpu-load"]?.toIntOrNull() ?: 0,
            freeMemory = r.l("free-memory"),
            totalMemory = r.l("total-memory"),
            freeHdd = r.l("free-hdd-space"),
            totalHdd = r.l("total-hdd-space"),
            uptime = r.s("uptime")
        )
    }

    override suspend fun counts(): Pair<Int, Int> = api { c ->
        c.count("/ip/hotspot/active") to c.count("/ip/hotspot/user")
    }

    override suspend fun interfaces(): List<RouterInterface> = api { c ->
        c.print("/interface", proplist = "name,type,running").map {
            RouterInterface(it.s("name"), it.s("type"), it.b("running"))
        }
    }

    override suspend fun traffic(iface: String): TrafficSample = api { c ->
        val r = c.execute("/interface/monitor-traffic", mapOf("interface" to iface, "once" to ""))
            .firstOrNull() ?: emptyMap()
        TrafficSample(r.l("rx-bits-per-second"), r.l("tx-bits-per-second"))
    }

    override suspend fun reboot() {
        api(retry = false) { c ->
            try {
                c.execute("/system/reboot")
            } catch (e: java.io.IOException) {
                // the router drops the socket while rebooting: expected
                if (e is MikroTikTrapException) throw e
            }
        }
    }

    override suspend fun logs(limit: Int): List<LogEntry> = api { c ->
        c.print("/log", proplist = "time,topics,message", timeoutMs = 30_000)
            .takeLast(limit)
            .map { LogEntry(it.s("time"), it.s("topics"), it.s("message")) }
            .reversed()
    }

    // ------------------------------------------------------------------ sessions & users

    override suspend fun activeSessions(): List<ActiveSession> = api { c ->
        c.print(
            "/ip/hotspot/active",
            proplist = ".id,user,address,mac-address,uptime,session-time-left,bytes-in,bytes-out"
        ).map {
            ActiveSession(
                id = it.s(".id"), user = it.s("user"), address = it.s("address"),
                mac = it.s("mac-address"), bytesIn = it.l("bytes-in"), bytesOut = it.l("bytes-out"),
                uptime = it.s("uptime"), timeLeft = it.s("session-time-left")
            )
        }
    }

    override suspend fun kick(sessionId: String) {
        api { c -> c.execute("/ip/hotspot/active/remove", mapOf(".id" to sessionId)) }
    }

    override suspend fun hotspotUsers(): List<HotspotUser> = api { c ->
        c.print(
            "/ip/hotspot/user",
            proplist = ".id,name,password,profile,uptime,limit-uptime,limit-bytes-total,bytes-in,bytes-out,disabled,comment",
            timeoutMs = 45_000
        ).map {
            HotspotUser(
                id = it.s(".id"), name = it.s("name"), password = it.s("password"),
                profile = it.s("profile"), uptime = it.s("uptime"), limitUptime = it.s("limit-uptime"),
                limitBytes = it.l("limit-bytes-total"), bytesIn = it.l("bytes-in"),
                bytesOut = it.l("bytes-out"), disabled = it.b("disabled"), comment = it.s("comment")
            )
        }
    }

    private suspend fun userId(c: MikroTikApiClient, name: String): String =
        c.print("/ip/hotspot/user", listOf("?name=$name"), ".id").firstOrNull()?.s(".id")
            ?: throw MikroTikTrapException("User '$name' not found", null)

    override suspend fun setUserDisabled(name: String, disabled: Boolean) {
        api { c ->
            c.execute(
                "/ip/hotspot/user/set",
                mapOf(".id" to userId(c, name), "disabled" to if (disabled) "yes" else "no")
            )
        }
    }

    override suspend fun resetCounters(name: String) {
        api { c -> c.execute("/ip/hotspot/user/reset-counters", mapOf("numbers" to userId(c, name))) }
    }

    override suspend fun removeUser(name: String) {
        api { c -> c.execute("/ip/hotspot/user/remove", mapOf(".id" to userId(c, name))) }
    }

    override suspend fun blockDevice(mac: String, label: String, sessionId: String?) {
        api { c ->
            c.execute(
                "/ip/hotspot/ip-binding/add",
                mapOf("mac-address" to mac, "type" to "blocked", "comment" to "mtm: blocked $label")
            )
            if (sessionId != null) c.execute("/ip/hotspot/active/remove", mapOf(".id" to sessionId))
        }
    }

    override suspend fun bypassDevice(mac: String, label: String, sessionId: String?) {
        api { c ->
            c.execute(
                "/ip/hotspot/ip-binding/add",
                mapOf("mac-address" to mac, "type" to "bypassed", "comment" to "mtm: bypass $label")
            )
            if (sessionId != null) c.execute("/ip/hotspot/active/remove", mapOf(".id" to sessionId))
        }
    }

    // ------------------------------------------------------------------ profiles

    override suspend fun profiles(): List<HotspotProfile> = api { c ->
        c.print("/ip/hotspot/user/profile").map {
            HotspotProfile(
                id = it.s(".id"), name = it.s("name"), rateLimit = it.s("rate-limit"),
                sessionTimeout = it.s("session-timeout"), idleTimeout = it.s("idle-timeout"),
                sharedUsers = it["shared-users"]?.toIntOrNull() ?: 1,
                keepalive = it.s("keepalive-timeout")
            )
        }
    }

    override suspend fun saveProfile(profile: HotspotProfile) {
        api { c ->
            if (profile.id.isBlank()) {
                val p = LinkedHashMap<String, String>()
                p["name"] = profile.name
                if (profile.rateLimit.isNotBlank()) p["rate-limit"] = profile.rateLimit
                if (profile.sessionTimeout.isNotBlank()) p["session-timeout"] = profile.sessionTimeout
                if (profile.idleTimeout.isNotBlank()) p["idle-timeout"] = profile.idleTimeout
                if (profile.keepalive.isNotBlank()) p["keepalive-timeout"] = profile.keepalive
                p["shared-users"] = profile.sharedUsers.toString()
                c.execute("/ip/hotspot/user/profile/add", p)
            } else {
                c.execute(
                    "/ip/hotspot/user/profile/set",
                    mapOf(
                        ".id" to profile.id,
                        "rate-limit" to profile.rateLimit,
                        "session-timeout" to profile.sessionTimeout,
                        "idle-timeout" to profile.idleTimeout.ifBlank { "none" },
                        "keepalive-timeout" to profile.keepalive,
                        "shared-users" to profile.sharedUsers.toString()
                    )
                )
            }
        }
    }

    override suspend fun deleteProfile(id: String) {
        api { c -> c.execute("/ip/hotspot/user/profile/remove", mapOf(".id" to id)) }
    }

    // ------------------------------------------------------------------ vouchers

    override suspend fun addHotspotUser(
        name: String, password: String, profile: String,
        limitUptime: String, limitBytes: Long, comment: String
    ) {
        // not retried automatically: a retry after a half-completed call could create duplicates
        api(retry = false) { c ->
            val p = LinkedHashMap<String, String>()
            p["name"] = name
            p["password"] = password
            p["profile"] = profile
            if (limitUptime.isNotBlank()) p["limit-uptime"] = limitUptime
            if (limitBytes > 0) p["limit-bytes-total"] = limitBytes.toString()
            p["comment"] = comment
            c.execute("/ip/hotspot/user/add", p)
        }
    }

    override suspend fun removeUsersByComment(comment: String): Int = api { c ->
        val ids = c.print("/ip/hotspot/user", listOf("?comment=$comment"), ".id", 60_000).map { it.s(".id") }
        ids.chunked(100).forEach { chunk ->
            c.execute("/ip/hotspot/user/remove", mapOf("numbers" to chunk.joinToString(",")), timeoutMs = 60_000)
        }
        ids.size
    }

    override suspend fun usedCountByComment(): Map<String, Int> = api { c ->
        val used = HashMap<String, Int>()
        c.print("/ip/hotspot/user", proplist = "name,uptime,comment", timeoutMs = 60_000).forEach {
            val comment = it.s("comment")
            val up = it.s("uptime")
            if (comment.startsWith("mtm:") && up.isNotEmpty() && up != "0s") {
                used[comment] = (used[comment] ?: 0) + 1
            }
        }
        used
    }

    // ------------------------------------------------------------------ admin tools

    override suspend fun bindings(): List<IpBinding> = api { c ->
        c.print("/ip/hotspot/ip-binding").map {
            IpBinding(it.s(".id"), it.s("mac-address"), it.s("address"), it.s("type"), it.s("comment"), it.b("disabled"))
        }
    }

    override suspend fun addBinding(mac: String, address: String, type: String, comment: String) {
        api { c ->
            val p = LinkedHashMap<String, String>()
            if (mac.isNotBlank()) p["mac-address"] = mac
            if (address.isNotBlank()) p["address"] = address
            p["type"] = type
            if (comment.isNotBlank()) p["comment"] = comment
            c.execute("/ip/hotspot/ip-binding/add", p)
        }
    }

    override suspend fun removeBinding(id: String) {
        api { c -> c.execute("/ip/hotspot/ip-binding/remove", mapOf(".id" to id)) }
    }

    override suspend fun walledGarden(): List<WalledGardenEntry> = api { c ->
        c.print("/ip/hotspot/walled-garden").map {
            WalledGardenEntry(it.s(".id"), it.s("dst-host"), it.s("action"), it.s("comment"))
        }
    }

    override suspend fun addWalledGarden(host: String, comment: String) {
        api { c ->
            val p = linkedMapOf("dst-host" to host, "action" to "allow")
            if (comment.isNotBlank()) p["comment"] = comment
            c.execute("/ip/hotspot/walled-garden/add", p)
        }
    }

    override suspend fun removeWalledGarden(id: String) {
        api { c -> c.execute("/ip/hotspot/walled-garden/remove", mapOf(".id" to id)) }
    }

    override suspend fun ping(address: String, count: Int): List<String> = api { c ->
        c.execute(
            "/ping", mapOf("address" to address, "count" to count.toString()),
            timeoutMs = 15_000 + count * 3_000
        ).map { r ->
            if (r.containsKey("time") || r.containsKey("status")) {
                "${r.s("host").ifBlank { address }}  seq=${r.s("seq")}  ttl=${r.s("ttl")}  " +
                    (if (r.containsKey("time")) "time=${r.s("time")}" else r.s("status"))
            } else r.entries.joinToString("  ") { "${it.key}=${it.value}" }
        }
    }

    override suspend fun traceroute(address: String): List<String> = api { c ->
        val rows = c.execute(
            "/tool/traceroute", mapOf("address" to address, "count" to "1"), timeoutMs = 60_000
        )
        // the router streams updates for every hop: keep the last update of each one
        val hops = LinkedHashMap<String, Row>()
        rows.forEachIndexed { i, r -> hops[r[".section"] ?: "h$i"] = r }
        var n = 0
        hops.values.map { r ->
            n++
            "$n  ${r.s("address").ifBlank { "*" }}  loss=${r.s("loss")}%  last=${r.s("last")}  avg=${r.s("avg")}"
        }
    }

    override suspend fun backupOnRouter(name: String) {
        api { c -> c.execute("/system/backup/save", mapOf("name" to name), timeoutMs = 60_000) }
    }

    override suspend fun exportOnRouter(name: String) {
        api { c -> c.execute("/export", mapOf("file" to name), timeoutMs = 60_000) }
    }

    /** RSC script of the hotspot configuration, built locally from API data (API cannot download files). */
    override suspend fun buildRsc(): String {
        val profiles = profiles()
        val users = hotspotUsers()
        val bindings = bindings()
        val garden = walledGarden()
        fun q(v: String) = "\"" + v.replace("\\", "\\\\").replace("\"", "\\\"").replace("$", "\\\$") + "\""
        val sb = StringBuilder()
        sb.append("# MikroTik Manager - hotspot export ")
            .append(SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())).append('\n')
        sb.append("# profiles: ${profiles.size}, users: ${users.size}, bindings: ${bindings.size}, walled garden: ${garden.size}\n\n")
        sb.append("/ip hotspot user profile\n")
        profiles.filter { it.name != "default" }.forEach {
            sb.append("add name=${q(it.name)}")
            if (it.rateLimit.isNotBlank()) sb.append(" rate-limit=${q(it.rateLimit)}")
            if (it.sessionTimeout.isNotBlank()) sb.append(" session-timeout=${q(it.sessionTimeout)}")
            if (it.idleTimeout.isNotBlank()) sb.append(" idle-timeout=${q(it.idleTimeout)}")
            if (it.keepalive.isNotBlank()) sb.append(" keepalive-timeout=${q(it.keepalive)}")
            sb.append(" shared-users=${it.sharedUsers}\n")
        }
        sb.append("\n/ip hotspot user\n")
        users.forEach {
            sb.append("add name=${q(it.name)} password=${q(it.password)} profile=${q(it.profile)}")
            if (it.limitUptime.isNotBlank()) sb.append(" limit-uptime=${q(it.limitUptime)}")
            if (it.limitBytes > 0) sb.append(" limit-bytes-total=${it.limitBytes}")
            if (it.comment.isNotBlank()) sb.append(" comment=${q(it.comment)}")
            if (it.disabled) sb.append(" disabled=yes")
            sb.append('\n')
        }
        sb.append("\n/ip hotspot ip-binding\n")
        bindings.forEach {
            sb.append("add type=${it.type}")
            if (it.mac.isNotBlank()) sb.append(" mac-address=${it.mac}")
            if (it.address.isNotBlank()) sb.append(" address=${it.address}")
            if (it.comment.isNotBlank()) sb.append(" comment=${q(it.comment)}")
            sb.append('\n')
        }
        sb.append("\n/ip hotspot walled-garden\n")
        garden.forEach {
            sb.append("add dst-host=${q(it.host)} action=${it.action.ifBlank { "allow" }}")
            if (it.comment.isNotBlank()) sb.append(" comment=${q(it.comment)}")
            sb.append('\n')
        }
        return sb.toString()
    }

    // ------------------------------------------------------------------ security

    override suspend fun services(): List<ServiceInfo> = api { c ->
        c.print("/ip/service", proplist = ".id,name,port,disabled").map {
            ServiceInfo(it.s(".id"), it.s("name"), it.s("port"), it.b("disabled"))
        }
    }

    override suspend fun setServiceDisabled(name: String, disabled: Boolean) {
        api { c ->
            val id = c.print("/ip/service", listOf("?name=$name"), ".id").firstOrNull()?.s(".id")
                ?: throw MikroTikTrapException("Service '$name' not found", null)
            c.execute("/ip/service/set", mapOf(".id" to id, "disabled" to if (disabled) "yes" else "no"))
        }
    }

    override suspend fun setDnsRemoteRequests(allow: Boolean) {
        api { c -> c.execute("/ip/dns/set", mapOf("allow-remote-requests" to if (allow) "yes" else "no")) }
    }

    /** Adds (once) input-chain drop rules for DNS (udp/tcp 53) arriving on the WAN interface. */
    override suspend fun ensureDnsWanRules(wanInterface: String): Int = api { c ->
        var added = 0
        for (proto in listOf("udp", "tcp")) {
            val comment = "mtm-block-dns-$proto-wan"
            val exists = c.print("/ip/firewall/filter", listOf("?comment=$comment"), ".id").isNotEmpty()
            if (exists) continue
            val p = linkedMapOf(
                "chain" to "input", "protocol" to proto, "dst-port" to "53",
                "in-interface" to wanInterface, "action" to "drop", "comment" to comment
            )
            try {
                c.execute("/ip/firewall/filter/add", p + ("place-before" to "0"))
            } catch (e: MikroTikTrapException) {
                c.execute("/ip/firewall/filter/add", p)   // empty chain: no rule to place before
            }
            added++
        }
        added
    }
}

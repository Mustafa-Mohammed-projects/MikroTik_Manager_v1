package com.mikrotik.manager.domain.usecase

import com.mikrotik.manager.data.api.MikroTikTrapException
import com.mikrotik.manager.domain.model.*
import com.mikrotik.manager.domain.repository.MikroTikRepository
import com.mikrotik.manager.domain.repository.VoucherRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Pure code generator (unit-testable, no Android dependency). */
object VoucherCodeGenerator {
    private val random = SecureRandom()

    fun capacity(charSet: CharSet, length: Int): Double =
        Math.pow(charSet.chars.length.toDouble(), length.toDouble())

    fun generate(req: VoucherRequest, total: Int): List<Voucher> {
        val chars = req.charSet.chars
        val codes = LinkedHashSet<String>()
        var guard = 0
        while (codes.size < total && guard < total * 50) {
            guard++
            val sb = StringBuilder(req.prefix)
            repeat(req.length) { sb.append(chars[random.nextInt(chars.length)]) }
            codes.add(sb.toString())
        }
        return codes.map { code ->
            when (req.mode) {
                // "card number only": the same code is user and password, only one value is printed
                VoucherMode.PIN_ONLY -> Voucher(code, code)
                VoucherMode.USER_PASS -> {
                    val pwLen = req.length.coerceIn(4, 8)
                    val pw = buildString { repeat(pwLen) { append(chars[random.nextInt(chars.length)]) } }
                    Voucher(code, pw)
                }
            }
        }
    }
}

sealed interface GenEvent {
    data class Progress(val done: Int, val total: Int) : GenEvent
    data class Done(val batchId: Long, val created: Int) : GenEvent
    data class Failed(val message: String, val created: Int, val batchId: Long?) : GenEvent
}

/**
 * Creates the hotspot users on the router one by one (reporting progress), then stores the
 * batch locally in Room so it can be re-printed offline.
 */
class GenerateVouchersUseCase(
    private val api: MikroTikRepository,
    private val repo: VoucherRepository
) {
    operator fun invoke(req: VoucherRequest): Flow<GenEvent> = flow {
        val needed = req.count
        if (needed <= 0) {
            emit(GenEvent.Failed("Count must be greater than zero", 0, null)); return@flow
        }
        if (VoucherCodeGenerator.capacity(req.charSet, req.length) < needed * 1.25) {
            emit(GenEvent.Failed("Code length too short for this many cards", 0, null)); return@flow
        }
        val tag = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val comment = "mtm:$tag"
        // small reserve in case some names already exist on the router
        val candidates = VoucherCodeGenerator.generate(req, needed + maxOf(10, needed / 5))
        val created = ArrayList<Voucher>(needed)
        var error: String? = null
        emit(GenEvent.Progress(0, needed))
        for (v in candidates) {
            if (created.size >= needed) break
            try {
                api.addHotspotUser(v.username, v.password, req.profile, req.limitUptime, req.limitBytes, comment)
                created += v
            } catch (e: CancellationException) {
                throw e
            } catch (e: MikroTikTrapException) {
                if (e.message?.contains("already", ignoreCase = true) == true) continue
                error = e.message ?: "Router error"; break
            } catch (e: Exception) {
                error = e.message ?: e.javaClass.simpleName; break
            }
            if (created.size % 5 == 0 || created.size == needed) emit(GenEvent.Progress(created.size, needed))
        }
        var batchId: Long? = null
        if (created.isNotEmpty()) {
            batchId = repo.saveBatch(
                VoucherBatch(
                    routerId = req.routerId, tag = tag, createdAt = System.currentTimeMillis(),
                    profile = req.profile, count = created.size, price = req.price, mode = req.mode,
                    limitUptime = req.limitUptime, limitBytes = req.limitBytes
                ),
                created
            )
        }
        if (error != null) emit(GenEvent.Failed(error, created.size, batchId))
        else emit(GenEvent.Done(batchId ?: 0, created.size))
    }
}

/** One-tap hardening. Returns a human readable line per step. */
class SecureRouterUseCase(private val api: MikroTikRepository) {
    suspend operator fun invoke(o: SecurityOptions): List<String> {
        val out = ArrayList<String>()
        suspend fun step(label: String, block: suspend () -> Unit) {
            try { block(); out += "OK  $label" }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { out += "ERR $label: ${e.message ?: e.javaClass.simpleName}" }
        }
        if (o.blockDnsOnWan && o.wanInterface.isNotBlank()) {
            step("Drop DNS (53) arriving on ${o.wanInterface}") { api.ensureDnsWanRules(o.wanInterface) }
        }
        if (o.disableDnsRemote) step("DNS allow-remote-requests=no") { api.setDnsRemoteRequests(false) }
        if (o.disableTelnet) step("Disable Telnet service") { api.setServiceDisabled("telnet", true) }
        if (o.disableFtp) step("Disable FTP service") { api.setServiceDisabled("ftp", true) }
        if (out.isEmpty()) out += "Nothing selected"
        return out
    }
}

package com.mikrotik.manager.data.remote

import com.mikrotik.manager.core.errorText
import com.mikrotik.manager.data.api.MikroTikApiClient
import com.mikrotik.manager.data.api.MikroTikAuthException
import com.mikrotik.manager.data.api.MikroTikException
import com.mikrotik.manager.data.api.MikroTikTrapException
import com.mikrotik.manager.domain.model.Router
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException

sealed interface ConnectionState {
    data object Disconnected : ConnectionState
    data object Connecting : ConnectionState
    data class Connected(val router: Router) : ConnectionState
    data class Failed(val message: String) : ConnectionState
}

/**
 * Owns the single live connection to the currently selected router.
 * Switching routers closes the old socket and opens a new one.
 * [withClient] transparently reconnects once if the socket died.
 */
class ConnectionManager {
    private val _state = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    val state: StateFlow<ConnectionState> = _state.asStateFlow()

    private var client: MikroTikApiClient? = null
    private var router: Router? = null
    private val connectLock = Mutex()

    val currentRouter: Router? get() = router

    suspend fun connect(target: Router) {
        connectLock.withLock {
            _state.value = ConnectionState.Connecting
            client?.close()
            client = null
            router = target
            try {
                val c = MikroTikApiClient(target.host, target.port, target.useSsl, target.trustSelfSigned)
                c.connect(target.username, target.password)
                client = c
                _state.value = ConnectionState.Connected(target)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = ConnectionState.Failed(errorText(e))
            }
        }
    }

    fun disconnect() {
        client?.close()
        client = null
        _state.value = ConnectionState.Disconnected
    }

    suspend fun <T> withClient(retry: Boolean = true, block: suspend (MikroTikApiClient) -> T): T {
        val target = router ?: throw MikroTikException("No router selected")
        val current = client
        if (current == null || !current.isConnected) {
            connect(target)
            if (client == null) throw MikroTikException(
                (state.value as? ConnectionState.Failed)?.message ?: "Not connected"
            )
        }
        try {
            return block(client!!)
        } catch (e: MikroTikTrapException) {
            throw e
        } catch (e: MikroTikAuthException) {
            throw e
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            if (!retry) { markFailed(e); throw e }
            connect(target)
            val again = client ?: throw MikroTikException(
                (state.value as? ConnectionState.Failed)?.message ?: "Not connected"
            )
            return block(again)
        }
    }

    private fun markFailed(e: Exception) {
        client?.close()
        client = null
        _state.value = ConnectionState.Failed(errorText(e))
    }
}

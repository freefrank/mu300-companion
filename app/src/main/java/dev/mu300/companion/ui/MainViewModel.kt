package dev.mu300.companion.ui

import android.app.Application
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.mu300.companion.R
import dev.mu300.companion.data.ActionException
import dev.mu300.companion.data.AppPrefs
import dev.mu300.companion.data.AuthException
import dev.mu300.companion.data.CpuMeter
import dev.mu300.companion.data.Credentials
import dev.mu300.companion.data.Gateway
import dev.mu300.companion.data.GatewayDiscovery
import dev.mu300.companion.data.NotFoundException
import dev.mu300.companion.data.RateMeter
import dev.mu300.companion.data.Status
import dev.mu300.companion.data.TofuTrustManager
import dev.mu300.companion.data.UbusClient
import dev.mu300.companion.data.WifiConfig
import dev.mu300.companion.widget.WidgetData
import dev.mu300.companion.widget.WidgetUpdater
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

data class LoginState(
    val host: String = "",
    val username: String = "root",
    val password: String = "",
    val https: Boolean = false,
    val discovering: Boolean = false,
    val found: List<GatewayDiscovery.Found> = emptyList(),
    val searched: Boolean = false,
    val busy: Boolean = false,
    val error: String? = null,
)

data class LiveState(
    val status: Status? = null,
    val down: Double? = null,
    val up: Double? = null,
    val downHist: List<Float> = emptyList(),
    val upHist: List<Float> = emptyList(),
    val cpuPct: Int? = null,
    val error: String? = null,
    val updatedAt: Long = 0,
)

data class ControlState(
    val loading: Boolean = false,
    val cpu: JSONObject? = null,
    val power: JSONObject? = null,
    val ttl: JSONObject? = null,
    val tcp: JSONObject? = null,
    val led: JSONObject? = null,
    val traffic: JSONObject? = null,
    val wifi: WifiConfig? = null,
    val pending: Set<String> = emptySet(),
)

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = AppPrefs(app)
    private var gateway: Gateway? = null

    val loggedIn = MutableStateFlow(false)
    val login = MutableStateFlow(LoginState(host = prefs.host, username = prefs.username, https = prefs.https))
    val live = MutableStateFlow(LiveState())
    val controls = MutableStateFlow(ControlState())
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages

    private var liveJob: Job? = null
    private val rates = RateMeter()
    private val cpu = CpuMeter()
    private var lastWidgetPush = 0L

    init {
        prefs.credentials()?.let { c ->
            gateway = open(c)
            loggedIn.value = true
        }
        if (!loggedIn.value && login.value.host.isEmpty()) discover()
    }

    val credentials: Credentials? get() = gateway?.creds

    private fun open(c: Credentials) = Gateway.open(getApplication(), c, onPin = { prefs.setPin(c.host, it) })

    private fun str(id: Int, vararg args: Any) = getApplication<Application>().getString(id, *args)

    // ---------------------------------------------------------------- login

    fun editLogin(f: (LoginState) -> LoginState) = login.update { f(it).copy(error = null) }

    fun discover() {
        if (login.value.discovering) return
        login.update { it.copy(discovering = true, error = null) }
        viewModelScope.launch {
            val found = runCatching { GatewayDiscovery.discover(getApplication(), prefs.host) }.getOrDefault(emptyList())
            login.update { s ->
                val best = found.firstOrNull { it.kind == GatewayDiscovery.Kind.MU300_PANEL } ?: found.firstOrNull()
                s.copy(
                    discovering = false,
                    searched = true,
                    found = found,
                    host = if (s.host.isBlank() && best != null) best.host else s.host,
                    https = if (s.host.isBlank() && best != null) best.https else s.https,
                )
            }
        }
    }

    fun connect() {
        val s = login.value
        val host = s.host.trim().removePrefix("http://").removePrefix("https://").trimEnd('/')
        if (host.isEmpty()) {
            login.update { it.copy(error = str(R.string.err_host_required)) }
            return
        }
        login.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            val creds = Credentials(host, s.https, s.username.ifBlank { "root" }, s.password, prefs.pin(host))
            var seenPin: String? = null
            val gw = Gateway.open(getApplication(), creds, onPin = { seenPin = it })
            try {
                gw.login()
                gw.status() // proves mu300dash is there and readable
                prefs.host = host
                prefs.https = s.https
                prefs.username = creds.username
                prefs.password = s.password
                seenPin?.let { prefs.setPin(host, it) }
                gateway = Gateway.open(getApplication(), creds.copy(pin = prefs.pin(host)))
                live.value = LiveState()
                controls.value = ControlState()
                rates.reset()
                login.update { it.copy(busy = false, password = "") }
                loggedIn.value = true
                WidgetUpdater.schedule(getApplication())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                login.update { it.copy(busy = false, error = describe(e)) }
            }
        }
    }

    fun logout() {
        stopLive()
        gateway = null
        prefs.forget()
        loggedIn.value = false
        live.value = LiveState()
        controls.value = ControlState()
        viewModelScope.launch { WidgetUpdater.push(getApplication(), WidgetData(configured = false)) }
    }

    fun forgetCertificate() {
        val c = gateway?.creds ?: return
        prefs.setPin(c.host, null)
        gateway = open(c.copy(pin = null))
        emit(str(R.string.msg_cert_forgotten))
    }

    // ------------------------------------------------------------ live loop

    fun startLive() {
        if (liveJob?.isActive == true || gateway == null) return
        liveJob = viewModelScope.launch { loop() }
    }

    fun stopLive() {
        liveJob?.cancel()
        liveJob = null
    }

    private suspend fun loop() {
        var lastStatus = 0L
        var failures = 0
        rates.reset()
        while (viewModelScope.isActive) {
            val gw = gateway ?: return
            val now = SystemClock.elapsedRealtime()
            try {
                if (live.value.status == null || now - lastStatus >= prefs.refreshSec * 1000L) {
                    val s = gw.status()
                    lastStatus = now
                    val pct = cpu.sample(s.cpuTotal, s.cpuIdle)
                    live.update { it.copy(status = s, cpuPct = pct ?: it.cpuPct, error = null, updatedAt = System.currentTimeMillis()) }
                }
                val dev = live.value.status?.dataDevice
                if (dev != null) {
                    gw.netdev()[dev]?.let { (rx, tx) ->
                        rates.sample(rx, tx, SystemClock.elapsedRealtime())?.let { (d, u) ->
                            live.update {
                                it.copy(
                                    down = d, up = u,
                                    downHist = (it.downHist + d.toFloat()).takeLast(HISTORY),
                                    upHist = (it.upHist + u.toFloat()).takeLast(HISTORY),
                                    error = null,
                                )
                            }
                        }
                    }
                }
                failures = 0
                maybePushWidget()
            } catch (e: CancellationException) {
                throw e
            } catch (e: AuthException) {
                if (e.message == UbusClient.WRONG_PASSWORD) {
                    // the password was changed on the device: back to the login screen
                    logout()
                    login.update { it.copy(error = str(R.string.err_wrong_password)) }
                    return
                }
                failures++
                live.update { it.copy(error = describe(e)) }
            } catch (e: Exception) {
                failures++
                rates.reset()
                live.update { it.copy(error = describe(e)) }
            }
            delay(if (failures == 0) 1000L else (1000L shl failures.coerceAtMost(3)))
        }
    }

    private suspend fun maybePushWidget() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastWidgetPush < 15_000) return
        val l = live.value
        val s = l.status ?: return
        lastWidgetPush = now
        runCatching {
            WidgetUpdater.push(getApplication(), WidgetData.from(s, if (l.down != null && l.up != null) l.down to l.up else null))
        }
    }

    // ------------------------------------------------------------- controls

    fun loadControls() {
        val gw = gateway ?: return
        controls.update { it.copy(loading = true) }
        viewModelScope.launch {
            suspend fun safe(m: String) = runCatching { gw.get(m) }.getOrNull()
            val cpuR = safe("cpu_get")
            val powerR = safe("power_get")
            val ttlR = safe("ttl_get")
            val tcpR = safe("tcp_get")
            val ledR = safe("led_get")
            val trafficR = safe("traffic_get")
            val wifiR = runCatching { gw.wifiConfig() }.getOrNull()
            controls.update {
                it.copy(
                    loading = false, cpu = cpuR, power = powerR, ttl = ttlR, tcp = tcpR, led = ledR,
                    traffic = trafficR, wifi = wifiR,
                )
            }
        }
    }

    /** mu300dash act; [key] marks the control busy until the reply. */
    fun act(op: String, arg: String?) = run(op) { gw ->
        val r = gw.act(op, arg)
        when {
            r.optInt("started") == 1 -> emit(str(R.string.msg_started))
            r.optInt("pending") == 1 -> emit(str(R.string.msg_applying))
            else -> emit(str(R.string.msg_done))
        }
    }

    fun setValue(method: String, params: JSONObject, reload: String? = null) = run(method + params.toString()) { gw ->
        gw.set(method, params)
        emit(str(R.string.msg_saved))
        reload?.let { m -> runCatching { gw.get(m) }.getOrNull()?.let { r -> replace(m, r) } }
    }

    fun setWifi(ssid: String, key: String) = run("wifi_cfg") { gw ->
        val sec = controls.value.wifi?.section ?: return@run
        gw.setWifi(sec, ssid, key)
        emit(str(R.string.msg_applying))
        controls.update { it.copy(wifi = it.wifi?.copy(ssid = ssid, key = key.ifEmpty { it.wifi.key })) }
    }

    private fun replace(method: String, r: JSONObject) = controls.update {
        when (method) {
            "cpu_get" -> it.copy(cpu = r)
            "power_get" -> it.copy(power = r)
            "ttl_get" -> it.copy(ttl = r)
            "tcp_get" -> it.copy(tcp = r)
            "led_get" -> it.copy(led = r)
            "traffic_get" -> it.copy(traffic = r)
            else -> it
        }
    }

    private fun run(key: String, block: suspend (Gateway) -> Unit) {
        val gw = gateway ?: return
        if (key in controls.value.pending) return
        controls.update { it.copy(pending = it.pending + key) }
        viewModelScope.launch {
            try {
                block(gw)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emit(describe(e))
            } finally {
                controls.update { it.copy(pending = it.pending - key) }
            }
        }
    }

    fun isPending(key: String) = key in controls.value.pending

    private fun emit(msg: String) {
        _messages.tryEmit(msg)
    }

    fun describe(e: Throwable): String = when {
        e is ActionException && e.busy -> str(R.string.err_busy, e.message ?: "")
        e is ActionException -> str(R.string.err_refused, e.message ?: "")
        e is AuthException && e.message == UbusClient.WRONG_PASSWORD -> str(R.string.err_wrong_password)
        e is AuthException -> str(R.string.err_access_denied)
        e is NotFoundException -> str(R.string.err_not_panel)
        e is SSLException && e.message?.contains(TofuTrustManager.CERT_CHANGED) == true -> str(R.string.err_cert_changed)
        e.cause?.message?.contains(TofuTrustManager.CERT_CHANGED) == true -> str(R.string.err_cert_changed)
        e is SSLException -> str(R.string.err_tls, e.message ?: "")
        e is UnknownHostException || e is ConnectException -> str(R.string.err_unreachable)
        e is SocketTimeoutException -> str(R.string.err_timeout)
        else -> e.message ?: e.javaClass.simpleName
    }

    override fun onCleared() {
        stopLive()
    }

    companion object {
        const val HISTORY = 60
    }
}

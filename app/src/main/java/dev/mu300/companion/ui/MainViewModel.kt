package dev.mu300.companion.ui

import android.app.Application
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.mu300.companion.R
import dev.mu300.companion.data.ActionException
import dev.mu300.companion.data.AppPrefs
import dev.mu300.companion.data.AuthException
import dev.mu300.companion.data.BandSurvey
import dev.mu300.companion.data.Cooling
import dev.mu300.companion.data.CpuMeter
import dev.mu300.companion.data.LockOutcome
import dev.mu300.companion.data.LockState
import dev.mu300.companion.data.Credentials
import dev.mu300.companion.data.Gateway
import dev.mu300.companion.data.GatewayDiscovery
import dev.mu300.companion.data.NotFoundException
import dev.mu300.companion.data.NotPanelException
import dev.mu300.companion.data.Radio
import dev.mu300.companion.data.RateMeter
import dev.mu300.companion.data.SimState
import dev.mu300.companion.data.Status
import dev.mu300.companion.data.TofuTrustManager
import dev.mu300.companion.data.UbusClient
import dev.mu300.companion.data.VpnInTheWayException
import dev.mu300.companion.data.WifiBand
import dev.mu300.companion.data.WifiChannels
import dev.mu300.companion.data.WifiConfig
import dev.mu300.companion.data.quiet
import dev.mu300.companion.data.str
import dev.mu300.companion.widget.WidgetData
import dev.mu300.companion.widget.WidgetUpdater
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.cert.CertificateException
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
    /** The last login failed on a changed certificate: offer to trust the new one. */
    val certChanged: Boolean = false,
)

data class LiveState(
    val status: Status? = null,
    val down: Double? = null,
    val up: Double? = null,
    val downHist: List<Float> = emptyList(),
    val upHist: List<Float> = emptyList(),
    val cpuPct: Int? = null,
    /** The battery's temperature (power_get, U30 Air only): with the status's own readings on every screen. */
    val batteryTemp: Double? = null,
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
    /** A switch's requested state, shown until the device reports it (or [OPTIMISTIC_MS] passes). */
    val optimistic: Map<String, Boolean> = emptyMap(),
    /** Every settings read failed (the gateway unreachable): shown with a retry. */
    val loadError: String? = null,
    /** The network mode and EN-DC (lock_get); null until read. */
    val lock: LockState? = null,
    /** This image has no lock_get, or the session may not call it: the card leaves the network part out. */
    val lockUnavailable: Boolean = false,
    /** The lock change in flight (kind to value), shown on the chips until it ends. */
    val lockTarget: Pair<String, String>? = null,
    /** How that change goes (applying, queued), under the chips. */
    val lockNote: String? = null,
    /** The cells the modem measures, averaged over the last minute. */
    val radio: Radio? = null,
    /** The band the hotspot is moving to, until it is back up. */
    val wifiBandTarget: WifiBand? = null,
    /** The SIM in use and the dual-SIM switch (sim_get); null until read, or where the device has no SIM choice. */
    val sim: SimState? = null,
    /** The SIM a live switch is moving to, until the switch has ended. */
    val simTarget: Int? = null,
    /** sim_get has answered once (with a state or without a SIM choice). */
    val simRead: Boolean = false,
    /** SIM2 is in use and the backend locks NR bands and cells on it, though nothing else (Gateway.locksNrOnSim2). */
    val sim2Nr: Boolean = false,
)

/** One step of the cooling preset. */
enum class CoolStep { CPU_SAVING, CHARGE_80, LOWLATENCY_OFF }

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
    private val survey = BandSurvey()
    private var lastWidgetPush = 0L

    @Volatile
    private var forceStatus = false

    /** mu300rates is missing on this image: rates come from the status snapshot's counters instead. */
    private var ratesFromStatus = false
    private val optimisticAt = HashMap<String, Long>()

    init {
        prefs.credentials()?.let { c ->
            gateway = open(c)
            loggedIn.value = true
        }
        if (!loggedIn.value && login.value.host.isEmpty()) discover()
    }

    val credentials: Credentials? get() = gateway?.creds

    private fun open(c: Credentials) = Gateway.open(getApplication(), c, onPin = { prefs.setPin(c.host, it) })

    private fun str(id: Int, vararg args: Any) = Appearance.localized(getApplication()).getString(id, *args)

    // ---------------------------------------------------------------- login

    fun editLogin(f: (LoginState) -> LoginState) = login.update { f(it).copy(error = null, certChanged = false) }

    fun discover() {
        if (login.value.discovering) return
        login.update { it.copy(discovering = true, error = null) }
        viewModelScope.launch {
            val found = runCatching { GatewayDiscovery.discover(getApplication(), prefs.host) }.getOrDefault(emptyList())
            login.update { s ->
                // only a confirmed MU300 panel is filled in by itself; any other box needs a deliberate tap
                val best = found.firstOrNull { it.kind == GatewayDiscovery.Kind.MU300_PANEL }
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

    /** The login failed on a changed certificate and the user accepts the new one. */
    fun trustNewCertificate() {
        val host = cleanHost(login.value.host)
        if (host.isNotEmpty()) prefs.setPin(host, null)
        login.update { it.copy(certChanged = false) }
        connect()
    }

    private fun cleanHost(h: String) = h.trim().removePrefix("http://").removePrefix("https://").trimEnd('/')

    fun connect() {
        val s = login.value
        val host = cleanHost(s.host)
        if (host.isEmpty()) {
            login.update { it.copy(error = str(R.string.err_host_required)) }
            return
        }
        val password = s.password
        login.update { it.copy(busy = true, error = null, certChanged = false) }
        viewModelScope.launch {
            val creds = Credentials(host, s.https, s.username.ifBlank { "root" }, password, prefs.pin(host))
            var seenPin: String? = null
            val gw = Gateway.open(getApplication(), creds, onPin = { seenPin = it })
            try {
                gw.login()
                gw.status() // proves mu300dash is there and readable
                prefs.host = host
                prefs.https = s.https
                prefs.username = creds.username
                prefs.password = password
                seenPin?.let { prefs.setPin(host, it) }
                gateway = Gateway.open(getApplication(), creds.copy(pin = prefs.pin(host)))
                live.value = LiveState()
                controls.value = ControlState()
                survey.clear()
                rates.reset()
                ratesFromStatus = false
                login.update { it.copy(busy = false, password = "") }
                loggedIn.value = true
                WidgetUpdater.schedule(getApplication())
                WidgetUpdater.refreshSoon(getApplication())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                login.update { it.copy(busy = false, error = describe(e), certChanged = isCertChanged(e)) }
            }
        }
    }

    /** Back to the login screen; the saved password stays unless [forget]. */
    private fun leave(forget: Boolean) {
        stopLive()
        lockLoad?.cancel()
        gateway = null
        if (forget) prefs.forget()
        loggedIn.value = false
        live.value = LiveState()
        controls.value = ControlState()
        survey.clear()
        login.update { it.copy(host = prefs.host, username = prefs.username, https = prefs.https, password = "") }
    }

    /** To the login screen to pick another address; the saved password stays. */
    fun changeGateway() = leave(forget = false)

    fun logout() {
        leave(forget = true)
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

    /** Read the status again within a second, and once more after [againMs] for actions the device runs detached. */
    private fun refreshStatus(againMs: Long? = null) {
        forceStatus = true
        if (againMs != null) viewModelScope.launch {
            delay(againMs)
            forceStatus = true
        }
    }

    private suspend fun loop() {
        var lastStatus = 0L
        var lastPower = 0L
        var failures = 0
        rates.reset()
        while (true) {
            val gw = gateway ?: return
            val now = SystemClock.elapsedRealtime()
            try {
                if (forceStatus || live.value.status == null || now - lastStatus >= prefs.refreshSec * 1000L) {
                    forceStatus = false
                    val s = gw.status()
                    lastStatus = now
                    val pct = cpu.sample(s.cpuTotal, s.cpuIdle)
                    live.update { it.copy(status = s, cpuPct = pct ?: it.cpuPct, error = null, updatedAt = System.currentTimeMillis()) }
                    settleOptimistic(s)
                    surveyCells(s)
                    if (ratesFromStatus) {
                        val rx = s.mobileRx
                        val tx = s.mobileTx
                        if (rx != null && tx != null) rates.sample(rx, tx, now)?.let { applyRates(it) }
                    }
                }
                if (!ratesFromStatus) readRates(gw)
                if (live.value.status?.power?.present == true && now - lastPower >= POWER_MS) {
                    lastPower = now
                    readPower(gw)
                }
                failures = 0
                maybePushWidget()
            } catch (e: CancellationException) {
                throw e
            } catch (e: AuthException) {
                if (e.message == UbusClient.WRONG_PASSWORD) {
                    // the password was changed on the device, or the address now belongs to another box: ask again,
                    // keep what is saved (the widget simply shows offline)
                    leave(forget = false)
                    login.update { it.copy(error = str(R.string.err_wrong_password)) }
                    return
                }
                failures++
                failed(e)
            } catch (e: Exception) {
                failures++
                failed(e)
            }
            delay(if (failures == 0) 1000L else (1000L shl failures.coerceAtMost(3)))
        }
    }

    /** Adds the status's cells to the survey; during a lock change or on an old cache they are of before. */
    private fun surveyCells(s: Status) {
        val r = s.radio ?: return
        if (controls.value.lockTarget != null || controls.value.simTarget != null || s.cellAge !in 0..60) return
        val mean = survey.add(r)
        controls.update { it.copy(radio = mean) }
    }

    /** After a lock or SIM change the old cells say nothing about the new state. */
    private fun clearSurvey() {
        survey.clear()
        controls.update { it.copy(radio = null) }
    }

    /** power_get, for the battery temperature on Status and Power alike; a failure keeps the last value. */
    private suspend fun readPower(gw: Gateway) {
        val r = try {
            gw.get("power_get")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return
        }
        replace("power_get", r)
    }

    private suspend fun readRates(gw: Gateway) {
        val dev = live.value.status?.dataDevice ?: return
        val nd = try {
            gw.netdev()
        } catch (e: NotFoundException) {
            // an image without the mu300rates object: fall back to the snapshot's counters, every status read
            ratesFromStatus = true
            rates.reset()
            return
        }
        val (rx, tx) = nd[dev] ?: run {
            // the data interface went away (data down, modem restarting): no rate to show
            rates.reset()
            live.update { it.copy(down = null, up = null) }
            return
        }
        rates.sample(rx, tx, SystemClock.elapsedRealtime())?.let { applyRates(it) }
    }

    private fun applyRates(r: Pair<Double, Double>) {
        val (d, u) = r
        live.update {
            it.copy(
                down = d, up = u,
                downHist = (it.downHist + d.toFloat()).takeLast(HISTORY),
                upHist = (it.upHist + u.toFloat()).takeLast(HISTORY),
                error = null,
            )
        }
    }

    private fun failed(e: Exception) {
        rates.reset()
        // a rate from before the failure is not live any more
        live.update { it.copy(error = describe(e), down = null, up = null) }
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

    // ------------------------------------------------- switches (optimistic)

    /** The device's own state of a switch. */
    fun actual(key: String, s: Status?): Boolean? = when (key) {
        "data" -> s?.wan?.up
        "wifi" -> s?.wifi?.up
        "roaming" -> s?.wan?.roamingAllowed
        // unknown (no radio reading yet, modem busy) stays unknown: the switch is then disabled
        "radio" -> s?.cell?.radioOn
        else -> null
    }

    private fun settleOptimistic(s: Status) {
        val now = SystemClock.elapsedRealtime()
        controls.update { c ->
            val keep = c.optimistic.filter { (k, v) ->
                actual(k, s) != v && now - (optimisticAt[k] ?: 0) < optimisticMs(k)
            }
            if (keep.size == c.optimistic.size) c else c.copy(optimistic = keep)
        }
    }

    /** Flip a switch: shown at once, confirmed by the status reads that follow. */
    fun toggle(key: String, on: Boolean) {
        val (op, arg) = when (key) {
            "data" -> "data" to if (on) "up" else "down"
            "wifi", "roaming", "radio" -> key to if (on) "on" else "off"
            else -> return
        }
        optimisticAt[key] = SystemClock.elapsedRealtime()
        controls.update { it.copy(optimistic = it.optimistic + (key to on)) }
        run(op) { gw ->
            try {
                reply(gw.act(op, arg))
            } catch (e: Exception) {
                controls.update { it.copy(optimistic = it.optimistic - key) }
                throw e
            }
        }
    }

    // ------------------------------------------------------------- controls

    fun loadControls() {
        val gw = gateway ?: return
        controls.update { it.copy(loading = true, loadError = null) }
        // apart from the others: without a cached reading lock_get waits for the modem (up to 12 s)
        loadLock()
        loadSim()
        viewModelScope.launch {
            var last: Throwable? = null
            suspend fun safe(m: String) = runCatching { gw.get(m) }.onFailure { last = it }.getOrNull()
            val cpuR = safe("cpu_get")
            val powerR = safe("power_get")
            val ttlR = safe("ttl_get")
            val tcpR = safe("tcp_get")
            val ledR = safe("led_get")
            val trafficR = safe("traffic_get")
            val wifiR = runCatching { gw.wifiConfig() }.onFailure { last = it }.getOrNull()
            val none = listOf(cpuR, powerR, ttlR, tcpR, ledR, trafficR, wifiR).all { it == null }
            controls.update {
                it.copy(
                    loading = false, cpu = cpuR, power = powerR, ttl = ttlR, tcp = tcpR, led = ledR,
                    traffic = trafficR, wifi = wifiR,
                    loadError = if (none) last?.let { e -> describe(e) } else null,
                )
            }
        }
    }

    // ------------------------------------------------------------- cooling

    private var lockLoad: Job? = null

    /** Reads the network mode and EN-DC; a reading still running on the device (after a reboot) is asked again. */
    fun loadLock(fresh: Boolean = false) {
        val gw = gateway ?: return
        if (lockLoad?.isActive == true || controls.value.lockTarget != null) return
        lockLoad = viewModelScope.launch {
            var tries = 0
            while (true) {
                val l = try {
                    gw.lockGet(fresh && tries == 0)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: NotFoundException) {
                    controls.update { it.copy(lockUnavailable = true) }
                    return@launch
                } catch (e: AuthException) {
                    if (e.message != UbusClient.WRONG_PASSWORD) controls.update { it.copy(lockUnavailable = true) }
                    return@launch
                } catch (e: Exception) {
                    LockState(null, null, null, busy = false, error = describe(e))
                }
                // keep a reading already shown when the new one has none (a busy modem)
                controls.update { it.copy(lock = if (l.known || it.lock?.known != true) l else it.lock, lockUnavailable = false) }
                if (l.known || !l.busy || ++tries > 8) return@launch
                delay(4_000)
            }
        }
    }

    /** Network mode, EN-DC, a band lock or a cell lock (Gateway.changeLock), followed until the modem shows it. */
    fun setLock(kind: String, value: String) = lockChange(kind, value) { gw ->
        gw.changeLock(kind, value, controls.value.lock, onQueued = {
            controls.update { it.copy(lockNote = str(R.string.lock_queued)) }
        })
    }

    /** Network mode, EN-DC, bands and cells back to automatic, with one radio restart. */
    fun resetLocks() = lockChange("reset", "auto") { gw -> gw.resetLocks() }

    private fun lockChange(kind: String, value: String, change: suspend (Gateway) -> LockOutcome) = run("lock") { gw ->
        lockLoad?.cancel()
        controls.update { it.copy(lockTarget = kind to value, lockNote = str(R.string.lock_applying)) }
        try {
            val out = change(gw)
            out.state?.takeIf { it.known }?.let { l -> controls.update { it.copy(lock = l) } }
            when (out) {
                is LockOutcome.Confirmed -> emit(str(R.string.lock_confirmed))
                is LockOutcome.Failed -> emit(str(R.string.err_refused, out.reason))
                is LockOutcome.Unconfirmed -> emit(str(R.string.lock_unconfirmed))
            }
        } finally {
            controls.update { it.copy(lockTarget = null, lockNote = null) }
        }
        // the radio restarted and registered again: the status follows it
        if (kind != "endc") {
            clearSurvey()
            refreshStatus(againMs = 20_000)
        }
    }

    /** What the preset would change now; already as it should be, a step is left out. */
    fun coolPlan(s: Status?): List<CoolStep> {
        val c = controls.value
        val out = mutableListOf<CoolStep>()
        if (c.cpu != null && c.cpu.str("profile") != "saving") out += CoolStep.CPU_SAVING
        // never raises a lower limit (0 or 60 keep the battery cooler than 80)
        val battery = Cooling.hasBattery(c.power) || s?.power?.present == true
        if (battery && c.power?.has("conf") == true && (Cooling.chargeLimit(c.power) ?: 100) > 80) out += CoolStep.CHARGE_80
        val ll = Cooling.lowLatency(c.cpu)
        if (ll?.supported == true && ll.on) out += CoolStep.LOWLATENCY_OFF
        return out
    }

    /** The cooling preset: CPU saving, charge limit 80, low latency off. The network mode is not touched. */
    fun coolDown(steps: List<CoolStep>) = run("cool") { gw ->
        val failed = mutableListOf<String>()
        for (step in steps) {
            try {
                when (step) {
                    CoolStep.CPU_SAVING -> gw.set("cpu_set", JSONObject().put("profile", "saving"))
                    CoolStep.CHARGE_80 ->
                        gw.set("power_set", JSONObject().put("op", "set").put("key", "CHARGE_TO").put("value", "80"))
                    CoolStep.LOWLATENCY_OFF -> gw.set("cpu_tune", JSONObject().put("op", "lowlatency").put("state", "off"))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed += describe(e)
            }
        }
        listOf("cpu_get", "power_get").forEach { m -> runCatching { gw.get(m) }.getOrNull()?.let { replace(m, it) } }
        emit(if (failed.isEmpty()) str(R.string.cool_applied) else str(R.string.cool_partly, failed.joinToString("; ")))
    }

    // ------------------------------------------------------------- SIM

    /** Reads the SIM state; a device without a SIM choice (or an image without sim_get) leaves the card out. */
    fun loadSim() {
        val gw = gateway ?: return
        if (controls.value.simTarget != null) return
        viewModelScope.launch {
            val st = quiet { gw.simGet() }
            controls.update { it.copy(sim = st, simRead = true) }
            readSim2Nr(gw)
        }
    }

    /** Asked again each time the SIM is read: the backend can be updated and the SIM switched meanwhile. */
    private suspend fun readSim2Nr(gw: Gateway) {
        val c = controls.value
        if (c.lockTarget != null || c.simTarget != null) return
        val nr = c.sim?.active == 2 && quiet { gw.locksNrOnSim2() } == true
        controls.update { it.copy(sim2Nr = nr) }
    }

    /** sim_set default (1|2, the next boot) or hot (1|0), then the state read back. */
    fun setSim(op: String, value: Int) = run("sim") { gw ->
        var err: Exception? = null
        try {
            gw.simSet(op, value.toString())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            err = e
        }
        val st = quiet { gw.simGet() }
        controls.update { it.copy(sim = st ?: it.sim) }
        // an F50's mu300-sim answers a saved default with plain text, which the backend reports as a failure
        val saved = st != null && when (op) {
            "default" -> st.default == value
            else -> st.hot == (value == 1)
        }
        emit(
            when {
                err != null && !saved -> describe(err)
                op == "hot" && value == 1 && st?.available != true -> str(R.string.sim_hot_reboot)
                op == "default" -> str(R.string.sim_default_saved, value)
                else -> str(R.string.msg_saved)
            },
        )
    }

    /** A live switch to SIM [n], followed until the device says how it ended. */
    fun switchSim(n: Int) = run("sim") { gw ->
        val from = controls.value.sim?.active
        controls.update { it.copy(simTarget = n) }
        val st = try {
            gw.switchSim(n, onReading = { r -> controls.update { it.copy(sim = r) } })
        } finally {
            controls.update { it.copy(simTarget = null) }
        }
        st?.let { s -> controls.update { it.copy(sim = s) } }
        readSim2Nr(gw)
        emit(
            when (st?.result) {
                "switched" -> str(R.string.sim_switched, n)
                "rolled_back", "no_data" -> str(R.string.sim_no_data, n, from ?: (3 - n))
                "no_data_kept" -> str(R.string.sim_no_data_kept, n)
                "failed" -> str(R.string.sim_failed)
                "reboot_required" -> str(R.string.sim_reboot_required)
                "restarting" -> str(R.string.sim_restarting)
                else -> str(R.string.sim_unconfirmed)
            },
        )
        // the data connection was down and the cell may have changed
        clearSurvey()
        refreshStatus(againMs = 10_000)
    }

    /** mu300dash act for the device buttons (modem reset, reboot, power off). */
    fun act(op: String, arg: String?) = run(op) { gw -> reply(gw.act(op, arg)) }

    private fun reply(r: JSONObject) {
        when {
            r.optInt("started") == 1 -> {
                emit(str(R.string.msg_started))
                // runs detached on the device (radio, modem reset): look again once it had time
                refreshStatus(againMs = 8_000)
            }
            r.optInt("pending") == 1 -> {
                emit(str(R.string.msg_applying))
                refreshStatus(againMs = 4_000)
            }
            else -> {
                emit(str(R.string.msg_done))
                refreshStatus()
            }
        }
    }

    fun setValue(method: String, params: JSONObject, reload: String? = null) = run(method + params.toString()) { gw ->
        try {
            gw.set(method, params)
            emit(str(R.string.msg_saved))
        } finally {
            // read back what the device now has, also after a refusal (the page then shows the real value)
            reload?.let { m -> runCatching { gw.get(m) }.getOrNull()?.let { r -> replace(m, r) } }
        }
    }

    fun setWifi(ssid: String, key: String) = run("wifi_cfg") { gw ->
        val sec = controls.value.wifi?.section ?: return@run
        gw.setWifi(sec, ssid, key)
        emit(str(R.string.msg_applying))
        controls.update { it.copy(wifi = it.wifi?.copy(ssid = ssid, key = key.ifEmpty { it.wifi.key })) }
        refreshStatus(againMs = 8_000)
    }

    /** Moves the hotspot to [band] and waits until it is up there; this phone may have to join it again first. */
    fun setWifiBand(band: WifiBand) = run("wifi_cfg") { gw ->
        val w = controls.value.wifi ?: return@run
        val change = WifiChannels.change(band, w.country) ?: return@run
        val wasUp = live.value.status?.wifi?.up == true
        controls.update { it.copy(wifiBandTarget = band) }
        try {
            gw.setWifiRadio(w, change)
            quiet { gw.wifiConfig() }?.let { n -> controls.update { it.copy(wifi = n) } }
            if (!wasUp) {
                refreshStatus()
                emit(str(R.string.msg_saved))
                return@run
            }
            var up = false
            for (i in 0 until WIFI_TRIES) {
                // the old access point still answers for a moment after the commit
                delay(if (i == 0) 6_000 else 3_000)
                val s = quiet { gw.status() } ?: continue
                up = s.wifi.up && WifiBand.of(s.wifi.band) == band
                if (up) break
            }
            refreshStatus()
            quiet { gw.wifiConfig() }?.let { n -> controls.update { it.copy(wifi = n) } }
            emit(if (up) str(R.string.wifi_band_done, band.label) else str(R.string.wifi_band_unconfirmed))
        } finally {
            controls.update { it.copy(wifiBandTarget = null) }
        }
    }

    private fun replace(method: String, r: JSONObject) {
        // one battery temperature for Status and Power, whichever read it last
        if (method == "power_get") live.update { it.copy(batteryTemp = Cooling.batteryTemp(r)) }
        controls.update { replaced(it, method, r) }
    }

    private fun replaced(it: ControlState, method: String, r: JSONObject) =
        when (method) {
            "cpu_get" -> it.copy(cpu = r)
            "power_get" -> it.copy(power = r)
            "ttl_get" -> it.copy(ttl = r)
            "tcp_get" -> it.copy(tcp = r)
            "led_get" -> it.copy(led = r)
            "traffic_get" -> it.copy(traffic = r)
            else -> it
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

    private fun emit(msg: String) {
        _messages.tryEmit(msg)
    }

    private fun isCertChanged(e: Throwable): Boolean {
        var t: Throwable? = e
        while (t != null) {
            if (t.message?.contains(TofuTrustManager.CERT_CHANGED) == true) return true
            t = t.cause
        }
        return false
    }

    fun describe(e: Throwable): String = when {
        // OkHttp wraps it in a ConnectException of its own
        generateSequence(e) { it.cause }.any { it is VpnInTheWayException } -> str(R.string.err_vpn)
        isCertChanged(e) -> str(R.string.err_cert_changed)
        e is ActionException && e.busy -> str(R.string.err_busy, e.message ?: "")
        e is ActionException -> str(R.string.err_refused, e.message ?: "")
        e is AuthException && e.message == UbusClient.WRONG_PASSWORD -> str(R.string.err_wrong_password)
        e is AuthException -> str(R.string.err_access_denied)
        e is NotPanelException || e is NotFoundException -> str(R.string.err_not_panel)
        e is SSLException || e is CertificateException -> str(R.string.err_tls, e.message ?: "")
        e is UnknownHostException || e is ConnectException || e is NoRouteToHostException -> str(R.string.err_unreachable)
        e is SocketTimeoutException -> str(R.string.err_timeout)
        else -> e.message ?: e.javaClass.simpleName
    }

    override fun onCleared() {
        stopLive()
    }

    companion object {
        const val HISTORY = 60
        /** How often a new hotspot band is looked for, 3 s apart: the phone's own reconnect is part of the wait. */
        const val WIFI_TRIES = 12
        /** How often the live loop reads power_get (a sysfs read on the device, no modem). */
        const val POWER_MS = 20_000L
        // the radio's SFUN sequence can take half a minute, and the cell cache follows it
        fun optimisticMs(key: String) = if (key == "radio") 60_000L else 30_000L
    }
}

package kr.school.examsignal.scanner

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.WifiManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kr.school.examsignal.model.DetectedSignal
import kr.school.examsignal.model.SignalSource
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max
import kotlin.math.roundToInt

enum class SortMode(val title: String) {
    ALERT_THEN_TAG("안정 정렬(경고·별명순)"),
    RSSI_DESC("신호 세기순")
}

data class ScannerUiState(
    val isScanning: Boolean = false,
    val signals: List<DetectedSignal> = emptyList(),
    val whitelistedIds: Set<String> = emptySet(),
    val pinnedId: String? = null,
    val rssiThreshold: Int = -65,
    val vibrateOnAlert: Boolean = true,
    val showRawName: Boolean = false,
    val sortMode: SortMode = SortMode.ALERT_THEN_TAG,
    val wifiScanThrottled: Boolean = false,
    val lastWifiUpdateMs: Long = 0L,
    val statusMessage: String = "스캔 대기 중"
)

class SignalScannerManager(private val context: Context) {

    companion object {
        private const val ALERT_RELEASE_MARGIN_DB = 7
        private const val ALERT_RELEASE_HOLD_MS = 3_000L
        private const val BLE_STALE_TIMEOUT_MS = 15_000L
        private const val MAX_HISTORY = 20
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val bluetoothManager =
        context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val wifiManager =
        context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager

    private val nicknameGenerator = DeviceNicknameGenerator()
    private val bleMap = ConcurrentHashMap<String, DetectedSignal>()
    private val wifiMap = ConcurrentHashMap<String, DetectedSignal>()
    private val vibratedIds = ConcurrentHashMap.newKeySet<String>()

    private val _uiState = MutableStateFlow(ScannerUiState())
    val uiState: StateFlow<ScannerUiState> = _uiState.asStateFlow()

    private var bleScanner: BluetoothLeScanner? = null
    private var uiRefreshJob: Job? = null
    private var wifiLoopJob: Job? = null
    private var receiverRegistered = false

    private val bleCallback = object : ScanCallback() {
        @SuppressLint("MissingPermission")
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val address = result.device?.address ?: return
            val id = "BLE:$address"
            val now = System.currentTimeMillis()
            val rawRssi = result.rssi
            val record = result.scanRecord
            val rawName = record?.deviceName?.takeIf { it.isNotBlank() }
                ?: runCatching { result.device?.name }.getOrNull()?.takeIf { it.isNotBlank() }
            val classified = DeviceClassifier.classifyBle(record, rawName)

            bleMap.compute(id) { _, existing ->
                if (existing == null) {
                    val identity = nicknameGenerator.getOrAssign(id, classified.brandKey)
                    DetectedSignal(
                        id = id,
                        tagNumber = identity.tagNumber,
                        brandCode = identity.brandCode,
                        nickname = identity.nickname,
                        badgeColorIndex = identity.colorIndex,
                        maskedAddress = DeviceClassifier.maskAddress(address),
                        source = SignalSource.BLE,
                        label = classified.label,
                        rawName = rawName,
                        detail = classified.detail,
                        rssi = rawRssi,
                        rawRssi = rawRssi,
                        peakRssi = rawRssi,
                        rssiHistory = listOf(rawRssi),
                        sampleCount = 1,
                        firstSeenMs = now,
                        lastSeenMs = now
                    )
                } else {
                    val smoothed = (existing.rssi * 0.70 + rawRssi * 0.30).roundToInt()
                    val bestLabel = if (existing.label == "일반 BLE 기기" || existing.label == "BLE 기기") {
                        classified.label
                    } else {
                        existing.label
                    }
                    val bestDetail = if (existing.detail == "일반 BLE 광고") classified.detail else existing.detail
                    val bestRawName = existing.rawName ?: rawName
                    val updatedHistory = (existing.rssiHistory + smoothed).takeLast(MAX_HISTORY)

                    existing.copy(
                        label = bestLabel,
                        rawName = bestRawName,
                        detail = bestDetail,
                        rssi = smoothed,
                        rawRssi = rawRssi,
                        peakRssi = max(existing.peakRssi, smoothed),
                        rssiHistory = updatedHistory,
                        sampleCount = existing.sampleCount + 1,
                        lastSeenMs = now
                    )
                }
            }
        }

        override fun onScanFailed(errorCode: Int) {
            _uiState.value = _uiState.value.copy(
                statusMessage = "BLE 스캔 오류 (코드: $errorCode) — 블루투스를 확인하세요"
            )
        }
    }

    private val wifiReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            val updated = intent?.getBooleanExtra(WifiManager.EXTRA_RESULTS_UPDATED, false) ?: false
            readWifiResults(throttled = !updated)
        }
    }

    @SuppressLint("MissingPermission")
    fun startScanning() {
        if (_uiState.value.isScanning) return

        val adapter = bluetoothManager?.adapter
        val bleReady = adapter != null && adapter.isEnabled
        if (bleReady) {
            bleScanner = adapter?.bluetoothLeScanner
            val settings = ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                .build()
            runCatching {
                bleScanner?.startScan(null, settings, bleCallback)
            }
        }

        if (!receiverRegistered) {
            ContextCompat.registerReceiver(
                context,
                wifiReceiver,
                IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            receiverRegistered = true
        }

        _uiState.value = _uiState.value.copy(
            isScanning = true,
            statusMessage = if (bleReady) {
                "BLE + Wi-Fi 실시간 스캔 중"
            } else {
                "블루투스가 꺼져 있어 Wi-Fi만 스캔 중"
            }
        )

        uiRefreshJob = scope.launch {
            while (isActive) {
                publishSnapshot()
                delay(500)
            }
        }

        wifiLoopJob = scope.launch {
            while (isActive) {
                triggerWifiScan()
                delay(15_000)
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun stopScanning() {
        if (!_uiState.value.isScanning) return
        runCatching { bleScanner?.stopScan(bleCallback) }
        if (receiverRegistered) {
            runCatching { context.unregisterReceiver(wifiReceiver) }
            receiverRegistered = false
        }
        uiRefreshJob?.cancel()
        wifiLoopJob?.cancel()
        _uiState.value = _uiState.value.copy(
            isScanning = false,
            statusMessage = "스캔 중지됨"
        )
    }

    fun triggerWifiScan() {
        val wm = wifiManager ?: return
        @Suppress("DEPRECATION")
        val started = runCatching { wm.startScan() }.getOrDefault(false)
        if (!started) {
            readWifiResults(throttled = true)
        }
    }

    @SuppressLint("MissingPermission")
    private fun readWifiResults(throttled: Boolean) {
        val wm = wifiManager ?: return
        val results = runCatching { wm.scanResults }.getOrDefault(emptyList())
        val now = System.currentTimeMillis()
        val seenIds = mutableSetOf<String>()

        for (sr in results) {
            val bssid = sr.BSSID ?: continue
            val id = "WIFI:$bssid"
            seenIds.add(id)
            @Suppress("DEPRECATION")
            val rawSsid = sr.SSID?.trim().orEmpty()
            val ssidLabel = if (rawSsid.isEmpty()) "(숨김 Wi-Fi / 핫스팟)" else rawSsid
            val hotspot = DeviceClassifier.isLikelyHotspot(rawSsid)
            val band = if (sr.frequency >= 5000) "5GHz" else "2.4GHz"
            val detail = buildString {
                if (hotspot) append("모바일 핫스팟 의심 · ")
                append("$band (${sr.frequency}MHz)")
            }

            wifiMap.compute(id) { _, existing ->
                val identity = nicknameGenerator.getOrAssign(id, "WIFI")
                val history = ((existing?.rssiHistory ?: emptyList()) + sr.level).takeLast(MAX_HISTORY)
                val peak = max(existing?.peakRssi ?: sr.level, sr.level)
                DetectedSignal(
                    id = id,
                    tagNumber = identity.tagNumber,
                    brandCode = identity.brandCode,
                    nickname = identity.nickname,
                    badgeColorIndex = identity.colorIndex,
                    maskedAddress = DeviceClassifier.maskAddress(bssid),
                    source = SignalSource.WIFI,
                    label = ssidLabel,
                    rawName = rawSsid.ifEmpty { null },
                    detail = detail,
                    rssi = sr.level,
                    rawRssi = sr.level,
                    peakRssi = peak,
                    rssiHistory = history,
                    sampleCount = (existing?.sampleCount ?: 0) + 1,
                    isAlertActive = existing?.isAlertActive ?: false,
                    belowReleaseSinceMs = existing?.belowReleaseSinceMs ?: 0L,
                    isHotspotSuspected = hotspot,
                    firstSeenMs = existing?.firstSeenMs ?: now,
                    lastSeenMs = now
                )
            }
        }
        wifiMap.keys.removeIf { it !in seenIds }

        _uiState.value = _uiState.value.copy(
            wifiScanThrottled = throttled,
            lastWifiUpdateMs = now
        )
    }

    private fun applyHysteresis(
        map: ConcurrentHashMap<String, DetectedSignal>,
        threshold: Int,
        whitelistedIds: Set<String>,
        now: Long
    ) {
        val releaseThreshold = threshold - ALERT_RELEASE_MARGIN_DB
        for (key in map.keys) {
            map.computeIfPresent(key) { _, s ->
                if (s.id in whitelistedIds) {
                    return@computeIfPresent s.copy(isAlertActive = false, belowReleaseSinceMs = 0L)
                }
                if (!s.isAlertActive) {
                    if (s.rssi >= threshold) {
                        s.copy(isAlertActive = true, belowReleaseSinceMs = 0L)
                    } else {
                        s
                    }
                } else {
                    if (s.rssi < releaseThreshold) {
                        val since = if (s.belowReleaseSinceMs == 0L) now else s.belowReleaseSinceMs
                        if (now - since >= ALERT_RELEASE_HOLD_MS) {
                            vibratedIds.remove(s.id)
                            s.copy(isAlertActive = false, belowReleaseSinceMs = 0L)
                        } else {
                            s.copy(belowReleaseSinceMs = since)
                        }
                    } else {
                        s.copy(belowReleaseSinceMs = 0L)
                    }
                }
            }
        }
    }

    private fun publishSnapshot() {
        val now = System.currentTimeMillis()
        val state = _uiState.value

        bleMap.entries.removeIf { (id, s) ->
            val timeout = if (id == state.pinnedId) 30_000L else BLE_STALE_TIMEOUT_MS
            now - s.lastSeenMs > timeout
        }

        applyHysteresis(bleMap, state.rssiThreshold, state.whitelistedIds, now)
        applyHysteresis(wifiMap, state.rssiThreshold, state.whitelistedIds, now)

        val rawMerged = bleMap.values + wifiMap.values
        val sorted = when (state.sortMode) {
            SortMode.ALERT_THEN_TAG -> rawMerged.sortedWith(
                compareByDescending<DetectedSignal> { it.isAlertActive }
                    .thenBy { it.tagNumber }
            )
            SortMode.RSSI_DESC -> rawMerged.sortedByDescending { it.rssi }
        }

        val newlyAlerted = sorted.any { s ->
            s.isAlertActive && vibratedIds.add(s.id)
        }
        if (newlyAlerted && state.vibrateOnAlert) {
            vibrateGently()
        }

        _uiState.value = state.copy(signals = sorted)
    }

    fun registerCurrentAsBaseline() {
        val allIds = _uiState.value.signals.map { it.id }.toSet()
        val updated = _uiState.value.whitelistedIds + allIds
        vibratedIds.removeAll(allIds)
        _uiState.value = _uiState.value.copy(
            whitelistedIds = updated,
            pinnedId = _uiState.value.pinnedId?.takeIf { it !in updated },
            statusMessage = "기준선 등록 완료 (${updated.size}대 무시 중)"
        )
    }

    fun toggleWhitelist(id: String) {
        val current = _uiState.value.whitelistedIds
        val updated = if (id in current) current - id else current + id
        val nextPinned = if (id in updated && _uiState.value.pinnedId == id) null else _uiState.value.pinnedId
        _uiState.value = _uiState.value.copy(
            whitelistedIds = updated,
            pinnedId = nextPinned
        )
    }

    fun clearWhitelist() {
        vibratedIds.clear()
        _uiState.value = _uiState.value.copy(
            whitelistedIds = emptySet(),
            statusMessage = "기준선(무시 목록) 초기화됨"
        )
    }

    fun pinDevice(id: String?) {
        _uiState.value = _uiState.value.copy(pinnedId = id)
    }

    fun updateRssiThreshold(threshold: Int) {
        vibratedIds.clear()
        _uiState.value = _uiState.value.copy(rssiThreshold = threshold)
    }

    fun toggleVibration(enabled: Boolean) {
        _uiState.value = _uiState.value.copy(vibrateOnAlert = enabled)
    }

    fun toggleShowRawName(enabled: Boolean) {
        _uiState.value = _uiState.value.copy(showRawName = enabled)
    }

    fun toggleSortMode() {
        val next = if (_uiState.value.sortMode == SortMode.ALERT_THEN_TAG) {
            SortMode.RSSI_DESC
        } else {
            SortMode.ALERT_THEN_TAG
        }
        _uiState.value = _uiState.value.copy(sortMode = next)
    }

    private fun vibrateGently() {
        val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
            vm?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        } ?: return

        runCatching {
            vibrator.vibrate(VibrationEffect.createOneShot(180, VibrationEffect.DEFAULT_AMPLITUDE))
        }
    }

    fun release() {
        stopScanning()
        bleMap.clear()
        wifiMap.clear()
        vibratedIds.clear()
        nicknameGenerator.reset()
    }
}

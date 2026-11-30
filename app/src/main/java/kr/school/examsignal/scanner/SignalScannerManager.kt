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
import kotlin.math.roundToInt

data class ScannerUiState(
    val isScanning: Boolean = false,
    val signals: List<DetectedSignal> = emptyList(),
    val whitelistedIds: Set<String> = emptySet(),
    val rssiThreshold: Int = -65,
    val vibrateOnAlert: Boolean = true,
    val wifiScanThrottled: Boolean = false,
    val lastWifiUpdateMs: Long = 0L,
    val statusMessage: String = "스캔 대기 중"
)

class SignalScannerManager(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val bluetoothManager =
        context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val wifiManager =
        context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager

    private val bleMap = ConcurrentHashMap<String, DetectedSignal>()
    private val wifiMap = ConcurrentHashMap<String, DetectedSignal>()
    private val alertedIds = ConcurrentHashMap.newKeySet<String>()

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
            val rawName = record?.deviceName ?: runCatching { result.device?.name }.getOrNull()
            val classified = DeviceClassifier.classifyBle(record, rawName)

            bleMap.compute(id) { _, existing ->
                if (existing == null) {
                    DetectedSignal(
                        id = id,
                        maskedAddress = DeviceClassifier.maskAddress(address),
                        source = SignalSource.BLE,
                        label = classified.label,
                        detail = classified.detail,
                        rssi = rawRssi,
                        rawRssi = rawRssi,
                        sampleCount = 1,
                        firstSeenMs = now,
                        lastSeenMs = now
                    )
                } else {
                    // 지수 이동 평균(EMA)으로 RSSI 출렁임 완화
                    val smoothed = (existing.rssi * 0.65 + rawRssi * 0.35).roundToInt()
                    val bestLabel = if (existing.label == "미확인 BLE 기기") classified.label else existing.label
                    val bestDetail = if (existing.detail == "일반 BLE 광고 신호") classified.detail else existing.detail
                    existing.copy(
                        label = bestLabel,
                        detail = bestDetail,
                        rssi = smoothed,
                        rawRssi = rawRssi,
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

        // 0.5초마다 UI 갱신 및 만료 기기 정리
        uiRefreshJob = scope.launch {
            while (isActive) {
                publishSnapshot()
                delay(500)
            }
        }

        // 15초마다 Wi-Fi 스캔 요청 (개발자 옵션에서 스캔 제한 해제 시 즉시 갱신)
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
        wifiMap.clear()

        for (sr in results) {
            val bssid = sr.BSSID ?: continue
            val id = "WIFI:$bssid"
            @Suppress("DEPRECATION")
            val rawSsid = sr.SSID?.trim().orEmpty()
            val ssidLabel = if (rawSsid.isEmpty()) "(숨김 Wi-Fi / 핫스팟)" else rawSsid
            val hotspot = DeviceClassifier.isLikelyHotspot(rawSsid)
            val band = if (sr.frequency >= 5000) "5GHz" else "2.4GHz"
            val detail = buildString {
                if (hotspot) append("모바일 핫스팟 의심 · ")
                append("$band (${sr.frequency}MHz)")
            }
            wifiMap[id] = DetectedSignal(
                id = id,
                maskedAddress = DeviceClassifier.maskAddress(bssid),
                source = SignalSource.WIFI,
                label = ssidLabel,
                detail = detail,
                rssi = sr.level,
                rawRssi = sr.level,
                sampleCount = 1,
                isHotspotSuspected = hotspot,
                firstSeenMs = now,
                lastSeenMs = now
            )
        }

        _uiState.value = _uiState.value.copy(
            wifiScanThrottled = throttled,
            lastWifiUpdateMs = now
        )
    }

    private fun publishSnapshot() {
        val now = System.currentTimeMillis()
        // 12초 이상 신호가 없는 BLE 항목 정리 (랜덤 MAC 노이즈 누적 방지)
        bleMap.entries.removeIf { now - it.value.lastSeenMs > 12_000 }

        val merged = (bleMap.values + wifiMap.values)
            .sortedByDescending { it.rssi }

        val state = _uiState.value
        val newAlertTriggered = merged.any { signal ->
            signal.id !in state.whitelistedIds &&
                signal.rssi >= state.rssiThreshold &&
                alertedIds.add(signal.id)
        }

        if (newAlertTriggered && state.vibrateOnAlert) {
            vibrateGently()
        }

        _uiState.value = state.copy(signals = merged)
    }

    /** 현재 감지된 모든 기기를 '기준선(무시 목록)'으로 등록 */
    fun registerCurrentAsBaseline() {
        val allIds = _uiState.value.signals.map { it.id }.toSet()
        val updated = _uiState.value.whitelistedIds + allIds
        alertedIds.removeAll(allIds)
        _uiState.value = _uiState.value.copy(
            whitelistedIds = updated,
            statusMessage = "기준선 등록 완료 (${updated.size}대 무시 중)"
        )
    }

    fun toggleWhitelist(id: String) {
        val current = _uiState.value.whitelistedIds
        val updated = if (id in current) current - id else current + id
        _uiState.value = _uiState.value.copy(whitelistedIds = updated)
    }

    fun clearWhitelist() {
        alertedIds.clear()
        _uiState.value = _uiState.value.copy(
            whitelistedIds = emptySet(),
            statusMessage = "기준선(무시 목록) 초기화됨"
        )
    }

    fun updateRssiThreshold(threshold: Int) {
        alertedIds.clear()
        _uiState.value = _uiState.value.copy(rssiThreshold = threshold)
    }

    fun toggleVibration(enabled: Boolean) {
        _uiState.value = _uiState.value.copy(vibrateOnAlert = enabled)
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
        alertedIds.clear()
    }
}

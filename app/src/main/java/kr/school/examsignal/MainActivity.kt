package kr.school.examsignal

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kr.school.examsignal.model.DetectedSignal
import kr.school.examsignal.model.SignalSource
import kr.school.examsignal.model.SignalTrend
import kr.school.examsignal.scanner.ScannerUiState
import kr.school.examsignal.scanner.SignalScannerManager
import kr.school.examsignal.ui.theme.ExamSignalTheme
import kotlin.math.roundToInt

private enum class ListFilter(val title: String) {
    ALERTS("경고만"),
    ALL("전체"),
    BLE("BLE"),
    WIFI("Wi-Fi"),
    IGNORED("무시 목록")
}

class MainActivity : ComponentActivity() {

    private lateinit var scannerManager: SignalScannerManager

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        if (grants.values.any { it }) {
            scannerManager.startScanning()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        scannerManager = SignalScannerManager(this)

        setContent {
            ExamSignalTheme {
                val state by scannerManager.uiState.collectAsState()
                ExamSignalScreen(
                    state = state,
                    onToggleScan = {
                        if (state.isScanning) {
                            scannerManager.stopScanning()
                        } else {
                            requestPermissionsAndStart()
                        }
                    },
                    onRegisterBaseline = { scannerManager.registerCurrentAsBaseline() },
                    onClearBaseline = { scannerManager.clearWhitelist() },
                    onThresholdChange = { scannerManager.updateRssiThreshold(it) },
                    onToggleVibration = { scannerManager.toggleVibration(it) },
                    onToggleShowRawName = { scannerManager.toggleShowRawName(it) },
                    onToggleSortMode = { scannerManager.toggleSortMode() },
                    onPinDevice = { scannerManager.pinDevice(it) },
                    onToggleIgnoreItem = { scannerManager.toggleWhitelist(it) },
                    onManualWifiScan = { scannerManager.triggerWifiScan() }
                )
            }
        }
    }

    private fun requiredPermissions(): Array<String> = buildList {
        add(Manifest.permission.ACCESS_FINE_LOCATION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            add(Manifest.permission.BLUETOOTH_SCAN)
            add(Manifest.permission.BLUETOOTH_CONNECT)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            add(Manifest.permission.NEARBY_WIFI_DEVICES)
        }
    }.toTypedArray()

    private fun requestPermissionsAndStart() {
        val missing = requiredPermissions().filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) {
            scannerManager.startScanning()
        } else {
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        scannerManager.release()
    }
}

@Composable
private fun ExamSignalScreen(
    state: ScannerUiState,
    onToggleScan: () -> Unit,
    onRegisterBaseline: () -> Unit,
    onClearBaseline: () -> Unit,
    onThresholdChange: (Int) -> Unit,
    onToggleVibration: (Boolean) -> Unit,
    onToggleShowRawName: (Boolean) -> Unit,
    onToggleSortMode: () -> Unit,
    onPinDevice: (String?) -> Unit,
    onToggleIgnoreItem: (String) -> Unit,
    onManualWifiScan: () -> Unit
) {
    var selectedFilter by remember { mutableStateOf(ListFilter.ALL) }

    val activeAlerts = state.signals.filter { it.isAlertActive }
    val pinnedSignal = state.pinnedId?.let { pid -> state.signals.find { it.id == pid } }

    val filteredList = when (selectedFilter) {
        ListFilter.ALERTS -> activeAlerts
        ListFilter.ALL -> state.signals.filter { it.id !in state.whitelistedIds }
        ListFilter.BLE -> state.signals.filter {
            it.source == SignalSource.BLE && it.id !in state.whitelistedIds
        }
        ListFilter.WIFI -> state.signals.filter {
            it.source == SignalSource.WIFI && it.id !in state.whitelistedIds
        }
        ListFilter.IGNORED -> state.signals.filter { it.id in state.whitelistedIds }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            // 상단 헤더 & 경고 배지
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "시험장 신호 감지기 v2",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = state.statusMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF9FB0C0)
                    )
                }

                val alertColor = if (activeAlerts.isNotEmpty()) Color(0xFFFF5252) else Color(0xFF4CAF50)
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(alertColor.copy(alpha = 0.2f))
                        .border(1.dp, alertColor, RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = "경고 ${activeAlerts.size}대",
                        color = alertColor,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // 제어 버튼 줄
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onToggleScan,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (state.isScanning) Color(0xFFD32F2F) else Color(0xFF0288D1)
                    )
                ) {
                    Text(if (state.isScanning) "스캔 중지" else "스캔 시작", color = Color.White)
                }

                OutlinedButton(
                    onClick = onRegisterBaseline,
                    enabled = state.signals.isNotEmpty()
                ) {
                    Text("기준선 등록")
                }

                if (state.whitelistedIds.isNotEmpty()) {
                    TextButton(onClick = onClearBaseline) {
                        Text("초기화")
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // 1대 집중 추적(핀 고정) 패널 — 카드를 터치하면 상단에 고정 표시
            if (pinnedSignal != null) {
                PinnedTrackerCard(
                    signal = pinnedSignal,
                    threshold = state.rssiThreshold,
                    showRawName = state.showRawName,
                    onUnpin = { onPinDevice(null) },
                    onIgnore = { onToggleIgnoreItem(pinnedSignal.id) }
                )
                Spacer(modifier = Modifier.height(8.dp))
            }

            // 민감도 + 옵션 카드
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "경고 민감도: ${state.rssiThreshold} dBm (해제 ${state.rssiThreshold - 7})",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        TextButton(
                            onClick = onToggleSortMode,
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                        ) {
                            Text(state.sortMode.title, fontSize = 11.sp)
                        }
                    }

                    Slider(
                        value = state.rssiThreshold.toFloat(),
                        onValueChange = { onThresholdChange(it.roundToInt()) },
                        valueRange = -90f..-40f,
                        steps = 9
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("무음 진동", fontSize = 12.sp)
                            Spacer(modifier = Modifier.width(6.dp))
                            Switch(
                                checked = state.vibrateOnAlert,
                                onCheckedChange = onToggleVibration
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("기기명 표시", fontSize = 12.sp)
                            Spacer(modifier = Modifier.width(6.dp))
                            Switch(
                                checked = state.showRawName,
                                onCheckedChange = onToggleShowRawName
                            )
                        }
                    }

                    if (state.wifiScanThrottled) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Wi-Fi 스캔 제한 적용 중 (약 30초 간격 갱신)",
                                fontSize = 11.sp,
                                color = Color(0xFFFFB74D),
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = onManualWifiScan,
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                            ) {
                                Text("재시도", fontSize = 11.sp)
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            // 필터 칩
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                items(ListFilter.entries) { filter ->
                    val count = when (filter) {
                        ListFilter.ALERTS -> activeAlerts.size
                        ListFilter.ALL -> state.signals.count { it.id !in state.whitelistedIds }
                        ListFilter.BLE -> state.signals.count {
                            it.source == SignalSource.BLE && it.id !in state.whitelistedIds
                        }
                        ListFilter.WIFI -> state.signals.count {
                            it.source == SignalSource.WIFI && it.id !in state.whitelistedIds
                        }
                        ListFilter.IGNORED -> state.signals.count { it.id in state.whitelistedIds }
                    }
                    FilterChip(
                        selected = selectedFilter == filter,
                        onClick = { selectedFilter = filter },
                        label = { Text("${filter.title} ($count)") }
                    )
                }
            }

            Spacer(modifier = Modifier.height(4.dp))

            Text(
                text = "카드를 터치하면 상단에 고정해 그 기기 1대만 집중 추적합니다.",
                fontSize = 11.sp,
                color = Color(0xFF7D8E9F),
                modifier = Modifier.padding(bottom = 6.dp)
            )

            // 감지된 기기 목록
            if (filteredList.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (state.isScanning) {
                            "해당 조건에 맞는 신호가 없습니다."
                        } else {
                            "'스캔 시작'을 눌러 교실 신호를 확인하세요."
                        },
                        color = Color(0xFF9FB0C0)
                    )
                }
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(bottom = 16.dp)
                ) {
                    items(filteredList, key = { it.id }) { signal ->
                        val isIgnored = signal.id in state.whitelistedIds
                        val isPinned = signal.id == state.pinnedId
                        SignalCard(
                            signal = signal,
                            isIgnored = isIgnored,
                            isPinned = isPinned,
                            showRawName = state.showRawName,
                            onPin = { onPinDevice(if (isPinned) null else signal.id) },
                            onToggleIgnore = { onToggleIgnoreItem(signal.id) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PinnedTrackerCard(
    signal: DetectedSignal,
    threshold: Int,
    showRawName: Boolean,
    onUnpin: () -> Unit,
    onIgnore: () -> Unit
) {
    val trend = signal.trend()
    val trendColor = when (trend) {
        SignalTrend.APPROACHING -> Color(0xFFFF6B6B)
        SignalTrend.MOVING_AWAY -> Color(0xFF81C784)
        SignalTrend.STEADY -> Color(0xFF9FB0C0)
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = Color(0xFF142636)),
        modifier = Modifier
            .fillMaxWidth()
            .border(2.dp, Color(0xFF4FC3F7), RoundedCornerShape(14.dp)),
        shape = RoundedCornerShape(14.dp)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Text(
                        text = "추적중 ${signal.tagText()}",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF00202E),
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color(0xFF4FC3F7))
                            .padding(horizontal = 7.dp, vertical = 2.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = signal.label,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        maxLines = 1
                    )
                }
                TextButton(
                    onClick = onUnpin,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                ) {
                    Text("추적 해제", fontSize = 12.sp)
                }
            }

            if (showRawName && !signal.rawName.isNullOrBlank()) {
                Text(
                    text = "기기명: ${signal.rawName}",
                    fontSize = 12.sp,
                    color = Color(0xFFFFE082)
                )
            }

            Spacer(modifier = Modifier.height(6.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom
            ) {
                Column {
                    Text(
                        text = "${signal.rssi} dBm",
                        fontSize = 26.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = if (signal.isAlertActive) Color(0xFFFF6B6B) else Color(0xFF4FC3F7)
                    )
                    Text(
                        text = "${signal.proximityText()} · 최고 ${signal.peakRssi} dBm",
                        fontSize = 12.sp,
                        color = Color(0xFFB0C4D4)
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = trend.label,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = trendColor
                    )
                    TextButton(
                        onClick = onIgnore,
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                    ) {
                        Text("이 기기 무시", fontSize = 11.sp, color = Color(0xFF9FB0C0))
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            // 최근 20회 RSSI 실시간 막대 그래프
            RssiHistoryChart(
                history = signal.rssiHistory,
                threshold = threshold,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            )
        }
    }
}

@Composable
private fun RssiHistoryChart(
    history: List<Int>,
    threshold: Int,
    modifier: Modifier = Modifier
) {
    Canvas(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(Color(0xFF0D1821))
            .padding(4.dp)
    ) {
        val maxSlots = 20
        val barWidth = size.width / maxSlots
        val minDb = -95f
        val maxDb = -35f

        // 경고 기준선
        val thrRatio = ((threshold.coerceIn(-95, -35) - minDb) / (maxDb - minDb))
        val thrY = size.height * (1f - thrRatio)
        drawLine(
            color = Color(0x99FF5252),
            start = Offset(0f, thrY),
            end = Offset(size.width, thrY),
            strokeWidth = 2f
        )

        val padded = history.takeLast(maxSlots)
        val offsetSlots = maxSlots - padded.size
        padded.forEachIndexed { idx, db ->
            val ratio = ((db.coerceIn(-95, -35) - minDb) / (maxDb - minDb)).coerceIn(0.05f, 1f)
            val barHeight = size.height * ratio
            val x = (offsetSlots + idx) * barWidth + 2f
            val color = if (db >= threshold) Color(0xFFFF5252) else Color(0xFF4FC3F7)
            drawRect(
                color = color,
                topLeft = Offset(x, size.height - barHeight),
                size = Size((barWidth - 4f).coerceAtLeast(2f), barHeight)
            )
        }
    }
}

@Composable
private fun SignalCard(
    signal: DetectedSignal,
    isIgnored: Boolean,
    isPinned: Boolean,
    showRawName: Boolean,
    onPin: () -> Unit,
    onToggleIgnore: () -> Unit
) {
    val borderColor = when {
        isPinned -> Color(0xFF4FC3F7)
        signal.isAlertActive -> Color(0xFFFF5252)
        signal.isHotspotSuspected && !isIgnored -> Color(0xFFFFB74D)
        else -> Color(0xFF2B3540)
    }

    Card(
        colors = CardDefaults.cardColors(
            containerColor = when {
                isPinned -> Color(0xFF162735)
                signal.isAlertActive -> Color(0xFF2A161A)
                else -> MaterialTheme.colorScheme.surface
            }
        ),
        modifier = Modifier
            .fillMaxWidth()
            .border(if (isPinned) 2.dp else 1.dp, borderColor, RoundedCornerShape(12.dp))
            .clickable { onPin() },
        shape = RoundedCornerShape(12.dp)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = signal.tagText(),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFFE6EDF3),
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color(0xFF2B3540))
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    val badgeColor = if (signal.source == SignalSource.BLE) {
                        Color(0xFF29B6F6)
                    } else {
                        Color(0xFF66BB6A)
                    }
                    Text(
                        text = signal.source.name,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = badgeColor,
                        modifier = Modifier
                            .clip(RoundedCornerShape(5.dp))
                            .background(badgeColor.copy(alpha = 0.16f))
                            .padding(horizontal = 5.dp, vertical = 2.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = signal.label,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        maxLines = 1
                    )
                }

                Text(
                    text = "${signal.rssi} dBm",
                    fontWeight = FontWeight.Bold,
                    color = if (signal.isAlertActive) Color(0xFFFF6B6B) else Color(0xFFE6EDF3)
                )
            }

            if (showRawName && !signal.rawName.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "기기명: ${signal.rawName}",
                    fontSize = 12.sp,
                    color = Color(0xFFFFE082)
                )
            }

            Spacer(modifier = Modifier.height(4.dp))

            Text(
                text = "${signal.detail} · ${signal.proximityText()} · ${signal.maskedAddress}",
                fontSize = 11.sp,
                color = Color(0xFF9FB0C0)
            )

            Spacer(modifier = Modifier.height(6.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                LinearProgressIndicator(
                    progress = { signal.strengthRatio() },
                    modifier = Modifier
                        .weight(1f)
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp)),
                    color = if (signal.isAlertActive) Color(0xFFFF5252) else Color(0xFF4FC3F7),
                    trackColor = Color(0xFF2B3540)
                )
                Spacer(modifier = Modifier.width(10.dp))
                TextButton(
                    onClick = onToggleIgnore,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                ) {
                    Text(if (isIgnored) "복원" else "무시", fontSize = 12.sp)
                }
            }
        }
    }
}

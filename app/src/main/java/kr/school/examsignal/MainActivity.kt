package kr.school.examsignal

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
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

private val badgePalette = listOf(
    Color(0xFF4FC3F7),
    Color(0xFFFFB74D),
    Color(0xFF81C784),
    Color(0xFFCE93D8),
    Color(0xFFFF8A65),
    Color(0xFF4DB6AC),
    Color(0xFFF06292),
    Color(0xFFFFD54F)
)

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
                    onToggleSortMode = { scannerManager.toggleSortMode() },
                    onPinDevice = { scannerManager.pinDevice(it) },
                    onToggleIgnoreItem = { scannerManager.toggleWhitelist(it) },
                    onManualWifiScan = { scannerManager.triggerWifiScan() },
                    onOpenAppSettings = { openAppSettings() },
                    onOpenDeveloperOptions = { openDeveloperOptions() }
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

    private fun openAppSettings() {
        runCatching {
            val intent = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", packageName, null)
            )
            startActivity(intent)
        }
    }

    private fun openDeveloperOptions() {
        runCatching {
            startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
        }.onFailure {
            runCatching { startActivity(Intent(Settings.ACTION_SETTINGS)) }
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
    onToggleSortMode: () -> Unit,
    onPinDevice: (String?) -> Unit,
    onToggleIgnoreItem: (String) -> Unit,
    onManualWifiScan: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onOpenDeveloperOptions: () -> Unit
) {
    var selectedFilter by remember { mutableStateOf(ListFilter.ALL) }
    var showGuideDialog by remember { mutableStateOf(false) }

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

    if (showGuideDialog) {
        SetupGuideDialog(
            onDismiss = { showGuideDialog = false },
            onOpenAppSettings = onOpenAppSettings,
            onOpenDeveloperOptions = onOpenDeveloperOptions
        )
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
            // 상단 헤더 + 안내 버튼 + 경고 배지
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "시험장 신호 감지기 v2.2",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "by 푸푸 · ${state.statusMessage}",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF9FB0C0),
                        maxLines = 1
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OutlinedButton(
                        onClick = { showGuideDialog = true },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier.height(34.dp)
                    ) {
                        Text("안내", fontSize = 12.sp)
                    }

                    val alertColor = if (activeAlerts.isNotEmpty()) Color(0xFFFF5252) else Color(0xFF4CAF50)
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(alertColor.copy(alpha = 0.2f))
                            .border(1.dp, alertColor, RoundedCornerShape(10.dp))
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = "경고 ${activeAlerts.size}",
                            color = alertColor,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp
                        )
                    }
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

            if (pinnedSignal != null) {
                PinnedTrackerCard(
                    signal = pinnedSignal,
                    threshold = state.rssiThreshold,
                    onUnpin = { onPinDevice(null) },
                    onIgnore = { onToggleIgnoreItem(pinnedSignal.id) }
                )
                Spacer(modifier = Modifier.height(8.dp))
            }

            // 민감도 + 무음 진동 + 정렬 카드
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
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
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("무음 진동", fontSize = 12.sp)
                            Spacer(modifier = Modifier.width(6.dp))
                            Switch(
                                checked = state.vibrateOnAlert,
                                onCheckedChange = onToggleVibration
                            )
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
                        Text("넓게(-90) · 교실(-65) · 바로앞(-40)", fontSize = 11.sp, color = Color(0xFF9FB0C0))
                        TextButton(
                            onClick = onToggleSortMode,
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                        ) {
                            Text("정렬: ${state.sortMode.title}", fontSize = 11.sp)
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

            Spacer(modifier = Modifier.height(6.dp))

            // 시작 화면 빠른 안내 카드 또는 감지된 기기 목록
            if (!state.isScanning && filteredList.isEmpty()) {
                QuickStartCard(
                    onOpenFullGuide = { showGuideDialog = true },
                    onOpenAppSettings = onOpenAppSettings
                )
            } else if (filteredList.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "해당 조건에 맞는 신호가 없습니다.",
                        color = Color(0xFF9FB0C0)
                    )
                }
            } else {
                Text(
                    text = "카드를 터치하면 상단에 고정해 그 기기 1대만 집중 추적합니다.",
                    fontSize = 11.sp,
                    color = Color(0xFF7D8E9F),
                    modifier = Modifier.padding(bottom = 6.dp)
                )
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
private fun QuickStartCard(
    onOpenFullGuide: () -> Unit,
    onOpenAppSettings: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp)
            .border(1.dp, Color(0xFF2B3540), RoundedCornerShape(14.dp)),
        shape = RoundedCornerShape(14.dp)
    ) {
        Column(
            modifier = Modifier
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "시험장 빠른 시작 안내",
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = Color(0xFF4FC3F7)
            )
            Text(
                text = "1. 기기의 블루투스와 위치(GPS)를 켜고, 권한 요청을 모두 허용해 주세요.",
                fontSize = 13.sp,
                color = Color(0xFFE6EDF3)
            )
            Text(
                text = "2. 시험 시작 전 [스캔 시작]을 누르고 10초 뒤 [기준선 등록]을 눌러 교실 공유기·감독관 기기를 무시 처리하세요.",
                fontSize = 13.sp,
                color = Color(0xFFE6EDF3)
            )
            Text(
                text = "3. 시험 중 경고가 뜨면 해당 기기 카드를 터치해 상단에 고정하고, 통로를 걸으며 신호 그래프가 올라가는 자리를 확인하세요.",
                fontSize = 13.sp,
                color = Color(0xFFE6EDF3)
            )
            Text(
                text = "※ 완전 오프라인·무저장 앱이며, 비행기 모드·전원 OFF·LTE 전용 기기는 탐지할 수 없어 사전 수거의 보조 용도로 사용하세요.",
                fontSize = 11.sp,
                color = Color(0xFF9FB0C0)
            )
            Text(
                text = "만든 사람: 푸푸",
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color(0xFF81C784)
            )

            Spacer(modifier = Modifier.height(4.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onOpenFullGuide,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("설치·설정 전체 안내", fontSize = 12.sp)
                }
                TextButton(
                    onClick = onOpenAppSettings
                ) {
                    Text("앱 권한 설정", fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun SetupGuideDialog(
    onDismiss: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onOpenDeveloperOptions: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF1A2027),
        titleContentColor = Color(0xFFE6EDF3),
        textContentColor = Color(0xFFD0DCE6),
        title = {
            Text(
                text = "안드로이드 설치 및 설정 안내",
                fontWeight = FontWeight.Bold,
                fontSize = 18.sp
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                GuideSection(
                    title = "1. 다른 기기에 APK 설치하기",
                    body = "• app-debug.apk 파일을 안드로이드 폰·태블릿으로 옮겨 터치합니다.\n" +
                        "• '출처를 알 수 없는 앱' 또는 'Play 프로텍트' 안내가 뜨면 [이 출처 허용] 또는 [무시하고 설치]를 선택하세요."
                )
                GuideSection(
                    title = "2. 필수 기기 설정 (처음 1회)",
                    body = "• 상단 빠른 설정창에서 [블루투스]와 [위치(GPS)]를 모두 켜주세요. (Android 정책상 Wi-Fi 스캔에 위치 서비스가 필수입니다.)\n" +
                        "• [스캔 시작] 시 뜨는 '근처 기기' 및 '위치' 권한을 허용해 주세요.\n" +
                        "• 장시간 시험 시 끊김을 줄이려면 앱 정보 → 배터리 → [제한 없음]을 권장합니다."
                )
                GuideSection(
                    title = "3. Wi-Fi 스캔 제한 해제 (선택, Android 10+)",
                    body = "• 설정 → 휴대전화(태블릿) 정보 → 소프트웨어 정보 → [빌드번호]를 7번 연속 터치해 개발자 옵션을 켭니다.\n" +
                        "• 설정 맨 아래 [개발자 옵션] → 네트워킹 → [Wi-Fi 스캔 제한]을 꺼짐(OFF)으로 바꾸면 핫스팟 목록이 더 빠르게 갱신됩니다.\n" +
                        "• 일상 휴대폰이라면 기본값(ON)으로 두셔도 BLE 감지는 정상 작동합니다."
                )
                GuideSection(
                    title = "4. 시험장 활용 팁",
                    body = "• 기기가 많을 때는 [경고만] 필터와 [안정 정렬]을 추천합니다.\n" +
                        "• 각 기기는 '애플 A1 · 도라에몽', '삼성 S1 · 호랑이'처럼 고유 별명으로 표시되며, 카드를 터치하면 1대 집중 추적 그래프가 열립니다.\n" +
                        "• 옆 반 신호가 잡히면 경고 민감도 슬라이더를 -60 dBm 쪽으로 높여 보세요."
                )
                GuideSection(
                    title = "5. 개인정보 및 탐지 한계",
                    body = "• 인터넷 권한이 없는 완전 오프라인 앱으로, 어떤 정보도 저장하거나 외부로 전송하지 않습니다.\n" +
                        "• 전원 OFF, 비행기 모드, 블루투스·Wi-Fi를 모두 끈 LTE·5G 전용 기기는 탐지되지 않으므로 사전 수거 및 육안 감독과 함께 사용하세요."
                )

                Text(
                    text = "만든 사람: 푸푸 · 시험장 신호 감지기 v2.2",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color(0xFF81C784)
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onOpenAppSettings,
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp)
                    ) {
                        Text("앱 권한 열기", fontSize = 12.sp)
                    }
                    OutlinedButton(
                        onClick = onOpenDeveloperOptions,
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp)
                    ) {
                        Text("개발자 옵션", fontSize = 12.sp)
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) {
                Text("닫기")
            }
        }
    )
}

@Composable
private fun GuideSection(title: String, body: String) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = title,
            fontWeight = FontWeight.Bold,
            fontSize = 14.sp,
            color = Color(0xFF4FC3F7)
        )
        Text(
            text = body,
            fontSize = 12.sp,
            lineHeight = 18.sp,
            color = Color(0xFFD0DCE6)
        )
    }
}

@Composable
private fun PinnedTrackerCard(
    signal: DetectedSignal,
    threshold: Int,
    onUnpin: () -> Unit,
    onIgnore: () -> Unit
) {
    val trend = signal.trend()
    val trendColor = when (trend) {
        SignalTrend.APPROACHING -> Color(0xFFFF6B6B)
        SignalTrend.MOVING_AWAY -> Color(0xFF81C784)
        SignalTrend.STEADY -> Color(0xFF9FB0C0)
    }
    val accent = badgePalette[signal.badgeColorIndex % badgePalette.size]

    Card(
        colors = CardDefaults.cardColors(containerColor = Color(0xFF142636)),
        modifier = Modifier
            .fillMaxWidth()
            .border(2.dp, accent, RoundedCornerShape(14.dp)),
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
                        text = "추적중",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF00202E),
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(accent)
                            .padding(horizontal = 7.dp, vertical = 2.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = signal.displayAlias(),
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 16.sp,
                        color = accent,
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

            Text(
                text = "${signal.label} · ${signal.detail}",
                fontSize = 12.sp,
                color = Color(0xFFD0DCE6)
            )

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
                        color = if (signal.isAlertActive) Color(0xFFFF6B6B) else accent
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
    onPin: () -> Unit,
    onToggleIgnore: () -> Unit
) {
    val accent = badgePalette[signal.badgeColorIndex % badgePalette.size]
    val borderColor = when {
        isPinned -> accent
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
                        text = signal.displayAlias(),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = Color(0xFF0E151B),
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(accent)
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                        maxLines = 1
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = signal.label,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                        color = Color(0xFFE6EDF3),
                        maxLines = 1
                    )
                }

                Spacer(modifier = Modifier.width(6.dp))

                Text(
                    text = "${signal.rssi} dBm",
                    fontWeight = FontWeight.Bold,
                    color = if (signal.isAlertActive) Color(0xFFFF6B6B) else Color(0xFFE6EDF3)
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
                    color = if (signal.isAlertActive) Color(0xFFFF5252) else accent,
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

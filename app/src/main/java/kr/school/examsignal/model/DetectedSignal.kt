package kr.school.examsignal.model

enum class SignalSource {
    BLE,
    WIFI
}

enum class SignalTrend(val label: String) {
    APPROACHING("▲ 가까워짐"),
    MOVING_AWAY("▼ 멀어짐"),
    STEADY("● 유지")
}

data class DetectedSignal(
    val id: String,
    val tagNumber: Int,                 // 화면 구분용 고유 번호 (#01, #02 ...)
    val maskedAddress: String,
    val source: SignalSource,
    val label: String,                  // 세부 추정 기기 유형 또는 Wi-Fi SSID
    val rawName: String? = null,        // 선택적 원본 BLE 기기명 (토글 ON 시 표시)
    val detail: String,                 // 제조사 / 패킷 유형 / 대역 정보
    val rssi: Int,                      // 지수 이동 평균 RSSI (dBm)
    val rawRssi: Int,                   // 최근 원본 RSSI
    val peakRssi: Int,                  // 감지 중 최고 RSSI
    val rssiHistory: List<Int> = emptyList(), // 최근 20회 RSSI 추이 (그래프용)
    val sampleCount: Int,
    val isAlertActive: Boolean = false, // 히스테리시스 적용된 안정적 경고 상태
    val belowReleaseSinceMs: Long = 0L, // 경고 해제 기준 미만 진입 시각
    val isHotspotSuspected: Boolean = false,
    val firstSeenMs: Long,
    val lastSeenMs: Long
) {
    fun tagText(): String = "#%02d".format(tagNumber)

    fun strengthRatio(): Float {
        val clamped = rssi.coerceIn(-95, -35)
        return (clamped + 95) / 60f
    }

    fun proximityText(): String = when {
        rssi >= -55 -> "매우 가까움 (1~2m)"
        rssi >= -68 -> "교실 근거리 (2~5m)"
        rssi >= -80 -> "교실 원거리 (5~10m)"
        else -> "멀음 / 옆 반 추정"
    }

    fun trend(): SignalTrend {
        if (rssiHistory.size < 4) return SignalTrend.STEADY
        val recentAvg = rssiHistory.takeLast(2).average()
        val prevAvg = rssiHistory.dropLast(2).takeLast(3).average()
        val diff = recentAvg - prevAvg
        return when {
            diff >= 2.5 -> SignalTrend.APPROACHING
            diff <= -2.5 -> SignalTrend.MOVING_AWAY
            else -> SignalTrend.STEADY
        }
    }
}

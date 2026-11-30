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
    val tagNumber: Int,                 // 전체 순번 (#01, #02 ...)
    val brandCode: String,              // 제조사별 코드 (예: "애플 A1", "삼성 S2", "와이파이 W1")
    val nickname: String,               // 기억하기 쉬운 한글 별명 (예: "도라에몽", "짱구", "호랑이")
    val badgeColorIndex: Int,           // 기기별 구분 색상 인덱스
    val maskedAddress: String,
    val source: SignalSource,
    val label: String,                  // 세부 추정 기기 유형 또는 Wi-Fi SSID
    val rawName: String? = null,        // 선택적 원본 BLE 기기명 (토글 ON 시 표시)
    val detail: String,                 // 제조사 / 패킷 유형 / 대역 정보
    val rssi: Int,                      // 지수 이동 평균 RSSI (dBm)
    val rawRssi: Int,
    val peakRssi: Int,
    val rssiHistory: List<Int> = emptyList(),
    val sampleCount: Int,
    val isAlertActive: Boolean = false,
    val belowReleaseSinceMs: Long = 0L,
    val isHotspotSuspected: Boolean = false,
    val firstSeenMs: Long,
    val lastSeenMs: Long
) {
    /** 화면에 크게 보여줄 기기 식별 이름 (예: "애플 A1 · 도라에몽") */
    fun displayAlias(): String = "$brandCode · $nickname"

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

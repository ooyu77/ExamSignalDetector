package kr.school.examsignal.model

enum class SignalSource {
    BLE,
    WIFI
}

data class DetectedSignal(
    val id: String,                // 내부 식별 키 (예: "BLE:AA:BB:CC:DD:EE:FF" 또는 "WIFI:...")
    val maskedAddress: String,     // 개인정보 보호용 뒷자리 표시 (예: "**:**:EE:FF")
    val source: SignalSource,
    val label: String,             // 추정 기기 유형 또는 Wi-Fi SSID
    val detail: String,            // 제조사 / 핫스팟 의심 여부 / 채널 정보
    val rssi: Int,                 // 이동 평균 적용된 RSSI (dBm)
    val rawRssi: Int,              // 최근 수신 원본 RSSI
    val sampleCount: Int,
    val isHotspotSuspected: Boolean = false,
    val firstSeenMs: Long,
    val lastSeenMs: Long
) {
    /** 신호 세기를 0.0f ~ 1.0f 막대 비율로 변환 (-95 dBm ~ -35 dBm 기준) */
    fun strengthRatio(): Float {
        val clamped = rssi.coerceIn(-95, -35)
        return (clamped + 95) / 60f
    }

    /** 대략적 근접도 텍스트 (실내 벽·사람에 따라 오차 있음) */
    fun proximityText(): String = when {
        rssi >= -55 -> "매우 가까움 (1~2m)"
        rssi >= -68 -> "교실 근거리 (2~5m)"
        rssi >= -80 -> "교실 원거리 (5~10m)"
        else -> "멀음 / 옆 반 추정"
    }
}

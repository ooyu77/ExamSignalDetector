package kr.school.examsignal.scanner

import android.bluetooth.le.ScanRecord
import android.util.SparseArray

/**
 * Apple Continuity(0x004C), Samsung(0x0075), Google Fast Pair(0xFE2C) 등의
 * 세부 광고 패킷을 해석해 기기 종류를 구체적으로 구분합니다.
 */
object DeviceClassifier {

    private val companyMap = mapOf(
        0x004C to "Apple",
        0x0075 to "Samsung",
        0x00E0 to "Google",
        0x0006 to "Microsoft",
        0x012D to "Sony",
        0x038F to "Xiaomi",
        0x027D to "Huawei",
        0x0087 to "Garmin",
        0x0157 to "Amazfit/Zepp",
        0x0059 to "Nordic BLE",
        0x000F to "Broadcom",
        0x000A to "Qualcomm",
        0x0310 to "LG"
    )

    private val serviceHints = mapOf(
        0xFD5A to "Samsung Find/기기",
        0xFE2C to "Google Fast Pair(이어폰·기기)",
        0xFE9F to "Google 기기",
        0x180D to "심박/웨어러블",
        0x1812 to "무선 키보드·마우스(HID)",
        0xFEAA to "BLE 비콘",
        0xFD6F to "스마트폰/웨어러블",
        0x180F to "배터리 지원 기기"
    )

    private val hotspotKeywords = listOf(
        "iphone", "galaxy", "androidap", "hotspot", "pixel", "ipad", "테더링", "핫스팟"
    )

    data class BleClassification(
        val label: String,
        val detail: String
    )

    fun classifyBle(record: ScanRecord?, rawName: String?): BleClassification {
        val mfg: SparseArray<ByteArray>? = record?.manufacturerSpecificData
        var companyName: String? = null
        var companyId: Int? = null
        var mfgBytes: ByteArray? = null
        if (mfg != null && mfg.size() > 0) {
            companyId = mfg.keyAt(0)
            companyName = companyMap[companyId]
            mfgBytes = mfg.valueAt(0)
        }

        val svcHints = mutableListOf<String>()
        record?.serviceUuids?.forEach { parcelUuid ->
            extract16BitUuid(parcelUuid.uuid.toString())?.let { short16 ->
                serviceHints[short16]?.let { svcHints.add(it) }
            }
        }
        record?.serviceData?.keys?.forEach { parcelUuid ->
            extract16BitUuid(parcelUuid.uuid.toString())?.let { short16 ->
                serviceHints[short16]?.let { svcHints.add(it) }
            }
        }

        val typeFromName = inferSafeCategoryFromName(rawName)
        val appleSubtype = if (companyId == 0x004C) parseAppleContinuity(mfgBytes) else null
        val samsungSubtype = if (companyId == 0x0075) parseSamsungPayload(mfgBytes, svcHints) else null

        val label = when {
            typeFromName != null && companyName != null -> "$companyName $typeFromName"
            typeFromName != null -> typeFromName
            appleSubtype != null -> appleSubtype.first
            samsungSubtype != null -> samsungSubtype.first
            companyName != null -> "$companyName BLE 기기"
            svcHints.isNotEmpty() -> svcHints.first()
            else -> "미확인 BLE 기기"
        }

        val details = buildList {
            if (appleSubtype != null) add(appleSubtype.second)
            if (samsungSubtype != null) add(samsungSubtype.second)
            if (companyId != null) {
                val hex = "0x%04X".format(companyId)
                add(if (companyName != null) "$companyName($hex)" else "ID:$hex")
            }
            if (svcHints.isNotEmpty()) {
                add(svcHints.distinct().joinToString(", "))
            }
            if (isEmpty()) {
                add("일반 BLE 광고")
            }
        }.distinct().joinToString(" · ")

        return BleClassification(label = label, detail = details)
    }

    /** Apple Continuity 제조사 데이터 첫 바이트(type)로 세부 기기 추정 */
    private fun parseAppleContinuity(bytes: ByteArray?): Pair<String, String>? {
        if (bytes == null || bytes.isEmpty()) return null
        val type = bytes[0].toInt() and 0xFF
        return when (type) {
            0x07 -> "Apple 에어팟/비츠 (오디오)" to "근접 오디오 신호"
            0x10 -> "Apple 아이폰·아이패드·워치" to "Nearby Info"
            0x0F -> "Apple 아이폰·아이패드" to "Nearby Action"
            0x12 -> "Apple 나의 찾기 (에어태그·대기 폰)" to "Find My 비콘"
            0x0C -> "Apple 아이폰·아이패드·맥" to "Handoff"
            0x09, 0x0A -> "Apple 기기 (AirPlay)" to "AirPlay"
            0x05 -> "Apple 기기 (AirDrop)" to "AirDrop"
            0x02 -> "Apple iBeacon" to "iBeacon"
            else -> "Apple BLE 기기" to "신호 타입 0x%02X".format(type)
        }
    }

    /** Samsung 제조사 데이터 및 서비스 UUID로 세부 추정 */
    private fun parseSamsungPayload(bytes: ByteArray?, svcHints: List<String>): Pair<String, String>? {
        if (svcHints.any { "Samsung Find" in it }) {
            return "Samsung 갤럭시/스마트태그" to "SmartThings Find"
        }
        if (bytes == null || bytes.isEmpty()) return null
        val head = bytes[0].toInt() and 0xFF
        return when (head) {
            0x42 -> "Samsung 갤럭시 (폰·버즈·워치)" to "Continuity"
            0x01 -> "Samsung 갤럭시/가전 BLE" to "Samsung 광고"
            else -> "Samsung BLE 기기" to "신호 타입 0x%02X".format(head)
        }
    }

    private fun inferSafeCategoryFromName(rawName: String?): String? {
        if (rawName.isNullOrBlank()) return null
        val lower = rawName.lowercase()
        return when {
            "airpods" in lower || "buds" in lower || "earbud" in lower || "pods" in lower || "beats" in lower -> "무선 이어폰"
            "watch" in lower || "band" in lower || "fit" in lower || "ring" in lower -> "스마트워치/웨어러블"
            "iphone" in lower || "galaxy s" in lower || "galaxy a" in lower || "galaxy z" in lower -> "스마트폰"
            "ipad" in lower || "galaxy tab" in lower || "tablet" in lower -> "태블릿"
            "pencil" in lower || "pen" in lower -> "스마트 펜"
            "macbook" in lower || "laptop" in lower -> "노트북"
            else -> null
        }
    }

    fun isLikelyHotspot(ssid: String?): Boolean {
        if (ssid.isNullOrBlank()) return false
        val lower = ssid.lowercase()
        return hotspotKeywords.any { it in lower }
    }

    fun maskAddress(address: String?): String {
        if (address.isNullOrBlank()) return "**:**:**:**"
        val parts = address.split(":")
        return if (parts.size == 6) {
            "**:**:${parts[4]}:${parts[5]}"
        } else {
            address.takeLast(5)
        }
    }

    private fun extract16BitUuid(uuidStr: String): Int? {
        val lower = uuidStr.lowercase()
        if (!lower.endsWith("-0000-1000-8000-00805f9b34fb")) return null
        val head = lower.substring(0, 8)
        if (!head.startsWith("0000")) return null
        return head.substring(4, 8).toIntOrNull(16)
    }
}

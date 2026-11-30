package kr.school.examsignal.scanner

import android.bluetooth.le.ScanRecord
import android.util.SparseArray

/**
 * BLE 광고 패킷의 제조사 ID(Company ID), 16비트 서비스 UUID, 기기 이름 키워드로
 * 기기 유형을 추정합니다. 사람 이름이 노출되지 않도록 일반화된 유형 라벨만 반환합니다.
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
        0x000A to "Qualcomm"
    )

    private val serviceHints = mapOf(
        0xFD5A to "Samsung 기기/태그",
        0xFE2C to "Google Fast Pair 기기",
        0xFE9F to "Google 기기",
        0x180D to "심박/웨어러블",
        0x1812 to "무선 키보드·마우스(HID)",
        0xFEAA to "BLE 비콘",
        0xFD6F to "스마트폰/웨어러블"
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
        if (mfg != null && mfg.size() > 0) {
            companyId = mfg.keyAt(0)
            companyName = companyMap[companyId]
        }

        val svcHints = mutableListOf<String>()
        record?.serviceUuids?.forEach { parcelUuid ->
            val short16 = extract16BitUuid(parcelUuid.uuid.toString())
            if (short16 != null) {
                serviceHints[short16]?.let { svcHints.add(it) }
            }
        }
        record?.serviceData?.keys?.forEach { parcelUuid ->
            val short16 = extract16BitUuid(parcelUuid.uuid.toString())
            if (short16 != null) {
                serviceHints[short16]?.let { svcHints.add(it) }
            }
        }

        val typeFromName = inferSafeCategoryFromName(rawName)

        val label = when {
            typeFromName != null && companyName != null -> "$companyName $typeFromName"
            typeFromName != null -> typeFromName
            companyName == "Apple" -> "Apple 기기 (폰·워치·에어팟 추정)"
            companyName == "Samsung" -> "Samsung 기기 (폰·워치·버즈 추정)"
            companyName != null -> "$companyName BLE 기기"
            svcHints.isNotEmpty() -> svcHints.first()
            else -> "미확인 BLE 기기"
        }

        val details = buildList {
            if (companyId != null) {
                val hex = "0x%04X".format(companyId)
                add(if (companyName != null) "제조사: $companyName ($hex)" else "제조사 ID: $hex")
            }
            if (svcHints.isNotEmpty()) {
                add(svcHints.distinct().joinToString(", "))
            }
            if (isEmpty()) {
                add("일반 BLE 광고 신호")
            }
        }.joinToString(" · ")

        return BleClassification(label = label, detail = details)
    }

    /** 개인 이름이 들어갈 수 있는 기기명에서 제품군 키워드만 안전하게 추출 */
    private fun inferSafeCategoryFromName(rawName: String?): String? {
        if (rawName.isNullOrBlank()) return null
        val lower = rawName.lowercase()
        return when {
            "airpods" in lower || "buds" in lower || "earbud" in lower || "pods" in lower -> "무선 이어폰"
            "watch" in lower || "band" in lower || "fit" in lower -> "스마트워치/밴드"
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

package kr.school.examsignal.scanner

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * 각 기기 ID(MAC)에 제조사별 고유 번호(애플 A1, 삼성 S1 등)와
 * 기억하기 쉬운 한글 별명(도라에몽, 짱구, 호랑이 등)을 부여합니다.
 * 같은 세션 안에서는 신호가 끊겼다 다시 잡혀도 동일한 별명을 유지합니다.
 */
class DeviceNicknameGenerator {

    data class Identity(
        val tagNumber: Int,
        val brandCode: String,
        val nickname: String,
        val colorIndex: Int
    )

    private val globalCounter = AtomicInteger(1)
    private val brandCounters = ConcurrentHashMap<String, AtomicInteger>()
    private val nicknameCursor = AtomicInteger(0)
    private val assigned = ConcurrentHashMap<String, Identity>()

    private val nicknames = listOf(
        "도라에몽", "짱구", "피카츄", "뽀로로", "코난", "라이언", "춘식이", "어피치",
        "토토로", "스누피", "미니언", "키티", "호랑이", "판다", "여우", "펭귄",
        "돌고래", "부엉이", "코알라", "다람쥐", "수달", "치타", "독수리", "고래",
        "토끼", "사자", "기린", "알파카", "북극곰", "강아지", "고양이", "참새",
        "거북이", "문어", "해파리", "딸기", "사과", "복숭아", "망고", "포도",
        "수박", "체리", "키위", "레몬", "바나나", "오렌지", "블루베리", "아보카도",
        "파인애플", "코코넛", "소나무", "은행나무", "해바라기", "민들레", "장미", "튤립",
        "벚꽃", "코스모스", "은하수", "혜성"
    )

    fun getOrAssign(id: String, brandKey: String): Identity {
        return assigned.computeIfAbsent(id) {
            val tag = globalCounter.getAndIncrement()
            val seq = brandCounters
                .computeIfAbsent(brandKey) { AtomicInteger(1) }
                .getAndIncrement()

            val brandPrefix = when (brandKey) {
                "APPLE" -> "애플 A$seq"
                "SAMSUNG" -> "삼성 S$seq"
                "GOOGLE" -> "구글 G$seq"
                "SONY" -> "소니 N$seq"
                "XIAOMI" -> "샤오미 X$seq"
                "LG" -> "LG L$seq"
                "WIFI" -> "와이파이 W$seq"
                else -> "기기 B$seq"
            }

            val idx = nicknameCursor.getAndIncrement()
            val baseNick = nicknames[idx % nicknames.size]
            val cycle = idx / nicknames.size
            val nick = if (cycle == 0) baseNick else "$baseNick${cycle + 1}"

            Identity(
                tagNumber = tag,
                brandCode = brandPrefix,
                nickname = nick,
                colorIndex = (tag - 1) % 8
            )
        }
    }

    fun reset() {
        assigned.clear()
        brandCounters.clear()
        globalCounter.set(1)
        nicknameCursor.set(0)
    }
}

package io.github.yesman9692.errandy.safety.ui.policy

/** 앱 허용 화면의 고르기 계산(14.3·14.4). 화면에서 떼어 낸 순수 규칙 - JVM 시험 대상. */
object AppPick {
    /** [finGroup] = 아래 "금융·결제·인증 앱" 묶음, [visible] = 지금 보이는 줄. */
    data class Item(val pkg: String, val finGroup: Boolean, val checked: Boolean, val visible: Boolean, val system: Boolean = false)

    /** 전체 선택 줄. [show]가 false면 줄을 보이지 않는다. */
    data class Head(val show: Boolean, val picked: Int, val total: Int) {
        val all: Boolean get() = total > 0 && picked == total
        val some: Boolean get() = picked in 1 until total
    }

    /** 금융 묶음과 시스템 항목은 세지도 바꾸지도 않는다: 위 묶음의 **보이는** 앱만. */
    private fun targets(items: List<Item>) = items.filter { !it.finGroup && !it.system && it.visible }

    fun head(items: List<Item>): Head = targets(items).let { l -> Head(l.isNotEmpty(), l.count { it.checked }, l.size) }

    /** 전체 선택 줄을 눌렀을 때 바뀔 값: 하나라도 꺼져 있으면 모두 켬, 모두 켜져 있으면 모두 끔. */
    fun toggle(items: List<Item>): Map<String, Boolean> {
        val l = targets(items)
        val on = l.any { !it.checked }
        return l.associate { it.pkg to on }
    }

    /** 줄 하나의 처음 값(저장값에서 그린 것)과 지금 값. */
    data class Shown(val pkg: String, val base: Boolean, val checked: Boolean)

    /**
     * 화면을 다시 만들 때 넘길 값: **사람이 바꾼 줄만**. 나머지는 새 화면이 그때의 저장값에서 다시 그린다
     * (그사이 임시 허용이 끝난 앱이 "새로 넣음"이 되지 않게).
     */
    fun userChanges(rows: List<Shown>): Map<String, Boolean> = rows.filter { it.base != it.checked }.associate { it.pkg to it.checked }

    /** 저장 단추가 할 일. */
    enum class Kind { NONE, REMOVE_ONLY, FINGERPRINT, SHEET }

    /** [risky]는 금융·의심 앱 넣기나 "계속으로"의 수, [plain]은 그 밖의 넣기·"계속으로". */
    data class Save(val kind: Kind, val count: Int, val addOnly: Boolean)

    /** [helpers]는 보조 화면 묶음의 변화(true 켬, false 끔, null 그대로). 켜는 것은 넓히는 쪽이라 지문을 받는다. */
    fun save(plainAdds: Int, riskyAdds: Int, plainPermanent: Int, riskyPermanent: Int, removes: Int, helpers: Boolean? = null): Save {
        val total = plainAdds + riskyAdds + plainPermanent + riskyPermanent + removes + (if (helpers != null) 1 else 0)
        val kind = when {
            total == 0 -> Kind.NONE
            riskyAdds + riskyPermanent > 0 -> Kind.SHEET
            plainAdds + plainPermanent > 0 || helpers == true -> Kind.FINGERPRINT
            else -> Kind.REMOVE_ONLY
        }
        return Save(kind, total, addOnly = total == plainAdds + riskyAdds)
    }

    /** 처음 정할 때의 단추 글(6.1): 앱과 시스템 항목을 나눠 센다. */
    enum class First { APPS, MIXED, SYSTEM, HELPERS, ZERO }

    /** 보조 화면은 세지 않는다. 그것만 켜져 있을 때만 단추 글이 달라진다. */
    fun first(apps: Int, system: Int, helpers: Boolean = false): First = when {
        apps > 0 && system > 0 -> First.MIXED
        apps > 0 -> First.APPS
        system > 0 -> First.SYSTEM
        helpers -> First.HELPERS
        else -> First.ZERO
    }

    /** 창에 적는 이름: 이름이 꾸러미 이름뿐인 항목은 [one]("시스템 항목")이나 [many]("시스템 항목 2개")로 묶는다. 수를 줄여 말하지 않는다. */
    fun named(apps: List<Pair<String, String>>, one: String, many: (Int) -> String): List<String> {
        val (bare, named) = apps.partition { (pkg, label) -> label == pkg }
        return named.map { it.second } + when (bare.size) { 0 -> emptyList(); 1 -> listOf(one); else -> listOf(many(bare.size)) }
    }
}

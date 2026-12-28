package io.github.yesman9692.errandy.safety.tools.screen

/**
 * 창 번호(windowId) -> 패키지 기억 (0.2.5, 실기 C: Claude 앱 전체 화면인데 phone_status가 unknown_window).
 * 접근성이 창의 루트 노드를 잠깐 못 주면(앱 전환 순간·민감 창) 패키지가 null이 되어 "모르는 창 = 막기"에 걸렸다.
 * 한 창은 한 프로세스의 것이므로, 같은 창 번호로 앞서 알아낸 패키지(루트 노드 또는 창 상태 변화 이벤트에서)를 그대로 쓴다.
 * 창 번호는 창마다 새로 매겨져 재사용되지 않고, 목록에서 사라진 번호는 [retain]으로 지운다.
 *
 * 닫힌 쪽 원칙: 기억이 없으면 null 그대로이고 M-14(패키지 모르는 TYPE_APPLICATION 창은 막음)가 그대로 적용된다.
 * 기억된 패키지는 이후 모든 판정(차단 앱·보호·Claude 앱)에 정상 패키지로 쓰이므로 오히려 은행 앱 창은 unknown 대신 blocked_app으로 정확히 걸린다.
 */
class WindowPackages(private val maxEntries: Int = 64) {
    private val map = HashMap<Int, String>()

    @Synchronized fun learn(windowId: Int, pkg: String?) {
        if (windowId < 0 || pkg.isNullOrBlank()) return
        if (map.size >= maxEntries && windowId !in map) return // 한도: 쓰레기가 쌓이지 않게(목록에서 사라진 번호는 retain이 지운다)
        map[windowId] = pkg
    }

    /** 루트에서 읽은 패키지가 있으면 기억하고 그것을, 없으면 기억해 둔 것을 돌려준다. */
    @Synchronized fun resolve(windowId: Int, rootPkg: String?): String? {
        if (!rootPkg.isNullOrBlank()) { if (windowId >= 0) map[windowId] = rootPkg; return rootPkg }
        return map[windowId]
    }

    /** 지금 창 목록에 있는 번호만 남긴다. */
    @Synchronized fun retain(liveIds: Set<Int>) { map.keys.retainAll(liveIds) }

    @Synchronized fun size(): Int = map.size
}

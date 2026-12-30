package io.github.yesman9692.errandy.safety.policy

/**
 * 알림을 PC로 보낼지·어떻게 보낼지 (spec 5.5, K5·K6·K7). 알림 리스너(개발자 B)가 알림마다 부른다.
 *
 * [shouldForward]가 false면 그 알림은 폰에서 버린다(앱 이름·시각도 보내지 않음, T11).
 * 인증번호 가리기(K7)의 정본은 notify.NotificationRedactor 하나다(L-19: 여기 있던 두 번째 구현 삭제).
 */
class NotificationPolicy(
    private val store: KeyValueStore,
    private val knobs: KnobSettings,
    private val blockList: BlockListStore,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    companion object { internal const val K_ALLOW = "k6.allow" }

    fun shouldForward(pkg: String?, deviceLocked: Boolean): Boolean {
        if (!blockList.isReady) return false           // 차단 목록 확인 전에는 알림도 전달하지 않는다(FR-027)
        if (pkg == null) return false
        if (HelperScreens.isHelper(pkg)) return false   // 보조 화면은 화면만 허용한다. 하나만 따로 허용했어도(허용 목록에 있어도) 같다
        if (blockList.isBlocked(pkg)) return false      // 완전 차단 앱: 앱 이름도 안 보냄
        if (deviceLocked && knobs.get(Knob.K5) == "stop_notif") return false
        if (!isPicked(pkg)) return false
        return true
    }

    /** K6 "고른 앱만"이면 고른 앱인가. 다른 값이면 늘 참. 보관함에서 꺼낼 때도 이것으로 거른다(spec-claude-judge 22.2 N3). */
    fun isPicked(pkg: String?): Boolean {
        if (knobs.get(Knob.K6) != "allowlist") return true
        val p = pkg?.let { PackageNames.normalize(it) } ?: return false
        return p in picked()
    }

    /** 고른 앱. 저장값이 깨졌으면 빈 목록. */
    fun picked(): Set<String> = try { store.getStringSet(K_ALLOW) ?: emptySet() } catch (e: StoreCorruptException) { emptySet() }

    /**
     * 고른 앱 저장. 하나라도 더하면(넓히는 쪽) 생체 증표가 있어야 하고, 없으면 아무것도 저장하지 않는다. 빼기만 하면 증표 없이 저장한다.
     */
    fun setAllowList(pkgs: Set<String>, proof: BiometricProof? = null): Boolean {
        val next = pkgs.mapNotNull { PackageNames.normalize(it) }.toSet()
        if ((next - picked()).isNotEmpty() && (proof == null || !proof.consume(clock()))) return false
        store.putStringSet(K_ALLOW, next)
        return true
    }
}

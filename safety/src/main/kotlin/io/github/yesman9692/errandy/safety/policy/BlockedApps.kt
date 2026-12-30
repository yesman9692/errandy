package io.github.yesman9692.errandy.safety.policy

import java.util.Locale

/**
 * 완전 차단 앱 기본 목록 (spec 5.4 1a). 은행·증권·카드·간편결제·삼성월렛·인증 앱.
 *
 * 패키지명은 2026-12-10에 Google Play 상세 페이지(HTTP 200 + 앱 이름)로 하나씩 확인했다.
 * 확인하지 못한 앱은 이 목록에 넣지 않고 [UNVERIFIED_NOTES]에 적었다 — 훑기(SuspiciousAppScanner)가 이름 낱말로 후보에 올리고
 * 사용자가 확인한다. 여기 없는 앱이 곧 안전하다는 뜻이 아니다.
 */
object DefaultBlockList {
    /** 정확히 일치하는 패키지명 -> 앱 이름(검증 근거). */
    val EXACT: Map<String, String> = linkedMapOf(
        "com.kbstar.kbbank" to "KB스타뱅킹",
        "com.kbcard.cxh.appcard" to "KB Pay",
        "com.shinhan.sbanking" to "신한 슈퍼SOL",
        "com.shcard.smartpay" to "신한 SOL페이",
        "com.shinhaninvest.nsmts" to "신한 SOL증권",
        "com.wooribank.smart.npib" to "우리WON뱅킹",
        "com.kebhana.hanapush" to "하나원큐(구, 종료 예정)",
        // 2026-12-20 Play 검색 확인(은행·앱 이름의 첫 검색 결과). 키는 소문자 정규화 값이다.
        "com.hanabank.oqf" to "하나원큐(새 앱)",
        "com.smg.spbs" to "새마을금고 MG더뱅킹",
        "kvp.jjy.mispandroid320" to "BC 페이북",
        "com.hanaskcard.paycla" to "하나Pay(하나카드)",
        "nh.smart.banking" to "NH스마트뱅킹",
        "com.nonghyup.nhallonebank" to "NH올원뱅크",
        "com.wooriwm.txsmart" to "나무증권(NH투자증권)",
        "com.ibk.android.ionebank" to "IBK i-ONE Bank",
        "com.epost.psf.sdsi" to "우체국뱅킹",
        "com.knb.psb" to "BNK경남은행",
        "kr.co.citibank.citimobile" to "씨티모바일",
        "com.kakaobank.channel" to "카카오뱅크",
        "com.kbankwith.smartbank" to "케이뱅크",
        "viva.republica.toss" to "토스",
        "com.kakaopay.app" to "카카오페이",
        "com.naverfin.payapp" to "네이버페이",
        "com.nhnent.payapp" to "PAYCO",
        "com.kftc.bankpay.android" to "뱅크페이",
        "com.hyundaicard.appcard" to "현대카드",
        "net.ib.android.smcard" to "모니모(삼성카드 등)",
        "com.lcacapp" to "디지로카(롯데카드)",
        "com.kiwoom.heromts" to "키움 영웅문S#",
        "com.samsungpop.android.mpop" to "삼성증권 mPOP",
        "com.miraeasset.trade" to "미래에셋증권 MAPS",
        "com.dunamu.exchange" to "업비트",
        "com.btckorea.bithumb" to "빗썸",
        "com.samsung.android.spay" to "삼성 월렛(삼성페이)",
        "com.samsung.android.samsungpay.gear" to "Samsung Pay 워치 플러그인",
        "com.google.android.apps.walletnfcrel" to "Google Wallet",
        "com.sktelecom.tauth" to "PASS by SKT",
        "com.kt.ktauth" to "PASS by KT",
        "com.lguplus.smartotp" to "PASS by U+",
        "com.google.android.apps.authenticator2" to "Google Authenticator",
        "com.azure.authenticator" to "Microsoft Authenticator",
        "com.authy.authy" to "Authy",
    )

    /**
     * 0.2.7 H-2: 패키지명을 기억에 의존해 넣은 앱(Play 확인 전). 틀려도 아무것도 막지 않을 뿐이고, 못 막는 것은 이름 낱말 훑기가 후보로 올린다.
     * 키는 반드시 [PackageNames.normalize] 결과(소문자)여야 한다 - 시험이 확인한다(C-3).
     */
    val UNVERIFIED_EXACT: Map<String, String> = linkedMapOf(
        "com.commbank.netbank" to "CommBank", "com.anz.android.gomoney" to "ANZ", "au.com.nab.mobile" to "NAB",
        "com.westpac.bank" to "Westpac", "au.com.ingdirect.android" to "ING Australia", "au.com.bankwest.mobile" to "Bankwest",
        "com.transferwise.android" to "Wise", "com.revolut.revolut" to "Revolut",
        "com.coinbase.android" to "Coinbase", "com.binance.dev" to "Binance", "coinone.co.kr.official" to "코인원", "com.korbit.exchange" to "코빗",
        "com.samsung.android.samsungpass" to "삼성 패스", "com.samsung.android.spay" to "삼성 월렛",
    )

    /**
     * 접두 일치(경계 기준) — 같은 회사가 앱을 여러 개 내는 경우를 한 번에 막는다. 오차단은 괜찮고 미차단은 안 된다.
     * 위 정확 일치로 확인된 회사의 패키지 접두만 넣었다.
     */
    val PREFIXES: List<String> = listOf(
        "com.kbstar", "com.kbcard", "com.shinhan", "com.shcard", "com.wooribank", "com.kebhana", "com.hanaskcard",
        "com.nonghyup", "com.kakaobank", "com.kakaopay", "com.kbankwith", "viva.republica.toss", "com.hyundaicard",
        "com.samsung.android.spay", "com.samsung.android.spayfw", "com.samsung.android.samsungpay", "com.samsungpop", "com.wooriwm", "com.shinhaninvest",
        "com.epost.psf", "com.google.android.apps.authenticator2", "com.azure.authenticator", "com.authy",
        // 0.2.7 H-2: 호주 은행·해외 송금·코인·삼성 패스(기억 기반 접두, 오차단은 허용)
        "com.commbank", "com.anz", "au.com.nab", "com.westpac", "au.com.ingdirect", "au.com.bankwest", "com.transferwise", "com.revolut",
        "com.coinbase", "com.binance", "coinone.co.kr", "com.korbit", "com.samsung.android.samsungpass", "com.dunamu", "com.btckorea",
        // 2026-12-20 Play 검색 확인: 새 하나원큐(com.hanabank.oqf)가 빠져 있어 돈 단추 지킴이 건너뛰어진 실사용 사고 뒤 은행·카드·증권 접두를 채웠다(오차단은 허용)
        "com.hanabank", "com.ibk", "nh.smart", "com.scbank", "kr.co.busanbank", "com.busanbank", "kr.co.dgb", "com.knb", "com.kjbank", "kr.co.jbbank",
        "kr.co.kfcc", "kr.co.cu", "com.suhyup", "com.naverfin", "kr.co.hanacard", "kr.co.hanamembers", "com.samsungcard", "com.kiwoom", "com.miraeasset",
        "com.truefriend", "com.woorifsb",
    )

    /** [확인 필요] 이름은 알지만 패키지명을 Play에서 확인하지 못한 앱. 훑기 낱말 규칙과 사용자 확인에 맡긴다. */
    val UNVERIFIED_NOTES: List<String> = listOf(
        "KB증권 M-able", "한국투자증권",
        "NH 나무 외 증권 앱", "SC제일은행", "수협·대구·부산 등 지방은행", "금융인증서/공동인증서 앱", "Microsoft Authenticator 계열 대체 앱",
    )

    fun matches(normalizedPkg: String): Boolean =
        EXACT.containsKey(normalizedPkg) || UNVERIFIED_EXACT.containsKey(normalizedPkg) || PREFIXES.any { PackageNames.matchesPrefix(normalizedPkg, it) }
}

/** 설치 앱 훑기(FR-027)와 새 앱 설치 감지(FR-028)의 의심 판정. */
object SuspiciousAppScanner {
    enum class Reason { BUILTIN, KEYWORD }
    data class Verdict(val suspicious: Boolean, val reason: Reason? = null, val keyword: String? = null)

    private val KEYWORDS = listOf(
        "은행", "뱅크", "뱅킹", "증권", "카드", "페이", "월렛", "인증", "금융", "보험", "대출", "송금", "결제", "간편",
        "bank", "banking", "securities", "card", "pay", "wallet", "otp", "authenticator", "auth", "finance", "toss", "fintech", "credit", "loan",
        // 0.2.7 H-2: 투자·코인·송금·거래 계열
        "invest", "coin", "crypto", "exchange", "money", "remit", "trade", "stock", "broker",
        "투자", "코인", "거래소", "머니", "증권", "주식", "지갑",
    )

    fun evaluate(pkg: String?, label: String?): Verdict {
        val p = PackageNames.normalize(pkg) ?: return Verdict(false)
        if (DefaultBlockList.matches(p)) return Verdict(true, Reason.BUILTIN)
        val hay = (p + " " + (label ?: "")).lowercase(Locale.ROOT)
        val hit = KEYWORDS.firstOrNull { hay.contains(it) }
        return if (hit != null) Verdict(true, Reason.KEYWORD, hit) else Verdict(false)
    }
}

/**
 * 허용 목록 판정에서 빠지는 시스템 구성 요소(설계서 3.7 표 마지막 줄): 시스템 UI, 런처, 키보드, 이 앱 자신, Claude 앱, 생체인증·권한·설치 창, 가장자리 패널.
 * 이것들은 허용 목록에 나오지 않고 늘 "허용 안 됨 = 차단"으로 치지 않는다 — 대신 지금 규칙(보호 화면·홈 화면 읽기·Claude 앱 화면 거부)이 그대로 걸린다.
 * 설치된 키보드·기본 런처는 기기마다 달라 [runtimeExtra]로 실행 중에 더한다(안드로이드 조립이 채움).
 */
object SystemComponents {
    private val KEYBOARDS = setOf(
        "com.samsung.android.honeyboard", "com.sec.android.inputmethod", "com.google.android.inputmethod.latin",
        "com.google.android.apps.inputmethod.hindi", "com.touchtype.swiftkey", "com.navercorp.android.smartboard", "com.android.inputmethod.latin",
    )
    @Volatile var runtimeExtra: () -> Set<String> = { emptySet() }

    fun isSystem(normalizedPkg: String): Boolean {
        if (normalizedPkg == "android" || normalizedPkg == io.github.yesman9692.errandy.safety.tools.screen.SystemProtection.SYSTEM_UI_PACKAGE) return true
        if (normalizedPkg == OwnIdentity.packageName || normalizedPkg in OwnIdentity.coexistProtected) return true
        if (normalizedPkg in KEYBOARDS) return true
        if (io.github.yesman9692.errandy.safety.tools.screen.ClaudeApp.isClaude(normalizedPkg)) return true
        if (normalizedPkg in io.github.yesman9692.errandy.safety.tools.screen.SystemProtection.LAUNCHER_PACKAGES) return true
        if (normalizedPkg in io.github.yesman9692.errandy.safety.tools.screen.EdgeOverlay.HOST_PACKAGES) return true
        if (io.github.yesman9692.errandy.safety.tools.screen.SystemProtection.isProtectedPackage(normalizedPkg)) return true
        if (ProtectedScreens.isProtectedPackage(normalizedPkg)) return true
        return try { normalizedPkg in runtimeExtra() } catch (_: Exception) { false }
    }
}

/** 허용 목록이 바뀐 까닭. [HERE]는 막힌 자리에서 여쭤보고 허용한 것 - 하던 계획을 끝내지 않는다. 나머지는 모두 [EDIT]. */
enum class AllowChange { EDIT, HERE }

/**
 * 앱 허용 목록 저장·판정(설계서 3.7, V-FR-031 — 옛 폰비서의 "완전 차단 목록"을 "다룰 앱을 고르는" 허용 목록으로 뒤집었다).
 * 폰에만 저장하고 밖으로 보내지 않는다. 클래스 이름은 정책 엔진과의 이음매를 지키려고 그대로 둔다.
 *
 * 판정([isBlocked]):
 *  1. 첫 저장([applySelection]) 전, 또는 저장값이 깨졌으면 모든 패키지가 차단(fail-closed).
 *  2. 시스템 구성 요소([SystemComponents])는 허용 목록과 무관(차단 아님 — 보호 화면 규칙이 따로 막는다).
 *  3. 금융·결제·인증 기본 목록([DefaultBlockList]) 앱은 K8이 켜져 있는 한 차단. 허용 목록에 넣어도 풀리지 않고,
 *     저장 창의 가장 큰 경고를 지나 생체로 연 예외([applySelection])만 풀린다.
 *  4. 보조 화면([HelperScreens])은 묶음이 켜져 있으면 허용.
 *  5. 허용 목록에 있으면 허용, 없으면 차단(새로 설치된 앱 포함).
 * 넓히는 변경(허용 추가)은 생체인증 증표가 필요하고, 조이는 변경(허용에서 빼기)은 바로 된다.
 */
class BlockListStore(private val store: KeyValueStore, val temp: TempAllowStore = TempAllowStore(store)) {
    private companion object {
        const val K_CONFIRMED = "al.confirmed"
        const val K_ALLOWED = "al.allowed"
        const val K_FIN_ALLOWED = "al.fin_allowed"
        const val K_PENDING = "al.pending"
        const val K_SEEN = "al.seen"
        const val K_HELPERS = "al.helpers"
    }

    private val knobs = KnobSettings(store)

    init {
        // 임시 허용이 끝났다(alpha.5 16번): 기록은 이미 지웠다. 캐시(차단 앱 이름 모음·알림 판정)를 새로 고치도록 목록 변경을 **한 번** 알린다.
        temp.onExpired = { gone -> try { onChanged?.invoke(AllowChange.EDIT) } catch (_: Exception) {}; try { tempExpiredAudit?.invoke(gone) } catch (_: Exception) {} }
    }

    /** 임시 허용이 만들어졌을 때(폰 로컬 기록용). */
    var tempGrantedAudit: ((List<String>, AllowScope) -> Unit)?
        get() = temp.onGranted
        set(v) { temp.onGranted = v }

    /** 임시 허용이 끝나 다시 막은 앱들(폰 로컬 기록용 - 앱 이름은 폰 안에서만 푼다). */
    @Volatile var tempExpiredAudit: ((List<String>) -> Unit)? = null

    /** 목록이 바뀔 때마다 까닭과 함께 부른다(화면 도구가 기억해 둔 차단 앱 이름을 새로 모으게 하려는 용도, 작업 승인 소멸). */
    @Volatile var onChanged: ((AllowChange) -> Unit)? = null
    /** 판정과 무관한 키(이미 본 앱 기록)가 바뀔 때는 알리지 않는다. */
    private fun putSet(key: String, v: Set<String>, why: AllowChange = AllowChange.EDIT) { store.putStringSet(key, v); if (key != K_SEEN) try { onChanged?.invoke(why) } catch (_: Exception) {} }

    /** 첫 저장이 끝났고 저장값이 정상인가. 아니면 전부 차단. */
    val isReady: Boolean get() = try { store.getString(K_CONFIRMED) == "1" } catch (e: StoreCorruptException) { false }

    private fun set(key: String): Set<String>? = try { store.getStringSet(key) ?: emptySet() } catch (e: StoreCorruptException) { null }

    fun allowed(): Set<String> = set(K_ALLOWED) ?: emptySet()
    /** 금융·결제·인증 기본 목록 앱 중 사람이 가장 큰 경고를 지나 따로 연 앱. */
    fun financialAllowed(): Set<String> = set(K_FIN_ALLOWED) ?: emptySet()
    /** 새로 설치돼 "허용할까요" 알림을 띄운 앱(아직 차단). */
    fun pending(): Set<String> = set(K_PENDING) ?: emptySet()

    /**
     * 보조 화면([HelperScreens])을 허용하는가. 값이 없으면 이 항목이 없던 판에서 올라온 것이라 켜진 것으로 본다(첫 저장은 늘 값을 적는다). 깨졌으면 꺼짐.
     */
    val helpersOn: Boolean get() = isReady && try { store.getString(K_HELPERS).let { it == null || it == "on" } } catch (e: StoreCorruptException) { false }

    /** 새로 켜졌다는 안내를 아직 보이지 않았는가(이 항목이 없던 판에서 올라온 분께 한 번). */
    val helperNoticeDue: Boolean get() = isReady && try { store.getString(K_HELPERS) == null } catch (e: StoreCorruptException) { false }
    fun helperNoticeShown() { if (helperNoticeDue) store.putString(K_HELPERS, "on") }

    fun isBlocked(pkg: String?): Boolean {
        if (!isReady) return true
        val allowed = set(K_ALLOWED); val fin = set(K_FIN_ALLOWED)
        if (allowed == null || fin == null) return true // 깨짐 -> 전부 차단
        val p = PackageNames.normalize(pkg) ?: return false
        if (SystemComponents.isSystem(p)) return false
        // 임시 허용(alpha.5 16번)은 읽는 순간 유효할 때만 풀어 준다. 금융 기본 목록 앱도 사람이 고른 임시 허용이면 그 기간 동안 풀린다
        if (DefaultBlockList.matches(p) && knobs.finBlock && p !in fin) return !temp.isValid(p)
        if (HelperScreens.isHelper(p) && helpersOn) return false
        return p !in allowed && !temp.isValid(p)
    }

    /**
     * 홈 화면 위젯의 패키지가 화면 **전체**를 가려야 하는 앱인가(실기 보완 7): 금융·결제·인증 기본 목록([DefaultBlockList]) 앱이면서 지금 차단([isBlocked])인 경우뿐이다.
     * (K8이 꺼져 있어도 허용 목록에 없는 금융 앱은 차단이라 계속 가린다 - 사람이 허용하거나 K8로 풀어 둔 앱만 풀린다.)
     * 금융 기본 목록에 없는 허용 안 된 위젯 앱은 false이고, 그 위젯은 읽기에서만 빠진다(스크린샷 가림은 [isBlocked]로 그대로 엄격하다).
     * 첫 저장 전·저장값이 깨졌을 때는 모르는 상태라 true(닫힌 쪽).
     */
    fun isFinancialBlocked(pkg: String?): Boolean {
        if (!isReady) return true
        if (set(K_ALLOWED) == null || set(K_FIN_ALLOWED) == null) return true
        val p = PackageNames.normalize(pkg) ?: return false
        if (SystemComponents.isSystem(p)) return false
        return DefaultBlockList.matches(p) && isBlocked(p)
    }

    /** 이 앱이 금융·결제·인증 기본 목록인가(허용 화면의 자물쇠·가장 큰 경고). */
    fun isFinancial(pkg: String?): Boolean = PackageNames.normalize(pkg)?.let { DefaultBlockList.matches(it) } ?: false

    /** 이 앱 하나를 직접 허용해 두었는가(계속 또는 지금 유효한 임시). 보조 화면 묶음으로 열린 것은 세지 않는다. */
    fun isPicked(pkg: String?): Boolean { val p = PackageNames.normalize(pkg) ?: return false; return p in allowed() || temp.isValid(p) }

    /** 사람이 생체인증으로 허용한 앱인가(다른 프로필 감시·설치 감시가 다시 확인 대기로 올리지 않는다). */
    fun isReviewed(pkg: String?): Boolean { val p = PackageNames.normalize(pkg) ?: return false; return p in allowed() }

    /** 앱 허용 화면이 저장 한 번에 넘기는 값(14.2). */
    class AppSelection(
        /** 새로 허용하는 앱(금융·의심 앱인지도 함께). */
        val add: Collection<AppRef> = emptyList(),
        /** [add] 가운데 금융·의심 앱에만 쓰는 기간. 나머지는 늘 계속. */
        val scope: AllowScope = AllowScope.ALWAYS,
        /** 임시 허용 -> 계속. [scope]와 무관하게 늘 계속. */
        val makePermanent: Collection<String> = emptyList(),
        val remove: Collection<String> = emptyList(),
        /** 화면에 보인 앱 전부(첫 저장 때 "이미 본 앱"으로 적는다). */
        val shown: Collection<String> = emptyList(),
        /** 보조 화면 묶음. null이면 그대로 둔다(첫 저장이면 끈다). 켜는 것은 넓히는 쪽이라 증표가 필요하다. */
        val helpers: Boolean? = null,
    )

    /**
     * 앱 허용 저장 한 번 = 증표 한 번 = 쓰기 한 번(14.2). 넣기·계속으로가 있으면 증표를 한 번 쓰고, 없거나 틀리면 **아무것도 바꾸지 않는다**(빼기도).
     * 첫 저장이면 옛 목록 위에 더하지 않고 고른 것만 남긴다. 금융 기본 목록 앱을 "계속"으로 넣으면 금융 예외에도 넣는다. 빼기가 넣기를 이긴다.
     * 쓰기가 실패하면 [ChangeResult.Rejected]("write_failed")이고 저장값은 그대로다.
     */
    fun applySelection(sel: AppSelection, proof: BiometricProof?, nowMs: Long = System.currentTimeMillis()): ChangeResult {
        fun norm(c: Collection<String>) = c.mapNotNull { PackageNames.normalize(it) }.toSet()
        val addRefs = sel.add.mapNotNull { r -> PackageNames.normalize(r.pkg)?.let { it to r } }.toMap()
        val perm = norm(sel.makePermanent)
        val remove = norm(sel.remove)
        val first = !isReady
        val turnHelpersOn = sel.helpers == true && !helpersOn
        if (addRefs.isNotEmpty() || perm.isNotEmpty() || turnHelpersOn) { if (proof == null || !proof.consume(nowMs)) return ChangeResult.NeedBiometric }
        val tempSet = if (sel.scope == AllowScope.ALWAYS) emptySet() else addRefs.filter { (_, r) -> r.financial || r.suspicious }.keys - remove
        val permanent = (addRefs.keys - tempSet + perm) - remove
        val finPermanent = permanent.filter { isFinancial(it) }.toSet()
        val allowedNow = if (first) emptySet() else allowed()
        val finNow = if (first) emptySet() else financialAllowed()
        val newAllowed = allowedNow + permanent - remove
        val newFin = finNow + finPermanent - remove
        val tp = temp.plan(permanent + remove, tempSet, sel.scope)
        val sets = hashMapOf(
            K_ALLOWED to newAllowed, K_FIN_ALLOWED to newFin,
            K_PENDING to (pending() - permanent - tempSet),
            K_SEEN to (seen() + addRefs.keys + perm + norm(sel.shown)),
        )
        val strings = hashMapOf(K_CONFIRMED to "1", TempAllowStore.K_TEMP_ALLOWED to tp.raw)
        (sel.helpers ?: if (first) false else null)?.let { strings[K_HELPERS] = if (it) "on" else "off" }
        val ok = store.putAll(strings, sets)
        if (!ok) return ChangeResult.Rejected("write_failed")
        temp.committed(tp)
        try { onChanged?.invoke(AllowChange.EDIT) } catch (_: Exception) {}
        return ChangeResult.Ok
    }

    /** 허용 목록에 넣기 — 넓히는 쪽이라 생체인증 뒤에만(사람이 화면에서 하든 비서 요청이든 같다, 설계서 3.12). */
    fun allow(pkgs: Collection<String>, proof: BiometricProof?, source: ChangeSource = ChangeSource.PHONE_UI, nowMs: Long = System.currentTimeMillis(), scope: AllowScope = AllowScope.ALWAYS, tempFor: Collection<String>? = null): ChangeResult {
        if (source != ChangeSource.PHONE_UI) return ChangeResult.Rejected("remote_change_forbidden")
        val ps = pkgs.mapNotNull { PackageNames.normalize(it) }.toSet()
        if (ps.isEmpty()) return ChangeResult.Ok
        if (proof == null || !proof.consume(nowMs)) return ChangeResult.NeedBiometric
        applyAllow(ps, scope, tempFor)
        putSet(K_PENDING, pending() - ps)
        return ChangeResult.Ok
    }

    /**
     * 허용 추가의 저장(alpha.5 16번). [scope]가 계속이면 전부 영구 허용 목록에, 아니면 [tempFor](없으면 [ps] 전부)에 든 앱만 임시 허용으로 두고 나머지는 영구로.
     * 임시 허용은 영구 목록에 들어가지 않는다 - 끝나면 저절로 다시 막힌다. 영구로 넣는 앱의 옛 임시 기록은 지운다.
     */
    private fun applyAllow(ps: Set<String>, scope: AllowScope, tempFor: Collection<String>?) {
        val tempSet = if (scope == AllowScope.ALWAYS) emptySet() else (tempFor?.mapNotNull { PackageNames.normalize(it) }?.toSet()?.intersect(ps) ?: ps)
        val permanent = ps - tempSet
        if (permanent.isNotEmpty()) { temp.clear(permanent); putSet(K_ALLOWED, allowed() + permanent) }
        if (tempSet.isNotEmpty()) temp.grant(tempSet, scope)
    }

    /** 사람의 생체 창을 이미 지난 허용 추가(설계서 3.12 — [SettingsApplier]만 부른다). 금융 기본 목록 앱은 예외도 함께 연다(창에서 가장 큰 경고 + 따로 확인을 지났다). */
    internal fun allowVerified(apps: Collection<AppRef>, scope: AllowScope = AllowScope.ALWAYS, why: AllowChange = AllowChange.EDIT) {
        val ps = apps.mapNotNull { PackageNames.normalize(it.pkg) }.toSet()
        if (ps.isEmpty()) return
        if (scope != AllowScope.ALWAYS) { // 이번 작업만·오늘만: 영구 허용 목록에는 넣지 않는다(끝나면 저절로 다시 막힌다)
            temp.grant(ps, scope)
            putSet(K_PENDING, pending() - ps, why)
            return
        }
        temp.clear(ps)
        val fin = apps.filter { it.financial }.mapNotNull { PackageNames.normalize(it.pkg) }.toSet()
        if (fin.isNotEmpty()) putSet(K_FIN_ALLOWED, financialAllowed() + fin, why)
        putSet(K_ALLOWED, allowed() + ps, why)
        putSet(K_PENDING, pending() - ps, why)
    }

    /** 허용 목록에서 빼기 — 조이는 쪽이라 인증 없이. 금융 예외도 함께 닫는다. */
    fun disallow(pkgs: Collection<String>) {
        val ps = pkgs.mapNotNull { PackageNames.normalize(it) }.toSet()
        if (ps.isEmpty()) return
        temp.clear(ps) // 임시 허용 기록도 함께 지운다(끄기·deny_apps, alpha.5 16번)
        putSet(K_ALLOWED, allowed() - ps)
        putSet(K_FIN_ALLOWED, financialAllowed() - ps)
    }

    /**
     * 지워진 앱의 허용·임시 허용·확인 대기·"이미 본 앱" 기록을 지운다(10.4 2번). 줄이는 일이라 지문이 없다.
     * 다시 설치하면 처음 보는 앱이다. 깨진 기록은 건드리지 않는다(깨진 채로 두면 전부 차단).
     */
    fun forget(pkgs: Collection<String>) {
        val ps = pkgs.mapNotNull { PackageNames.normalize(it) }.toSet()
        if (ps.isEmpty()) return
        temp.clear(ps)
        for (key in listOf(K_ALLOWED, K_FIN_ALLOWED, K_PENDING, K_SEEN)) {
            val now = set(key) ?: continue
            val left = now - ps
            if (left.size != now.size) putSet(key, left)
        }
        // "알림을 읽을 앱"에서도 뺀다(10.3 14번): 남겨 두면 다시 허용할 때 예전 알림 읽기까지 살아난다. 비어도 "모두 읽기"가 되지 않는다
        val picked = set(NotificationPolicy.K_ALLOW) ?: return
        val left = picked - ps
        if (left.size != picked.size) putSet(NotificationPolicy.K_ALLOW, left)
    }

    /**
     * 새로 설치된 앱(업데이트 아님). 지운 것을 놓쳐 옛 허용이 남아 있으면 먼저 지운다(10.3 13번) - 단 [inOtherProfile]이 false로 **확인될 때만**(모르면 null, 둔다).
     * 돌려주는 값은 [onNewApp]과 같다.
     */
    fun onInstalled(pkg: String, label: String?, inOtherProfile: Boolean?): Boolean {
        if (inOtherProfile == false) forget(listOf(pkg))
        markSeen(pkg)
        return onNewApp(pkg, label)
    }

    /** 꺼져 있는 동안 지운 앱 맞추기. [present]는 **확실히 다 읽은** 목록이어야 한다([InstalledApps.presentPackages]). 비어 있으면 아무것도 안 한다. */
    fun forgetMissing(present: Set<String>): List<String> {
        val here = present.mapNotNull { PackageNames.normalize(it) }.toSet()
        if (here.isEmpty()) return emptyList()
        val known = allowed() + financialAllowed() + pending() + seen() + temp.valid().keys + set(NotificationPolicy.K_ALLOW).orEmpty()
        val gone = known.filter { it !in here && !SystemComponents.isSystem(it) }
        forget(gone)
        return gone
    }

    /** 옛 이름 호환: "이 앱을 막는다" = 허용 목록에서 빼기(조이는 쪽, 인증 없음). */
    fun addUser(pkg: String): Boolean { val p = PackageNames.normalize(pkg) ?: return false; disallow(listOf(p)); return true }

    /**
     * 새로 설치된 앱(설계서 3.7 "새로 설치된 앱" 줄). K34가 켜져 있으면(기본) 차단으로 두고 확인 대기에 올린다(true = 알림을 띄울 것).
     * K34가 꺼져 있으면 금융·의심 앱이 아닌 한 사람이 정한 설정에 따라 바로 허용한다(false). 이미 허용된 앱·시스템 구성 요소는 아무 일도 없다.
     */
    fun onNewApp(pkg: String, label: String?): Boolean {
        val p = PackageNames.normalize(pkg) ?: return false
        if (!isReady || SystemComponents.isSystem(p) || p in allowed()) return false
        if (!knobs.newAppBlock && !SuspiciousAppScanner.evaluate(p, label).suspicious) {
            putSet(K_ALLOWED, allowed() + p)
            return false
        }
        putSet(K_PENDING, pending() + p)
        return true
    }

    /** 옛 이름 호환: 확인 대기에 올린다(허용돼 있었으면 뺀다 — 다른 프로필에서 새로 보인 의심 앱 등). */
    fun addPending(pkg: String) {
        val p = PackageNames.normalize(pkg) ?: return
        if (SystemComponents.isSystem(p)) return
        if (p in allowed()) disallow(listOf(p))
        putSet(K_PENDING, pending() + p)
    }

    /** 확인 대기 앱 결정: 막기는 인증 없이, 허용은 생체인증. */
    fun resolvePending(pkg: String, block: Boolean, proof: BiometricProof?, nowMs: Long = System.currentTimeMillis()): ChangeResult {
        val p = PackageNames.normalize(pkg) ?: return ChangeResult.Rejected("bad_package")
        if (block) { putSet(K_PENDING, pending() - p); disallow(listOf(p)); return ChangeResult.Ok }
        return allow(listOf(p), proof, nowMs = nowMs)
    }

    /** 앱 프로세스가 꺼져 있던 동안 설치된 앱까지 잡기 위한 "이미 본 앱" 기록. */
    fun seen(): Set<String> = set(K_SEEN) ?: emptySet()
    fun markSeen(pkg: String) {
        val p = PackageNames.normalize(pkg) ?: return
        putSet(K_SEEN, seen() + p)
    }

    /**
     * 시작 때 설치 앱 전체를 "이미 본 앱"과 비교한다. 처음 보는 앱은 [onNewApp]으로 처리하고, 확인 대기에 올린 앱을 돌려준다(알림용).
     * 첫 저장 전에는 아무것도 하지 않는다(어차피 전부 차단, 첫 저장이 전체를 다룬다). 기록이 깨졌으면 전부 처음 보는 앱으로 친다.
     */
    fun reconcileInstalled(installed: Collection<Pair<String, String>>): List<String> {
        if (!isReady) return emptyList()
        val before = try { store.getStringSet(K_SEEN) ?: emptySet() } catch (e: StoreCorruptException) { emptySet() }
        val fresh = ArrayList<String>()
        for ((pkg, label) in installed) {
            val p = PackageNames.normalize(pkg) ?: continue
            if (p in before) continue
            if (onNewApp(p, label)) fresh.add(p)
        }
        putSet(K_SEEN, before + installed.mapNotNull { PackageNames.normalize(it.first) })
        return fresh
    }
}

/**
 * 앱 고르기 화면의 처음 체크(spec-first-use 6.1): 맡길 정도와 상관없이 지도·캘린더·시계·설정 가운데 **앱 서랍에 나오는** 것.
 * 처음 체크에만 쓴다(누름 판단에는 쓰지 않는다). 사람이 화면에서 고친 뒤 저장한다(저장은 생체인증).
 */
object InitialAllowList {
    val COMMON_PREFIXES = listOf(
        "com.android.settings", "com.samsung.android.settings",
        "com.sec.android.app.clockpackage", "com.google.android.deskclock",
        "com.samsung.android.calendar", "com.google.android.calendar",
        "com.google.android.apps.maps",
    )
    /** 로그인해 둔 사이트가 보인다고 알려야 하는 인터넷 앱. */
    val BROWSERS = listOf("com.sec.android.app.sbrowser", "com.android.chrome")

    fun preset(installed: Collection<Pair<String, String>>, launchable: Set<String>): Set<String> =
        installed.mapNotNull { (p, _) -> PackageNames.normalize(p) }
            .filter { p -> p in launchable && !SystemComponents.isSystem(p) && COMMON_PREFIXES.any { PackageNames.matchesPrefix(p, it) } }.toSet()
}

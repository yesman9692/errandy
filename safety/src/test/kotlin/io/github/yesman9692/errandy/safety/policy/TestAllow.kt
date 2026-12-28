package io.github.yesman9692.errandy.safety.policy

/**
 * P1 이식(설계서 3.7 구현 메모): 옛 시험은 "첫 확인 = 일반 앱은 허용"을 전제로 했다. 허용 목록 방식에서는 시험 준비에서 그 앱들을 허용 목록에 넣고 돌린다.
 * 아래는 옛 시험이 쓰는 패키지 이름을 모은 것(금융 기본 목록 앱이 섞여 있어도 K8 때문에 계속 차단된다 — 허용 목록에 넣는 것만으로는 금융 앱이 안 풀린다).
 */
object TestApps {
    val ALL: Set<String> = setOf(
        "a.b", "android.appwidget.appwidgethostview", "au.com.bankwest.mobile", "au.com.ingdirect.android", "au.com.nab.mobile",
        "coinone.co.kr.official", "com.a.bank", "com.a.clock1", "com.android.deskclock", "com.android.intentresolver",
        "com.android.permissioncontroller", "com.android.quickstep.recentsactivity", "com.android.quickstep.views.taskview",
        "com.android.settings", "com.android.settings.accessibility.accessibilitysettings", "com.android.settings.adb_pairing",
        "com.android.settings.adbqrcodescannerfragment", "com.android.settings.development.wirelessdebuggingfragment",
        "com.android.settings.intelligence", "com.android.settings.notification.history.notificationhistoryactivity",
        "com.android.settings.notificationhistoryactivity", "com.android.settings.settings", "com.android.settings.settingssearchactivity",
        "com.android.settings.wifi.wifisettings", "com.android.systemui", "com.android.vending", "com.anthropic.claude",
        "com.anz.android.gomoney", "com.arlosoft.macrodroid", "com.b.bank", "com.b.clock2", "com.bank.app", "com.bar.pay",
        "com.binance.dev", "com.c.memo", "com.coinbase.android", "com.commbank.netbank", "com.coupang.eats", "com.d.memo",
        "com.example.bank", "com.example.chat", "com.example.mybank", "com.example.mysecurefolderviewer", "com.example.newpay",
        "com.example.paywatch", "com.example.chatapp", "com.foo.app", "com.foo.bank", "com.foo.broker", "com.foo.recents.panel",
        "com.fourth.app", "com.google.android.apps.authenticator2", "com.google.android.apps.chromecast.app",
        "com.google.android.apps.maps", "com.google.android.apps.messaging", "com.google.android.apps.wellbeing",
        "com.google.android.contacts", "com.google.android.deskclock", "com.google.android.dialer", "com.google.android.gm",
        "com.google.android.gms", "com.google.android.gms.some", "com.google.android.googlequicksearchbox",
        "com.google.android.permissioncontroller", "com.ifttt.ifttt", "com.ifttt.other.fake", "com.instagram.android",
        "com.joaomgcd.autoinput", "com.kakao.talk", "com.kakao.talk.main", "com.kbcard.cxh.appcard", "com.kbstar.kbbank",
        "com.kbstar.somethingelse", "com.kbstarx.app", "com.korbit.exchange", "com.late.bank", "com.lcacapp", "com.llamalab.automate",
        "com.locked.profile.app", "com.msg", "com.newbank.app", "com.newpay.wallet", "com.nhn.android.blog", "com.oldbank.app",
        "com.other", "com.other.app", "com.plain.app", "com.revolut.revolut", "com.samsung.android.app.cocktailbarservice",
        "com.samsung.android.app.cocktailbarservice.cocktailhostview", "com.samsung.android.app.contacts",
        "com.samsung.android.app.galaxyfinder", "com.samsung.android.app.gallerywidget", "com.samsung.android.app.notes",
        "com.samsung.android.app.routines", "com.samsung.android.app.sharelive", "com.samsung.android.app.spage",
        "com.samsung.android.bixby.agent", "com.samsung.android.dialer", "com.samsung.android.email.provider",
        "com.samsung.android.email.ui", "com.samsung.android.forest", "com.samsung.android.honeyboard",
        "com.samsung.android.knox.containercore", "com.samsung.android.knox.containercore.x", "com.samsung.android.messaging",
        "com.samsung.android.oneconnect", "com.samsung.android.samsungpass", "com.samsung.android.settings",
        "com.samsung.android.settings.development.adbpairingdialog", "com.samsung.android.spay", "com.samsung.android.spayfw",
        "com.samsung.knox.securefolder", "com.samsung.knox.securefolder.setup", "com.samsung.knox.securefolderx",
        "com.sec.android.app.camera", "com.sec.android.app.clockpackage", "com.sec.android.app.launcher",
        "com.sec.android.app.launcher.activities.launcheractivity", "com.sec.android.app.launcher.launcher",
        "com.sec.android.app.launcher.quickstep.taskpanel", "com.sec.android.app.launcher.widget.launcherappwidgethostview",
        "com.sec.android.app.myfiles", "com.sec.android.app.popupcalculator", "com.sec.android.gallery3d", "com.sec.knox.containeragent",
        "com.secret.bank", "com.settings.x", "com.shop.chat", "com.some.other", "com.third.app", "com.transferwise.android",
        "com.vendor.app", "com.vendor.bixbyroutine", "com.vendor.clock", "com.vendor.clockpackage", "com.vendor.digitalwellbeing",
        "com.vendor.mybank", "com.vendor.mypay", "com.vendor.notes", "com.vendor.other", "com.vendor.securefolder",
        "com.vendor.securefolder.notes", "com.westpac.bank", "com.x", "com.x.bank", "com.x.y", "io.github.yesman9692.errandy",
        "io.github.yesman9692.errandy.debug", "net.dinglisch.android.taskerm", "org.example.fork", "org.telegram.messenger", "other.pkg",
        "x.main", "x.other", "x.y",
    )
}

/** 시험용 첫 저장: [TestApps.ALL] + [extra]를 허용 목록으로(생체 증표는 지금 시각으로 만든다). */
fun BlockListStore.confirmForTest(vararg extra: String) {
    val now = System.currentTimeMillis()
    check(confirmAllowList(TestApps.ALL + extra, BiometricProof.issueAfterUserVerification(now), now) == ChangeResult.Ok)
}

/** org.json의 키 집합(안드로이드 org.json에는 keySet이 없다). */
fun org.json.JSONObject.keyz(): Set<String> = keys().asSequence().toSet()

// ───────── 옛 저장 함수 이름(앱 코드에서는 [BlockListStore.applySelection] 하나로 합쳤다) - 옛 시험이 같은 뜻으로 쓴다 ─────────

/** 옛 첫 저장: 금융 기본 목록 앱은 허용 목록에만 남고 차단은 안 풀린다(예외에는 안 넣는다). */
fun BlockListStore.confirmAllowList(pkgs: Collection<String>, proof: BiometricProof?, nowMs: Long = System.currentTimeMillis(), shown: Collection<String> = emptyList()): ChangeResult {
    if (pkgs.isNotEmpty() && proof == null) return ChangeResult.NeedBiometric
    val (fin, rest) = pkgs.partition { isFinancial(it) }
    val r = applySelection(BlockListStore.AppSelection(add = rest.map { AppRef(it, it, false, false) }, shown = shown + pkgs), proof, nowMs)
    if (r == ChangeResult.Ok && fin.isNotEmpty()) allowVerified(fin.map { AppRef(it, it, false, false) })
    return r
}

/** 금융 앱 하나를 저장 창을 지나 연다. */
fun BlockListStore.allowFinancial(pkg: String, proof: BiometricProof?, nowMs: Long = System.currentTimeMillis(), scope: AllowScope = AllowScope.ALWAYS): ChangeResult =
    applySelection(BlockListStore.AppSelection(add = listOf(AppRef(pkg, pkg, true, false)), scope = scope), proof, nowMs)

/** 임시 허용을 계속으로. */
fun BlockListStore.makePermanent(pkg: String, proof: BiometricProof?, nowMs: Long = System.currentTimeMillis()): ChangeResult =
    applySelection(BlockListStore.AppSelection(makePermanent = listOf(pkg)), proof, nowMs)

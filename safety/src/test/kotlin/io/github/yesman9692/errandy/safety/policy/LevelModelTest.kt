package io.github.yesman9692.errandy.safety.policy

import io.github.yesman9692.errandy.contracts.RequestableSettings
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 단계 3개 모델(기획서 6.1·6.4): 저장 없이 K30·K36에서 계산, 단계 바꾸기·요청 규칙. 옛 StartApprovalFinalTapTest·StartApprovalLevelSettingsTest의 남길 동작을 옮겼다. */
class LevelModelTest {
    private fun defaults() = Knob.values().associateWith { it.default }
    private fun parse(level: Int, now: Map<Knob, String>, vararg ch: Pair<String, Any>): PlanParse {
        val arr = JSONArray(); ch.forEach { (k, v) -> arr.put(JSONObject().put("key", k).put("value", v)) }
        return SettingsRules.parseRequest(JSONObject().put("changes", arr), level, { now.getValue(it) }, { null }, { false })
    }
    private fun err(p: PlanParse) = (p as PlanParse.Err)

    @Test fun levelIsComputedFromTwoValues() {
        assertEquals(1, LevelPresets.levelOf("read_only", "errandy")); assertEquals(1, LevelPresets.levelOf("read_only", "off"))
        assertEquals(2, LevelPresets.levelOf("full", "user")); assertEquals(2, LevelPresets.levelOf("full", "off"))
        assertEquals(3, LevelPresets.levelOf("full", "errandy"))
    }

    @Test fun storeComputesTheCurrentLevelAndNeverStoresIt() {
        val e = Env(); val lv = LevelStore(e.knobs)
        for (n in 1..3) {
            LevelPresets.apply(n).forEach { (k, v) -> e.knobs.setVerified(k, v) }
            assertEquals(n, lv.current())
        }
        assertFalse("단계 번호를 따로 적지 않는다", e.store.map.containsKey("safety.level"))
        e.knobs.setVerified(Knob.K36, "off"); assertEquals("안 함은 함께하기로 보인다", 2, lv.current())
        e.store.putString("knob.k30", "garbage"); assertEquals("깨진 K30은 가장 조심 쪽", 1, lv.current())
    }

    @Test fun customizedCountsDefaultsOnlyAndIgnoresLevelKnobs() {
        val e = Env(); val lv = LevelStore(e.knobs)
        LevelPresets.apply(3).forEach { (k, v) -> e.knobs.setVerified(k, v) }
        assertTrue(lv.customized().isEmpty())
        e.knobs.setVerified(Knob.K31, "on"); e.knobs.setVerified(Knob.K1, "everything")
        assertEquals(setOf("K31", "K1"), lv.customized())
        e.knobs.setVerified(Knob.K36, "off"); assertEquals("K30·K36은 세지 않는다", setOf("K31", "K1"), lv.customized())
    }

    @Test fun levelChangeTouchesOnlyWhatDiffers() {
        val now = defaults() + LevelPresets.apply(2)
        val up = SettingsRules.levelChange(2, 3, { now.getValue(it) })
        assertEquals(listOf(Knob.K36 to "errandy"), up.knobs.map { it.knob to it.to }); assertTrue(up.loosen)
        val down = SettingsRules.levelChange(2, 1, { now.getValue(it) })
        assertEquals(listOf(Knob.K30 to "read_only"), down.knobs.map { it.knob to it.to }); assertFalse(down.loosen)
        val three = SettingsRules.levelChange(3, 2, { (defaults() + LevelPresets.apply(3)).getValue(it) })
        assertEquals(listOf(Knob.K36 to "user"), three.knobs.map { it.knob to it.to }); assertFalse(three.loosen)
    }

    @Test fun reselectingTheCurrentLevelChangesNothingEvenWhenMoneyIsOff() {
        val now = defaults() + LevelPresets.apply(2) + (Knob.K36 to "off")
        assertTrue(SettingsRules.levelChange(2, 2, { now.getValue(it) }).knobs.isEmpty())
    }

    @Test fun raisingFromViewOnlyNeedsFingerprintAndLoweringDoesNot() {
        val base = defaults() + LevelPresets.apply(1)
        for (to in 2..3) assertTrue("1->$to", ChangePlan(listOf(SettingsRules.levelChange(1, to, { base.getValue(it) }))).needsBiometric)
        for (from in 2..3) {
            val now = defaults() + LevelPresets.apply(from)
            assertFalse("$from->1", ChangePlan(listOf(SettingsRules.levelChange(from, 1, { now.getValue(it) }))).needsBiometric)
        }
    }

    @Test fun levelRequestTakesNamesOnly() {
        val now = defaults() + LevelPresets.apply(2)
        for (name in listOf("view", "together", "handle")) assertTrue(name, parse(2, now, RequestableSettings.LEVEL to name) is PlanParse.Ok)
        for (bad in listOf<Any>(3, "3", "balanced", "")) {
            val e = err(parse(2, now, RequestableSettings.LEVEL to bad))
            assertEquals("$bad", "invalid_args", e.code); assertTrue(e.detail, e.detail.orEmpty().contains("view|together|handle"))
        }
    }

    @Test fun levelAndFinalTapCannotBeRequestedTogether() {
        val now = defaults() + LevelPresets.apply(2)
        assertEquals("invalid_args", err(parse(2, now, RequestableSettings.LEVEL to "handle", RequestableSettings.FINAL_TAP to "errandy")).code)
        assertTrue(parse(2, now, RequestableSettings.FINAL_TAP to "errandy") is PlanParse.Ok)
    }

    @Test fun removedKeysAreNotRequestableAndValuesAreChecked() {
        val now = defaults() + LevelPresets.apply(2)
        for (k in listOf("K4", "K28", "K30", "mode", "unknown_tap", "plan_cap")) assertEquals(k, "setting_not_requestable", err(parse(2, now, k to "on")).code)
        for (v in listOf("off", "user", "errandy")) assertTrue(v, parse(2, now, RequestableSettings.FINAL_TAP to v) is PlanParse.Ok)
        assertEquals("invalid_args", err(parse(2, now, RequestableSettings.FINAL_TAP to "randy")).code)
        assertEquals("risky는 없어졌다", "invalid_args", err(parse(2, now, RequestableSettings.SCOPE to "risky")).code)
        assertTrue(parse(2, now, RequestableSettings.SCOPE to "everything") is PlanParse.Ok)
    }

    @Test fun initialAllowListIsSmallAndOnlyDrawerApps() {
        val installed = listOf("com.coupang.eats" to "쿠팡이츠", "com.kakao.talk" to "카카오톡", "com.kakao.taxi" to "카카오 T", "com.android.chrome" to "Chrome", "com.google.android.apps.maps" to "지도")
        assertEquals("인터넷은 미리 고르지 않는다(10.4 3번)", setOf("com.google.android.apps.maps"), InitialAllowList.preset(installed, installed.map { it.first }.toSet()))
        assertTrue(InitialAllowList.preset(installed, emptySet()).isEmpty())
    }

    @Test fun onlyGoogleMapsIsPreCheckedAmongMapApps() {
        val maps = listOf("com.google.android.apps.maps", "com.nhn.android.nmap", "net.daum.android.map", "com.skt.tmap.ku")
        val others = listOf("com.android.settings", "com.sec.android.app.clockpackage", "com.google.android.deskclock", "com.samsung.android.calendar", "com.google.android.calendar")
        val all = maps + others
        assertEquals("지도는 구글 지도만(10.6 3번)", (others + "com.google.android.apps.maps").toSet(), InitialAllowList.preset(all.map { it to it }, all.toSet()))
    }

    /** 처음 체크만 바뀐다: 이미 저장한 목록에 있는 지도 앱은 그대로 다룰 수 있다. */
    @Test fun savedMapAppsStayAllowed() {
        val e = Env(blockReady = false)
        val saved = listOf("com.nhn.android.nmap", "net.daum.android.map", "com.skt.tmap.ku")
        assertEquals(ChangeResult.Ok, e.bl.confirmAllowList(saved, e.proof(), e.now))
        for (p in saved) assertFalse(p, e.engine.isBlockedPackage(p))
    }

    /** 옛 viewOnlySwitchSurvivesLevelSavesExceptFromLevel1을 새 모델로: 보기만은 K30 하나, 올릴 때만 K30을 풀고 K30은 "바꾼 항목"이 아니다. */
    @Test fun viewOnlyIsJustK30AndOnlyRaisingFromItTouchesK30() {
        val three = defaults() + LevelPresets.apply(3)
        assertEquals(listOf(Knob.K30), SettingsRules.levelChange(3, 1, { three.getValue(it) }).knobs.map { it.knob })
        val one = defaults() + LevelPresets.apply(1)
        for (to in 2..3) assertTrue("1->$to", SettingsRules.levelChange(1, to, { one.getValue(it) }).knobs.any { it.knob == Knob.K30 && it.to == "full" })
        val two = defaults() + LevelPresets.apply(2)
        assertTrue(SettingsRules.levelChange(2, 3, { two.getValue(it) }).knobs.none { it.knob == Knob.K30 })
    }

    /** 옛 narrowingOnlySaveNeedsNoFingerprint · requestMayOnlyTurnViewOnlyOn: 조이기만 하면 지문 없음, level=view는 지문 없이 받고 handle은 지문. */
    @Test fun narrowingNeedsNoFingerprintAndLevelRequestsFollowDirection() {
        val three = defaults() + LevelPresets.apply(3) + (Knob.K33 to "on")
        assertFalse(ChangePlan(listOf(SettingChange.KnobSet(Knob.K33, "on", "off"), SettingsRules.levelChange(3, 2, { three.getValue(it) }))).needsBiometric)
        val two = defaults() + LevelPresets.apply(2)
        assertFalse((parse(2, two, RequestableSettings.LEVEL to "view") as PlanParse.Ok).plan.needsBiometric)
        assertTrue((parse(2, two, RequestableSettings.LEVEL to "handle") as PlanParse.Ok).plan.needsBiometric)
        assertEquals("setting_not_requestable", err(parse(2, two, "K30" to "full")).code)
    }

    @Test fun tableNeverNarrowsAsLevelsRise() {
        // 옛 everyKnobOnlyGetsLooserAsTheLevelGoesUp: 단계가 올라갈수록 K30·K36은 같거나 넓다(값이 없으면 앞 단계 값 그대로).
        var prev = defaults() + LevelPresets.apply(1)
        for (lv in 2..3) {
            val next = prev + LevelPresets.apply(lv)
            for (k in listOf(Knob.K30, Knob.K36)) assertTrue("${k.id} ${lv - 1}->$lv", k.rank(next.getValue(k)) >= k.rank(prev.getValue(k)))
            prev = next
        }
    }

    /** 옛 wideningFinalTapNeedsBiometricTighteningDoesNot. */
    @Test fun wideningFinalTapNeedsFingerprintAndTighteningDoesNot() {
        val knobs = Env().knobs; knobs.setVerified(Knob.K36, "user")
        assertEquals(ChangeResult.NeedBiometric, knobs.change(Knob.K36, "errandy", null))
        assertTrue(knobs.setVerified(Knob.K36, "errandy"))
        assertEquals(ChangeResult.Ok, knobs.change(Knob.K36, "user", null))
        assertEquals(ChangeResult.Ok, knobs.change(Knob.K36, "off", null))
        assertEquals("안 함에서 직접 누르기로도 넓히는 것", ChangeResult.NeedBiometric, knobs.change(Knob.K36, "user", null))
    }

    /** 옛 freshInstallStartsAtLevel1AndCustomizedTracksDifferences. */
    @Test fun freshInstallStartsAtViewOnlyAndCustomizedTracksDifferences() {
        val s = InMemoryStore(); val k = KnobSettings(s); val lv = LevelStore(k)
        SafetyBootstrap.ensureLevel(s, k)
        assertEquals(1, lv.current()); assertTrue(k.readOnly); assertTrue(lv.customized().isEmpty())
        val applier = SettingsApplier(k, BlockListStore(s))
        applier.apply(listOf(SettingsRules.levelChange(1, 3, { k.get(it) })))
        assertEquals(3, lv.current()); assertTrue(lv.customized().isEmpty())
        k.setVerified(Knob.K7, "off")
        assertEquals(setOf("K7"), lv.customized())
        applier.apply(listOf(SettingsRules.levelChange(3, 2, { k.get(it) })))
        assertEquals("단계를 바꿔도 K7은 그대로", "off", k.get(Knob.K7)); assertEquals(setOf("K7"), lv.customized())
        SafetyBootstrap.ensureLevel(s, k); assertEquals("저장된 단계는 덮지 않는다", 2, lv.current())
    }

    @Test fun levelChangeWindowShowsOneLevelRowNotTheK30K36Rows() {
        val ok = parse(2, defaults().toMutableMap().also { it[Knob.K30] = "full"; it[Knob.K36] = "user" }, "level" to "handle") as PlanParse.Ok
        val sheet = SettingsSheet.of(ok.plan, null, null)
        assertEquals(1, sheet.rows.size); assertEquals(1, sheet.lines.size)
    }
}

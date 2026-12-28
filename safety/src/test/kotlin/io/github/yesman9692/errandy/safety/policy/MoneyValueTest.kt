package io.github.yesman9692.errandy.safety.policy

import io.github.yesman9692.errandy.contracts.ActivityEntry
import io.github.yesman9692.errandy.contracts.MoneyValue
import io.github.yesman9692.errandy.safety.core.FileActivityLog
import io.github.yesman9692.errandy.safety.tools.AppRes
import io.github.yesman9692.errandy.safety.tools.Does
import io.github.yesman9692.errandy.safety.tools.PlanSchema
import io.github.yesman9692.errandy.safety.tools.PlanTool
import io.github.yesman9692.errandy.safety.tools.Risk
import io.github.yesman9692.errandy.safety.tools.Tier
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.math.BigDecimal
import java.security.MessageDigest

/** 20.1: 금액은 숫자와 통화 코드, 같은 통화끼리만 견준다(M1~M6, M8). */
class MoneyValueTest {
    private val shop = "com.coupang.eats"
    private val bank = "com.kakao.talk"

    private fun money(v: String, c: String) = MoneyValue.parse(v, c)!!

    private class Run(val e: Env) {
        var n = 0
        /** 눌러 보고 지문창의 까닭을 돌려준다. 창 없이 눌렸으면 asked=false. */
        fun press(pkg: String, value: MoneyValue?): Pair<Boolean, PlanMismatch?> {
            val before = e.presenter.shown
            e.add(FakeTool("phone_tap", Tier.FULL, Risk.LOW_WRITE, pkg, "단추${n++}", value = value, recipient = "가게", does = Does.MONEY))
            val r = e.send("phone_tap", ch = "c1")
            assertTrue(r.toString(), r.optBoolean("ok"))
            val asked = e.presenter.shown > before
            if (asked) assertTrue("지문", e.presenter.lastBio)
            return asked to if (asked) e.presenter.lastStruct?.money?.mismatch else null
        }
    }

    private fun run(max: MoneyValue, count: Int = 5, second: MoneyValue? = null): Run {
        val e = Env()
        e.knobs.setVerified(Knob.K36, "errandy_in_plan")
        e.engine.issuePlan(PlanGrant(PlanSpec(
            apps = listOf(shop, bank), payPkg = shop, payMax = max, payCount = count, payTo = "가게",
            moneyPkg = second?.let { bank }, moneyMax = second, moneyCount = if (second == null) 0 else count, moneyTo = second?.let { "가게" },
        ), "c1", e.now))
        return Run(e)
    }

    private val direct = false to null
    private val over = true to PlanMismatch.OVER_LIMIT
    private val otherCurrency = true to PlanMismatch.OTHER_CURRENCY
    private val uncountable = true to PlanMismatch.UNCOUNTABLE

    @Test fun insideEqualOverAndOtherCurrency() {
        // 통화, 한도, 한도 안, 가장 작은 단위만큼 넘음
        for ((c, max, inside, above) in listOf(
            listOf("JPY", "5000", "4999", "5001"), listOf("CNY", "200", "199", "201"), listOf("AUD", "50.00", "49.99", "50.01"),
            listOf("EUR", "30.00", "29.99", "30.01"), listOf("KRW", "50000", "49999", "50001"),
        )) {
            assertEquals("$c 안", direct, run(money(max, c)).press(shop, money(inside, c)))
            assertEquals("$c 같음", direct, run(money(max, c)).press(shop, money(max, c)))
            assertEquals("$c 넘음", over, run(money(max, c)).press(shop, money(above, c)))
            assertEquals("$c 다른 통화", otherCurrency, run(money(max, c)).press(shop, money("1", if (c == "USD") "KRW" else "USD")))
        }
        assertEquals(otherCurrency, run(money("5000", "JPY")).press(shop, money("5", "CNY")))
    }

    @Test fun decimalsAreExact() {
        val r = run(money("0.3", "AUD"))
        assertEquals(direct, r.press(shop, money("0.1", "AUD")))
        assertEquals(direct, r.press(shop, money("0.2", "AUD")))
        assertEquals(over, r.press(shop, money("0.01", "AUD")))
        assertEquals(0, money("12.5", "AUD").amount.compareTo(money("12.50", "AUD").amount))
    }

    private val badValues = listOf("1e5", "1,000", "-1", "$5", "1.00000", "", "3만")
    private val badCurrencies = listOf("ZZZ", "XXX", "XTS", "원", "")

    @Test fun badValueOrCurrencyIsNeverReadAsWon() {
        for (v in badValues) assertNull(v, MoneyValue.parse(v, "KRW"))
        for (c in badCurrencies) assertNull(c, MoneyValue.parse("5", c))
        assertEquals("소문자는 대문자로 바꿔 본다", money("5", "KRW"), money("5", "krw"))
        assertNull(MoneyValue.parse(null, "KRW")); assertNull(MoneyValue.parse("5", null))
        assertEquals(uncountable, run(money("50000", "KRW")).press(shop, null))
    }

    private fun planJson(pay: JSONObject) = JSONObject().put("title", "t").put("steps", JSONArray(listOf("s")))
        .put("apps", JSONArray(listOf("쿠팡이츠"))).put("pay", pay.put("app", "쿠팡이츠").put("count", 1))

    private fun rejected(pay: JSONObject) = PlanSchema.parse(planJson(pay)) as? PlanSchema.Parsed.Rejected

    @Test fun planRejectsBadMoneyAndTheOldField() {
        for (v in badValues + "0") assertEquals(v, "pay.max", rejected(JSONObject().put("max", v).put("currency", "KRW"))?.key)
        for (c in badCurrencies) assertEquals(c, "pay.currency", rejected(JSONObject().put("max", "5").put("currency", c))?.key)
        assertNull(rejected(JSONObject().put("max", "12.50").put("currency", "AUD")))
        val e = Env()
        e.add(PlanTool(e.engine, { AppRes.Found(shop, "쿠팡이츠") }) { e.now })
        val r = e.send("phone_plan", planJson(JSONObject().put("max_krw", 30_000)), ch = "c1")
        assertTrue(r.toString(), r.toString().contains("use_max_and_currency"))
        assertEquals("창이 뜨지 않는다", 0, e.presenter.shown)
    }

    @Test fun sameCurrencyLinesShareTheWalletAndDifferentOnesDoNot() {
        val same = run(money("100", "JPY"), second = money("100", "JPY"))
        assertEquals(direct, same.press(shop, money("100", "JPY")))
        assertEquals(direct, same.press(bank, money("100", "JPY")))
        assertEquals(over, same.press(bank, money("1", "JPY")))
        val mixed = run(money("100", "JPY"), second = money("10", "AUD"))
        assertEquals(direct, mixed.press(shop, money("100", "JPY")))
        assertEquals(direct, mixed.press(bank, money("10", "AUD")))
        assertEquals(over, mixed.press(bank, money("0.01", "AUD")))
    }

    @Test fun afterAnIndividualApprovalInAnotherCurrencyThePlanMoneyAsks() {
        val r = run(money("5000", "JPY"))
        assertEquals(otherCurrency, r.press(shop, money("10", "USD")))
        assertTrue(r.press(shop, money("1", "JPY")).first)
    }

    @Test fun homeCurrencyLooksUsualAndOthersUseTheCode() {
        val kr = java.util.Locale.KOREA; val au = java.util.Locale("en", "AU")
        assertEquals("50,000원", money("50000", "KRW").shown(kr, "50,000원"))
        assertEquals("₩50,000", money("50000", "KRW").shown(kr))
        assertEquals("JPY 5,000", money("5000", "JPY").shown(kr))
        assertEquals("$50", money("50", "AUD").shown(au))
        assertEquals("$50.00", money("50.00", "AUD").shown(au))
        assertEquals("$12.5", money("12.5", "AUD").shown(au))
        assertEquals("$999,999,999,999,999.99", money("999999999999999.99", "AUD").shown(au))
        assertEquals("USD 50", money("50", "USD").shown(au))
        assertEquals("KRW 50,000", money("50000", "KRW").shown(au, "50,000원"))
        for (unknown in listOf(null, java.util.Locale(""), java.util.Locale("ko"))) assertEquals("KRW 50,000", money("50000", "KRW").shown(unknown, "50,000원"))
        assertTrue(money("50", "EGP").shown(java.util.Locale.forLanguageTag("ar-EG-u-nu-arab")).any { it in '0'..'9' })
        assertEquals("15.000", MoneyValue.digitsIn("Rp 15.000"))
    }

    @Test fun moreDecimalsThanTheCurrencyHasIsAWrongValue() {
        for ((v, c) in listOf("75.000" to "IDR", "75.000" to "VND", "75.000" to "EUR", "5000.0" to "JPY", "1.2500" to "KWD", "5" to "XAU")) {
            assertNull("$v $c", MoneyValue.parse(v, c))
            assertEquals("$v $c", "pay.max", rejected(JSONObject().put("max", v).put("currency", c))?.key)
        }
        for ((v, c) in listOf("75000" to "IDR", "12.50" to "USD", "12.5" to "USD", "1.250" to "KWD")) {
            assertEquals("$v $c", v, MoneyValue.parse(v, c)!!.amount.toPlainString())
            assertNull("$v $c", rejected(JSONObject().put("max", v).put("currency", c)))
        }
        assertTrue(rejected(JSONObject().put("max", "75.000").put("currency", "IDR"))!!.why.contains("75000"))
        assertEquals(uncountable, run(money("50000", "IDR")).press(shop, MoneyValue.parse("75.000", "IDR")))
    }

    private fun hash(prev: String, o: JSONObject): String {
        val body = JSONObject(o.toString()).apply { remove("h"); remove("p") }.toString()
        return MessageDigest.getInstance("SHA-256").digest((prev + "|" + body).toByteArray()).joinToString("") { "%02x".format(it) }.take(32)
    }

    @Test fun oldLogLinesReadAsWonAndTheChainStillHolds() {
        val f = File.createTempFile("activity", ".log")
        val old = JSONObject().put("t", 1_000L).put("a", "phone_tap").put("o", "ok").put("k", "pay").put("m", 12_000L)
        old.put("p", "").put("h", hash("", old))
        f.writeText(old.toString() + "\n")
        val log = FileActivityLog(f, clock = { 2_000L })
        log.append(ActivityEntry(2_000L, null, "phone_tap", "ok", "pay", money("12.50", "AUD")))
        val rec = log.recent(2)
        assertEquals(MoneyValue(BigDecimal("12.50"), "AUD"), rec[0].money)
        assertEquals(MoneyValue(BigDecimal.valueOf(12_000), "KRW"), rec[1].money)
        assertTrue(log.verifyChain())
        f.delete()
    }
}

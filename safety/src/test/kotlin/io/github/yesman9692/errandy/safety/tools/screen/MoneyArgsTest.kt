package io.github.yesman9692.errandy.safety.tools.screen

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 검수 L-34: 화면 글(amount) 없는 돈은 value가 있어도 금액을 모른다. */
class MoneyArgsTest {
    private fun args(amount: String?) = JSONObject().put("does", "money").put("value", "12.50").put("currency", "USD")
        .apply { if (amount != null) put("amount", amount) }.doesArgs()!!

    @Test fun valueWithoutTheScreenTextIsNotUsed() {
        assertNull(args(null).value)
        assertEquals("12.50", args("$12.50").value!!.amount.toPlainString())
    }
}

package io.github.yesman9692.errandy.safety

import io.github.yesman9692.errandy.contracts.MoneyValue
import java.math.BigDecimal

/** 시험용 원화 값. */
fun krw(v: Number?): MoneyValue? = v?.let { MoneyValue(BigDecimal.valueOf(it.toLong()), "KRW") }

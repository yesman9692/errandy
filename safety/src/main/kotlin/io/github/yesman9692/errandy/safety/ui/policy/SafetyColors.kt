package io.github.yesman9692.errandy.safety.ui.policy

import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.TextView

/**
 * 안전 코어 화면의 색 = **역할 이름 토큰**(설계서 1.2-1·7.5: 색 이름을 직접 쓰지 않는다). 값은 디자인 정본
 * (디자인 문서 3-1절 "B 확정 토큰")을 따르고, 토큰이 바뀌면 이 파일 한 곳만 고친다.
 * 승인 창·계획서·연결 승인 창·맡길 정도·설정 변경 창·허용 목록·보안 설정 화면이 모두 이것을 쓴다.
 */
class SafetyPalette(
    /** 화면 바탕 `bg` */ val bg: Int,
    /** 카드·줄·입력칸 바탕 `card` */ val card: Int,
    /** 카드 테두리·구분선 `line` */ val line: Int,
    /** 본문·제목 `ink` */ val ink: Int,
    /** 설명·참고용 글 `sub` */ val sub: Int,
    /** 주 강조 `acc`(누를 곳·주 단추) */ val acc: Int,
    /** 주 강조 위 글자 `acc-ink` */ val accInk: Int,
    /** 보조 강조 `vio`(안내 배지·주의 상자·일시정지) */ val vio: Int,
    /** 경고 색 `warn`(정지·거절·위험 경고만 — 금융 앱 완화·받는 사람 없는 보내기·계획서의 돈·설치·통화 줄) */ val warn: Int,
    /** 꽉 찬 경고 배지 위 글자(밝게 흰색, 어둡게 짙은 장밋빛) — 바탕 값을 비교해 밤낮을 가르지 않고 팔레트가 직접 갖는다(검수 L-5) */ val onWarn: Int,
) {
    /** 옅은 바탕 4개는 기본 토큰에서 알파로 파생(시안 README 4절): acc 12%·vio 10%·warn 10%·warn 테두리 45%. */
    val accSoft: Int get() = alpha(acc, 0x1F)
    val vioSoft: Int get() = alpha(vio, 0x1A)
    val warnSoft: Int get() = alpha(warn, 0x1A)
    val warnLine: Int get() = alpha(warn, 0x73)

    companion object {
        fun alpha(color: Int, a: Int): Int = (a shl 24) or (color and 0x00FFFFFF)
    }
}

object SafetyColors {
    private fun c(hex: Long): Int = hex.toInt()
    val LIGHT = SafetyPalette(bg = c(0xFFF7F4FD), card = c(0xFFFFFFFF), line = c(0xFFE2DAF2), ink = c(0xFF1A1233), sub = c(0xFF5F5680),
        acc = c(0xFFB4500C), accInk = c(0xFFFFFFFF), vio = c(0xFF6A3FD8), warn = c(0xFFC42F45), onWarn = c(0xFFFFFFFF))
    val DARK = SafetyPalette(bg = c(0xFF120C2B), card = c(0xFF1C1440), line = c(0xFF2E2558), ink = c(0xFFEEE9FF), sub = c(0xFFA79FCC),
        acc = c(0xFFFFB15E), accInk = c(0xFF1B1035), vio = c(0xFFA585FF), warn = c(0xFFFF7A8A), onWarn = c(0xFF2A0B12))

    fun of(ctx: Context): SafetyPalette =
        if ((ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES) DARK else LIGHT
}

/**
 * 중간 창("잠깐 확인", 시안 09 ③·12)의 색 = 역할 이름 토큰(SA-FR-38). 화면 코드에 색 값을 직접 쓰지 않는다.
 * 나머지(창 바탕·"승인하신 것" 카드·구분선·작은 글)는 공용 [SafetyPalette]를 쓴다.
 */
class MidPalette(
    /** 머리 바탕 */ val headBg: Int,
    /** 제목 */ val title: Int,
    /** 안내 글 */ val guide: Int,
    /** "잠깐 확인" 칩 바탕 */ val chipBg: Int,
    /** 칩 글 */ val chipText: Int,
    /** "지금 하려는 것" 바탕 */ val nowBg: Int,
    /** "지금 하려는 것" 테두리 */ val nowLine: Int,
    /** "지금 하려는 것" 이름표·강조 글 */ val nowAccent: Int,
    /** [멈추기] 바탕 */ val stopBg: Int,
    /** [멈추기] 글 */ val stopText: Int,
    /** 남은 시간 막대 */ val bar: Int,
)

object MidColors {
    private fun c(hex: Long): Int = hex.toInt()
    val LIGHT = MidPalette(headBg = c(0xFFFFF1DA), title = c(0xFF1A1233), guide = c(0xFF6E5433), chipBg = c(0xFFFFDFAE), chipText = c(0xFF7A4300),
        nowBg = c(0xFFFFF8EC), nowLine = c(0xFFE9B65F), nowAccent = c(0xFF8A4B00), stopBg = c(0xFF1A1233), stopText = c(0xFFFFFFFF), bar = c(0xFFE0A03C))
    val DARK = MidPalette(headBg = c(0xFF3A2A1C), title = c(0xFFEEE9FF), guide = c(0xFFDCC5A2), chipBg = c(0xFF5C4020), chipText = c(0xFFFFD08A),
        nowBg = c(0xFF2C2030), nowLine = c(0xFF9A6E30), nowAccent = c(0xFFFFC277), stopBg = c(0xFFEEE9FF), stopText = c(0xFF120C2B), bar = c(0xFFFFB15E))

    fun of(ctx: Context): MidPalette =
        if ((ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES) DARK else LIGHT
}

/**
 * 결제·송금 창("마지막 확인", 시안 21 ③·22 ①)의 색 = 역할 이름 토큰. 머리 전체가 진한 보라이고 금액 하나가 가장 크다.
 * 시작 창처럼 보라색 아래 시트라 호박색 중간 창과 한눈에 구분된다(SA-FR-25).
 */
class MoneyPalette(
    /** 머리 바탕 */ val headBg: Int,
    /** 머리 위 제목·칩 글 */ val headText: Int,
    /** 머리 위 안내 글 */ val headSub: Int,
    /** 머리 위 칩 바탕 */ val chipBg: Int,
    /** [화면 보기] 뜬 동안 남는 띠(시안 22 ③) 바탕 */ val stripBg: Int,
    /** 띠 위 글 */ val stripText: Int,
)

object MoneyColors {
    private fun c(hex: Long): Int = hex.toInt()
    val LIGHT = MoneyPalette(headBg = c(0xFF6A3FD8), headText = c(0xFFFFFFFF), headSub = c(0xFFEFE8FF), chipBg = c(0xFF7449DB), stripBg = c(0xFF1A1233), stripText = c(0xFFFFFFFF))
    val DARK = MoneyPalette(headBg = c(0xFF4B2BA6), headText = c(0xFFEEE9FF), headSub = c(0xFFE0D6FF), chipBg = c(0xFF6444C2), stripBg = c(0xFF2E2558), stripText = c(0xFFEEE9FF))

    fun of(ctx: Context): MoneyPalette =
        if ((ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES) DARK else LIGHT
}

/** 승인 창의 허용 단추(시안 28 "가") 바탕. 테두리·글은 `vio`. */
object ApproveColors {
    fun fill(night: Boolean): Int = (if (night) 0xFF2C2257 else 0xFFEDE8FA).toInt()
}

/** 돈 승인 창(시안 27 안 A·27b)의 색. 보랏빛 창과 호박색 창(어긋남·화면 바뀜·금액 없음). */
class PayPalette(
    val headBg: Int, val headText: Int, val headSub: Int,
    /** 카드 테두리 */ val edge: Int,
    /** 금액 글 */ val money: Int,
    /** 남은 시간 막대 */ val bar: Int,
    /** 까닭 줄 */ val whyBg: Int, val whyText: Int,
    /** 주 단추(보라 채움) */ val fill: Int, val fillText: Int,
    /** "화면에 없어요" */ val missing: Int,
    /** 얇은 띠: [멈추기] 테두리, 주 단추 바탕·글 */ val stripLine: Int, val stripFill: Int, val stripFillText: Int,
)

object PayColors {
    private fun c(hex: Long): Int = hex.toInt()

    fun of(night: Boolean, amber: Boolean): PayPalette {
        val p = if (night) SafetyColors.DARK else SafetyColors.LIGHT
        val m = if (night) MidColors.DARK else MidColors.LIGHT
        val edgeAmber = c(0xFFE0A03C)
        return PayPalette(
            headBg = if (amber) m.headBg else if (night) c(0xFF4527A0) else c(0xFF6A3FD8),
            headText = if (amber) m.title else c(0xFFFFFFFF),
            headSub = if (amber) m.guide else c(0xFFEEE7FF),
            edge = if (amber) edgeAmber else p.vio,
            money = if (amber) m.nowAccent else p.ink,
            bar = if (amber) edgeAmber else p.vio,
            whyBg = if (night) c(0xFF4A3420) else c(0xFFFFE9C7),
            whyText = if (night) c(0xFFFFD08A) else c(0xFF7A4300),
            fill = p.vio,
            fillText = if (night) c(0xFF1B1035) else c(0xFFFFFFFF),
            missing = m.nowAccent,
            stripLine = c(0x99FFFFFF), stripFill = c(0xFFFFFFFF), stripFillText = c(0xFF4A25B0),
        )
    }

    /** 맞은 글자 테두리(PM-FR-10). [onButton]: 누를 단추 위의 글자는 바탕이 반대이므로 다른 쪽 색을 쓴다. */
    fun hit(night: Boolean, onButton: Boolean): Int = if (night != onButton) c(0xFFA585FF) else c(0xFF6A3FD8)
}


/**
 * 화면 칠하기: 뷰를 만들 때 역할만 [View.setTag]로 붙이고(`WARN`·`MUTED`·`PRIMARY`·`NOTE`), 다 만든 뒤 [paint]가 토큰 색을 입힌다.
 * 역할이 없는 글자는 `ink`, 단추는 카드 바탕, `PRIMARY` 단추는 주 강조, 입력칸·체크는 강조색 틴트.
 */
object SafetyStyle {
    const val WARN = "role:warn"
    const val MUTED = "role:muted"
    const val PRIMARY = "role:primary"
    const val NOTE = "role:note" // 보조 강조(안내·주의 상자)

    fun paint(root: View, ctx: Context = root.context) {
        val p = SafetyColors.of(ctx)
        root.setBackgroundColor(p.bg)
        walk(root, p)
    }

    /** 화면을 다 칠한 뒤에 나중에 붙이는 줄(목록 항목 등)용: 바탕은 건드리지 않고 그 뷰 아래만 칠한다. */
    fun <T : View> painted(v: T): T { walk(v, SafetyColors.of(v.context)); return v }

    private fun walk(v: View, p: SafetyPalette) {
        when (v) {
            // CompoundButton(체크·스위치)은 Button의 하위 클래스라 먼저 걸러야 단추 모양이 입혀지지 않는다
            is CompoundButton -> { v.setTextColor(if (v.tag == WARN) p.warn else p.ink); v.buttonTintList = ColorStateList.valueOf(if (v.tag == WARN) p.warn else p.acc) }
            is Button -> {
                val primary = v.tag == PRIMARY; val warn = v.tag == WARN
                val d = v.resources.displayMetrics.density
                v.background = GradientDrawable().apply {
                    cornerRadius = 999f * d // 시안: 완전 둥글게
                    setColor(if (primary) p.acc else p.card)
                    setStroke(Math.max(1, d.toInt()), if (warn) p.warn else if (primary) p.acc else p.line) // 시안: 테두리 1dp
                }
                v.setTextColor(if (primary) p.accInk else if (warn) p.warn else p.ink)
            }
            is EditText -> { v.setTextColor(p.ink); v.setHintTextColor(p.sub); v.backgroundTintList = ColorStateList.valueOf(p.acc) }
            is TextView -> v.setTextColor(when (v.tag) { WARN -> p.warn; MUTED -> p.sub; NOTE -> p.vio; else -> p.ink })
        }
        if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i), p)
    }
}

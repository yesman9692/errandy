package io.github.yesman9692.errandy.ui.screens

import android.app.Activity
import android.content.res.ColorStateList
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Space
import io.github.yesman9692.errandy.contracts.UiServices
import io.github.yesman9692.errandy.ui.R
import io.github.yesman9692.errandy.ui.core.Onboarding.AccessPage
import io.github.yesman9692.errandy.ui.core.PermKey
import io.github.yesman9692.errandy.ui.core.UiTexts
import io.github.yesman9692.errandy.ui.platform.Grants
import io.github.yesman9692.errandy.ui.widget.Kit

/**
 * 제한된 설정에 막혔을 때의 그림 안내(시안 43, spec-first-use 3.2). 처음 안내와 [권한 점검]이 같이 쓴다.
 * 여는 곳은 앱 목록·설정 첫 화면·[key]의 설정 화면뿐이다. 풀렸는지는 판정하지 않는다.
 */
internal class AccessHelp(private val kit: Kit, private val texts: UiTexts) {
    private val views = ConnectViews(kit)
    private val pictures = Pictures(kit)

    interface Moves {
        fun appList()
        fun settings()
        fun reopen()
        /** [네, 떴어요]: 푸는 화면으로. 묻는 화면은 처음 안내에만 있다. */
        fun blocked() {}
        /** [아니요, 안 떴어요]. */
        fun notBlocked() {}
        fun stillStuck()
    }

    /**
     * [box]에 [page](ASK·BLOCKED·RETRY·STILL)를 그린다. 돌려주는 것 = 화면 아래에 붙일 단추 칸(없으면 null).
     * 부르는 쪽이 고정하거나 글 끝에 붙인다.
     */
    fun draw(box: LinearLayout, page: AccessPage, key: PermKey, moves: Moves): LinearLayout? = with(kit) {
        val notification = key == PermKey.NOTIFICATION_ACCESS
        fun LinearLayout.into(v: View, top: Int = 12) = addView(v, kit.match(v, top))
        fun add(v: View, top: Int = 12) = box.into(v, top)
        fun LinearLayout.btn(label: Int, style: Kit.Style = Kit.Style.PRIMARY, top: Int = 12, click: () -> Unit) =
            into(pill(texts.get(label), style).apply { setOnClickListener { click() } }, top)
        fun step(n: Int, s: Int) = add(pictures.numberedRow(n, views.bold(texts.get(s))), 12)
        fun panel() = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        fun indent() { (box.getChildAt(box.childCount - 1).layoutParams as LinearLayout.LayoutParams).marginStart = dp(34) }
        when (page) {
            // 묻기만 한다: 까닭·경고·순서는 푸는 화면(BLOCKED)에만(시안 59)
            AccessPage.ASK -> {
                add(title(texts.get(R.string.ui_fs_ask_title)), 18)
                add(body(texts.get(R.string.ui_fs_ask_sub)), 8)
                add(pictures.picture(null, texts.get(R.string.ui_fs_picture)) { into(messages(), 0) }, 14)
                add(small(texts.get(R.string.ui_fs_ask_gray)), 10)
                panel().apply {
                    btn(R.string.ui_fs_ask_yes, top = 12) { moves.blocked() }
                    btn(R.string.ui_fs_ask_no, Kit.Style.OUTLINE, 10) { moves.notBlocked() }
                }
            }
            AccessPage.BLOCKED -> {
                add(title(texts.get(R.string.ui_fs_r1_title)), 18)
                add(body(views.bold(texts.get(R.string.ui_fs_r1_why))), 12)
                add(pictures.picture(null, texts.get(R.string.ui_fs_picture)) {
                    into(blockedList(), 0)
                    into(centered(text("↓", 15f, sub), -2, -2), 6)
                    into(blockedInfo(), 6)
                }, 14)
                step(1, R.string.ui_fs_r1_do_1)
                step(2, R.string.ui_fs_r1_do_2)
                step(3, R.string.ui_fs_r1_do_3)
                panel().apply {
                    btn(R.string.ui_fs_r1_btn, top = 12) { moves.appList() }
                    into(small(views.bold(texts.get(R.string.ui_fs_r1_hand))), 10)
                }
            }
            AccessPage.RETRY -> {
                add(title(texts.get(R.string.ui_fs_r2_title)), 18)
                add(body(views.bold(texts.get(if (notification) R.string.ui_fs_r2_do_alerts else R.string.ui_fs_r2_do))), 12)
                add(pictures.picture(null, texts.get(R.string.ui_fs_picture)) {
                    val lines = buildList {
                        if (!notification) add(texts.get(R.string.ui_fs_pic_installed))
                        add("Errandy")
                        add(texts.get(R.string.ui_fs_pic_switch))
                        add(texts.get(R.string.ui_fs_pic_allow))
                    }
                    lines.forEachIndexed { i, label ->
                        val row = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL }
                        row.addView(pictures.number(i + 1), LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(8) })
                        row.addView(text(label, 14f, ink, 600), LinearLayout.LayoutParams(0, -2, 1f))
                        into(row, if (i == 0) 0 else 12)
                    }
                }, 14)
                panel().apply {
                    btn(if (notification) R.string.ui_fs_r2_btn_alerts else R.string.ui_fs_r2_btn, top = 12) { moves.reopen() }
                    btn(R.string.ui_fs_r2_stuck, Kit.Style.OUTLINE, 10) { moves.stillStuck() }
                }
            }
            AccessPage.STILL -> {
                add(title(texts.get(R.string.ui_fs_r3_title)), 18)
                step(1, if (notification) R.string.ui_fs_r3_1_alerts else R.string.ui_fs_r3_1)
                box.btn(if (notification) R.string.ui_fs_r3_1_btn_alerts else R.string.ui_fs_r3_1_btn, Kit.Style.OUTLINE, 10) { moves.reopen() }
                step(2, R.string.ui_fs_r3_2)
                box.btn(R.string.ui_fs_r3_2_btn, Kit.Style.OUTLINE, 10) { moves.settings() }
                null
            }
            AccessPage.CONSENT, AccessPage.ON -> null
        }
    }

    /** 막는 창 둘을 나란히(폰마다 하나). 단추 이름은 글자로만 두어 눌리는 것처럼 보이지 않게 한다. */
    private fun messages(): View = with(kit) {
        fun bar(end: Int) = View(c).apply { background = shape(line, 3) } to
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(5)).apply { topMargin = dp(10); marginEnd = dp(end) }
        fun message(name: Int, button: Int) = card().apply {
            setPadding(dp(12), dp(12), dp(12), dp(10))
            addView(text(texts.get(name), 14f, ink, 700))
            for ((v, lp) in listOf(bar(0), bar(28))) addView(v, lp)
            // 두 창의 제목 줄 수가 달라도 단추 글은 같은 높이에(빈 View는 남는 자리를 다 차지하므로 Space)
            addView(Space(c), LinearLayout.LayoutParams(1, 0, 1f))
            val b = text(texts.get(button), 13.5f, sub, 600).apply { gravity = Gravity.END }
            addView(b, kit.match(b, 12))
        }
        LinearLayout(c).apply {
            gravity = Gravity.CENTER_VERTICAL
            isBaselineAligned = false
            addView(message(R.string.ui_fs_pic_denied, R.string.ui_fs_pic_denied_btn), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
            // 셋 다 MATCH_PARENT여야 줄 높이가 가장 큰 창을 따른다(하나라도 WRAP이면 창이 그 높이로 찌그러진다)
            addView(text(texts.get(R.string.ui_fs_pic_or), 13f, sub, 600).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(-2, LinearLayout.LayoutParams.MATCH_PARENT).apply { marginStart = dp(8); marginEnd = dp(8) })
            addView(message(R.string.ui_fs_pic_restricted, R.string.ui_fs_pic_restricted_btn), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        }
    }

    /** 그림 위 카드: 앱 목록에서 Errandy. */
    private fun blockedList(): View = with(kit) {
        val card = card()
        val head = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(text(texts.get(R.string.ui_fs_pic_app_list), 14f, sub), LinearLayout.LayoutParams(0, -2, 1f))
        head.addView(ImageView(c).apply { setImageResource(R.drawable.ui_ic_search); imageTintList = ColorStateList.valueOf(sub) }, LinearLayout.LayoutParams(dp(20), dp(20)))
        card.addView(head)
        val row = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL }
        row.addView(pictures.number(1), LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(8) })
        row.addView(text("Errandy", 14f, ink, 700), LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(text("›", 16f, sub))
        card.addView(row, kit.match(row, 10))
        card
    }

    /** 그림 아래 카드: Errandy의 앱 정보. ⋮는 여기에만 그린다. */
    private fun blockedInfo(): View = with(kit) {
        val card = card()
        val head = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(text("← " + texts.get(R.string.ui_fs_pic_app_info), 14f, sub), LinearLayout.LayoutParams(0, -2, 1f))
        head.addView(pictures.number(2), LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(6) })
        head.addView(text("⋮", 20f, ink, 700))
        card.addView(head)
        val menu = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL or Gravity.END }
        menu.addView(pictures.number(3), LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(6) })
        menu.addView(pictures.fake(texts.get(R.string.ui_fs_pic_allow_restricted)))
        card.addView(menu, kit.match(menu, 6))
        card
    }

    companion object {
        /** [key]의 설정 화면을 연다(접근성으로 가는 길은 앞에서 동의를 거쳤다). */
        fun openSettings(a: Activity, services: UiServices, key: PermKey) = Grants.request(a, services, key, consented = true)
    }
}

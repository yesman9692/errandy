package io.github.yesman9692.errandy.safety.tools.screen

import io.github.yesman9692.errandy.safety.tools.Does
import io.github.yesman9692.errandy.contracts.DenyCauses
import org.json.JSONObject

/**
 * 17.2: 확인한 것만 단정한다. `changed`·`moved`는 `true` 아니면 `null`(모름)이고, 엔터는 "보냈다"까지만 말한다.
 */
internal object ScreenOutcome {
    const val PRESS_NOTE = "No change seen yet; the app may still be loading. Read the screen before deciding it failed."
    const val SCROLL_NOTE = "Could not confirm the scroll. Read the screen. If the content is the same, this may be the end of the list."
    const val ENTER_NOTE = "Enter was sent; that does not prove it was submitted. Read the screen. If nothing happened, tap the field first and type in the field that opens."

    /** 27.3: 누른 뒤 첫 읽기가 1초 넘게 걸렸으면 두 번째(0.25초 더 기다려 보기)를 하지 않는다. does=none만 - 돈·보내기 등과 답이 없는 누름은 늘 두 번 읽는다. */
    fun readAgain(firstMs: Long, does: Does?): Boolean = does != Does.NONE || firstMs <= 1000

    /** 누르기·입력의 `changed`. [noNodes]: 견줄 글자 노드가 없다. [enterSent]: 엔터를 보냈다(안내는 그것 하나). */
    fun changed(out: JSONObject, moved: Boolean?, noNodes: Boolean, enterSent: Boolean = false) {
        if (noNodes) out.put("changed", JSONObject.NULL).put("no_nodes", true)
        else out.put("changed", if (moved == true) true else JSONObject.NULL)
        if (enterSent) out.put("note", ENTER_NOTE) else if (!noNodes && moved != true) out.put("note", PRESS_NOTE)
    }

    const val WEB_INDEX_NOTE = "On web screens an index press may do nothing. Check with a screenshot; if the button is visible, tap it with x,y and its visible text (label (none) if that is refused)."
    const val WEB_INDEX_OUT_NOTE = "On web screens an index press may not have registered. Check the result on the screen first; do not press again until you know nothing happened."

    const val WEB_INDEX_CUT_NOTE = "On web screens an index press may do nothing. Check with a screenshot. This page is too large for an x,y press there: if nothing changed, go back, open it again and press before scrolling far, or hand off."

    const val INDEX_NOTE = "Some apps ignore an index press. Check with a screenshot; if nothing happened and the button is visible, tap it with x,y and its visible text (label (none) if that is refused)."
    const val INDEX_OUT_NOTE = "An index press may not have registered. Check the result on the screen first; do not press again until you know nothing happened."

    /** 웹이 아닌 화면에서 번호로 누른 결과(24절). 나가는 누름은 늘, 그 밖은 바뀐 것이 안 보일 때만 붙인다. */
    fun plainIndex(out: JSONObject, outbound: Boolean) {
        if (!outbound && out.opt("changed") == true) return
        val note = if (outbound) INDEX_OUT_NOTE else INDEX_NOTE
        out.put("note", if (out.has("note")) "${out.getString("note")} $note" else note)
    }

    /** 웹에서 번호로 누른 결과에 덧붙인다. [outbound]: 돈·보내기 등 나가는 누름 - 다시 누르라고 하지 않는다. */
    /** [cut]: 그 자리를 다 못 본 화면 - 좌표를 권하지 않는다. */
    fun webIndex(out: JSONObject, outbound: Boolean, cut: Boolean = false) {
        val note = if (outbound) WEB_INDEX_OUT_NOTE else if (cut) WEB_INDEX_CUT_NOTE else WEB_INDEX_NOTE
        out.put("note", if (out.has("note")) "${out.getString("note")} $note" else note)
    }

    /** 스크롤의 `moved`. [sidewaysNote]는 `does`가 없어 획을 긋지 않은 때의 안내(먼저). */
    fun scroll(out: JSONObject, moved: Boolean?, noNodes: Boolean, sidewaysNote: String?) {
        val sure = moved == true && !noNodes
        out.put("moved", if (sure) true else JSONObject.NULL)
        if (noNodes) out.put("no_nodes", true)
        if (sidewaysNote != null) out.put("note", sidewaysNote) else if (!sure && !noNodes) out.put("note", SCROLL_NOTE)
    }

    /** 보냈으면 `enter_sent:true`, 아니면 `submitted:false`. */
    fun enter(out: JSONObject, sent: Boolean): JSONObject = if (sent) out.put("enter_sent", true) else out.put("submitted", false)

    /**
     * 스크롤 동작은 이미 됐는데 대신 긋는 획만 못 한 경우(놓을 자리·대상 문제). 정지·일시정지·막은 앱·보호 화면·승인 거절 등
     * 그 밖의 까닭은 지금처럼 오류다.
     */
    fun strokeOnlyFailed(e: ToolException): Boolean = e.code == ErrorCode.TARGET_CHANGED || e.code == ErrorCode.STALE ||
        e.message == DenyCauses.detail(DenyCauses.OVERLAY_IN_PATH) || e.message == DenyCauses.detail(DenyCauses.OTHER_WINDOW_IN_PATH)
}

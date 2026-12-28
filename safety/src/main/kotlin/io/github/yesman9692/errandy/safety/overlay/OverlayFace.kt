package io.github.yesman9692.errandy.safety.overlay

/** 떠 있는 창 로봇 얼굴의 눈(디자인 정본 13차). 눈은 장식이고 무엇을 했는지는 늘 글 한 줄로 따로 적는다. */
internal enum class OverlayFace {
    WORKING, WAITING, PAUSED, DONE, BLOCKED, STOPPED, THINKING, SLEEPY, ERROR,
    /** 사람 차례(⑥): 사용자를 보는 눈. 디자인 세션이 새 그림을 주기 전에는 기다림 눈을 쓴다. */
    HANDOFF;

    companion object {
        /** 닫을 때 표정: 끝남은 웃는 눈, 시간 초과는 졸린 눈(웃는 눈 금지). */
        fun forClose(kind: CloseKind): OverlayFace = if (kind == CloseKind.DONE) DONE else SLEEPY

        /**
         * 여러 상태가 겹치면: 정지 > 사람 차례(⑥) > 일시정지 > 차단 앱 튕김 > 끝남 > 승인 기다림 > [mood](오류·생각 중·답 기다림·일하는 중).
         * [mood]가 [Mood.DONE]이면 끝남과 같다.
         */
        fun pick(stopped: Boolean, paused: Boolean, blocked: Boolean, done: Boolean, waiting: Boolean, mood: Mood = Mood.WORKING, handoff: Boolean = false): OverlayFace = when {
            stopped -> STOPPED
            handoff -> HANDOFF
            paused -> PAUSED
            blocked -> BLOCKED
            done || mood == Mood.DONE -> DONE
            waiting -> WAITING
            mood == Mood.ERROR -> ERROR
            mood == Mood.THINKING -> THINKING
            mood == Mood.WAITING_REPLY -> SLEEPY
            else -> WORKING
        }
    }
}

/** 떠 있는 창 글 칸의 최대 폭. 단추(특히 정지)는 늘 온전해야 하므로, 화면에서 남는 만큼만 글에 준다(검수 M-1). 단위는 모두 px. */
internal object OverlayWidth {
    fun textMaxPx(screenPx: Int, xPx: Int, facePx: Int, buttonsPx: Int, capPx: Int): Int =
        minOf(capPx, screenPx - xPx - facePx - buttonsPx).coerceAtLeast(0)
}

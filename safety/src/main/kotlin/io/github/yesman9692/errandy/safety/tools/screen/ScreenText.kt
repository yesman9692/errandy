package io.github.yesman9692.errandy.safety.tools.screen

/** 요소 하나: 글자·설명과 모양. [visible]이 거짓이면 화면 밖으로 스크롤된 요소다(신호는 찾되 "읽힘" 개수에는 세지 않는다). */
data class TextNode(
    val text: String = "", val desc: String = "", val className: String = "", val editable: Boolean = false,
    val left: Int = 0, val top: Int = 0, val right: Int = 0, val bottom: Int = 0, val visible: Boolean = true,
    /** 누를 수 있는 단추인가(자기 또는 조상이 클릭 가능, 꺼진 단추도 true). 모르면 null - 시작 승인은 모르면 "단추 없음"으로 본다(SA-FR-143). 판정([judge])은 쓰지 않는다. */
    val clickable: Boolean? = null,
    /** 이 요소가 든 창(모르면 null) - 돈 승인의 글자 대조는 누를 단추의 창만 본다(PM-FR-2). */
    val windowId: Int? = null,
    /** 입력 칸의 힌트 글인가 - 대조에서 뺀다. */
    val hint: Boolean = false,
)

/** [noNodes]: 대상 앱 창은 있는데 요소를 못 가져왔다. [windowId]: 그 앱의 맨 위 창 번호(확인 판정 유지용, 모르면 null). */
class TextScene(val nodes: List<TextNode>, val noNodes: Boolean = false, val windowId: Int? = null)

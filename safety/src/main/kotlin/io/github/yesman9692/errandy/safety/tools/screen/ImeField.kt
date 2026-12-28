package io.github.yesman9692.errandy.safety.tools.screen

/**
 * 0.2.21 M-3: 접근성 입력기(IME) 경로의 칸 구별자. 한 창의 모든 초점 칸이 같은 열쇠이면 다른 칸에 넣은 빈 글자가 "글 쓰는 칸" 상태(D9)를 지운다.
 * 열쇠에 입력 연결의 칸 정보(fieldId·fieldName·inputType·힌트)를 넣고, 칸을 구별할 수 없을 때를 대비해 지금 연결이 입력 때와 같은 칸일 때만 비었는지 읽는다.
 */
object ImeField {
    /** 승인 창 "내용:" 줄에 쓰려고 입력기 경로로 칸 글을 다시 읽을 때 앞뒤로 읽는 글자 수(앞 100자를 보이려는 것이라 넉넉히). */
    const val PREVIEW_READ = 400

    fun discriminator(fieldId: Int, fieldName: String?, inputType: Int, hint: String?): String =
        "$fieldId:${fieldName.orEmpty()}:$inputType:${hint.orEmpty()}"

    fun key(winId: Int, pkg: String, discriminator: String): String = "$winId|ime|$pkg|$discriminator"

    /** 지금 연결의 구별자가 입력 때와 같을 때만 [read]로 비었는지 읽는다. 다르면 null(모름 -> 상태를 풀지 않는 닫힌 쪽). */
    fun emptyIfSame(inputDiscriminator: String, currentDiscriminator: String?, read: () -> Boolean?): Boolean? =
        if (currentDiscriminator != null && currentDiscriminator == inputDiscriminator) read() else null

    /** [emptyIfSame]의 글자 읽기판: 같은 칸일 때만 [read]한다(다르면 null = 모름). 승인 창 "내용:" 줄이 다른 칸의 글을 보이지 않게. */
    fun <T> readIfSame(inputDiscriminator: String, currentDiscriminator: String?, read: () -> T?): T? =
        if (currentDiscriminator != null && currentDiscriminator == inputDiscriminator) read() else null

    /** 비밀번호 칸인가(InputType 값 그대로: 글자 0x1 + 비밀번호 0x80·보이는 비밀번호 0x90·웹 비밀번호 0xe0, 숫자 0x2 + 숫자 비밀번호 0x10). 승인 창 "내용:" 미리보기에서 뺀다. */
    fun isPasswordInput(inputType: Int): Boolean {
        val cls = inputType and 0xf
        val variation = inputType and 0xff0
        return (cls == 0x1 && (variation == 0x80 || variation == 0x90 || variation == 0xe0)) || (cls == 0x2 && variation == 0x10)
    }

    /** 입력기 경로의 빈 글자 입력은 칸 상태를 지우는 근거로 쓰지 않는다(같은 칸인지 확신할 수 없다). 풀림은 보낸 뒤 emptyCheck로만. */
    fun clearsState(textEmpty: Boolean, append: Boolean): Boolean = false
}

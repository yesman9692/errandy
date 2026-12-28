package io.github.yesman9692.errandy.safety.ui.policy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** spec-first-use 5절: 확인 창을 바로 띄워도 저장 길은 [저장] 단추와 같은 하나뿐이다. */
class LevelConfirmNowTest {
    private val src = File("src/main/kotlin/io/github/yesman9692/errandy/safety/ui/policy/LevelActivity.kt").readText()

    @Test fun `it only presses save once, never on a restored screen`() {
        assertTrue(src.contains("if (savedInstanceState == null && confirmNow() && draft.dirty) content.post { if (!isFinishing) onSave() }"))
        // 처음 안내 표시는 저장을 부르는 곳과 취소 뒤 닫기에만 쓴다
        assertEquals(3, Regex(Regex.escape("confirmNow()")).findAll(src).count())
        assertTrue(src.contains("if (!ok) { if (confirmNow()) finish(); return@confirmAndApply }"))
    }
}

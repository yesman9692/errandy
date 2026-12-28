package io.github.yesman9692.errandy.safety.text

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** SA-AC-109: 화면에 보이는 글에 옛 애칭이 0개다. 이름(키)과 코드 값 `randy`는 그대로 둔다. */
class AppNameTest {
    @Test fun noOldNicknameInVisibleStrings() {
        val files = File("..").listFiles()!!.map { File(it, "src/main/res") }.filter { it.isDirectory }
            .flatMap { res -> res.listFiles()!!.filter { it.name.startsWith("values") }.flatMap { it.listFiles()!!.toList() } }
        assertTrue("문구 파일을 못 찾음", files.size > 10)
        val item = Regex("<(?:string|item)\b[^>]*>(.*?)</(?:string|item)>", RegexOption.DOT_MATCHES_ALL)
        val old = Regex("랜디|randy", RegexOption.IGNORE_CASE)
        val hits = files.flatMap { f -> item.findAll(f.readText()).filter { old.containsMatchIn(it.groupValues[1]) }.map { "${f.path}: ${it.groupValues[1]}" }.toList() }
        assertEquals(emptyList<String>(), hits)
    }
}

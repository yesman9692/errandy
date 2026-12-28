package io.github.yesman9692.errandy.safety.text

import io.github.yesman9692.errandy.safety.SafetyLocale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * tester 보강(FR-006·5.7): 언어가 바뀔 때 이름을 다시 붙이는 알림 채널 목록([SafetyLocale.CHANNELS])이 `:safety` 안에서 실제로 만드는 채널과 어긋나지 않는다.
 * 새 채널을 만들고 목록에 넣지 않으면(영어 폰에서 옛 이름이 남는다) 여기서 걸린다. 채널 생성 줄 수와 id 상수를 소스에서 센다.
 */
class LocaleHookCoverageTest {
    private val main = File("src/main/kotlin")

    @Test fun `FR-006 모듈 안에서 만드는 알림 채널은 전부 언어 전환 목록에 있다`() {
        val sources = main.walkTopDown().filter { it.isFile && it.extension == "kt" && it.name != "LocaleHook.kt" && it.name != "AlertChannel.kt" }.toList()
        val created = sources.flatMap { f -> Regex("""NotificationChannel\(\s*([A-Za-z_".]+)\s*,""").findAll(f.readText()).map { it.groupValues[1] }.toList() }
        val listed = SafetyLocale.CHANNELS.map { it.first }
        assertEquals("만드는 채널 생성 호출 $created vs 목록 $listed", created.size, listed.size)
        // 진동 모드의 조용한 통로(AlertChannel)는 원래 통로에서 갈라진 것이라 위에서 세지 않는다. 대신 목록을 돌며 이름을 다시 붙인다
        assertTrue("조용한 통로의 이름도 바꿔야 한다", File(main, "io/github/yesman9692/errandy/safety/LocaleHook.kt").readText().contains("AlertChannel.rename("))
        // 목록의 id가 소스에 실제로 있다(오타로 죽은 항목이 아니다)
        val all = sources.joinToString("\n") { it.readText() }
        for (id in listed) assertTrue("채널 id '$id' 의 정의가 소스에 없다", all.contains("\"$id\""))
    }
}

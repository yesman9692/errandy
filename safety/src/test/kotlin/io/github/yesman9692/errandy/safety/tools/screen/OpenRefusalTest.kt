package io.github.yesman9692.errandy.safety.tools.screen

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/** 실기 보완 6: Claude에게는 없음(app_not_found)·허용 안 함(app_blocked)만, 폰 로컬 기록에는 실제 사유와 앱 이름. */
class OpenRefusalTest {
    private val lines = ArrayList<String>()
    @Before fun setUp() { lines.clear(); ClickAudit.sink = { lines += it }; ClickAudit.redact = { it } }
    @After fun tearDown() { ClickAudit.sink = null }

    @Test fun reasonsAreDistinguished() {
        val prot = { p: String -> p == "com.protected.x" }
        val fin = { p: String -> p == "com.kbstar.kbbank" }
        assertEquals(OpenRefusal.NOT_INSTALLED, OpenRefusal.reason(null, prot, fin))
        assertEquals(OpenRefusal.PROTECTED, OpenRefusal.reason("com.protected.x", prot, fin))
        assertEquals(OpenRefusal.BLOCKED_POLICY, OpenRefusal.reason("com.kbstar.kbbank", prot, fin))
        assertEquals(OpenRefusal.NOT_ALLOWED, OpenRefusal.reason("com.new.app", prot, fin))
        assertEquals("보호가 금융보다 먼저", OpenRefusal.PROTECTED, OpenRefusal.reason("com.protected.x", prot) { true })
    }

    /** 2026-12-26 결정: 정확히 맞는 막힌 앱만 "있지만 허용 안 함"이다. */
    @Test fun onlyAnExactNameOfABlockedAppSaysBlocked() {
        val apps = listOf(AppMatch.Cand("com.kbstar.kbbank", listOf("KB스타뱅킹")), AppMatch.Cand("com.kakao.talk", listOf("카카오톡")))
        fun ask(q: String) = AppMatch.resolve(q, apps) { it != "com.kbstar.kbbank" } as AppMatch.Result.NotFound
        for (q in listOf("KB스타뱅킹", "kb스타뱅킹", "com.kbstar.kbbank")) assertTrue(q, ask(q).exact && ask(q).blockedPkg == "com.kbstar.kbbank")
        for (q in listOf("뱅킹", "KB", "스타")) assertFalse(q, ask(q).exact)
        assertEquals(null, ask("카카오캘린더").blockedPkg)
    }

    @Test fun refusalLineCarriesReasonAndNameButIsCleaned() {
        ClickAudit.recordRefusedOpen("은행\n앱 " + "가".repeat(100), OpenRefusal.BLOCKED_POLICY, "KB스타뱅킹")
        val l = lines.single()
        assertTrue(l, l.startsWith("OPEN_APP_REFUSED reason=blocked_policy query="))
        assertTrue(l.contains("app=KB스타뱅킹"))
        assertFalse("줄바꿈 없음", l.contains("\n"))
        assertTrue("질의는 40자까지", l.substringAfter("query=").substringBefore(" app=").length <= 40)
    }

    @Test fun notInstalledHasNoAppName() {
        ClickAudit.recordRefusedOpen("없는앱", OpenRefusal.NOT_INSTALLED, null)
        assertEquals("OPEN_APP_REFUSED reason=not_installed query=없는앱", lines.single())
    }

    /**
     * 폰 로컬 기록(click_audit.log)은 PC로 나가는 길에 닿지 않는다: PC로 가는 코드(:mcp·:tunnel·:auth, :safety의 core와 Dispatcher)가 이 파일·기록 객체를 만지지 않는다.
     * (나중에 폰 안에서 사람이 보는 화면이 이 파일을 읽어도 이 시험은 깨지지 않는다 - PC로 가는 쪽만 본다.)
     */
    @Test fun clickAuditLogIsNotTouchedByPcBoundCode() {
        val repo = File("..").canonicalFile
        assertTrue("저장소 루트를 못 찾으면 이 시험이 아무것도 검사하지 못한다: $repo", File(repo, "safety/src/main").isDirectory)
        val pcBound = ArrayList<File>()
        for (m in listOf("mcp", "tunnel", "auth")) File(repo, "$m/src/main").walkTopDown().filter { it.extension == "kt" }.forEach { pcBound += it }
        File(repo, "safety/src/main/kotlin/io/github/yesman9692/errandy/safety/core").walkTopDown().filter { it.extension == "kt" }.forEach { pcBound += it }
        pcBound += File(repo, "safety/src/main/kotlin/io/github/yesman9692/errandy/safety/tools/Dispatcher.kt")
        assertTrue(pcBound.size > 5)
        val hits = ArrayList<String>()
        for (f in pcBound) f.readLines().forEachIndexed { i, line ->
            if (line.contains("click_audit") || line.contains("clickLog") || line.contains("ClickAudit")) hits += "${f.name}:${i + 1}"
        }
        assertTrue("PC로 가는 코드가 폰 로컬 기록을 만진다: $hits", hits.isEmpty())
    }
}

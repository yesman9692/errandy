package io.github.yesman9692.errandy.tunnel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 네이티브 라이브러리를 불러오는 것은 클래스 초기화다. ngrok을 고르기([NgrokEngine.run]) 전에는 초기화하지 않아야 한다. */
object ShellLoad { @Volatile var loaded = 0 }
interface FakeNgrokListener
object FakeNgrokShell {
    init { ShellLoad.loaded++ }
    @JvmStatic fun run(port: Long, token: ByteArray, listener: FakeNgrokListener): String = "closed"
    @JvmStatic fun close() {}
}

class NgrokLazyLoadTest {
    private val names = "io.github.yesman9692.errandy.tunnel."

    @Test fun `만들기 · 목록 판단 · 닫기는 불러오지 않고 열 때 불러온다`() {
        val engine = GomobileNgrokEngine(names + "FakeNgrokShell", names + "FakeNgrokListener")
        assertTrue(engine.available())
        engine.close()
        assertEquals(0, ShellLoad.loaded)
        assertEquals("closed", engine.run(1, ByteArray(1), object : NgrokEvents {
            override fun onReady(url: String) {}
            override fun onState(state: String) {}
            override fun onTraffic(requests: Long, bytesIn: Long, bytesOut: Long) {}
        }))
        assertEquals(1, ShellLoad.loaded)
    }

    @Test fun `라이브러리 파일이나 클래스가 없으면 카드를 보이지 않는다`() {
        assertFalse(GomobileNgrokEngine(names + "FakeNgrokShell", names + "FakeNgrokListener", libraryPresent = { false }).available())
        assertFalse(GomobileNgrokEngine("no.such.Shell", "no.such.Listener").available())
    }
}

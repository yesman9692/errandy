package io.github.yesman9692.errandy.safety.policy

import io.github.yesman9692.errandy.contracts.ErrorCodes
import io.github.yesman9692.errandy.safety.tools.Dispatcher
import io.github.yesman9692.errandy.safety.tools.PhoneTool
import io.github.yesman9692.errandy.safety.tools.PolicyGate
import io.github.yesman9692.errandy.safety.tools.Tier
import io.github.yesman9692.errandy.safety.tools.ToolResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong

/** 읽기끼리는 온 순서대로, 화면을 바꾸는 명령은 바로 busy. */
class QueuedReadsTest {
    /** 시작과 끝을 시험이 정하는 도구. */
    private class Held(override val name: String, val log: MutableList<String>) : PhoneTool {
        override val tier = Tier.DIRECT
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        override suspend fun run(args: JSONObject, policy: PolicyGate): ToolResult {
            log += args.optString("tag", name); started.complete(Unit); finish.await()
            return ToolResult(true, JSONObject())
        }
    }

    private class Rig {
        val e = Env()
        val now = AtomicLong(0)
        val log = CopyOnWriteArrayList<String>()
        val disp = Dispatcher(e.engine, { e.tools[it] }, clock = { now.get() })
        fun held(name: String) = Held(name, log).also { e.tools[name] = it }
        suspend fun call(cmd: String, tag: String = cmd): String =
            disp.handle(JSONObject().put("id", 1).put("cmd", cmd).put("args", JSONObject().put("tag", tag))).let { if (it.getBoolean("ok")) "ok" else it.optString("error") }
        fun CoroutineScope.send(cmd: String, tag: String = cmd): Deferred<String> = async(Dispatchers.IO) { call(cmd, tag) }
        /** 줄에 서거나 답이 나올 틈. */
        suspend fun settle() = delay(150)
    }

    private fun run(block: suspend CoroutineScope.(Rig) -> Unit) = runBlocking { withTimeout(10_000) { block(Rig()) } }

    @Test fun `Q1 a screen read waits out a 15 second wait and then runs`() = run { r -> with(r) {
        val first = held("phone_wait"); val read = held("phone_read_screen"); read.finish.complete(Unit)
        val a = send("phone_wait"); first.started.await()
        val b = send("phone_read_screen"); settle()
        now.addAndGet(15_000); settle()
        assertFalse(b.isCompleted); assertFalse(read.started.isCompleted)
        first.finish.complete(Unit)
        assertEquals("ok", a.await()); assertEquals("ok", b.await())
    } }

    @Test fun `a read gives up after 35 seconds`() = run { r -> with(r) {
        val first = held("phone_wait"); held("phone_read_screen")
        val a = send("phone_wait"); first.started.await()
        val b = send("phone_read_screen"); settle()
        now.addAndGet(Dispatcher.READ_WAIT_MS)
        assertEquals(ErrorCodes.BUSY, b.await())
        first.finish.complete(Unit); assertEquals("ok", a.await())
    } }

    @Test fun `Q2 waiting reads run in the order they came and a fourth is busy`() = run { r -> with(r) {
        val first = held("phone_wait"); val read = held("phone_read_screen"); read.finish.complete(Unit)
        val a = send("phone_wait"); first.started.await()
        val rest = listOf("1", "2", "3").map { t -> send("phone_read_screen", t).also { settle() } }
        assertEquals(ErrorCodes.BUSY, call("phone_read_screen", "4"))
        first.finish.complete(Unit)
        (rest + a).forEach { assertEquals("ok", it.await()) }
        assertEquals(listOf("phone_wait", "1", "2", "3"), log.toList())
    } }

    @Test fun `Q3 a press overlapping a read is busy at once both ways`() = run { r -> with(r) {
        val read = held("phone_read_screen"); val tap = held("phone_tap")
        val a = send("phone_read_screen"); read.started.await()
        assertEquals(ErrorCodes.BUSY, call("phone_tap"))
        read.finish.complete(Unit); a.await()
        val b = send("phone_tap"); tap.started.await()
        assertEquals(ErrorCodes.BUSY, call("phone_read_screen"))
        tap.finish.complete(Unit); assertEquals("ok", b.await())
    } }

    @Test fun `Q4 a cancelled waiter does not hold up the next read`() = run { r -> with(r) {
        val first = held("phone_wait"); val read = held("phone_read_screen"); read.finish.complete(Unit)
        val a = send("phone_wait"); first.started.await()
        val b = send("phone_read_screen", "gone"); settle()
        val c = send("phone_read_screen", "next"); settle()
        b.cancelAndJoin()
        first.finish.complete(Unit)
        assertEquals("ok", a.await()); assertEquals("ok", c.await())
        assertEquals(listOf("phone_wait", "next"), log.toList())
    } }

    @Test fun `Q5 stopping ends the waiting reads`() = run { r -> with(r) {
        val first = held("phone_wait"); held("phone_read_screen")
        val a = send("phone_wait"); first.started.await()
        val b = send("phone_read_screen"); settle()
        e.engine.stopNow()
        assertEquals(ErrorCodes.STOPPED_BY_USER, b.await())
        first.finish.complete(Unit); a.await()
        assertTrue("phone_read_screen" !in log)
    } }
}

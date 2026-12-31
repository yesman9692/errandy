package io.github.yesman9692.errandy.safety.policy

import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

/**
 * 앱 허용 기간(alpha.5 16번, docs/spec-alpha5.md 5.7). 기간은 **사람만** 고른다 - MCP 인자가 없고, 승인 창(또는 앱 목록 화면)에서 고른 값이 여기로 온다.
 * [TASK] 이번 작업만 · [TODAY] 오늘 자정까지(최대 24시간) · [ALWAYS] 계속(지금까지의 영구 허용).
 */
enum class AllowScope(val word: String) {
    TASK("task"), TODAY("today"), ALWAYS("always");
    companion object { fun of(word: String?): AllowScope? = values().firstOrNull { it.word == word } }
}

/**
 * 작업 번호 장부(alpha.5 16번). "작업" = 작은 창이 뜬 작업 한 번([io.github.yesman9692.errandy.safety.overlay.WorkSession.active]이 꺼졌다 켜지는 사이).
 * 임시 허용("이번 작업만")은 작업 번호에 묶이고, **읽을 때** 지금 작업과 같은지 본다 - 타이머에 기대지 않는다.
 *
 * - 번호는 프로세스마다 새로 정한 무작위 글자가 들어 있다: 앱 프로세스가 다시 뜨면 번호 모양이 달라져 옛 허용이 되살아나지 않는다(재시작 뒤 1번부터 세는 카운터는 옛 번호와 겹친다).
 * - 작업 밖에서 허용하면 "대기 번호"를 만들고 5분 시계를 건다. 5분 안에 첫 작업이 시작되면 그 번호를 이어받고, 아니면 허용이 끝난다.
 * - 순수 클래스(안드로이드 없음): 시계는 주입한다.
 */
class TaskLedger(
    private val elapsed: () -> Long = { System.nanoTime() / 1_000_000L },
    private val processTag: String = UUID.randomUUID().toString().take(12),
) {
    companion object { const val PENDING_MS = 5 * 60_000L }

    private val lock = Any()
    private var seq = 0L
    private var current: String? = null
    private var pending: String? = null
    private var pendingUntil = 0L
    private var ended = 0L
    private var startedAt = 0L
    /** 작업 번호가 사라진 뒤(작업 끝·정지·finish) 한 번 부른다(락 밖). 임시 허용 장부가 만료를 정리하고 캐시를 새로 고친다. */
    @Volatile var onTaskBoundary: (() -> Unit)? = null

    private fun newId() = "$processTag:${++seq}"

    /** 작업이 켜졌다(false -> true). 대기 번호가 5분 안이면 이어받는다. */
    fun taskStarted() = synchronized(lock) {
        if (current != null) return@synchronized
        val p = pending
        current = if (p != null && elapsed() < pendingUntil) p else newId()
        startedAt = elapsed()
        pending = null
    }

    /** 작업이 꺼졌다(정지·finish·시간 초과·끊김 어느 쪽이든). 지금 번호와 대기 번호를 지운다. */
    fun taskEnded() {
        val had = synchronized(lock) { val h = current != null || pending != null; if (current != null) ended++; current = null; pending = null; h }
        if (had) try { onTaskBoundary?.invoke() } catch (_: Exception) {}
    }

    /** 지금 허용에 묶을 번호: 작업 중이면 지금 번호, 아니면 대기 번호(없으면 새로 만들고 5분 시계). */
    fun idForGrant(): String = synchronized(lock) {
        current?.let { return@synchronized it }
        val p = pending
        if (p != null && elapsed() < pendingUntil) return@synchronized p
        newId().also { pending = it; pendingUntil = elapsed() + PENDING_MS }
    }

    /** [id]가 지금도 살아 있는 작업(또는 5분 안의 대기 번호)인가. 모르는 번호·null은 false(닫힌 쪽). */
    fun isLive(id: String?): Boolean = synchronized(lock) {
        if (id == null) return@synchronized false
        id == current || (current == null && id == pending && elapsed() < pendingUntil)
    }

    fun currentId(): String? = synchronized(lock) { current }

    /** 지금 자리: 작업 번호(밖이면 null), 지금까지 끝난 작업의 수, 이 작업이 시작한 때(밖이면 지금). */
    data class Mark(val id: String?, val ended: Long, val since: Long)
    fun mark(): Mark = synchronized(lock) { Mark(current, ended, if (current != null) startedAt else elapsed()) }
    fun now(): Long = elapsed()
}

/** 임시 허용 기록 하나. */
data class TempGrant(val scope: AllowScope, val grantedWall: Long, val untilWall: Long?, val untilElapsed: Long?, val bootCount: Int, val taskId: String?)

/**
 * 임시 허용 저장·판정(alpha.5 16번). 영구 허용(`K_ALLOWED`·`K_FIN_ALLOWED`)과 **따로** 저장하고, 유효한지는 [isValid]가 **읽는 순간** 판정한다.
 * 기록이 깨졌으면(형식 오류) 어느 앱도 유효하지 않다(닫힌 쪽). 만료를 처음 발견한 순간 기록을 지우고 [onExpired]를 **한 번**(락 밖에서) 부른다.
 *
 * 유효 조건: 부팅 횟수가 같다 ∧ ([TASK] 작업 번호가 살아 있다 | [TODAY] 지금 시각이 끝 시각 전 ∧ 허용 뒤 지난 시간(elapsed)이 상한 안).
 * "오늘만"은 폰 시간 자정까지 + 허용 순간부터 24시간 상한(elapsedRealtime) - 시계를 뒤로 돌려도 상한 안에서만 늘어난다.
 */
class TempAllowStore(
    private val store: KeyValueStore,
    val tasks: TaskLedger = TaskLedger(),
    private val wall: () -> Long = System::currentTimeMillis,
    private val elapsed: () -> Long = { System.nanoTime() / 1_000_000L },
    /** `Settings.Global.BOOT_COUNT`. 못 읽으면 null - 그러면 허용이 만들어지지도 유효하지도 않다. */
    private val bootCount: () -> Int? = { null },
    private val zone: () -> ZoneId = { ZoneId.systemDefault() },
) {
    companion object {
        const val K_TEMP_ALLOWED = "al.temp_allowed"
        const val DAY_CAP_MS = 24L * 60 * 60 * 1000
    }

    private val lock = Any()
    private var cacheRaw: String? = null
    private var cacheMap: Map<String, TempGrant> = emptyMap()

    /** 만료가 발견됐을 때(락 밖, 한 번에 한 묶음): 만료된 패키지들. BlockListStore가 onChanged와 폰 기록으로 잇는다. */
    @Volatile var onExpired: ((List<String>) -> Unit)? = null
    /** 허용이 만들어졌다(폰 로컬 기록용, 락 밖). */
    @Volatile var onGranted: ((List<String>, AllowScope) -> Unit)? = null
    /** "오늘만" 허용이 끝날 때 한 번 정리하도록 예약하는 곳(보조 - 판정은 늘 읽을 때 한다). 기본 없음. */
    @Volatile var scheduler: ((delayMs: Long, run: () -> Unit) -> Unit)? = null

    init { tasks.onTaskBoundary = { sweep() } }

    /** 저장된 기록을 읽는다. 깨졌으면 null(닫힌 쪽: 아무것도 유효하지 않다). */
    private fun load(): Map<String, TempGrant>? = synchronized(lock) {
        val raw = try { store.getString(K_TEMP_ALLOWED) } catch (e: StoreCorruptException) { return@synchronized null } ?: return@synchronized emptyMap()
        if (raw == cacheRaw) return@synchronized cacheMap
        val m = try { parse(raw) } catch (e: Exception) { return@synchronized null }
        cacheRaw = raw; cacheMap = m
        m
    }

    private fun parse(raw: String): Map<String, TempGrant> {
        val o = JSONObject(raw)
        val out = LinkedHashMap<String, TempGrant>()
        for (k in o.keys()) {
            val g = o.getJSONObject(k)
            val scope = AllowScope.of(g.getString("s"))?.takeIf { it != AllowScope.ALWAYS } ?: throw IllegalArgumentException("scope")
            out[k] = TempGrant(scope, g.getLong("gw"), if (g.has("uw")) g.getLong("uw") else null, if (g.has("ue")) g.getLong("ue") else null, g.getInt("bc"), if (g.has("t")) g.getString("t") else null)
        }
        return out
    }

    private fun write(m: Map<String, TempGrant>) = synchronized(lock) {
        val o = JSONObject()
        for ((k, g) in m) o.put(k, JSONObject().put("s", g.scope.word).put("gw", g.grantedWall).put("bc", g.bootCount)
            .also { j -> g.untilWall?.let { j.put("uw", it) }; g.untilElapsed?.let { j.put("ue", it) }; g.taskId?.let { j.put("t", it) } })
        val raw = o.toString()
        store.putString(K_TEMP_ALLOWED, raw)
        cacheRaw = raw; cacheMap = LinkedHashMap(m)
    }

    private fun valid(g: TempGrant): Boolean {
        val boot = try { bootCount() } catch (_: Exception) { null } ?: return false
        if (g.bootCount != boot) return false
        return when (g.scope) {
            AllowScope.TASK -> tasks.isLive(g.taskId)
            AllowScope.TODAY -> {
                val uw = g.untilWall ?: return false
                val ue = g.untilElapsed ?: return false
                wall() < uw && elapsed() < ue
            }
            AllowScope.ALWAYS -> false
        }
    }

    /** 이 패키지(정규화된 이름)가 지금 임시 허용 중인가. 만료를 발견하면 지우고 알린다. */
    fun isValid(pkg: String): Boolean {
        val m = load() ?: return false
        val g = m[pkg] ?: return false
        if (valid(g)) return true
        expire(listOf(pkg))
        return false
    }

    /** 지금 유효한 임시 허용(앱 목록 화면 표시용). 만료된 것은 정리한다. */
    fun valid(): Map<String, TempGrant> {
        val m = load() ?: return emptyMap()
        val (ok, bad) = m.entries.partition { valid(it.value) }
        if (bad.isNotEmpty()) expire(bad.map { it.key })
        return ok.associate { it.key to it.value }
    }

    /** 허용을 만든다(느슨해지는 변경 - 호출자가 이미 사람의 생체 창을 지났다). 이미 영구 허용 중인 패키지에는 만들지 않는 것은 호출자 몫. */
    fun grant(pkgs: Collection<String>, scope: AllowScope) {
        require(scope != AllowScope.ALWAYS)
        if (pkgs.isEmpty()) return
        val boot = try { bootCount() } catch (_: Exception) { null } ?: -1 // 부팅 횟수를 못 읽으면 어긋나는 값 - 허용이 만들어져도 유효하지 않다
        val nowW = wall(); val nowE = elapsed()
        val base = load() ?: emptyMap() // 기록이 깨졌으면 새로 시작한다(옛 허용은 이미 무효였다)
        val m = LinkedHashMap(base)
        var untilE: Long? = null
        for (p in pkgs) {
            m[p] = when (scope) {
                AllowScope.TASK -> TempGrant(scope, nowW, null, null, boot, tasks.idForGrant())
                else -> {
                    val endWall = Instant.ofEpochMilli(nowW).atZone(zone()).toLocalDate().plusDays(1).atStartOfDay(zone()).toInstant().toEpochMilli()
                    val cap = minOf(DAY_CAP_MS, endWall - nowW).coerceAtLeast(0L)
                    untilE = nowE + cap
                    TempGrant(scope, nowW, endWall, nowE + cap, boot, null)
                }
            }
        }
        write(m)
        untilE?.let { ue -> scheduler?.invoke((ue - nowE).coerceAtLeast(0L) + 50L) { sweep() } }
        try { onGranted?.invoke(pkgs.toList(), scope) } catch (_: Exception) {}
    }

    /** 임시 기록을 지운다(영구 허용으로 바꾸거나 끄거나 deny_apps). 알림 없이 조용히(호출자가 이미 목록 변경을 알린다). */
    fun clear(pkgs: Collection<String>) {
        val m = load() ?: run { synchronized(lock) { store.putString(K_TEMP_ALLOWED, "{}"); cacheRaw = null }; return }
        if (pkgs.none { it in m }) return
        write(m.filterKeys { it !in pkgs })
    }

    /** [plan]이 만든 쓸 글과 쓴 뒤에 할 일. */
    class TempPlan internal constructor(val raw: String, internal val map: Map<String, TempGrant>, internal val grantedPkgs: List<String>, internal val scope: AllowScope?, internal val untilDelayMs: Long?)

    /**
     * 저장은 하지 않고 "이렇게 바뀐다"를 글로 만든다(앱 허용 저장이 다른 키와 함께 한 번에 쓰려고). 지금 기록에서 [removeKeys]를 빼고 [grantPkgs]를 [scope]로 더한다.
     * 쓰기가 성공한 뒤에 [committed]를 부른다.
     */
    fun plan(removeKeys: Collection<String>, grantPkgs: Collection<String>, scope: AllowScope): TempPlan {
        val m = LinkedHashMap((load() ?: emptyMap()).filterKeys { it !in removeKeys })
        val boot = try { bootCount() } catch (_: Exception) { null } ?: -1
        val nowW = wall(); val nowE = elapsed()
        var delay: Long? = null
        if (grantPkgs.isNotEmpty()) {
            require(scope != AllowScope.ALWAYS)
            for (p in grantPkgs) m[p] = when (scope) {
                AllowScope.TASK -> TempGrant(scope, nowW, null, null, boot, tasks.idForGrant())
                else -> {
                    val endWall = Instant.ofEpochMilli(nowW).atZone(zone()).toLocalDate().plusDays(1).atStartOfDay(zone()).toInstant().toEpochMilli()
                    val cap = minOf(DAY_CAP_MS, endWall - nowW).coerceAtLeast(0L)
                    delay = cap.coerceAtLeast(0L) + 50L
                    TempGrant(scope, nowW, endWall, nowE + cap, boot, null)
                }
            }
        }
        val o = JSONObject()
        for ((k, g) in m) o.put(k, JSONObject().put("s", g.scope.word).put("gw", g.grantedWall).put("bc", g.bootCount)
            .also { j -> g.untilWall?.let { j.put("uw", it) }; g.untilElapsed?.let { j.put("ue", it) }; g.taskId?.let { j.put("t", it) } })
        return TempPlan(o.toString(), m, grantPkgs.toList(), if (grantPkgs.isEmpty()) null else scope, delay)
    }

    /** [plan]의 글이 저장소에 실제로 쓰였다: 캐시를 맞추고 정리 예약·기록을 건다. */
    fun committed(p: TempPlan) {
        synchronized(lock) { cacheRaw = p.raw; cacheMap = LinkedHashMap(p.map) }
        p.untilDelayMs?.let { d -> scheduler?.invoke(d) { sweep() } }
        if (p.grantedPkgs.isNotEmpty() && p.scope != null) try { onGranted?.invoke(p.grantedPkgs, p.scope) } catch (_: Exception) {}
    }

    /** 만료된 허용을 모두 정리한다. 하나라도 있었으면 한 번만 알린다. */
    fun sweep() {
        val m = load() ?: return
        val bad = m.entries.filter { !valid(it.value) }.map { it.key }
        if (bad.isNotEmpty()) expire(bad)
    }

    private fun expire(pkgs: List<String>) {
        val gone = synchronized(lock) {
            val m = (load() ?: return) // 기록이 깨졌으면 지울 것도 알릴 것도 없다
            val remove = pkgs.filter { it in m }
            if (remove.isEmpty()) return
            write(m.filterKeys { it !in remove })
            remove
        }
        try { onExpired?.invoke(gone) } catch (_: Exception) {}
    }
}

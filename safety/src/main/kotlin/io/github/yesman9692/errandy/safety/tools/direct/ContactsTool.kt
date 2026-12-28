package io.github.yesman9692.errandy.safety.tools.direct

import android.net.Uri
import android.provider.ContactsContract.CommonDataKinds.Phone
import io.github.yesman9692.errandy.safety.direct.DirectArgs
import io.github.yesman9692.errandy.safety.R
import io.github.yesman9692.errandy.safety.direct.DirectEnv
import io.github.yesman9692.errandy.safety.direct.DirectToolException
import io.github.yesman9692.errandy.safety.tools.PolicyGate
import io.github.yesman9692.errandy.safety.tools.Risk
import io.github.yesman9692.errandy.safety.tools.ToolResult
import org.json.JSONArray
import org.json.JSONObject

/** 하루(폰 로컬 날짜) 조회 횟수 상한. 프로세스가 다시 뜨면 0부터라 PC 쪽에서 쓸 수 있는 방법은 아니다(L-16). */
class DailyLimiter(private val limit: Int, private val today: () -> Long = { java.time.LocalDate.now().toEpochDay() }) {
    private var day = Long.MIN_VALUE
    private var used = 0

    @Synchronized
    fun tryAcquire(): Boolean {
        val d = today()
        if (d != day) { day = d; used = 0 }
        if (used >= limit) return false
        used++
        return true
    }
}

/** 연락처 한 사람(이름 + 번호 목록). */
class ContactRow(val name: String, val numbers: List<String>)
class ContactSearchResult(val contacts: List<ContactRow>, val truncated: Boolean)

/**
 * 연락처 검색의 실제 흐름(인자 검증 -> 정책 관문 -> 하루 상한 -> 조회 -> 기록). 안드로이드 조회만 [search]로 받아 시험이 같은 경로를 탄다.
 */
internal suspend fun contactsSearchFlow(
    args: JSONObject, policy: PolicyGate, limiter: DailyLimiter,
    record: (io.github.yesman9692.errandy.safety.direct.DirectLogEntry) -> Unit,
    texts: io.github.yesman9692.errandy.safety.text.SafetyTexts, search: (String) -> ContactSearchResult,
): ToolResult = guardedRun(
    "phone_contacts_search", args, policy, record, { Risk.READ }, DirectArgs::parseContactQuery,
    summarize = { texts.get(R.string.safety_sum_contacts) },
) { q ->
    if (!limiter.tryAcquire()) throw DirectToolException("rate_limited")
    val r = search(q)
    ToolResult(true, JSONObject().apply {
        put("notice", EXTERNAL_NOTICE)
        put("contacts", JSONArray().also { arr ->
            for (c in r.contacts) arr.put(JSONObject().put("name", c.name).put("numbers", JSONArray(c.numbers)))
        })
        put("truncated", r.truncated)
    })
}

/** 이름·번호로 검색. 검색어 필수(2글자 이상), 한 번에 최대 10명, 하루 200번(T15). 전체 내보내기는 만들지 않는다. */
class ContactsSearchTool(env: DirectEnv) : DirectTool(env) {
    override val name = "phone_contacts_search"
    private val limiter = DailyLimiter(DirectArgs.MAX_CONTACT_LOOKUPS_PER_DAY)

    override suspend fun run(args: JSONObject, policy: PolicyGate): ToolResult =
        contactsSearchFlow(args, policy, limiter, env.log::record, env.texts) { q -> query(q) }

    private fun query(q: String): ContactSearchResult {
        env.requirePermission(android.Manifest.permission.READ_CONTACTS)
        val uri = Uri.withAppendedPath(Phone.CONTENT_FILTER_URI, Uri.encode(q))
        val projection = arrayOf(Phone.CONTACT_ID, Phone.DISPLAY_NAME, Phone.NUMBER)
        val byContact = LinkedHashMap<Long, Pair<String, MutableList<String>>>()
        var truncated = false
        env.context.contentResolver.query(uri, projection, null, null, null)?.use { c ->
            var rows = 0
            while (c.moveToNext() && rows++ < MAX_ROWS) {
                val id = c.getLong(0)
                val entry = byContact[id]
                if (entry == null) {
                    if (byContact.size >= DirectArgs.MAX_CONTACT_RESULTS) { truncated = true; continue }
                    byContact[id] = DirectArgs.display(c.getString(1), 100) to mutableListOf()
                }
                val numbers = byContact[id]?.second ?: continue
                val n = c.getString(2)?.trim().orEmpty()
                if (n.isNotEmpty() && n !in numbers && numbers.size < MAX_NUMBERS) numbers += n
            }
        } ?: throw DirectToolException("tool_failed", "contacts provider unavailable")
        return ContactSearchResult(byContact.values.map { ContactRow(it.first, it.second) }, truncated)
    }

    private companion object {
        const val MAX_ROWS = 200
        const val MAX_NUMBERS = 5
    }
}

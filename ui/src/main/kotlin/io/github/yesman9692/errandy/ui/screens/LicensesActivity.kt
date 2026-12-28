package io.github.yesman9692.errandy.ui.screens

import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import io.github.yesman9692.errandy.ui.R
import io.github.yesman9692.errandy.ui.core.Licenses

/**
 * [설정]의 "오픈소스 라이선스"(시안 49). 앱에 담긴 글만 읽는다 — 인터넷도 새 권한도 없고, 글 속 주소는 눌리지 않는다.
 * 목록과 글 한 쪽을 이 화면 하나가 그린다. 표식 없음 = 보호 화면.
 */
class LicensesActivity : UiActivity() {
    private lateinit var content: LinearLayout
    private val views by lazy { ConnectViews(kit) }
    private var listed: List<Licenses.Listed>? = null
    private var own: String? = null
    private val open = HashSet<Licenses.Group>()
    /** 보고 있는 글: (묶음 번호, 줄 번호). 묶음 번호 -1 = Errandy. 없으면 목록. */
    private var reading: Pair<Int, Int>? = null
    private var paragraphs: List<String>? = null
    private var loaded = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        savedInstanceState?.getIntArray(KEY_READING)?.let { reading = it[0] to it[1] }
        savedInstanceState?.getStringArrayList(KEY_OPEN)?.let { names -> open += Licenses.Group.values().filter { it.name in names } }
        content = page()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        reading?.let { outState.putIntArray(KEY_READING, intArrayOf(it.first, it.second)) }
        outState.putStringArrayList(KEY_OPEN, ArrayList(open.map { it.name }))
    }

    private fun asset(path: String): String? = try {
        assets.open(path).bufferedReader().use { it.readText() }
    } catch (e: java.io.IOException) {
        null
    }

    override fun refresh() {
        if (loaded) return
        read()
    }

    /** 목록이나 글을 배경에서 읽고 그린다. */
    private fun read() {
        val at = reading
        load({
            val list = Licenses.list(::asset)
            val errandy = asset(OWN)
            val body = at?.let { (g, i) ->
                if (g < 0) errandy?.let { Licenses.paragraphs(it) }
                else list.getOrNull(g)?.entries?.getOrNull(i)?.let { Licenses.text(list[g].group, it, ::asset) }
            }
            Triple(list, errandy, body)
        }) { (list, errandy, body) ->
            listed = list
            own = errandy
            paragraphs = body
            loaded = true
            draw()
        }
    }

    private fun draw() {
        val list = listed ?: return
        content.removeAllViews()
        val at = reading
        if (at == null) drawList(list) else drawText(list, at)
    }

    private fun drawList(list: List<Licenses.Listed>) = with(kit) {
        content.header(texts.get(R.string.ui_st_licenses), R.string.ui_back_settings)
        content.put(body(texts.get(R.string.ui_lic_intro)), 8)
        val top = views.row("Errandy", "Apache-2.0", chevron = own != null, onClick = if (own == null) null else ({ show(-1 to 0) }))
        content.put(views.group(top.view), 16)
        list.forEachIndexed { g, l ->
            val entries = l.entries
            val isOpen = l.group in open
            val rows = ArrayList<View>()
            rows += views.row(
                texts.get(l.group.titleRes),
                value = entries?.let { "${it.size}  ${if (isOpen) "⌃" else "⌄"}" },
                sub = if (entries == null) texts.get(R.string.ui_lic_missing) else null,
                onClick = if (entries == null) null else ({
                    if (!open.add(l.group)) open.remove(l.group)
                    draw()
                }),
            ).view
            if (isOpen) entries?.forEachIndexed { i, e -> rows += views.row(e.name, e.version, chevron = true) { show(g to i) }.view }
            content.put(views.group(*rows.toTypedArray()), 10)
        }
    }

    private fun drawText(list: List<Licenses.Listed>, at: Pair<Int, Int>) = with(kit) {
        content.put(pill("‹ " + texts.get(R.string.ui_st_licenses), io.github.yesman9692.errandy.ui.widget.Kit.Style.LINK).apply { setOnClickListener { show(null) } }, 0)
        val entry = list.getOrNull(at.first)?.entries?.getOrNull(at.second)
        content.put(title(if (at.first < 0) "Errandy" else entry?.name.orEmpty()), 4)
        entry?.let { content.put(small(it.version), 4) }
        val body = paragraphs
        if (body == null) content.put(banner(texts.get(R.string.ui_lic_missing)), 14)
        else body.forEach { p -> content.put(text(p, 13f), 10) }
    }

    private fun show(at: Pair<Int, Int>?) {
        reading = at
        loaded = false
        (content.parent as? ScrollView)?.scrollTo(0, 0)
        read()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (reading != null) show(null) else finish()
    }

    private companion object {
        const val OWN = "licenses/errandy/LICENSE.txt"
        const val KEY_READING = "reading"
        const val KEY_OPEN = "open"
    }
}

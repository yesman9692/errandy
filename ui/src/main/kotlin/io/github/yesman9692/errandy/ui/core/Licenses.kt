package io.github.yesman9692.errandy.ui.core

import io.github.yesman9692.errandy.ui.R

/** 앱에 담긴 라이선스 목록(docs/spec-first-use.md 15.3). 순수 코틀린: 글은 [read]로 받는다(없으면 null). */
object Licenses {
    enum class Group(val dir: String, val titleRes: Int) {
        APP("app", R.string.ui_lic_group_app),
        NGROK("ngrok", R.string.ui_lic_group_ngrok),
        CLOUDFLARE("cloudflared", R.string.ui_lic_group_cf),
    }

    data class Entry(val name: String, val version: String, val files: List<String>)

    /** 목록 파일이 없거나 깨졌으면 [entries] = null. */
    data class Listed(val group: Group, val entries: List<Entry>?)

    const val ROOT = "licenses"

    /** index.tsv 한 줄 = 이름 <탭> 판 <탭> 글 파일들(쉼표). 한 줄이라도 꼴이 다르거나 비었으면 null. */
    fun parse(index: String?): List<Entry>? {
        val rows = index?.lines()?.filter { it.isNotBlank() } ?: return null
        if (rows.isEmpty()) return null
        return rows.map { line ->
            val cells = line.split('\t')
            if (cells.size != 3 || cells[0].isBlank()) return null
            val files = cells[2].split(',').filter { it.isNotBlank() }
            // 파일 이름만 받는다(폴더를 벗어나지 않게)
            if (files.isEmpty() || files.any { '/' in it || '\\' in it }) return null
            Entry(cells[0], cells[1], files)
        }
    }

    fun list(read: (String) -> String?): List<Listed> = Group.values().map { g -> Listed(g, parse(read("$ROOT/${g.dir}/index.tsv"))) }

    /** 글 한 쪽. 파일 하나라도 못 읽으면 null. 문단(빈 줄)으로 나눠 준다. */
    fun text(group: Group, entry: Entry, read: (String) -> String?): List<String>? =
        entry.files.flatMap { f -> paragraphs(read("$ROOT/${group.dir}/$f") ?: return null) }

    fun paragraphs(s: String): List<String> = s.replace("\r\n", "\n").split(Regex("\n[ \t]*\n")).map { it.trim('\n') }.filter { it.isNotBlank() }
}

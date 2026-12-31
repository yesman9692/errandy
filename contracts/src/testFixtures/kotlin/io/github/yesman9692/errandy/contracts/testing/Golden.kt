package io.github.yesman9692.errandy.contracts.testing

import io.github.yesman9692.errandy.contracts.CoreResult
import io.github.yesman9692.errandy.contracts.ImageBlob

/**
 * 기준 예시 파일(golden, 설계서 7.4 끝): 내부 명령마다 인자 JSON과 결과 JSON의 꼴.
 * 파일: `golden/<명령>/<경우>.json` (명령 폴더 `_common`은 전역 오류, `status`는 SafetyCore.status() 결과).
 * P1은 "안전 코어가 이 꼴을 낸다", P2는 "MCP 층이 이 꼴을 받아 바르게 포장한다"를 같은 파일로 시험한다.
 * 꼴을 바꾸려면 계약 변경 절차(7.3).
 * ⭐ 규범인 것 = 명령 이름·인자 이름·결과 키·자료형·오류 코드·표식. `detail`·`message`·`hint`·`notice` 같은 **문장의 글자 자체는 예시**이고
 *   문구의 주인은 P1(안전 코어)이다 — P2 시험은 문장 내용이 아니라 "있다/없다·어디에 실린다"를 본다.
 */
data class GoldenCase(
    val command: String,
    val case: String,
    val description: String,
    val source: String?,
    /** 내부 명령에 넘기는 인자(JSON 객체 글). */
    val argsJson: String,
    /** 결과. 스크린샷이면 [CoreResult.Ok.image]에 크기만 맞춘 가짜 JPEG 바이트가 들어 있다. */
    val result: CoreResult,
    /** "정상 결과 + 표식" 경우의 표식 이름(ambiguous_selector·plan_rejected·ambiguous·hidden_screen·claude_app_foreground·no_nodes 등) 또는 null. */
    val marker: String?,
    /** 파일 원문(시험이 다른 필드를 직접 볼 때). */
    val raw: Map<String, Any?>,
) {
    val path: String get() = "golden/$command/$case.json"
}

object Golden {
    private const val ROOT = "golden/"
    private const val INDEX = "golden/files.txt"

    /** 모든 기준 예시 파일의 상대 경로(빌드가 만든 목록 `golden/files.txt`). */
    val files: List<String> by lazy {
        val text = read(INDEX) ?: error("$INDEX 없음 — :contracts 빌드가 만든다")
        text.lines().map { it.trim() }.filter { it.endsWith(".json") }.sorted()
    }

    fun commands(): Set<String> = files.map { it.removePrefix(ROOT).substringBefore('/') }.toSortedSet()

    fun cases(command: String): List<String> =
        files.filter { it.startsWith("$ROOT$command/") }.map { it.substringAfterLast('/').removeSuffix(".json") }

    fun load(command: String, case: String): GoldenCase = loadPath("$ROOT$command/$case.json")

    fun all(): List<GoldenCase> = files.map { loadPath(it) }

    /** 그 명령의 첫 정상(표식 없는) 경우. 없으면 null. */
    fun firstOk(command: String): GoldenCase? =
        cases(command).map { load(command, it) }.firstOrNull { it.result is CoreResult.Ok && it.marker == null }

    @Suppress("UNCHECKED_CAST")
    fun loadPath(path: String): GoldenCase {
        val text = read(path) ?: error("기준 예시 파일 없음: $path")
        val o = MiniJson.parseObject(text, strict = true)
        val command = o["command"] as? String ?: error("$path: command 없음")
        val case = o["case"] as? String ?: error("$path: case 없음")
        val args = o["args"] ?: emptyMap<String, Any?>()
        val r = o["result"] as? Map<String, Any?> ?: error("$path: result 없음")
        val result: CoreResult = when (r["kind"]) {
            "ok" -> {
                val img = (r["image"] as? Map<String, Any?>)?.let {
                    val w = (it["width"] as Number).toInt()
                    val h = (it["height"] as Number).toInt()
                    ImageBlob(fakeJpeg(), w, h)
                }
                CoreResult.Ok(MiniJson.stringify(r["json"] ?: emptyMap<String, Any?>()), img)
            }
            "err" -> CoreResult.Err(r["code"] as? String ?: error("$path: code 없음"), r["detail"] as? String,
                (r["blocked_apps"] as? List<String>).orEmpty(), r["press"] as? String)
            else -> error("$path: result.kind는 ok 또는 err")
        }
        return GoldenCase(
            command = command, case = case,
            description = o["description"] as? String ?: "",
            source = o["source"] as? String,
            argsJson = MiniJson.stringify(args),
            result = result,
            marker = r["marker"] as? String,
            raw = o,
        )
    }

    /** JPEG 머리(SOI)·꼬리(EOI)만 있는 가짜 바이트 — 이미지 포장 시험용(실제 그림 아님). */
    fun fakeJpeg(): ByteArray = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte())

    private fun read(path: String): String? =
        Golden::class.java.classLoader.getResourceAsStream(path)?.use { it.readBytes().toString(Charsets.UTF_8) }
}

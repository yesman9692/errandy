package io.github.yesman9692.errandy.ui.core

import io.github.yesman9692.errandy.contracts.TutorialApps

/** 튜토리얼의 순서와 하던 곳(spec-first-use 2.5). 됐는지는 안전 코어가 판정하고 여기서는 적어 두기만 한다. */
object Tutorial {
    const val DONE = "DONE"
    const val SKIPPED = "SKIPPED"

    enum class Mark { DONE, SKIPPED }

    /** [steps]는 시작할 때 정해 고정한다(3번을 하면 계산기가 열려 조건이 바뀌므로). [pressed] = 단추를 누른 줄. */
    data class Progress(val steps: List<Int>, val marks: Map<Int, Mark> = emptyMap(), val pressed: Int? = null) {
        val current: Int? get() = steps.firstOrNull { it !in marks }
        /** 남은 마지막 줄인가. */
        val lastLeft: Boolean get() = steps.count { it !in marks } == 1

        fun press(): Progress = copy(pressed = current)
        fun mark(mark: Mark): Progress = current?.let { copy(marks = marks + (it to mark), pressed = null) } ?: this

        /** 누른 줄이 확인됐으면 ✓. */
        fun absorb(passed: Set<Int>): Progress = if (pressed != null && pressed == current && pressed in passed) mark(Mark.DONE) else this

        /** 눌렀다 돌아왔는데 확인이 안 됐다. */
        val unsure: Boolean get() = pressed != null && pressed == current

        fun encode(): String = listOf(
            steps.joinToString(","),
            marks.entries.joinToString(",") { "${it.key}:${it.value.name}" },
            pressed?.toString().orEmpty(),
        ).joinToString(";")
    }

    fun start(apps: TutorialApps): Progress = Progress(listOfNotNull(1, 2.takeIf { apps.map }, 3.takeIf { apps.calculator }))

    fun decode(saved: String?): Progress? {
        val parts = saved?.split(";") ?: return null
        if (parts.size != 3) return null
        val steps = parts[0].split(",").mapNotNull { it.toIntOrNull() }
        if (steps.isEmpty()) return null
        val marks = parts[1].split(",").mapNotNull { entry ->
            val (step, mark) = entry.split(":").takeIf { it.size == 2 } ?: return@mapNotNull null
            val m = Mark.values().firstOrNull { it.name == mark } ?: return@mapNotNull null
            step.toIntOrNull()?.let { it to m }
        }.toMap()
        return Progress(steps, marks, parts[2].toIntOrNull())
    }
}

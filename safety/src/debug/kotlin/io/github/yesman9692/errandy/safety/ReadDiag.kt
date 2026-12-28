package io.github.yesman9692.errandy.safety

/** debug 빌드만: 웹 읽기에서 칸 수만 로그로 남긴다(18절). 글은 받지 않는다. */
object ReadDiag {
    fun web(total: Int, invisible: Int, noArea: Int, emitted: Int) {
        if (total > 0) android.util.Log.d("ReadDiag", "web=$total invisible=$invisible noArea=$noArea emitted=$emitted")
    }
}

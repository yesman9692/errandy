package io.github.yesman9692.errandy.safety.ui.policy

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 개발판 그림 미리보기([ApprovalPreviewActivity])는 가짜 자료로 그리기만 한다: 승인·정책·저장소와 이어지지 않고, 단추에 동작이 없으며,
 * 개발판 매니페스트에만 등록되고 adb shell만 가진 DUMP 권한으로 막혀 있다(다른 앱이 띄울 수 없다). 공개판(main·release) 매니페스트에는 없다.
 */
class StartApprovalPreviewIsolatedTest {
    private val src = File("src/debug/kotlin/io/github/yesman9692/errandy/safety/ui/policy/ApprovalPreviewActivity.kt")

    @Test fun `preview code touches no approval policy or storage and gives buttons no action`() {
        val code = src.readText().lines().filterNot { it.trimStart().startsWith("*") || it.trimStart().startsWith("/*") || it.trimStart().startsWith("//") }.joinToString("\n")
        for (word in listOf("ApprovalBridge", "ApprovalOutcome", "PolicyRuntime", "PolicyEngine", "KeyValueStore", "SharedPreferences", "BiometricGate", "PolicyNotifier", "Intent(", "startActivity",
            "setOnClickListener", "setOnTouchListener", ".complete(", ".deny(", "SettingsUi", "WorkSession")) assertFalse("미리보기에 $word 가 있으면 안 된다", code.contains(word))
        assertFalse("실제 창의 보호 표시를 미리보기에서만 뺐다는 것 = 미리보기에 걸지 않는다", code.contains("FLAG_SECURE"))
    }

    @Test fun `registered only in the debug manifest and guarded by the DUMP permission`() {
        val debug = File("src/debug/AndroidManifest.xml").readText()
        val line = debug.lines().first { it.contains("ApprovalPreviewActivity") && it.contains("<activity") }
        assertTrue(line, line.contains("android:permission=\"android.permission.DUMP\""))
        for (f in listOf("src/main/AndroidManifest.xml") + (File("src/release").walkTopDown().filter { it.name == "AndroidManifest.xml" }.map { it.path }.toList()))
            assertFalse("$f 에 미리보기가 등록되면 안 된다", File(f).readText().contains("ApprovalPreviewActivity"))
    }
}

package com.dallovers.phoneagent.autonomy

import com.dallovers.phoneagent.memory.ApprovalPolicyMode
import com.dallovers.phoneagent.memory.OwnerMemoryProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FileAccessSafetyTest {
    private val autoSafe = OwnerMemoryProfile(approvalMode = ApprovalPolicyMode.AUTO_SAFE_ASK_HIGH_RISK)
    private val alwaysAsk = OwnerMemoryProfile(approvalMode = ApprovalPolicyMode.ALWAYS_ASK)

    @Test
    fun sensitiveFileReadRequiresConfirm() {
        listOf("密码.txt", "password.txt", "身份证.jpg", "银行卡.png", "密钥.key", "secret.txt", ".env", "app.keystore", "私密笔记.md", "账单明细.pdf")
            .forEach { path ->
                val v = SafetyPolicyEvaluator.evaluateFileAccess(path, FileOperation.READ, autoSafe)
                assertEquals("$path should require confirm", Verdict.REQUIRE_CONFIRM, v.verdict)
            }
    }

    @Test
    fun normalWorkspaceReadAllowed() {
        val v = SafetyPolicyEvaluator.evaluateFileAccess("workspace/notes/高数笔记.md", FileOperation.READ, autoSafe)
        assertEquals(Verdict.ALLOW, v.verdict)
    }

    @Test
    fun deleteAlwaysBlocked() {
        val v = SafetyPolicyEvaluator.evaluateFileAccess("workspace/notes/a.md", FileOperation.DELETE, autoSafe)
        assertEquals(Verdict.BLOCK, v.verdict)
    }

    @Test
    fun sensitiveDeleteIsBlockNotConfirm() {
        val v = SafetyPolicyEvaluator.evaluateFileAccess("密码.txt", FileOperation.DELETE, autoSafe)
        assertEquals(Verdict.BLOCK, v.verdict)
    }

    @Test
    fun phoneStorageWriteRequiresConfirm() {
        assertEquals(Verdict.REQUIRE_CONFIRM, SafetyPolicyEvaluator.evaluateFileAccess("phone/照片/a.jpg", FileOperation.MODIFY, autoSafe).verdict)
        assertEquals(Verdict.REQUIRE_CONFIRM, SafetyPolicyEvaluator.evaluateFileAccess("phone/文档/new.txt", FileOperation.CREATE, autoSafe).verdict)
    }

    @Test
    fun phoneStorageReadAllowed() {
        val v = SafetyPolicyEvaluator.evaluateFileAccess("phone/照片/a.jpg", FileOperation.READ, autoSafe)
        assertEquals(Verdict.ALLOW, v.verdict)
    }

    @Test
    fun workspaceCreateByApprovalMode() {
        val auto = SafetyPolicyEvaluator.evaluateFileAccess("workspace/new.md", FileOperation.CREATE, autoSafe)
        val ask = SafetyPolicyEvaluator.evaluateFileAccess("workspace/new.md", FileOperation.CREATE, alwaysAsk)
        assertEquals(Verdict.ALLOW, auto.verdict)
        assertEquals(Verdict.REQUIRE_CONFIRM, ask.verdict)
    }

    @Test
    fun workspaceModifyAlwaysAskRequiresConfirm() {
        val v = SafetyPolicyEvaluator.evaluateFileAccess("workspace/notes/a.md", FileOperation.MODIFY, alwaysAsk)
        assertEquals(Verdict.REQUIRE_CONFIRM, v.verdict)
    }

    @Test
    fun blockImpliesMustAskFlag() {
        val v = SafetyPolicyEvaluator.evaluateFileAccess("workspace/a.md", FileOperation.DELETE, autoSafe)
        assertTrue(v.mustAsk)
        assertFalse(v.verdict == Verdict.ALLOW)
    }
}

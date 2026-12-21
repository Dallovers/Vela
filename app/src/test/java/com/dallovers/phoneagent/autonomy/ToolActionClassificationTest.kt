package com.dallovers.phoneagent.autonomy

import com.dallovers.phoneagent.memory.OwnerMemoryProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolActionClassificationTest {
    private val profile = OwnerMemoryProfile()

    @Test
    fun sendButtonTextIsPaymentProofSendMessage() {
        val action = SafetyPolicyEvaluator.classifyActionFromTool("tap", """{"text":"发送"}""", "微信")
        assertEquals(ActionKind.SEND_MESSAGE, action.kind)
        val verdict = SafetyPolicyEvaluator.evaluate(profile, action)
        assertTrue(verdict.mustAsk)
    }

    @Test
    fun confirmPaymentTextIsPayment() {
        val action = SafetyPolicyEvaluator.classifyActionFromTool("tap", """{"text":"确认付款"}""", "支付宝")
        assertEquals(ActionKind.PAYMENT, action.kind)
        assertTrue(SafetyPolicyEvaluator.evaluate(profile, action).mustAsk)
    }

    @Test
    fun deleteTextIsDeleteData() {
        val action = SafetyPolicyEvaluator.classifyActionFromTool("tap_element", """{"text":"删除"}""", "文件管理")
        assertEquals(ActionKind.DELETE_DATA, action.kind)
    }

    @Test
    fun submitHomeworkTextIsSubmitForm() {
        val action = SafetyPolicyEvaluator.classifyActionFromTool("tap", """{"text":"提交作业"}""", "学习通")
        assertEquals(ActionKind.SUBMIT_FORM, action.kind)
    }

    @Test
    fun highRiskToolNameWinsEvenWithoutRiskyText() {
        val action = SafetyPolicyEvaluator.classifyActionFromTool("send_message", """{"text":"hi"}""", "微信")
        assertEquals(ActionKind.SEND_MESSAGE, action.kind)
    }

    @Test
    fun benignTapStaysOther() {
        val action = SafetyPolicyEvaluator.classifyActionFromTool("tap", """{"x":0.5,"y":0.5}""", "计算器")
        assertEquals(ActionKind.OTHER, action.kind)
    }

    @Test
    fun openAppToolIsOpenApp() {
        val action = SafetyPolicyEvaluator.classifyActionFromTool("open_app", """{"packageName":"com.chaoxing.mobile"}""", "桌面")
        assertEquals(ActionKind.OPEN_APP, action.kind)
        assertEquals("com.chaoxing.mobile", action.targetPackage)
    }

    @Test
    fun malformedJsonStillClassifiesFromRawText() {
        val action = SafetyPolicyEvaluator.classifyActionFromTool("click", "支付", "支付宝")
        assertEquals(ActionKind.PAYMENT, action.kind)
    }

    @Test
    fun secondaryFlagIsParsed() {
        val action = SafetyPolicyEvaluator.classifyActionFromTool("tap", """{"text":"下一步","display":"secondary"}""", "学习通")
        assertTrue(action.onSecondary)
    }
}

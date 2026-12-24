package com.dallovers.phoneagent

import android.view.Display
import androidx.test.platform.app.InstrumentationRegistry
import com.dallovers.phoneagent.secondary.ExecutionChannel
import com.dallovers.phoneagent.secondary.SecondaryDisplayDetector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

/**
 * Real-device verification of Member A's general secondary display execution engine.
 * Requires an active secondary virtual display (USB scrcpy or Shizuku) and connected AccessibilityService.
 * Uses a local MockWebServer so no API key or user settings are modified.
 */
class SecondaryDisplayRealDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val app get() = context.applicationContext as AgentApplication

    @Test
    fun generalAiLoopRunsMultiAppTasksOnSecondaryDisplayWithoutHijackingMainScreen() = runBlocking {
        val status = SecondaryDisplayDetector.inspect(context)
        assumeTrue("Secondary display must be connected for real-device test", status.available && status.displayId != null)
        assumeTrue("AccessibilityService must be connected", app.controller.state.value.connected)

        val secondaryDisplayId = status.displayId!!
        assertTrue("Secondary display ID must be non-default", secondaryDisplayId != Display.DEFAULT_DISPLAY)

        // 1. Verify live engine detects secondary display metadata accurately.
        val engineSnap = app.secondaryEngine.refreshEnvironment()
        assertTrue(engineSnap.available)
        assertEquals(secondaryDisplayId, engineSnap.displayId)

        // 2. Run a full general AI session on the secondary display across TWO distinct real apps:
        //    App #1: com.android.settings (open_settings -> observe -> scroll down -> secondary-only back)
        //    App #2: com.coloros.calculator (open_app -> observe -> finish)
        //    Verify every prompt contains the secondary display execution context and real screen_id,
        //    and verify the live preview bitmap updates.
        val stepCounter = AtomicInteger(0)
        val observedPackages = mutableListOf<String>()
        val sawSecondaryContext = mutableListOf<Boolean>()
        val screenIdRegex = Regex("""当前 screen_id=(d\d+-[a-z0-9-]+)""")
        val packageRegex = Regex("""应用=([a-zA-Z0-9_.]*)""")

        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val bodyText = request.body.readUtf8()
                val reqJson = JSONObject(bodyText)
                val messages = reqJson.getJSONArray("messages")
                val userContent = messages.getJSONObject(messages.length() - 1).get("content")
                val promptText = when (userContent) {
                    is JSONArray -> (0 until userContent.length())
                        .map { userContent.getJSONObject(it) }
                        .filter { it.optString("type") == "text" }
                        .joinToString("\n") { it.optString("text") }
                    else -> userContent.toString()
                }
                val screenId = screenIdRegex.find(promptText)?.groupValues?.get(1).orEmpty()
                val pkg = packageRegex.find(promptText)?.groupValues?.get(1).orEmpty()
                synchronized(observedPackages) {
                    observedPackages.add(pkg)
                    sawSecondaryContext.add(promptText.contains("【副屏不打扰执行模式】"))
                }

                val decisionJson = when (stepCounter.getAndIncrement()) {
                    0 -> JSONObject()
                        .put("decision", "act")
                        .put("action", "open_settings")
                        .put("screen_id", screenId)
                        .put("reason", "在副屏打开系统设置")
                    1 -> JSONObject()
                        .put("decision", "act")
                        .put("action", "scroll")
                        .put("direction", "down")
                        .put("screen_id", screenId)
                        .put("reason", "在副屏设置页向下翻页")
                    2 -> JSONObject()
                        .put("decision", "act")
                        .put("action", "back")
                        .put("screen_id", screenId)
                        .put("reason", "在副屏执行独立返回")
                    3 -> JSONObject()
                        .put("decision", "act")
                        .put("action", "open_app")
                        .put("package_name", "com.coloros.calculator")
                        .put("screen_id", screenId)
                        .put("reason", "在副屏切换到计算器")
                    else -> JSONObject()
                        .put("decision", "complete")
                        .put("result", "已在副屏完成系统设置翻页、独立返回与计算器切换核对。")
                        .put("reason", "两款应用副屏任务均已核实")
                }

                val responseBody = JSONObject().put(
                    "choices",
                    JSONArray().put(
                        JSONObject()
                            .put("finish_reason", "stop")
                            .put(
                                "message",
                                JSONObject()
                                    .put("role", "assistant")
                                    .put("content", decisionJson.toString()),
                            ),
                    ),
                )
                return MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "application/json")
                    .setBody(responseBody.toString())
            }
        }
        server.start()

        val testTask = SessionTask(title = "副屏多应用实测：打开设置翻页并切换计算器", completion = "两款应用在副屏运行完成")
        val testSession = TaskSession(
            title = "副屏多应用自动化实测",
            goal = testTask.title,
            tasks = listOf(testTask),
            mode = ConversationMode.PHONE,
            workspaceId = app.controller.state.value.activeWorkspaceId,
            messages = listOf(ConversationMessage(role = "user", text = testTask.title, taskId = testTask.id)),
        )
        val mockSettings = ModelSettings(
            endpoint = server.url("/v1").toString(),
            model = "mock-vela-vlm",
            apiKey = "test-local-mock",
            thinking = false,
        )

        val stepsReported = mutableListOf<String>()
        try {
            withContext(Dispatchers.Main) {
                // Inject ephemeral session via public createSession & runSession with SECONDARY_DISPLAY channel.
                assertTrue(app.controller.createSession(testSession.title, testSession.goal, testTask.title))
                val createdId = app.controller.state.value.selectedSessionId!!
                app.controller.runSession(
                    sessionId = createdId,
                    settings = mockSettings,
                    fromHome = false,
                    forceChannel = ExecutionChannel.SECONDARY_DISPLAY,
                    onSecondaryStep = { idx, summary -> stepsReported.add("$idx:$summary") },
                )
            }

            // Wait up to 30 seconds for all 5 real secondary-display steps to finish.
            val deadline = System.currentTimeMillis() + 30_000L
            while (System.currentTimeMillis() < deadline) {
                delay(400)
                if (!app.controller.state.value.running) break
            }

            val finishedSession = app.controller.state.value.sessions.firstOrNull { it.title == testSession.title }
            assertNotNull("Test session should exist", finishedSession)
            assertEquals(
                "Session should complete cleanly (notice=${finishedSession?.notice}, status=${app.controller.state.value.status})",
                SessionStatus.COMPLETED,
                finishedSession?.status,
            )
            assertTrue("All steps should receive secondary display prompt context", sawSecondaryContext.isNotEmpty() && sawSecondaryContext.all { it })
            assertTrue("Secondary display should observe com.android.settings, got=$observedPackages", "com.android.settings" in observedPackages)
            assertTrue("Secondary display should observe com.coloros.calculator, got=$observedPackages", "com.coloros.calculator" in observedPackages)
            assertTrue("Step progress callbacks should be emitted", stepsReported.size >= 4)
            assertNotNull("Live preview bitmap should be populated after secondary steps", app.secondaryEngine.snapshot.value.previewBitmap)
        } finally {
            withContext(Dispatchers.Main) {
                app.controller.state.value.sessions
                    .filter { it.title == testSession.title }
                    .forEach { app.controller.deleteSession(it.id) }
            }
            server.shutdown()
        }
    }
}

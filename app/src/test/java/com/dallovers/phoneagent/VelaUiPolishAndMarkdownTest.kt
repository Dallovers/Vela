package com.dallovers.phoneagent

import com.dallovers.phoneagent.memory.OwnerMemoryProfile
import com.dallovers.phoneagent.ui.chat.ExecutionTraceSummary
import com.dallovers.phoneagent.ui.chat.InlineMarkdownToken
import com.dallovers.phoneagent.ui.chat.MarkdownAlertKind
import com.dallovers.phoneagent.ui.chat.MarkdownBlock
import com.dallovers.phoneagent.ui.chat.MarkdownTableAlign
import com.dallovers.phoneagent.ui.chat.VelaMarkdownParser
import com.dallovers.phoneagent.ui.demo.VelaDemoPlaybook
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VelaUiPolishAndMarkdownTest {

    @Test
    fun markdownParsesHeadingsTablesCodeQuotesAndChecklists() {
        val sample = """
            # 实验总览
            ## 1. 算法复杂度对比
            | 算法 | 时间 | 备注 |
            | :--- | :---: | ---: |
            | BFS | `O(V+E)` | 支持转义竖线 a\|b |
            | Dijkstra | `O(E log V)` | 堆优化 |

            ```kotlin
            val answer = 42
            ```

            - [x] 已读第 4 章课件
            - [ ] 待整理测试数据
              - 子项说明

            > [!TIP]
            > 优先使用副屏运行，不抢主屏焦点。

            ---
            普通结尾段落。
        """.trimIndent()

        val blocks = VelaMarkdownParser.parseBlocks(sample)
        assertTrue(blocks[0] is MarkdownBlock.Heading)
        assertEquals(1, (blocks[0] as MarkdownBlock.Heading).level)
        assertEquals("实验总览", (blocks[0] as MarkdownBlock.Heading).text)

        assertTrue(blocks[1] is MarkdownBlock.Heading)
        assertEquals(2, (blocks[1] as MarkdownBlock.Heading).level)

        val table = blocks[2] as MarkdownBlock.Table
        assertEquals(listOf("算法", "时间", "备注"), table.headers)
        assertEquals(
            listOf(MarkdownTableAlign.LEFT, MarkdownTableAlign.CENTER, MarkdownTableAlign.RIGHT),
            table.alignments,
        )
        assertEquals(2, table.rows.size)
        assertEquals("支持转义竖线 a|b", table.rows[0][2])

        val code = blocks[3] as MarkdownBlock.CodeBlock
        assertEquals("kotlin", code.language)
        assertEquals("val answer = 42", code.code)

        val list = blocks[4] as MarkdownBlock.ListGroup
        assertEquals(3, list.items.size)
        assertEquals(true, list.items[0].checked)
        assertEquals(false, list.items[1].checked)
        assertNull(list.items[2].checked)
        assertEquals(1, list.items[2].indentLevel)

        val quote = blocks[5] as MarkdownBlock.Quote
        assertEquals(MarkdownAlertKind.TIP, quote.alert)
        assertEquals("优先使用副屏运行，不抢主屏焦点。", quote.text)

        assertEquals(MarkdownBlock.Divider, blocks[6])
        assertEquals(MarkdownBlock.Paragraph("普通结尾段落。"), blocks[7])
    }

    @Test
    fun inlineMarkdownParsesBoldCodeLinksStrikeAndBareUrls() {
        val line = "请核对 **实验三** 的 `Dijkstra` 实现，参考 [课程主页](https://example.edu/course) 或 https://vela.ai/docs，忽略 ~~旧版要求~~。"
        val tokens = VelaMarkdownParser.parseInline(line)

        assertTrue(tokens.contains(InlineMarkdownToken.Bold("实验三")))
        assertTrue(tokens.contains(InlineMarkdownToken.Code("Dijkstra")))
        assertTrue(tokens.contains(InlineMarkdownToken.Link("课程主页", "https://example.edu/course")))
        assertTrue(tokens.contains(InlineMarkdownToken.Link("https://vela.ai/docs", "https://vela.ai/docs")))
        assertTrue(tokens.contains(InlineMarkdownToken.Strike("旧版要求")))
    }

    @Test
    fun narrativeEscapedNewlinesNormalizeWithoutCorruptingWindowsPaths() {
        assertEquals("第一段\n\n第二段", narrativeText("第一段\\n\\n第二段"))
        val winPath = "路径在 D:\\Antigravity_workspace\\Vela\\n\\n保持原样"
        assertEquals(winPath, narrativeText(winPath))
    }

    @Test
    fun executionTraceSummaryFormatsPdfSecondaryStepsAndElapsedDuration() {
        val pdf = TextAttachment.snapshot(WorkspacePaths.DEFAULT, "第4章-树与图.pdf", "讲义正文")
        val baseTime = 1_795_000_000_000L
        val completedTask = SessionTask(
            title = "整理作业",
            status = TaskStatus.COMPLETED,
            attachments = listOf(pdf),
            stepsTaken = 4,
            startedAt = baseTime,
            progress = listOf(
                TaskStep(1, "open_app", "启动学习通", "submitted", "com.chaoxing.mobile", "s1", baseTime + 1000L),
                TaskStep(2, "tap_element", "点击作业模块", "submitted", "com.chaoxing.mobile", "s2", baseTime + 2200L),
                TaskStep(3, "scroll", "浏览题目要求", "submitted", "com.chaoxing.mobile", "s3", baseTime + 3400L),
                TaskStep(4, "finish", "汇总重点", "submitted", "com.chaoxing.mobile", "s4", baseTime + 4200L),
            ),
        )

        assertTrue(ExecutionTraceSummary.shouldShow(completedTask))
        assertEquals(
            "已读 1 份 PDF · 副屏执行 4 步 · 4.2s",
            ExecutionTraceSummary.headline(completedTask, preferSecondary = true, secondaryActive = true),
        )
        val rows = ExecutionTraceSummary.rows(completedTask)
        assertEquals(4, rows.size)
        assertEquals("打开应用", rows[0].title)
        assertEquals("学习通 · 启动学习通", rows[0].detail)
        assertEquals("已完成", rows[0].badge)
    }

    @Test
    fun executionTraceSummaryDistinguishesRunningAndFileToolCalls() {
        val runningTask = SessionTask(
            title = "查课件并看学习通",
            status = TaskStatus.RUNNING,
            stepsTaken = 2,
            startedAt = 10_000L,
            progress = listOf(
                TaskStep(1, "tool:read_file", "第3章-中值定理.pdf", "submitted", "workspace", "files", 11_000L),
                TaskStep(2, "tap_element", "点击作业详情", "prepared", "com.chaoxing.mobile", "s2", 12_000L),
            ),
        )

        val headline = ExecutionTraceSummary.headline(runningTask, preferSecondary = true)
        assertEquals("调用 1 次文件工具 · 正在副屏执行第 1 步 · 点击页面控件", headline)
        assertFalse(ExecutionTraceSummary.shouldShow(SessionTask(title = "纯文本问答")))
    }

    @Test
    fun overlayFormattingAdaptsHeaderContextAndCompactTwoColumnOptions() {
        assertEquals(
            "Vela 副屏询问 · 学习通",
            OverlayFormattingRules.headerTitle("学习通副屏作业整理", "是否写入学习目录？", secondaryHint = false),
        )
        assertEquals(
            "Vela 待你确认 · 微信",
            OverlayFormattingRules.headerTitle("帮我给群里回消息", "确认发送到微信课程群？", secondaryHint = false),
        )
        assertTrue(OverlayFormattingRules.shouldUseTwoColumnOptions(listOf("整理并写入", "仅设明晚提醒"), fontScale = 1.0f))
        assertFalse(OverlayFormattingRules.shouldUseTwoColumnOptions(listOf("整理并写入", "仅设明晚提醒"), fontScale = 1.35f))
        assertFalse(OverlayFormattingRules.shouldUseTwoColumnOptions(listOf("核对当前页面后继续执行下一步", "我已手动调整好页面"), fontScale = 1.0f))
        assertFalse(OverlayFormattingRules.shouldUseTwoColumnOptions(listOf("A", "B", "C"), fontScale = 1.0f))
    }

    @Test
    fun setupChecklistAndDemoShowcaseFixturesAreConsistent() {
        val emptyStatus = VelaDemoPlaybook.evaluateSetup(
            endpoint = "",
            model = "",
            apiKey = "",
            serviceAvailability = ServiceAvailability.DISABLED,
            profile = OwnerMemoryProfile(),
        )
        assertEquals(0, emptyStatus.completedCount)
        assertFalse(emptyStatus.allReady)

        val readyStatus = VelaDemoPlaybook.evaluateSetup(
            endpoint = "https://api.deepseek.com",
            model = "deepseek-chat",
            apiKey = "sk-synthetic-test",
            serviceAvailability = ServiceAvailability.READY,
            profile = OwnerMemoryProfile(courses = listOf("数据结构", "高等数学")),
        )
        assertEquals(3, readyStatus.completedCount)
        assertTrue(readyStatus.allReady)

        val showcaseBlocks = VelaMarkdownParser.parseBlocks(VelaDemoPlaybook.sampleRichMarkdownShowcaseReply())
        assertTrue(showcaseBlocks.any { it is MarkdownBlock.Table })
        assertTrue(showcaseBlocks.any { it is MarkdownBlock.CodeBlock })
        assertTrue(showcaseBlocks.any { it is MarkdownBlock.ListGroup })
        assertTrue(showcaseBlocks.any { it is MarkdownBlock.Quote })
    }
}

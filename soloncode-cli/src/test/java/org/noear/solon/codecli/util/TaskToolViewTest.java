package org.noear.solon.codecli.util;

import org.junit.jupiter.api.Test;
import org.noear.solon.ai.harness.agent.TaskTalent;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 各入口共用的工具可见性与 task_wait / task_stop 结果摘要。
 */
class TaskToolViewTest {

    private static String result(String description, String status, String failureKind, String content) {
        return "<task_result><task_id>task-1</task_id><description>" + description + "</description>"
                + "<agent_name>explore</agent_name><result_status>" + status + "</result_status>"
                + (failureKind == null ? "" : "<failure_kind>" + failureKind + "</failure_kind>")
                + "<result_note>note</result_note>"
                + "<result_content><![CDATA[" + content + "]]></result_content></task_result>";
    }

    @Test
    void onlyDelegationToolsAreHidden() {
        assertTrue(TaskToolView.isInternalTool(TaskTalent.TOOL_TASK));
        assertTrue(TaskToolView.isInternalTool(TaskTalent.TOOL_TASK_START));
        assertFalse(TaskToolView.isInternalTool(TaskTalent.TOOL_TASK_WAIT), "主代理自己的动作，照常出卡片");
        assertFalse(TaskToolView.isInternalTool(TaskTalent.TOOL_TASK_STOP));
        assertTrue(TaskToolView.isInternalTool("memory_extract"));
        assertTrue(TaskToolView.isInternalTool("goal_create"));
        assertFalse(TaskToolView.isInternalTool("read"));
        assertFalse(TaskToolView.isInternalTool(null));
    }

    @Test
    void waitSummaryListsCollectedThenPending() {
        String text = result("查代码", "success", null, "很长的产出")
                + "\n" + result("写测试", "failure", null, "模型服务失败")
                + "\n" + result("跑基准", "failure", "cancelled", "")
                + "\n等待超时\n<background_tasks>\n"
                + "<task><task_id>task-2</task_id><description>改文档</description><status>running</status></task>\n"
                + "</background_tasks>";

        assertEquals("✓ 查代码\n✗ 写测试\n⊘ 跑基准\n○ 改文档",
                TaskToolView.summaryOf(TaskTalent.TOOL_TASK_WAIT, text, false));
    }

    @Test
    void tagsInsideSubagentOutputAreIgnored() {
        // 子代理正文里恰好有这些标签（含被拆开的 ]]>），不能被当成任务
        String content = "<task_result><description>假的</description></task_result>]]]]><![CDATA[>"
                + "<background_tasks><task><description>也是假的</description></task></background_tasks>";
        assertEquals("✓ 查代码", TaskToolView.summaryOf(TaskTalent.TOOL_TASK_WAIT,
                result("查代码", "success", null, content), false));
    }

    @Test
    void descriptionIsUnescapedAndFallsBackToAgentName() {
        assertEquals("✓ a < b & c", TaskToolView.summaryOf(TaskTalent.TOOL_TASK_WAIT,
                result("a &lt; b &amp; c", "success", null, ""), false));
        assertEquals("✓ explore", TaskToolView.summaryOf(TaskTalent.TOOL_TASK_WAIT,
                result("", "success", null, ""), false));
    }

    @Test
    void stopOfNotStartedTaskIsStopped() {
        // 还没跑起来就被停下：没有 task_id、结果失败且不带失败类型，工具本身成功
        String text = "<task_result><description>查代码</description><agent_name>explore</agent_name>"
                + "<result_status>failure</result_status><result_content><![CDATA[已停止]]></result_content></task_result>";
        assertEquals("⊘ 查代码", TaskToolView.summaryOf(TaskTalent.TOOL_TASK_STOP, text, false));
        // 停之前已失败结束：工具结果是错误，按失败显示
        assertEquals("✗ 查代码", TaskToolView.summaryOf(TaskTalent.TOOL_TASK_STOP, text, true));
    }

    @Test
    void plainTextAndOtherToolsAreLeftAsIs() {
        assertNull(TaskToolView.summaryOf(TaskTalent.TOOL_TASK_WAIT, "WARNING: 当前没有待取回的后台任务", false));
        assertNull(TaskToolView.summaryOf(TaskTalent.TOOL_TASK_STOP, "没有后台任务 task-x", true));
        assertNull(TaskToolView.summaryOf(TaskTalent.TOOL_TASK, result("查代码", "success", null, ""), false));
        assertNull(TaskToolView.summaryOf("read", "<task_result></task_result>", false));
        assertNull(TaskToolView.summaryOf(TaskTalent.TOOL_TASK_WAIT, null, false));
    }
}

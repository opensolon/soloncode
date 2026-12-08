package org.noear.solon.codecli.util;

import org.junit.jupiter.api.Test;
import org.noear.solon.ai.chat.message.ChatMessage;
import org.noear.solon.ai.chat.tool.ToolResult;
import org.noear.solon.ai.harness.agent.TaskTalent;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 各入口共用的工具可见性与 task_wait / task_stop 结果摘要（只读结果上的任务报告，不解析结果文本）。
 */
public class TaskToolViewTest {

    /** 一项任务报告（结构同 TaskTalent.META_TASK_REPORT） */
    public static Map<String, Object> item(String description, String status, String failureKind) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("taskId", "task-1");
        item.put("agentName", "explore");
        item.put("description", description);
        if (status != null) {
            item.put("status", status);
        }
        if (failureKind != null) {
            item.put("failureKind", failureKind);
        }
        return item;
    }

    /** 挂着任务报告的工具结果消息（结果文本故意写成与报告无关，证明摘要不读文本） */
    @SafeVarargs
    public static ChatMessage resultWith(String toolName, Map<String, Object>... items) {
        return resultWith(toolName, "call-1", items);
    }

    @SafeVarargs
    public static ChatMessage resultWith(String toolName, String callId, Map<String, Object>... items) {
        List<Map<String, Object>> report = new ArrayList<>();
        for (Map<String, Object> item : items) {
            report.add(item);
        }
        ToolResult r = ToolResult.success("<task_result><description>不该被读到</description></task_result>");
        r.metas().put(TaskTalent.META_TASK_REPORT, report);
        return ChatMessage.ofTool(r, toolName, callId, false);
    }

    @Test
    void onlyDelegationToolsAreHidden() {
        assertTrue(TaskToolView.isInternalTool(TaskTalent.TOOL_TASK));
        assertTrue(TaskToolView.isInternalTool(TaskTalent.TOOL_TASK_START));
        assertFalse(TaskToolView.isInternalTool(TaskTalent.TOOL_TASK_WAIT), "主代理自己的动作，照常出卡片");
        assertFalse(TaskToolView.isInternalTool(TaskTalent.TOOL_TASK_STOP));
        assertFalse(TaskToolView.isInternalTool("rm"), "记忆用通用文件工具，照常出卡片");
        assertTrue(TaskToolView.isInternalTool("goal_create"));
        assertFalse(TaskToolView.isInternalTool("read"));
        assertFalse(TaskToolView.isInternalTool(null));
    }

    @Test
    void summaryMarksEachTaskInReportOrder() {
        ChatMessage result = resultWith(TaskTalent.TOOL_TASK_WAIT,
                item("查代码", TaskTalent.STATUS_SUCCESS, null),
                item("写测试", TaskTalent.STATUS_FAILURE, "rate_limit"),
                item("跑基准", TaskTalent.STATUS_FAILURE, "cancelled"),
                item("改文档", "running", null),
                item("排队的", "queued", null),
                item("放不下的", "completed", null));

        assertEquals("查代码: done\n写测试: failed\n跑基准: stopped\n改文档: pending\n排队的: pending\n放不下的: pending", TaskToolView.summaryOf(result));
    }

    @Test
    void nameFallsBackToAgentName() {
        assertEquals("explore: done", TaskToolView.summaryOf(resultWith(TaskTalent.TOOL_TASK_STOP,
                item("", TaskTalent.STATUS_SUCCESS, null))));
    }

    @Test
    void resultWithoutReportIsLeftAsIs() {
        // 找不到任务、没有可等的、等待被停止：引擎不挂报告，调用方照常显示原文
        assertNull(TaskToolView.summaryOf(ChatMessage.ofTool(ToolResult.success("WARNING: 当前没有待取回的后台任务"),
                TaskTalent.TOOL_TASK_WAIT, "call-1", false)));
        assertNull(TaskToolView.summaryOf(resultWith(TaskTalent.TOOL_TASK_WAIT)), "空报告");
        assertNull(TaskToolView.summaryOf(null));
    }
}

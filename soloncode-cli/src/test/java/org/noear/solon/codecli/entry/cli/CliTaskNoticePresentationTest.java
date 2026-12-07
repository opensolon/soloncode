package org.noear.solon.codecli.entry.cli;

import org.junit.jupiter.api.Test;
import org.noear.solon.ai.agent.AgentSession;
import org.noear.solon.ai.agent.react.ReActTrace;
import org.noear.solon.ai.harness.agent.TaskNoticeEvent;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CliTaskNoticePresentationTest {
    @Test
    void rendersTaskStatusesAndBoundsLongReports() {
        AgentSession session = mock(AgentSession.class);
        ReActTrace trace = mock(ReActTrace.class);
        when(trace.getRunId()).thenReturn("run");
        when(trace.getAgentName()).thenReturn("main");
        when(trace.getSession()).thenReturn(session);
        List<Map<String, Object>> report = new ArrayList<>();
        for (int i = 0; i < 13; i++) {
            Map<String, Object> item = new HashMap<>();
            item.put("taskId", "task-" + i);
            item.put("description", "工作 " + i);
            item.put("status", i == 0 ? "failure" : "success");
            if (i == 0) item.put("failureKind", "cancelled");
            report.add(item);
        }

        List<String> lines = CliHostSink.taskNoticeLines(new TaskNoticeEvent(trace, report));

        assertEquals(14, lines.size()); // 标题、12 条详情、剩余项提示
        assertTrue(lines.get(1).contains("工作 0: failure (cancelled)"));
        assertTrue(lines.get(12).contains("工作 11: success"));
        assertTrue(lines.get(13).contains("另有 1 项任务"));
        assertTrue(CliHostSink.taskNoticeLines(new TaskNoticeEvent(trace, Collections.emptyList())).isEmpty());
    }

    @Test
    void heldResultsPrintHintThenReport() {
        Map<String, Object> item = new HashMap<>();
        item.put("taskId", "task-1");
        item.put("description", "查代码");
        item.put("status", "success");

        List<String> lines = CliHostSink.taskHeldLines(Collections.singletonList(item));

        assertEquals(3, lines.size()); // 提示、报告标题、一条详情
        assertTrue(lines.get(0).contains("连续自动唤醒上限") && lines.get(0).contains("下次发送消息"));
        assertTrue(lines.get(2).contains("查代码: success"));
    }
}

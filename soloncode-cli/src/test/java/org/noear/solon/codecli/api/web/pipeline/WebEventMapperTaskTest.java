package org.noear.solon.codecli.api.web.pipeline;

import org.junit.jupiter.api.Test;
import org.noear.solon.ai.agent.AgentSession;
import org.noear.solon.ai.agent.react.ReActTrace;
import org.noear.solon.ai.agent.react.LlmErrorEvent;
import org.noear.solon.ai.agent.react.RunEndEvent;
import org.noear.solon.ai.agent.react.RunStartEvent;
import org.noear.solon.ai.agent.react.task.ToolCallEndEvent;
import org.noear.solon.ai.chat.message.ChatMessage;
import org.noear.solon.ai.harness.agent.TaskNoticeEvent;
import org.noear.solon.ai.harness.agent.TaskTalent;
import org.noear.solon.ai.harness.agent.TaskWrapEvent;
import org.noear.solon.codecli.api.web.WebStreamBuilder;
import org.noear.solon.codecli.api.web.event.WebEvent;
import org.noear.solon.codecli.api.web.event.WebEventNames;
import org.noear.solon.codecli.api.web.event.payload.TaskDonePayload;
import org.noear.solon.codecli.api.web.event.payload.TaskNoticePayload;
import org.noear.solon.codecli.api.web.event.payload.TaskStartPayload;
import org.noear.solon.codecli.api.web.event.payload.ToolEndPayload;
import org.noear.solon.codecli.util.TaskToolViewTest;
import org.noear.solon.codecli.workspace.WorkspaceContext;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 子代理事件信封：parentCallId（发起本次委派的父工具调用）与 taskId 平级下发，
 * 前端据此给同一 taskId 的每次调用（续跑）各建一个 task 组。
 */
class WebEventMapperTaskTest {

    private WebEventMapper newMapper() {
        AgentSession session = mock(AgentSession.class);
        Map<String, Object> attrs = new HashMap<>();
        when(session.getSessionId()).thenReturn("s1");
        when(session.attrs()).thenReturn(attrs);
        return new WebEventMapper(mock(WebStreamBuilder.class), mock(WorkspaceContext.class), session, null);
    }

    private static TaskWrapEvent wrap(String parentCallId) {
        ReActTrace parent = mock(ReActTrace.class);
        when(parent.getRunId()).thenReturn("run-1");
        TaskTalent.SingleTaskOp op = new TaskTalent.SingleTaskOp();
        op.agent_name = "explore";
        op.description = "查代码";
        op.prompt = "找出所有调用 foo() 的地方";
        return new TaskWrapEvent(parent, parentCallId, "task-1", op, false, mock(RunStartEvent.class));
    }

    @Test
    void taskStartCarriesParentCallId() {
        List<WebEvent<?>> events = newMapper().mapEvent(wrap("call-B"));

        assertEquals(1, events.size());
        WebEvent<?> evt = events.get(0);
        assertEquals(WebEventNames.TASK_START, evt.getEvent());
        assertEquals("task-1", evt.getTaskId());
        assertEquals("call-B", evt.getParentCallId());
        assertEquals("run-1", evt.getRunId(), "子代理事件归父轮次");
    }

    /** task.start 带上本次调用的任务指令，前端用作 task 组标题的悬停说明 */
    @Test
    void taskStartCarriesPrompt() {
        List<WebEvent<?>> events = newMapper().mapEvent(wrap("call-B"));

        TaskStartPayload payload = (TaskStartPayload) events.get(0).getPayload();
        assertEquals("查代码", payload.getTitle());
        assertEquals("找出所有调用 foo() 的地方", payload.getPrompt());
    }

    /** 子代理结束事件的 task.done 状态：被停止为 interrupted（实时即显示被中断，不是绿勾），模型服务失败为 error，其余 done */
    @Test
    void taskDoneStatusFollowsFailureKind() {
        assertEquals("interrupted", doneStatusOf("_stopKind", "cancelled"));
        assertEquals("interrupted", doneStatusOf("_stopKind", "interrupted"));
        assertEquals("error", doneStatusOf(LlmErrorEvent.TRACE_ERROR_TYPE_KEY, LlmErrorEvent.Type.RATE_LIMIT));
        assertEquals("done", doneStatusOf(null, null));
    }

    /** @param extraKey 子 trace 上的标记（_stopKind 即 TaskTalent 被停止时记的停止类型） */
    private String doneStatusOf(String extraKey, Object value) {
        ReActTrace sub = new ReActTrace();
        if (extraKey != null) {
            sub.setExtra(extraKey, value);
        }
        RunEndEvent end = mock(RunEndEvent.class);
        when(end.getTrace()).thenReturn(sub);
        when(end.getLlmErrorType()).thenAnswer(i -> sub.getExtraAs(LlmErrorEvent.TRACE_ERROR_TYPE_KEY));

        ReActTrace parent = mock(ReActTrace.class);
        when(parent.getRunId()).thenReturn("run-1");
        TaskTalent.SingleTaskOp op = new TaskTalent.SingleTaskOp();
        op.agent_name = "explore";
        op.description = "查代码";
        List<WebEvent<?>> events = newMapper().mapEvent(new TaskWrapEvent(parent, "call-A", "task-1", op, true, end));

        assertEquals(1, events.size());
        assertEquals(WebEventNames.TASK_DONE, events.get(0).getEvent());
        return ((TaskDonePayload) events.get(0).getPayload()).getStatus();
    }

    /** task_wait / task_stop 的 tool.end：结果换成按任务报告生成的摘要（不解析给模型看的结果文本） */
    @Test
    void taskWaitEndShowsSummary() {
        ChatMessage result = TaskToolViewTest.resultWith(TaskTalent.TOOL_TASK_WAIT,
                TaskToolViewTest.item("查代码", TaskTalent.STATUS_SUCCESS, null),
                TaskToolViewTest.item("改文档", "running", null));
        ToolCallEndEvent end = new ToolCallEndEvent(new ReActTrace(), "call-w", TaskTalent.TOOL_TASK_WAIT,
                new HashMap<>(), result, false, null, 10L);

        List<WebEvent<?>> events = newMapper().mapEvent(end);

        assertEquals(1, events.size());
        assertEquals(WebEventNames.TOOL_END, events.get(0).getEvent());
        ToolEndPayload payload = (ToolEndPayload) events.get(0).getPayload();
        assertEquals("查代码: done\n改文档: pending", payload.getResult());
        // 前端按任务报告画状态图标
        assertEquals(2, payload.getTaskReport().size());
        assertEquals("查代码", ((Map<?, ?>) payload.getTaskReport().get(0)).get("description"));
    }

    /** 后台任务结果在本轮推理前送达：下发 task.notice，带任务报告（前端据此结算上一轮的任务组） */
    @Test
    void taskNoticeCarriesReport() {
        ReActTrace trace = mock(ReActTrace.class);
        when(trace.getRunId()).thenReturn("run-2");
        Map<String, Object> item = TaskToolViewTest.item("查代码", TaskTalent.STATUS_FAILURE, "cancelled");

        List<WebEvent<?>> events = newMapper().mapEvent(new TaskNoticeEvent(trace, Collections.singletonList(item)));

        assertEquals(1, events.size());
        WebEvent<?> evt = events.get(0);
        assertEquals(WebEventNames.TASK_NOTICE, evt.getEvent());
        assertEquals("s1", evt.getSessionId());
        assertEquals("run-2", evt.getRunId());
        assertNull(evt.getTaskId(), "不归属某个任务组");
        List<?> report = ((TaskNoticePayload) evt.getPayload()).getTaskReport();
        assertEquals(1, report.size());
        assertEquals("task-1", ((Map<?, ?>) report.get(0)).get("taskId"));
        assertEquals("cancelled", ((Map<?, ?>) report.get(0)).get("failureKind"));
    }

    @Test
    void missingParentCallIdStaysNull() {
        List<WebEvent<?>> events = newMapper().mapEvent(wrap(null));

        assertEquals(1, events.size());
        assertNull(events.get(0).getParentCallId(), "取不到时不下发，前端退回按 taskId 分组");
    }
}

package org.noear.solon.codecli.api.web;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.noear.solon.codecli.workspace.WorkspaceContext;
import org.noear.solon.ai.agent.AgentSession;
import org.noear.solon.ai.agent.react.ReActTrace;
import org.noear.solon.ai.harness.agent.TaskNoticeEvent;
import org.noear.solon.codecli.api.web.event.WebEvent;
import org.noear.solon.codecli.api.web.event.WebEventNames;
import org.noear.solon.codecli.api.web.event.payload.TaskNoticePayload;
import org.noear.solon.codecli.api.web.pipeline.WebEventMapper;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** TaskNotice 报告从运行事件映射，不再从 HarnessInput 属性中读取。 */
class WebHostSinkTaskReportTest {
    @Test
    void taskNoticeEventCarriesReportThroughNormalRunMapping() {
        AgentSession session = mock(AgentSession.class);
        when(session.getSessionId()).thenReturn("s1");
        ReActTrace trace = mock(ReActTrace.class);
        when(trace.getRunId()).thenReturn("run-notice");
        when(trace.getAgentName()).thenReturn("main");
        when(trace.getSession()).thenReturn(session);
        Map<String, Object> task = new HashMap<>();
        task.put("taskId", "task-1");
        task.put("description", "查代码");
        task.put("status", "failure");
        task.put("failureKind", "cancelled");

        WebEventMapper mapper = new WebEventMapper(null, null, session, null);
        List<WebEvent<?>> events = mapper.mapEvent(new TaskNoticeEvent(trace, Collections.singletonList(task)));

        assertEquals(1, events.size());
        WebEvent<?> event = events.get(0);
        assertEquals(WebEventNames.TASK_NOTICE, event.getEvent());
        assertEquals("s1", event.getSessionId());
        assertEquals("run-notice", event.getRunId());
        TaskNoticePayload payload = (TaskNoticePayload) event.getPayload();
        assertEquals(1, payload.getTaskReport().size());
        assertEquals("task-1", ((Map<?, ?>) payload.getTaskReport().get(0)).get("taskId"));
        assertEquals("cancelled", ((Map<?, ?>) payload.getTaskReport().get(0)).get("failureKind"));
    }

    @Test
    void heldTaskResultsEmitTaskHeldWithReportAndNoDone() {
        WebGate gate = mock(WebGate.class);
        WorkspaceContext ctx = mock(WorkspaceContext.class);
        when(gate.contextOf("t")).thenReturn(ctx);
        Map<String, Object> task = new HashMap<>();
        task.put("taskId", "task-1");
        task.put("status", "success");

        new WebHostSink(gate).taskHeld("t", "s1", Collections.singletonList(task));

        @SuppressWarnings({"unchecked", "rawtypes"})
        ArgumentCaptor<WebEvent<?>> captor = (ArgumentCaptor) ArgumentCaptor.forClass(WebEvent.class);
        verify(gate).emitToClient(eq(ctx), eq("s1"), captor.capture());
        WebEvent<?> event = captor.getValue();
        assertEquals(WebEventNames.TASK_HELD, event.getEvent());
        TaskNoticePayload payload = (TaskNoticePayload) event.getPayload();
        assertEquals("task-1", ((Map<?, ?>) payload.getTaskReport().get(0)).get("taskId"));

        // 工作区已关闭：不发
        WebGate closed = mock(WebGate.class);
        new WebHostSink(closed).taskHeld("gone", "s1", Collections.singletonList(task));
        verify(closed, never()).emitToClient(any(), anyString(), any());
    }

    @Test
    void taskNoticePayloadDoesNotDependOnInputSideReportJson() {
        assertNull(WebEvent.ofUserInput("notice", "task_notification").getPayload().getTaskReport());
    }
}

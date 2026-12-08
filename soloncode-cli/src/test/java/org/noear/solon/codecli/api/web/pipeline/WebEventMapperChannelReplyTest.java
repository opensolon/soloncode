package org.noear.solon.codecli.api.web.pipeline;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.noear.solon.ai.agent.AgentSession;
import org.noear.solon.ai.harness.HarnessEngine;
import org.noear.solon.ai.agent.react.ReActTrace;
import org.noear.solon.ai.agent.react.RunEndEvent;
import org.noear.solon.ai.agent.react.task.ReasonEndEvent;
import org.noear.solon.codecli.api.web.WebStreamBuilder;
import org.noear.solon.codecli.api.web.event.WebEvent;
import org.noear.solon.codecli.api.web.event.WebEventNames;
import org.noear.solon.codecli.workspace.WorkspaceContext;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.*;

class WebEventMapperChannelReplyTest {
    @Test
    void finalReplyIsDispatchedOnceFromRunEnd() {
        WebStreamBuilder streamBuilder = mock(WebStreamBuilder.class);
        WorkspaceContext wsContext = mock(WorkspaceContext.class);
        AgentSession session = mock(AgentSession.class);
        Map<String, Object> attrs = new HashMap<>();
        attrs.put(HarnessEngine.ATTR_AGENT_EFFECTIVE, "main");
        when(session.getSessionId()).thenReturn("s1");
        when(session.attrs()).thenReturn(attrs);

        ReActTrace reasonTrace = mock(ReActTrace.class);
        when(reasonTrace.getAgentName()).thenReturn("main");
        ReasonEndEvent reasonEnd = mock(ReasonEndEvent.class);
        when(reasonEnd.getTrace()).thenReturn(reasonTrace);
        when(reasonEnd.getText()).thenReturn("最终答复");
        when(reasonEnd.isToolCalls()).thenReturn(false);

        ReActTrace runTrace = mock(ReActTrace.class);
        when(runTrace.getFinalAnswer()).thenReturn("最终答复");
        RunEndEvent runEnd = mock(RunEndEvent.class);
        when(runEnd.getTrace()).thenReturn(runTrace);
        when(runEnd.getText()).thenReturn("最终答复");

        WebEventMapper mapper = new WebEventMapper(streamBuilder, wsContext, session, null);

        List<WebEvent<?>> reasonEvents = mapper.mapEvent(reasonEnd);
        assertFalse(WebEvent.isNotEmpty(reasonEvents.get(0)));
        verifyNoInteractions(streamBuilder);

        List<WebEvent<?>> runEvents = mapper.mapEvent(runEnd);
        assertEquals(WebEventNames.SYSTEM_TRACE, runEvents.get(0).getEvent());
        verify(streamBuilder, times(1))
                .replyToBoundChannel(wsContext, "s1", "最终答复", true);
    }

    @Test
    void blankToolCallRoundIsNotPushedToIm() {
        WebStreamBuilder streamBuilder = mock(WebStreamBuilder.class);
        WorkspaceContext wsContext = mock(WorkspaceContext.class);
        AgentSession session = mainSession();
        WebEventMapper mapper = new WebEventMapper(streamBuilder, wsContext, session, null);

        // 模型调用工具前常只输出空白正文；每轮都推会在 IM 刷出一串空气泡
        for (String blank : new String[]{"", "\n\n", " \t\r\n", "\u3000\u200B\uFEFF\u00A0"}) {
            mapper.mapEvent(reasonEnd("main", blank, true));
        }
        // 子代理的空白结果同理
        mapper.mapEvent(reasonEnd("explore", "\n", false));

        verifyNoInteractions(streamBuilder);
    }

    @Test
    void toolCallRoundWithTextIsPushedTrimmed() {
        WebStreamBuilder streamBuilder = mock(WebStreamBuilder.class);
        WorkspaceContext wsContext = mock(WorkspaceContext.class);
        AgentSession session = mainSession();
        WebEventMapper mapper = new WebEventMapper(streamBuilder, wsContext, session, null);

        mapper.mapEvent(reasonEnd("main", "\n\n我先看下配置文件。\n", true));

        verify(streamBuilder, times(1))
                .replyToBoundChannel(wsContext, "s1", "我先看下配置文件。", false);
        verifyNoMoreInteractions(streamBuilder);
    }

    private static AgentSession mainSession() {
        AgentSession session = mock(AgentSession.class);
        Map<String, Object> attrs = new HashMap<>();
        attrs.put(HarnessEngine.ATTR_AGENT_EFFECTIVE, "main");
        when(session.getSessionId()).thenReturn("s1");
        when(session.attrs()).thenReturn(attrs);
        return session;
    }

    private static ReasonEndEvent reasonEnd(String agentName, String text, boolean toolCalls) {
        ReActTrace trace = mock(ReActTrace.class);
        when(trace.getAgentName()).thenReturn(agentName);
        ReasonEndEvent event = mock(ReasonEndEvent.class);
        when(event.getTrace()).thenReturn(trace);
        when(event.getText()).thenReturn(text);
        when(event.isToolCalls()).thenReturn(toolCalls);
        return event;
    }

    @Test
    void abnormalRunRepliesWithErrorInsteadOfFinalReply() {
        WebStreamBuilder streamBuilder = mock(WebStreamBuilder.class);
        WorkspaceContext wsContext = mock(WorkspaceContext.class);
        AgentSession session = mock(AgentSession.class);
        Map<String, Object> attrs = new HashMap<>();
        attrs.put(HarnessEngine.ATTR_AGENT_EFFECTIVE, "main");
        when(session.getSessionId()).thenReturn("s1");
        when(session.attrs()).thenReturn(attrs);

        ReActTrace trace = mock(ReActTrace.class);
        when(trace.getAgentName()).thenReturn("main");
        when(trace.getFinalAnswer()).thenReturn("相同答复");

        ReasonEndEvent reasonEnd = mock(ReasonEndEvent.class);
        when(reasonEnd.getTrace()).thenReturn(trace);
        when(reasonEnd.getText()).thenReturn("相同答复");

        RunEndEvent runEnd = mock(RunEndEvent.class);
        when(runEnd.getTrace()).thenReturn(trace);
        when(runEnd.getText()).thenReturn("相同答复");
        when(runEnd.isAbnormal()).thenReturn(true);

        WebEventMapper mapper = new WebEventMapper(streamBuilder, wsContext, session, null);
        mapper.mapEvent(reasonEnd);
        mapper.mapEvent(runEnd);

        ArgumentCaptor<Throwable> errorCaptor = ArgumentCaptor.forClass(Throwable.class);
        verify(streamBuilder, times(1))
                .replyErrorToBoundChannels(eq(wsContext), eq(session), errorCaptor.capture());
        assertEquals(IllegalStateException.class, errorCaptor.getValue().getClass());
        assertEquals("任务执行异常结束", errorCaptor.getValue().getMessage());
        verify(streamBuilder, never())
                .replyToBoundChannel(any(), anyString(), anyString(), eq(true));
        verifyNoMoreInteractions(streamBuilder);
    }
}

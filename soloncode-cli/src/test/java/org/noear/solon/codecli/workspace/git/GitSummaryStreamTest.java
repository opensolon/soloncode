package org.noear.solon.codecli.workspace.git;

import org.junit.jupiter.api.Test;
import org.noear.solon.ai.agent.AgentEvent;
import org.noear.solon.ai.agent.AgentSession;
import org.noear.solon.ai.agent.react.LlmErrorEvent;
import org.noear.solon.ai.agent.react.ReActRequest;
import org.noear.solon.ai.agent.react.ReActResponse;
import org.noear.solon.ai.agent.react.ReActTrace;
import org.noear.solon.ai.agent.react.RunEndEvent;
import org.noear.solon.ai.agent.react.task.ReasonDeltaEvent;
import org.noear.solon.ai.chat.event.ChatEventDefault;
import org.noear.solon.ai.chat.event.ChatEventType;
import org.noear.solon.ai.chat.message.AssistantMessage;
import org.noear.solon.ai.harness.HarnessEngine;
import org.noear.solon.ai.harness.agent.AgentDefinition;
import org.noear.solon.ai.harness.input.HarnessInput;
import org.noear.solon.ai.harness.input.InputOutcome;
import org.noear.solon.core.handle.Result;
import reactor.core.publisher.Flux;

import java.util.Collections;
import java.util.Locale;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

public class GitSummaryStreamTest {
    private final ReActTrace main = trace("git-summary");

    private static ReActTrace trace(String name) {
        ReActTrace trace = spy(new ReActTrace());
        when(trace.getAgentName()).thenReturn(name);
        return trace;
    }

    private static RunEndEvent end(ReActTrace trace, String text) {
        return new RunEndEvent(trace, new ReActResponse(trace.getSession(), trace, new AssistantMessage(text, "thinking")));
    }

    private Result<Map> summary(Flux<AgentEvent> events) throws Throwable {
        HarnessEngine engine = mock(HarnessEngine.class);
        AgentSession session = mock(AgentSession.class);
        when(engine.resolveAgent(null, "git-summary")).thenReturn(new AgentDefinition());
        when(engine.getSession("session")).thenReturn(session);
        when(engine.getSessionModel(session)).thenReturn("chosen");
        ReActRequest request = mock(ReActRequest.class);
        when(request.stream()).thenReturn(events);
        when(engine.handle(any(HarnessInput.class))).thenReturn(InputOutcome.task(null, "git-summary", "chosen", request));

        Result<Map> result = new GitService(".", engine).summary("session", Collections.singletonList("summary-example.txt"), Locale.CHINA);
        verify(engine).handle(argThat(input -> "git-summary".equals(input.getSelectedAgent())
                && "chosen".equals(input.getSelectedModel()) && Locale.CHINA.equals(input.getLocale())));
        verify(request).stream();
        verify(request, never()).call();
        return result;
    }

    @Test
    public void usesOnlyFinalBodyOfSelectedAgent() throws Throwable {
        ReActTrace child = trace("child");
        Result<Map> result = summary(Flux.just(
                new ReasonDeltaEvent(main, ChatEventDefault.of(ChatEventType.THINKING_DELTA).text("思考").build()),
                new ReasonDeltaEvent(main, ChatEventDefault.of(ChatEventType.TEXT_DELTA).text("片段").build()),
                new LlmErrorEvent(child, LlmErrorEvent.Type.TIMEOUT),
                end(main, "<think>分析</think>\n## **修复** `HTTP` 超时\n保留正文"),
                end(child, "子任务结果")));
        assertEquals(200, result.getCode(), result.getDescription());
        assertEquals("修复 HTTP 超时\n保留正文", result.getData().get("summary"));
    }

    @Test
    public void modelErrorOverridesNormalLookingFallback() throws Throwable {
        Result<Map> result = summary(Flux.just(new LlmErrorEvent(main, LlmErrorEvent.Type.HTTP), end(main, "更新配置")));
        assertEquals(500, result.getCode());
        assertNull(result.getData());
    }

    @Test
    public void terminalErrorAloneRejectsFallback() throws Throwable {
        main.setExtra(LlmErrorEvent.TRACE_ERROR_TYPE_KEY, LlmErrorEvent.Type.RATE_LIMIT);
        assertEquals(500, summary(Flux.just(end(main, "更新配置"))).getCode());
    }

    @Test
    public void waitsForCompletionEvenAfterRunEnd() throws Throwable {
        Result<Map> result = summary(Flux.concat(Flux.just(end(main, "更新配置")), Flux.error(new IllegalStateException("stream failed"))));
        assertEquals(500, result.getCode());
        assertEquals("stream failed", result.getDescription());
    }

    @Test
    public void missingOrAbnormalEndIsNotASummary() throws Throwable {
        assertEquals(500, summary(Flux.empty()).getCode());
        assertEquals(500, summary(Flux.just(end(main, "<think>思考</think>"))).getCode());
        main.setFinalAnswer("异常结束");
        assertEquals(500, summary(Flux.just(end(main, main.getFinalAnswer()))).getCode());
    }
}

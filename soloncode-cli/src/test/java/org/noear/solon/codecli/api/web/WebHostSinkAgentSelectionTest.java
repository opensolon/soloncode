package org.noear.solon.codecli.api.web;

import org.junit.jupiter.api.Test;
import org.noear.solon.ai.agent.AgentSession;
import org.noear.solon.ai.agent.session.InMemoryAgentSession;
import org.noear.solon.ai.harness.HarnessEngine;
import org.noear.solon.ai.harness.extension.queue.QueueItem;
import org.noear.solon.ai.harness.host.Disposition;
import org.noear.solon.ai.harness.host.HostInput;
import org.noear.solon.ai.harness.input.HarnessInput;
import org.noear.solon.ai.harness.input.InputOrigin;
import org.noear.solon.ai.harness.input.InputOutcome;
import org.noear.solon.codecli.workspace.WorkspaceContext;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 受理后写会话级子代理选择的口径：用户这次发的消息带了选择就记下；
 * 队列续发的消息带的是入队时的代理，只管它自己那一轮，不能改写面板上的选择。
 */
class WebHostSinkAgentSelectionTest {

    @Test
    void userInputWithSelectedAgentUpdatesSessionSelection() throws Exception {
        HarnessEngine engine = mock(HarnessEngine.class);
        AgentSession session = InMemoryAgentSession.of("s1");

        new WebHostSink(gateOf(engine)).admitted(hostInput(session, "explore", null));

        verify(engine).setSessionAgent(session, "explore");
    }

    @Test
    void dispatchedQueueItemDoesNotOverwriteSessionSelection() throws Exception {
        HarnessEngine engine = mock(HarnessEngine.class);
        AgentSession session = InMemoryAgentSession.of("s1");

        new WebHostSink(gateOf(engine)).admitted(hostInput(session, "explore", queueItem("q1", "补一句")));

        verify(engine, never()).setSessionAgent(any(), anyString());
    }

    private static WebGate gateOf(HarnessEngine engine) {
        WorkspaceContext ctx = mock(WorkspaceContext.class);
        when(ctx.getEngine()).thenReturn(engine);
        WebGate gate = mock(WebGate.class);
        when(gate.contextOf("t")).thenReturn(ctx);
        return gate;
    }

    /** HostInput 由框架创建（工厂方法包内可见），测试经反射构造 */
    private static HostInput hostInput(AgentSession session, String selectedAgent, QueueItem queueItem) throws Exception {
        return hostInput(session, HarnessInput.of(session, "hi").selectedAgent(selectedAgent), queueItem);
    }

    private static HostInput hostInput(AgentSession session, HarnessInput in, QueueItem queueItem) throws Exception {
        Method of = HostInput.class.getDeclaredMethod("of", Disposition.class, String.class, AgentSession.class,
                InputOrigin.class, String.class, InputOutcome.class, QueueItem.class, HarnessInput.class);
        of.setAccessible(true);
        return (HostInput) of.invoke(null, Disposition.STARTED, "t", session, InputOrigin.NONE, "hi",
                InputOutcome.ignored(), queueItem, in);
    }

    private static QueueItem queueItem(String id, String text) throws Exception {
        Constructor<QueueItem> c = QueueItem.class.getDeclaredConstructor(
                String.class, String.class, InputOrigin.class, long.class, String.class);
        c.setAccessible(true);
        return c.newInstance(id, text, InputOrigin.NONE, System.currentTimeMillis(), "pending");
    }
}

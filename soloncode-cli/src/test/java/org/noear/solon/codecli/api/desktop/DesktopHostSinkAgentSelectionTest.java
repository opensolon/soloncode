package org.noear.solon.codecli.api.desktop;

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

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * 桌面端受理后写会话级子代理选择：用户消息照写（没带就是主代理）；
 * 程序轮（后台任务通知、goal 等）不是用户的选择，不改写。
 */
class DesktopHostSinkAgentSelectionTest {

    @Test
    void userInputWritesAgentSelection() throws Exception {
        HarnessEngine engine = mock(HarnessEngine.class);
        AgentSession session = InMemoryAgentSession.of("s1");

        new DesktopHostSink(gateOf(engine)).admitted(hostInput(session, HarnessInput.of(session, "hi")));

        // 桌面端「每条消息显式」：没带代理即主代理
        verify(engine).setSessionAgent(eq(session), eq("main"));
    }

    @Test
    void programInputDoesNotWriteAgentSelection() throws Exception {
        HarnessEngine engine = mock(HarnessEngine.class);
        AgentSession session = InMemoryAgentSession.of("s1");

        new DesktopHostSink(gateOf(engine)).admitted(hostInput(session,
                HarnessInput.ofProgram(session, "notice", "task_notification").selectedAgent("explore")));

        verify(engine, never()).setSessionAgent(any(), anyString());
    }

    private static WsGate gateOf(HarnessEngine engine) throws Exception {
        WsGate gate = mock(WsGate.class);
        Field field = WsGate.class.getDeclaredField("engine");
        field.setAccessible(true);
        field.set(gate, engine);
        return gate;
    }

    /** HostInput 由框架创建（工厂方法包内可见），测试经反射构造 */
    private static HostInput hostInput(AgentSession session, HarnessInput in) throws Exception {
        Method of = HostInput.class.getDeclaredMethod("of", Disposition.class, String.class, AgentSession.class,
                InputOrigin.class, String.class, InputOutcome.class, QueueItem.class, HarnessInput.class);
        of.setAccessible(true);
        return (HostInput) of.invoke(null, Disposition.STARTED, "t", session, InputOrigin.NONE, in.getText(),
                InputOutcome.ignored(), null, in);
    }
}

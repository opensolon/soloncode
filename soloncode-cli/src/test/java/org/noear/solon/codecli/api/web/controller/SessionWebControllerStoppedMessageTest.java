package org.noear.solon.codecli.api.web.controller;

import org.junit.jupiter.api.Test;
import org.noear.solon.ai.agent.AgentTrace;
import org.noear.solon.ai.agent.session.InMemoryAgentSession;
import org.noear.solon.ai.chat.message.AssistantMessage;
import org.noear.solon.ai.chat.message.ChatMessage;
import org.noear.solon.ai.harness.InterruptPlan;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 被用户停止的一轮在历史消息里的视图：前端据 interrupted + stopText 在气泡里画「已停止。」块，
 * 与实时流停止时（WebRunSink.onUserStop 发的 system.error）一致。
 */
public class SessionWebControllerStoppedMessageTest {
    // 只调用读内存会话的纯函数路径，不碰工作区
    private final SessionWebController controller = new SessionWebController(null);

    private static AssistantMessage stopped(String text, boolean partial) {
        AssistantMessage msg = ChatMessage.ofAssistant(text);
        msg.addMetadata(AgentTrace.META_RUN_ID, "run-1");
        msg.addMetadata(AgentTrace.META_INTERRUPTED, true);
        if (partial) {
            msg.addMetadata(AgentTrace.META_PARTIAL, true);
        }
        return msg;
    }

    private List<Map> read(ChatMessage... messages) {
        InMemoryAgentSession session = new InMemoryAgentSession("s1");
        for (ChatMessage m : messages) {
            session.addMessage(m);
        }
        return controller.readMessagesFromSession(session);
    }

    @Test
    public void stopOnlyMessageCarriesStopText() {
        String cancel = InterruptPlan.cancelText((java.util.Locale) null);
        List<Map> items = read(ChatMessage.ofUser("hi"), stopped(cancel, false));

        Map item = items.get(1);
        assertEquals(true, item.get("interrupted"));
        assertNull(item.get("partial"));
        assertEquals(cancel, item.get("stopText"));
        assertEquals("run-1", item.get("runId"));
    }

    @Test
    public void partialMessageKeepsTextAndCarriesStopText() {
        List<Map> items = read(ChatMessage.ofUser("hi"), stopped("写到一半", true));

        Map item = items.get(1);
        assertEquals("写到一半", item.get("content"));
        assertEquals(true, item.get("partial"));
        assertEquals(InterruptPlan.cancelText(new InMemoryAgentSession("s1")), item.get("stopText"));
    }

    @Test
    public void emptyStoppedMessageIsNotDropped() {
        // 执行线程补写的收尾答复正文可为空：仍要保留，否则刷新后「已停止」块会消失
        List<Map> items = read(ChatMessage.ofUser("hi"), stopped("", false));

        assertEquals(2, items.size());
        assertEquals("", items.get(1).get("content"));
        assertNotNull(items.get(1).get("stopText"));
    }

    @Test
    public void normalMessageHasNoStopText() {
        List<Map> items = read(ChatMessage.ofUser("hi"), ChatMessage.ofAssistant("答复"));

        assertNull(items.get(1).get("interrupted"));
        assertNull(items.get(1).get("stopText"));
    }
}

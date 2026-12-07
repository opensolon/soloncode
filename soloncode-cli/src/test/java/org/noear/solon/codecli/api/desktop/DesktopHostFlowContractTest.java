package org.noear.solon.codecli.api.desktop;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.noear.snack4.ONode;
import org.noear.solon.ai.agent.AgentSession;
import org.noear.solon.ai.agent.AgentTrace;
import org.noear.solon.ai.agent.react.ReActTrace;
import org.noear.solon.ai.agent.react.intercept.HITLInterceptor;
import org.noear.solon.ai.agent.react.intercept.HITLStrategy;
import org.noear.solon.ai.agent.session.InMemoryAgentSession;
import org.noear.solon.ai.chat.ChatConfig;
import org.noear.solon.ai.chat.message.AssistantMessage;
import org.noear.solon.ai.chat.message.ChatMessage;
import org.noear.solon.ai.harness.agent.TaskNoticeEvent;
import org.noear.solon.ai.harness.HarnessEngine;
import org.noear.solon.ai.harness.agent.TaskTalent;
import org.noear.solon.ai.harness.input.HarnessInput;
import org.noear.solon.ai.harness.extension.goal.GoalExtension;
import org.noear.solon.ai.harness.extension.goal.GoalSpec;
import org.noear.solon.ai.harness.extension.goal.GoalStatus;
import org.noear.solon.ai.harness.extension.queue.QueueExtension;
import org.noear.solon.ai.harness.util.TraceUtil;
import org.noear.solon.net.websocket.WebSocket;

import com.sun.net.httpserver.HttpServer;

import java.lang.reflect.Field;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 桌面端接入 HarnessHost 后的包序契约（真实引擎 + 真实骨架，只替换 WebSocket）。
 *
 * <p>前端协议的底线：每轮恰好一个终态（done / error / hitl），流内消息带递增序号（可断线回放）；
 * 会话级回执（拒收、过期审批卡、停止）直接发给发起请求的连接。</p>
 */
class DesktopHostFlowContractTest {
    @TempDir
    Path tmp;

    private final Map<String, AgentSession> sessions = new ConcurrentHashMap<>();
    private final List<ONode> sent = new CopyOnWriteArrayList<>();
    private HarnessEngine engine;

    @AfterEach
    void shutdown() {
        if (engine != null) {
            engine.shutdown();
        }
    }

    private WsGate gate() throws Exception {
        return gate(null);
    }

    private WsGate gate(GoalExtension goal) throws Exception {
        return gate(goal, "http://localhost:1/v1"); // 连接即失败：ReAct 把错误收成回答文本，本轮很快结束
    }

    private WsGate gate(GoalExtension goal, String apiUrl) throws Exception {
        ChatConfig model = new ChatConfig();
        model.setName("fake");
        model.setModel("fake-model");
        model.setApiUrl(apiUrl);
        model.setApiKey("test");
        HarnessEngine.Builder builder = HarnessEngine.of(Files.createDirectories(tmp.resolve("ws")).toString(), tmp.resolve("home").toString())
                .sessionProvider((id, parentId, create) -> create ? sessions.computeIfAbsent(id, InMemoryAgentSession::of) : sessions.get(id))
                .modelAdd(model)
                .defaultModel("fake")
                .extensionAdd(QueueExtension.builder().build());
        if (goal != null) {
            builder.extensionAdd(goal);
        }
        engine = builder.build();
        return new WsGate(engine, null, goal);
    }

    private WebSocket socket(String sessionId) {
        WebSocket socket = mock(WebSocket.class);
        when(socket.paramOrDefault(eq("sessionId"), anyString())).thenReturn(sessionId);
        when(socket.id()).thenReturn("sock-" + sessionId);
        doAnswer(inv -> {
            sent.add(ONode.ofJson((String) inv.getArgument(0)));
            return null;
        }).when(socket).send(anyString());
        return socket;
    }

    private List<String> types() {
        List<String> types = new ArrayList<>();
        for (ONode n : sent) {
            types.add(n.get("type").getString());
        }
        return types;
    }

    private long count(String type) {
        return types().stream().filter(type::equals).count();
    }

    /** 按拦截器里登记的策略求值（策略表是私有的，测试经反射读取）；该工具没有登记策略时返回 null */
    @SuppressWarnings("unchecked")
    private static String evalTool(HITLInterceptor hitl, String toolName, Map<String, Object> args) throws Exception {
        Field f = HITLInterceptor.class.getDeclaredField("strategyMap");
        f.setAccessible(true);
        HITLStrategy strategy = ((Map<String, HITLStrategy>) f.get(hitl)).get(toolName);
        return strategy == null ? null : strategy.evaluate(null, args);
    }

    private static void await(Supplier<Boolean> cond, String message) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 30_000;
        while (System.currentTimeMillis() < deadline) {
            if (cond.get()) {
                return;
            }
            Thread.sleep(20);
        }
        fail(message);
    }

    @Test
    void taskNotificationProgramRunStreamsAndEndsOnceWhileLoopStaysHidden() throws Exception {
        WsGate gate = gate();
        WebSocket socket = socket("task-notice-session");
        gate.hostSink.bind("task-notice-session", socket);
        AgentSession session = engine.getSession("task-notice-session");

        gate.host.submit(WsGate.TENANT, session.getSessionId(),
                HarnessInput.ofProgram(session, "notice text", TaskTalent.SOURCE_TASK_NOTICE));

        await(() -> count("done") + count("error") >= 1, "任务通知程序轮应给桌面终态：" + types());
        await(() -> engine.isIdle(session), "通知程序轮收尾后会话应空闲");
        assertEquals(1, count("task_notice"), "任务通知程序轮须打开助手消息接收本轮输出：" + types());
        assertEquals(1, count("done") + count("error"), "恰好一个终态：" + types());
        assertEquals(1, sent.stream().filter(n -> "task_notice".equals(n.get("type").getString())).count());


        sent.clear();
        gate.host.submit(WsGate.TENANT, session.getSessionId(),
                HarnessInput.ofProgram(session, "loop text", "loop"));
        await(() -> engine.isIdle(session), "桌面隐藏 loop 程序轮仍应执行完成");
        assertEquals(0, count("task_notice"), "loop 不应冒充任务通知上屏");
    }

    @Test
    void desktopTaskNoticeProtocolCarriesStructuredReport() {
        AgentSession session = InMemoryAgentSession.of("notice-report");
        ReActTrace trace = mock(ReActTrace.class);
        when(trace.getRunId()).thenReturn("run-notice");
        when(trace.getAgentName()).thenReturn("main");
        when(trace.getSession()).thenReturn(session);
        Map<String, Object> item = new ConcurrentHashMap<>();
        item.put("taskId", "task-1");
        item.put("status", "success");
        ONode event = DesktopRunSink.taskNoticeEvent(session.getSessionId(),
                new TaskNoticeEvent(trace, java.util.Collections.singletonList(item)));
        assertEquals("task_notice", event.get("type").getString());
        assertEquals("task-1", event.get("report").get(0).get("taskId").getString());
        assertEquals("success", event.get("report").get(0).get("status").getString());
    }

    @Test
    void runEndsWithExactlyOneSequencedTerminal() throws Exception {
        WsGate gate = gate();
        WebSocket socket = socket("101");

        gate.onMessage(socket, "{\"input\":\"hello\"}");

        await(() -> count("done") + count("error") >= 1, "本轮应以终态收尾：" + types());
        await(() -> engine.isIdle(engine.getSessionOrNull("101")), "本轮结束后会话应空闲");
        Thread.sleep(200);
        assertEquals(1, count("done") + count("error"), "终态恰好一次：" + types());
        ONode terminal = sent.get(sent.size() - 1);
        assertTrue(terminal.get("sequence").getLong() > 0, "流内终态经流中转站投递（带序号、可回放）：" + terminal.toJson());
        assertEquals("101", terminal.get("sessionId").getString());
    }

    /** 桌面审批模式：bash_start 与 bash 同样审批（否则开启异步命令会话后可绕过）；bash_wait 只作用于已启动的会话，不单独审批 */
    @Test
    void desktopApprovalCoversBashStart() throws Exception {
        WsGate gate = gate();
        Map<String, Object> args = new ConcurrentHashMap<>();
        args.put("command", "touch a.txt");

        // 无会话时按默认模式（需要审批）
        assertNotNull(evalTool(gate.desktopHitlInterceptor, "bash", args));
        assertNotNull(evalTool(gate.desktopHitlInterceptor, "bash_start", args), "bash_start 不得绕过桌面审批");
        assertNull(evalTool(gate.desktopHitlInterceptor, "bash_wait", args));
    }

    @Test
    void interruptWithoutRunSendsReasonAndDoneOnce() throws Exception {
        WsGate gate = gate();
        WebSocket socket = socket("102");

        gate.onMessage(socket, "{\"input\":\"[(sec)interrupt]\"}");

        List<String> types = types();
        assertEquals(2, types.size(), types.toString());
        assertEquals("reason", types.get(0));
        assertEquals("done", types.get(1));
    }

    /**
     * 有 goal 的会话点停止：与普通轮次同一写法（host.interrupt），goal 由插件暂停而不是被删除，
     * 前端照样收到停止回执。原来走单独的 goal 分支：CANCEL_STREAM + goal.remove，目标与进度都丢了，也不发回执。
     */
    @Test
    void interruptPausesGoalInsteadOfRemovingIt() throws Exception {
        GoalExtension goal = GoalExtension.builder().jobManager(null).build();
        WsGate gate = gate(goal);
        WebSocket socket = socket("106");
        engine.getSession("106");
        assertTrue(goal.create("106", GoalSpec.of("目标").runNow(false)).isOk());

        gate.onMessage(socket, "{\"input\":\"[(sec)interrupt]\"}");

        assertNotNull(goal.get("106"), "停止不得删除 goal");
        assertEquals(GoalStatus.PAUSED, goal.get("106").getStatus(), "停止应暂停 goal（可在面板恢复）");
        assertEquals("[reason, done]", types().toString(), "没有在跑的轮次时与普通轮次一样兜底回执");
    }

    /**
     * goal 这一轮正在跑时点停止：停流之前 goal 已是 PAUSED（插件钩子先于停流）；被停的一轮不计迭代、不计错误，
     * 不向前端发 error；goal 保留、可恢复，也不会再拉起下一轮。前端收到 goal_status PAUSED 即收尾（与面板「暂停」同一套事件）。
     */
    @Test
    void interruptDuringGoalRoundPausesGoalWithoutError() throws Exception {
        CountDownLatch requested = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requested.countDown();
            try {
                release.await(30, TimeUnit.SECONDS); // 模型调用一直挂着，直到测试放行
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            exchange.sendResponseHeaders(500, -1);
            exchange.close();
        });
        server.start();
        try {
            GoalExtension goal = GoalExtension.builder().jobManager(null).build();
            WsGate gate = gate(goal, "http://127.0.0.1:" + server.getAddress().getPort() + "/v1/chat/completions");
            WebSocket socket = socket("107");
            AgentSession session = engine.getSession("107");
            gate.streamHub.begin("107", socket); // 与 startGoalStream 一样：后台轮次沿用这条流
            assertTrue(goal.create("107", GoalSpec.of("目标").runNow(false)).isOk());
            int iteration = goal.get("107").getCurrentIteration();

            assertTrue(goal.trigger("107").isOk());
            assertTrue(requested.await(30, TimeUnit.SECONDS), "goal 这一轮应已在调模型：" + types());
            assertEquals(1, count("goal_round"), types().toString());

            gate.onMessage(socket, "{\"input\":\"[(sec)interrupt]\"}");
            assertEquals(GoalStatus.PAUSED, goal.get("107").getStatus(), "停流之前 goal 就应已暂停");

            release.countDown();
            await(() -> engine.isIdle(session), "被停的一轮应收尾");
            Thread.sleep(200);

            assertNotNull(goal.get("107"), "停止不得删除 goal");
            assertEquals(GoalStatus.PAUSED, goal.get("107").getStatus(), "被停的一轮不得把 goal 熔断或改回运行");
            assertEquals(iteration, goal.get("107").getCurrentIteration(), "被停的一轮按跳过计，不加迭代");
            assertEquals(0, count("error"), "用户停止不是失败：" + types());
            assertEquals(1, count("goal_round"), "暂停后不得再拉起下一轮：" + types());
            assertTrue(sent.stream().anyMatch(n -> "goal_status".equals(n.get("type").getString())
                    && "PAUSED".equals(n.get("status").getString())), "前端靠 goal_status PAUSED 收尾：" + types());
        } finally {
            release.countDown();
            server.stop(0);
        }
    }

    @Test
    void staleHitlDecisionIsReportedToTheRequestingSocket() throws Exception {
        WsGate gate = gate();
        WebSocket socket = socket("103");
        engine.getSession("103");

        gate.onMessage(socket, "{\"type\":\"hitl_action\",\"sessionId\":\"103\",\"action\":\"approve\",\"callId\":\"nope\"}");

        assertEquals(1, sent.size(), types().toString());
        assertEquals("error", sent.get(0).get("type").getString());
        assertEquals("No pending HITL task", sent.get(0).get("text").getString());
    }

    @Test
    void selectionIsWrittenOnlyAfterAdmission() throws Exception {
        WsGate gate = gate();
        WebSocket socket = socket("104");

        gate.onMessage(socket, "{\"input\":\"hello\",\"mode\":\"plan\",\"reasoningEffort\":\"high\"}");

        await(() -> count("done") + count("error") >= 1, "本轮应以终态收尾：" + types());
        AgentSession session = engine.getSessionOrNull("104");
        assertEquals("plan", session.attrs().get(DesktopRunSink.SESSION_ATTR_RUN_MODE), "受理后写入运行模式");
    }

    /**
     * 对话框点停止是用户停止：本轮写入一条带中断标记的收尾答复（下一轮加载历史时据此补中断标记、回放已完成的过程）。
     * 若退化成程序停流（CANCEL_STREAM），这一轮只剩一条用户消息，下一轮模型看不出它被停过。
     */
    @Test
    void interruptRunningChatWritesInterruptedClosing() throws Exception {
        CountDownLatch requested = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requested.countDown();
            try {
                release.await(30, TimeUnit.SECONDS); // 模型调用一直挂着，直到测试放行
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            exchange.sendResponseHeaders(500, -1);
            exchange.close();
        });
        server.start();
        try {
            WsGate gate = gate(null, "http://127.0.0.1:" + server.getAddress().getPort() + "/v1/chat/completions");
            WebSocket socket = socket("108");

            gate.onMessage(socket, "{\"input\":\"hello\"}");
            assertTrue(requested.await(30, TimeUnit.SECONDS), "本轮应已在调模型：" + types());
            AgentSession session = engine.getSessionOrNull("108");

            gate.onMessage(socket, "{\"input\":\"[(sec)interrupt]\"}");
            release.countDown();
            await(() -> engine.isIdle(session), "被停的一轮应收尾");
            Thread.sleep(200);

            ReActTrace trace = TraceUtil.getCurrentTrace(session);
            assertNotNull(trace, "本轮应已建好 trace");
            List<ChatMessage> messages = session.getMessages();
            ChatMessage last = messages.get(messages.size() - 1);
            assertTrue(last instanceof AssistantMessage, "末尾应是本轮的收尾答复：" + messages);
            assertEquals(Boolean.TRUE, last.getMetadata().get(AgentTrace.META_INTERRUPTED), "收尾答复应带中断标记：" + last.getMetadata());
            assertEquals(trace.getRunId(), String.valueOf(last.getMetadata().get(AgentTrace.META_RUN_ID)), "收尾答复应属于本轮");
            assertEquals(1, messages.stream().filter(m -> m instanceof AssistantMessage).count(), "同一轮只留一条最终答复：" + messages);
        } finally {
            release.countDown();
            server.stop(0);
        }
    }
}

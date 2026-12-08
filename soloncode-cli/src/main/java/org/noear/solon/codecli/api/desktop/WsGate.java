/*
 * Copyright 2017-2026 noear.org and authors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.noear.solon.codecli.api.desktop;

import org.noear.snack4.ONode;
import org.noear.solon.ai.agent.AgentSession;
import org.noear.solon.ai.agent.react.ReActTrace;
import org.noear.solon.ai.agent.react.intercept.HITLInterceptor;
import org.noear.solon.ai.harness.HarnessEngine;
import org.noear.solon.ai.harness.InterruptMode;
import org.noear.solon.ai.i18n.AiI18n;
import org.noear.solon.ai.harness.HarnessResult;
import org.noear.solon.ai.harness.command.BufferedCommandOutputFactory;
import org.noear.solon.ai.harness.host.HarnessHost;
import org.noear.solon.ai.harness.extension.goal.GoalExtension;
import org.noear.solon.ai.harness.extension.goal.GoalSnapshot;
import org.noear.solon.ai.harness.extension.goal.GoalSpec;
import org.noear.solon.codecli.config.AgentFlags;
import org.noear.solon.codecli.config.AgentSettings;
import org.noear.solon.codecli.session.SessionIdOwnership;
import org.noear.solon.codecli.util.ReasoningSupportUtil;
import org.noear.solon.core.util.Assert;
import org.noear.solon.net.websocket.WebSocket;
import org.noear.solon.net.websocket.listener.SimpleWebSocketListener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Code CLI 桌面端 WebSocket 网关（组合根）。
 *
 * <p>原 1384 行的 {@code WsGate} 已按职责拆分，本类保留 WebSocket 生命周期、
 * Goal 流的启动/执行/中断与全部公开契约，具体职责由协作组件承担：</p>
 * <ul>
 *   <li>{@link DesktopInputRouter}：聊天输入解析、Agent 归一、命令分发、HITL 审批；</li>
 *   <li>{@link HarnessHost}：受理、开流、终态、续发积压、停止与 goal / loop 后台轮次（框架编排）；</li>
 *   <li>{@link DesktopHostSink} / {@link DesktopRunSink}：会话级回执与每轮的流输出（done/error/hitl 终态）；</li>
 *   <li>{@link DesktopEventConverter}：ReAct 事件 → WS 协议 JSON 转换；</li>
 *   <li>{@link DesktopGoalBroadcaster}：Goal 生命周期事件广播；</li>
 *   <li>{@link DesktopConfigHandler}：config 消息热更新与 YAML 持久化；</li>
 *   <li>{@link DesktopRunModes}：运行模式纯函数规则。</li>
 * </ul>
 * <p>WS 协议（type/text/sequence/done/error 字段）与 resume 语义零变化。</p>
 *
 * @author bai
 * @since 3.9.1
 */
public class WsGate extends SimpleWebSocketListener {
    private static final Logger LOG = LoggerFactory.getLogger(WsGate.class);
    private static final String SESSION_ID_DESKTOP = "desktop";
    /** 宿主骨架的租户键（桌面端只有一个引擎） */
    static final String TENANT = "desktop";

    /**
     * 桌面请求级审批器：按当前模式决定文件修改和命令是否在执行前暂停。
     * bash_start 与 bash 同样是执行命令，按 bash 审批（否则开启异步命令会话后可绕过）。
     */
    final HITLInterceptor desktopHitlInterceptor = new HITLInterceptor()
            .onTool("write", (trace, args) -> desktopApprovalReason(trace, "write", args))
            .onTool("edit", (trace, args) -> desktopApprovalReason(trace, "edit", args))
            .onTool("rm", (trace, args) -> desktopApprovalReason(trace, "rm", args))
            .onTool("bash", (trace, args) -> desktopApprovalReason(trace, "bash", args))
            .onTool("bash_start", (trace, args) -> desktopApprovalReason(trace, "bash", args));

    final HarnessEngine engine;
    final AgentSettings agentSettings;
    final GoalExtension goal;
    final DesktopStreamHub streamHub = new DesktopStreamHub();
    private final DesktopGoalBroadcaster goalBroadcaster;
    final DesktopEventConverter eventConverter;
    private final DesktopConfigHandler configHandler;
    private final DesktopInputRouter inputRouter;
    /** 会话级呈现（受理、回执、排队、拒收、审批） */
    final DesktopHostSink hostSink;
    /** 宿主骨架：受理、开流、终态、续发积压、停止、goal / loop 后台轮次 */
    final HarnessHost host;

    public WsGate(HarnessEngine engine, AgentSettings agentSettings,
                  GoalExtension goal) {
        this.engine = engine;
        this.agentSettings = agentSettings;
        this.goal = goal;
        this.goalBroadcaster = new DesktopGoalBroadcaster(engine, streamHub);
        this.eventConverter = new DesktopEventConverter(engine);
        this.configHandler = new DesktopConfigHandler(engine);
        this.inputRouter = new DesktopInputRouter(this);
        this.hostSink = new DesktopHostSink(this);
        this.host = HarnessHost.builder()
                .engines(tenant -> engine)
                .sink(hostSink)
                .input((tenant, in) -> {
                    // 命令内部触发的任务只记录意图（分发器交给引擎二段装配），流由骨架统一发起
                    in.commandOutputFactory(BufferedCommandOutputFactory.INSTANCE);
                    if (in.isProgram() == false) {
                        // 桌面端输入框允许换行与缩进（与 @子代理 解析同口径）
                        in.trimContent(true);
                    }
                })
                // goal / loop 后台轮次只接管桌面会话（Web / CLI 会话由各自入口认领）；
                // 行动证据、token、可停止、结束后续发都与 Web 同一条链
                .programRuns(SessionIdOwnership::isDesktop)
                .build();

        if (goal != null) {
            goal.addListener(goalBroadcaster::onGoalChanged);
        }
        // 首次绑定引擎：登记后台执行器、恢复桌面会话的 goal 调度、续发桌面会话的积压
        host.warmup(Collections.singletonList(TENANT));
    }

    /**
     * 会话能否永久删除：不占用且没有仍在执行的子任务（子会话存在本会话目录下，还在跑时删了会被写回来）。
     * 只取已存在的会话，不顺带新建。
     */
    public boolean isSessionRemovable(String sessionId) {
        if (Assert.isEmpty(sessionId)) {
            return true;
        }
        try {
            AgentSession session = engine.getSessionOrNull(sessionId);
            return session == null || engine.status(session).isRemovable();
        } catch (Throwable ignored) {
            return true;
        }
    }

    public boolean isSessionBusy(String sessionId) {
        if (Assert.isEmpty(sessionId)) {
            return false;
        }
        try {
            AgentSession session = engine.getSession(sessionId);
            return engine.status(session).isOccupied();
        } catch (Throwable ignored) {
            return false;
        }
    }

    public void configureGoalSession(String sessionId, String modelName, String agentName,
                              String workspace, String reasoningEffort) {
        if (Assert.isEmpty(sessionId)) {
            throw new IllegalArgumentException("sessionId is required");
        }
        AgentSession session = engine.getSession(sessionId);

        if (Assert.isNotEmpty(modelName)) {
            if (modelName.length() > 256 || engine.getModelOrNull(modelName) == null) {
                throw new IllegalArgumentException("Goal model is unavailable");
            }
            engine.setSessionModel(session, modelName);
        }

        if (Assert.isNotEmpty(agentName)) {
            String normalizedAgent = agentName.trim();
            if (!isValidAgentName(normalizedAgent) || engine.resolveAgent(session, normalizedAgent) == null) {
                throw new IllegalArgumentException("Goal Agent is unavailable");
            }
            engine.setSessionAgent(session, normalizedAgent);
        } else {
            engine.setSessionAgent(session, null);
        }

        if (Assert.isNotEmpty(workspace)) {
            try {
                Path root = Paths.get(workspace);
                if (!root.isAbsolute()) {
                    throw new IllegalArgumentException("Goal workspace must be absolute");
                }
                root = root.toRealPath().normalize();
                if (!Files.isDirectory(root)) {
                    throw new IllegalArgumentException("Goal workspace not found");
                }
                engine.setSessionCwd(session, root.toString());
            } catch (IOException error) {
                throw new IllegalArgumentException("Goal workspace is invalid", error);
            }
        }

        if (Assert.isNotEmpty(reasoningEffort)
                && ReasoningSupportUtil.normalizeEffort(reasoningEffort) == null) {
            throw new IllegalArgumentException("Invalid reasoning effort");
        }
        ReasoningSupportUtil.putSessionEffort(session, reasoningEffort, true);
        
        session.attrs().remove(DesktopRunSink.SESSION_ATTR_RUN_MODE);
    }

    static String extractGoalObjective(String input, String mode) {
        if (input == null) {
            return null;
        }
        String trimmed = input.trim();
        boolean command = trimmed.equalsIgnoreCase("/goal")
                || (trimmed.length() > 5 && trimmed.regionMatches(true, 0, "/goal", 0, 5)
                && Character.isWhitespace(trimmed.charAt(5)));
        if (command) {
            return trimmed.length() == 5 ? "" : trimmed.substring(5).trim();
        }
        return "goal".equalsIgnoreCase(mode) ? trimmed : null;
    }

    void startGoalStream(WebSocket socket, String sessionId, WsMessage req,
                         String objective, String cwd, String agentName) throws IOException {
        if (goal == null || !goal.hasScheduler()) {
            throw new IllegalStateException("Goal service is unavailable");
        }
        if (Assert.isEmpty(sessionId) || !SessionIdOwnership.isDesktop(sessionId)) {
            throw new IllegalArgumentException("Invalid Session ID");
        }
        String displayedObjective = Assert.isNotEmpty(req.getGoalObjective())
                ? req.getGoalObjective().trim() : objective;
        if (Assert.isEmpty(displayedObjective) || displayedObjective.length() > 20_000) {
            throw new IllegalArgumentException(Assert.isEmpty(displayedObjective)
                    ? "请输入 Goal 目标" : "Goal 内容不能超过 20000 个字符");
        }

        Long maxTokens = normalizeGoalBudget(req.getGoalMaxTokens(), 1_000_000_000L, "Token");
        Long maxDurationMinutes = normalizeGoalBudget(req.getGoalMaxDurationMinutes(), 525_600L, "时长");
        Integer maxIterations = normalizeGoalIterations(req.getGoalMaxIterations());
        String effectiveObjective = appendGoalAttachments(objective, req.getAttachments(), cwd);

        String goalWorkspace = Assert.isNotEmpty(cwd) && Paths.get(cwd).isAbsolute() ? cwd : null;
        configureGoalSession(sessionId, req.getModel(), agentName, goalWorkspace, req.getReasoningEffort());

        AgentSession session = engine.getSession(sessionId);
        goalBroadcaster.clearCompleted(sessionId);
        streamHub.begin(sessionId, socket);

        // create 内部自带单槽校验（终态才允许覆盖），与 CLI/Web 同一口径。
        // 执行正文（含附件）与展示正文分离：一次成型、只广播一次，不会把附件全文推送成中间态。
        // runNow(false)：只挂 job 不立即跑（首轮由本方法的会话流自己驱动，与 Web 端创建不同）
        // 界面语言随请求带来：之后的轮次由后台调度发起，没有输入可取语言
        HarnessResult<GoalSnapshot> created = goal.create(sessionId, GoalSpec.of(effectiveObjective)
                .displayObjective(displayedObjective)
                .locale(AiI18n.toLocale(req.getGoalLocale()))
                .maxTokens(maxTokens != null ? maxTokens : 0L)
                .maxDuration(maxDurationMinutes != null
                        ? Duration.ofMinutes(maxDurationMinutes) : null)
                .maxIterations(maxIterations != null ? maxIterations : 0)
                .runNow(false));
        if (!created.isOk()) {
            // 门面不再抛业务异常：按原约定转回 IllegalStateException（调用方据此回执失败）
            throw new IllegalStateException(created.getDetail() != null ? created.getDetail() : "Goal cannot be created");
        }
    }

    private Long normalizeGoalBudget(Long value, long maximum, String label) {
        if (value == null || value == 0L) {
            return null;
        }
        if (value < 0L || value > maximum) {
            throw new IllegalArgumentException("Goal " + label + "预算无效");
        }
        return value;
    }

    private Integer normalizeGoalIterations(Integer value) {
        if (value == null || value == 0) {
            return null;
        }
        if (value < 0 || value > 10_000) {
            throw new IllegalArgumentException("Goal 轮次限制无效");
        }
        return value;
    }

    private String appendGoalAttachments(String objective, List<WsMessage.WsAttachment> attachments,
                                         String cwd) throws IOException {
        if (attachments == null || attachments.isEmpty()) {
            return objective;
        }
        if (attachments.size() > DesktopAttachmentSupport.MAX_ATTACHMENTS) {
            throw new IllegalArgumentException("附件数量不能超过 10 个");
        }

        int totalAttachmentBytes = 0;
        List<String> names = new ArrayList<>();
        for (WsMessage.WsAttachment attachment : attachments) {
            if (attachment == null || (!("image".equals(attachment.getType()))
                    && !("file".equals(attachment.getType())))) {
                throw new IllegalArgumentException("附件类型无效");
            }
            byte[] bytes = DesktopAttachmentSupport.decode(attachment);
            totalAttachmentBytes += bytes.length;
            if (totalAttachmentBytes > DesktopAttachmentSupport.MAX_TOTAL_ATTACHMENT_BYTES) {
                throw new IllegalArgumentException("附件总大小不能超过 50 MB");
            }
            names.add(DesktopAttachmentSupport.save(Paths.get(cwd), attachment.getName(), bytes));
        }

        StringBuilder input = new StringBuilder();
        for (String name : names) {
            input.append("[附件: ").append(name).append("]\n");
        }
        return input.append(objective).toString();
    }

    public void interruptGoalSession(String sessionId) {
        try {
            // 只停 goal 的当前轮次（不落取消消息、保留排队）
            host.admin(TENANT).interrupt(sessionId, InterruptMode.CANCEL_STREAM);
        } catch (Throwable error) {
            LOG.debug("[Desktop] Goal interrupt skipped for {}: {}", sessionId, error.getMessage());
        }
    }

    @Override
    public void onOpen(WebSocket socket) {
        String sessionId = socket.paramOrDefault("sessionId", SESSION_ID_DESKTOP);
        String sessionCwd = socket.param(AgentFlags.X_SESSION_CWD);//工作区

        if (Assert.isNotEmpty(sessionId)) {
            if (sessionId.contains("..") || sessionId.contains("/") || sessionId.contains("\\")) {
                socket.send("{\"type\":\"error\",\"text\":\"Invalid Session ID\"}");
                socket.close();
                return;
            }
        }

        if (Assert.isNotEmpty(sessionCwd)) {
            if (sessionCwd.contains("..")) {
                socket.send("{\"type\":\"error\",\"text\":\"Invalid Session Cwd\"}");
                socket.close();
                return;
            }

            AgentSession session = engine.getSession(sessionId);
            engine.setSessionCwdIfAbsent(session, sessionCwd);
        }

        if ("1".equals(socket.param("resume"))) {
            long afterSequence = parseSequence(socket.param("afterSequence"));
            if (!streamHub.attach(sessionId, socket, afterSequence)) {
                socket.send(new ONode().set("type", "error")
                        .set("sessionId", sessionId)
                        .set("text", "会话流已失效，无法恢复连接")
                        .toJson());
                socket.close();
            }
        }
    }

    @Override
    public void onClose(WebSocket socket) {
        streamHub.detach(socket);
        hostSink.unbind(socket);
    }

    @Override
    public void onMessage(WebSocket socket, String text) throws IOException {
        try {
            // 先判断消息类型（config 消息结构不同于 chat 消息）
            ONode root = ONode.ofJson(text);
            String msgType = root.get("type") != null ? root.get("type").getString() : null;

            if ("config".equals(msgType)) {
                configHandler.handle(socket, root);
                return;
            }

            if ("hitl_action".equals(msgType)) {
                inputRouter.handleHitlAction(socket, root);
                return;
            }

            inputRouter.handleChat(socket, root);
        } catch (Exception e) {
            String errorMsg = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
            socket.send(new ONode().set("type", "error")
                    .set("text", errorMsg).toJson());
        }
    }

    private long parseSequence(String value) {
        if (value == null || value.isEmpty()) {
            return 0L;
        }
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException ignored) {
            return 0L;
        }
    }

    boolean isValidAgentName(String name) {
        if (Assert.isEmpty(name)) return false;
        int codePointCount = name.codePointCount(0, name.length());
        if (codePointCount > 64) return false;

        for (int offset = 0; offset < name.length(); ) {
            int codePoint = name.codePointAt(offset);
            if (!Character.isLetterOrDigit(codePoint) && codePoint != '-' && codePoint != '_') {
                return false;
            }
            offset += Character.charCount(codePoint);
        }
        return true;
    }

    private String desktopApprovalReason(ReActTrace trace, String toolName, Map<String, Object> args) {
        AgentSession session = trace == null ? null : trace.getSession();
        Object configuredMode = session == null ? null : session.attrs().get(DesktopRunSink.SESSION_ATTR_RUN_MODE);
        String runMode = DesktopRunModes.normalize(configuredMode == null ? null : String.valueOf(configuredMode));
        if (!DesktopRunModes.requiresApproval(runMode, toolName, args)) {
            return null;
        }
        if ("bash".equals(toolName)) {
            return "桌面执行模式要求批准此命令";
        }
        return "桌面审批执行模式要求批准此文件修改";
    }

    /** 兼容入口：运行模式归一化（原 WsGate.normalizeDesktopRunMode），测试与既有调用仍可用。 */
    static String normalizeDesktopRunMode(String mode) {
        return DesktopRunModes.normalize(mode);
    }

    /** 兼容入口：是否需要桌面审批（原 WsGate.requiresDesktopApproval）。 */
    static boolean requiresDesktopApproval(String mode, String toolName) {
        return DesktopRunModes.requiresApproval(mode, toolName);
    }

    /** 带参数的判定：记忆目录（@workspace-memory / @user-memory）的写入与删除免审批。 */
    static boolean requiresDesktopApproval(String mode, String toolName, Map<String, Object> args) {
        return DesktopRunModes.requiresApproval(mode, toolName, args);
    }
}

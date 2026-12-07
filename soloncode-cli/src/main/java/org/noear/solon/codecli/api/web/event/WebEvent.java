package org.noear.solon.codecli.api.web.event;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.noear.solon.ai.harness.extension.goal.GoalExtension;
import org.noear.solon.ai.harness.extension.loop.LoopExtension;
import org.noear.solon.ai.harness.extension.steer.SteerMessage;
import org.noear.solon.codecli.api.web.event.payload.*;
import org.noear.solon.codecli.api.web.event.payload.UiPatchPayload;
import org.noear.solon.codecli.api.web.event.payload.UiRenderPayload;

import java.io.Serializable;
import java.util.List;
import java.util.Map;

/**
 * SAEP 2.0 (Solon Agent Event Protocol) 统一事件信封
 *
 * @param <T> 专属载荷类型
 * @author noear
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WebEvent<T> implements Serializable {

    public static final WebEvent<?> EMPTY = new WebEvent<>();

    /**
     * Web 端直接输入的来源标签：前端据此隐藏来源徽标（自家输入无需标注）
     */
    public static final String SOURCE_LABEL_WEB = "Web";

    /** goal 后台轮次的来源展示名 */
    public static final String SOURCE_LABEL_GOAL = "Goal";

    /** loop 后台轮次的来源展示名 */
    public static final String SOURCE_LABEL_LOOP = "Loop";

    /**
     * 点分命名空间事件名，例如 "message.delta", "tool.start"
     */
    private String event;

    /**
     * 会话 ID
     */
    private String sessionId;

    /**
     * 单次任务运行的跟踪 ID（对应底层 AgentEvent 的 runId）
     */
    private String runId;

    /**
     * 子任务 ID (可选)：有值代表该事件归属某个 task 组（子代理任务）
     */
    private String taskId;

    /**
     * 发起该子任务调用的父 task / task_start 工具调用 id (可选)：与 taskId 平级，等于父流 tool.start 的 callId。
     * 同一子任务带 task_id 续跑时 taskId 不变、本字段不同，前端据此每次调用建一个 task 组（组键 parentCallId + taskId）。
     */
    private String parentCallId;

    /**
     * 推理轮次标识 (可选)：同一 reasonId 的思考/正文/工具事件归属同一 reason 组，
     * 前端据此将同一轮输出分组，避免后一轮最终消息错接到前一轮分组。
     */
    private String reasonId;

    /**
     * 触发该事件的代理名称 (可选)
     */
    private String agentName;

    /**
     * 子任务描述 (可选)：与 taskId 平级，随子代理的每个事件下发，
     * 前端据此把 task 组标题显示为「任务描述」而不是只有代理名（原先仅 task.done 携带，流式期间看不到）。
     */
    private String taskDescription;

    /**
     * 毫秒时间戳
     */
    @Builder.Default
    private long timestamp = System.currentTimeMillis();

    /**
     * 强类型专属载荷
     */
    private T payload;

    public static boolean isNotEmpty(WebEvent<?> event) {
        return event != null && event.event != null;
    }

    public static <T> WebEvent<T> of(String event, T payload) {
        WebEvent<T> evt = new WebEvent<>();
        evt.setEvent(event);
        evt.setPayload(payload);
        return evt;
    }

    public static WebEvent<Void> ofDone() {
        return of(WebEventNames.SYSTEM_DONE, null);
    }

    public static WebEvent<SystemErrorPayload> ofError(String message) {
        return ofError(null, message);
    }

    public static WebEvent<SystemErrorPayload> ofError(String code, String message) {
        return of(WebEventNames.SYSTEM_ERROR, SystemErrorPayload.builder()
                .code(code)
                .message(message)
                .build());
    }

    public static WebEvent<SystemErrorPayload> ofError(Throwable err) {
        String msg = (err != null && err.getMessage() != null) ? err.getMessage() : "未知错误";
        return ofError(null, msg);
    }

    public static WebEvent<MessagePayload> ofText(String text) {
        return ofText(null, text);
    }

    public static WebEvent<MessagePayload> ofText(String reasonId, String text) {
        WebEvent<MessagePayload> evt = of(WebEventNames.MESSAGE_DELTA, MessagePayload.builder().delta(text).build());
        evt.setReasonId(reasonId);
        return evt;
    }

    public static WebEvent<ThoughtPayload> ofReason(String reasonId, String text) {
        WebEvent<ThoughtPayload> evt = of(WebEventNames.THOUGHT_DELTA, ThoughtPayload.builder().delta(text).build());
        evt.setReasonId(reasonId);
        return evt;
    }

    public static WebEvent<ThoughtPayload> ofReason(String text) {
        return ofReason(null, text);
    }

    /**
     * 思考流闭合信号：前端收到后立即结束该 reasonId 的思考块（停转转），
     * 不必等待后续正文/工具事件或 system.done 兜底。
     * delta 携带 END 帧的残余文本（正常为空，防御性透传）。
     */
    public static WebEvent<ThoughtPayload> ofThoughtDone(String reasonId, String text) {
        WebEvent<ThoughtPayload> evt = of(WebEventNames.THOUGHT_DONE, ThoughtPayload.builder()
                .delta(text == null ? "" : text).build());
        evt.setReasonId(reasonId);
        return evt;
    }

    public static WebEvent<ToolStartPayload> ofToolCallStart(String toolName, String toolTitle, Map<String, Object> args) {
        return of(WebEventNames.TOOL_START, ToolStartPayload.builder()
                .name(toolName)
                .title(toolTitle)
                .args(args)
                .build());
    }

    public static WebEvent<ToolEndPayload> ofToolCallEnd(String text) {
        return of(WebEventNames.TOOL_END, ToolEndPayload.builder()
                .result(text)
                .build());
    }

    public static WebEvent<HitlPayload> ofHitl(String toolName, String toolTitle, Map<String, Object> args,
                                               String command, String callId, String comment) {
        return of(WebEventNames.HITL_PENDING, HitlPayload.builder()
                .toolName(toolName)
                .toolTitle(toolTitle)
                .args(args)
                .command(command)
                .callId(callId)
                .comment(comment)
                .build());
    }

    public static WebEvent<TaskDonePayload> ofTaskDone(String status) {
        return of(WebEventNames.TASK_DONE, TaskDonePayload.builder().status(status).build());
    }

    public static WebEvent<SystemTracePayload> ofTrace(String model, Long totalTokens, Long elapsedSeconds, String finalAnswer) {
        return of(WebEventNames.SYSTEM_TRACE, SystemTracePayload.builder()
                .model(model)
                .totalTokens(totalTokens)
                .elapsedSeconds(elapsedSeconds)
                .finalAnswer(finalAnswer)
                .build());
    }

    public static WebEvent<SystemRewindPayload> ofRewind(int count) {
        return of(WebEventNames.SYSTEM_REWIND, SystemRewindPayload.builder().count(count).build());
    }

    public static WebEvent<SystemCommandPayload> ofCommand(String text) {
        return of(WebEventNames.SYSTEM_COMMAND, SystemCommandPayload.builder().command(text).build());
    }

    public static WebEvent<Void> ofResetStream() {
        return of(WebEventNames.SYSTEM_RESET, null);
    }

    public static WebEvent<SystemUserInputPayload> ofUserInput(String text, String source) {
        return ofUserInput(null, text, source);
    }

    public static WebEvent<SystemUserInputPayload> ofUserInput(String id, String text, String source) {
        return of(WebEventNames.SYSTEM_USER_INPUT, SystemUserInputPayload.builder()
                .id(id)
                .text(text)
                .source(source)
                .sourceLabel(toSourceLabel(source))
                .build());
    }

    public static WebEvent<SteerPayload> ofSteerApplied(String runId, List<String> texts) {
        return buildSteerEvent(WebEventNames.SYSTEM_STEER_APPLIED, runId, texts, null);
    }

    public static WebEvent<SteerPayload> ofSteerDropped(String runId, List<String> texts) {
        return buildSteerEvent(WebEventNames.SYSTEM_STEER_DROPPED, runId, texts, null);
    }

    public static WebEvent<SteerPayload> ofSteerAppliedItems(String runId, List<SteerMessage> items) {
        return buildSteerEvent(WebEventNames.SYSTEM_STEER_APPLIED, runId, steerTexts(items), items);
    }

    public static WebEvent<SteerPayload> ofSteerDroppedItems(String runId, List<SteerMessage> items) {
        return buildSteerEvent(WebEventNames.SYSTEM_STEER_DROPPED, runId, steerTexts(items), items);
    }

    private static List<String> steerTexts(List<SteerMessage> items) {
        List<String> texts = new java.util.ArrayList<>();
        if (items != null) {
            for (SteerMessage item : items) {
                texts.add(item.getText());
            }
        }
        return texts;
    }

    private static WebEvent<SteerPayload> buildSteerEvent(String event, String runId,
                                                           List<String> texts, List<SteerMessage> items) {
        WebEvent<SteerPayload> evt = of(event, SteerPayload.builder()
                .runId(runId)
                .texts(texts)
                .items(items)
                .build());
        evt.setRunId(runId);
        return evt;
    }

    public static WebEvent<UiRenderPayload> ofUiRender(UiRenderPayload payload) {
        return of(WebEventNames.UI_RENDER, payload);
    }

    public static WebEvent<UiPatchPayload> ofUiPatch(UiPatchPayload payload) {
        return of(WebEventNames.UI_PATCH, payload);
    }

    /**
     * 来源标记归一为展示标签。
     *
     * <p>直通：来源标识本身就是展示标签，仅空值归一为 {@link #SOURCE_LABEL_WEB}。该标签同时下发给
     * 实时事件（system.user_input）与历史消息接口，前端一律原样展示、不做映射也不走 i18n，
     * 因此展示文案只由调用方传入的 source 决定（渠道侧传官方英文名 "WeChat" / "Feishu" /
     * "DingTalk"）。新增通道免改此处即可上屏。</p>
     *
     * <p>唯一例外是框架后台轮次：goal / loop 的来源是程序通道名（{@link GoalExtension#SOURCE_GOAL}、
     * {@link LoopExtension#SOURCE_LOOP}），展示为 "Goal" / "Loop"。早期 Web 把展示名直接写进了历史，
     * 已是展示名的值直通，新旧历史显示一致。</p>
     *
     * @param source 来源标识；null 或空视为 Web
     * @return 展示标签
     */
    public static String toSourceLabel(String source) {
        if (source == null || source.isEmpty()) {
            return SOURCE_LABEL_WEB;
        }

        if (GoalExtension.SOURCE_GOAL.equals(source)) {
            return SOURCE_LABEL_GOAL;
        }

        if (LoopExtension.SOURCE_LOOP.equals(source)) {
            return SOURCE_LABEL_LOOP;
        }

        return source;
    }
}
package org.noear.solon.codecli.api.web.pipeline;

import org.noear.solon.ai.agent.AgentEvent;
import org.noear.solon.ai.agent.AgentSession;
import org.noear.solon.ai.harness.HarnessEngine;
import org.noear.solon.ai.agent.react.ReActTrace;
import org.noear.solon.ai.agent.react.RunEndEvent;
import org.noear.solon.ai.agent.react.RunStartEvent;
import org.noear.solon.ai.agent.react.intercept.ContextSizeEvent;
import org.noear.solon.ai.agent.react.intercept.HITLPendingEvent;
import org.noear.solon.ai.agent.react.intercept.HITLTask;
import org.noear.solon.ai.agent.react.task.*;
import org.noear.solon.ai.agent.trace.Metrics;
import org.noear.solon.ai.chat.ChatModel;
import org.noear.solon.ai.chat.event.ChatEventType;
import org.noear.solon.ai.harness.agent.TaskNoticeEvent;
import org.noear.solon.ai.harness.agent.TaskTalent;
import org.noear.solon.ai.harness.agent.TaskWrapEvent;
import org.noear.solon.ai.harness.extension.steer.SteerAppliedEvent;
import org.noear.solon.ai.harness.extension.steer.SteerDroppedEvent;
import org.noear.solon.codecli.api.web.WebStreamBuilder;
import org.noear.solon.codecli.artifact.ImageReplyTurn;
import org.noear.solon.codecli.channel.Channel;
import org.noear.solon.codecli.api.web.event.UiPatchEvent;
import org.noear.solon.codecli.api.web.event.UiRenderEvent;
import org.noear.solon.codecli.api.web.event.WebEvent;
import org.noear.solon.codecli.api.web.event.WebEventNames;
import org.noear.solon.codecli.api.web.event.payload.SystemContextPayload;
import org.noear.solon.codecli.api.web.event.payload.TaskDonePayload;
import org.noear.solon.codecli.api.web.event.payload.TaskNoticePayload;
import org.noear.solon.codecli.api.web.event.payload.TaskStartPayload;
import org.noear.solon.codecli.api.web.event.payload.ToolEndPayload;
import org.noear.solon.codecli.api.web.event.payload.ToolStartPayload;
import org.noear.solon.codecli.util.TaskToolView;
import org.noear.solon.codecli.workspace.WorkspaceContext;
import org.noear.solon.core.util.Assert;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 将 ReAct Agent 底层事件映射为标准 SAEP 2.0 WebEvent 的纯函数映射器
 *
 * @author noear
 */
public class WebEventMapper {
    private final WebStreamBuilder streamBuilder;
    private final WorkspaceContext wsContext;
    private final AgentSession session;
    private final ChatModel chatModel;
    private final ImageReplyTurn imageTurn;

    public WebEventMapper(WebStreamBuilder streamBuilder, WorkspaceContext wsContext, AgentSession session, ChatModel chatModel) {
        this(streamBuilder, wsContext, session, chatModel, null);
    }

    public WebEventMapper(WebStreamBuilder streamBuilder, WorkspaceContext wsContext, AgentSession session,
                          ChatModel chatModel, ImageReplyTurn imageTurn) {
        this.imageTurn = imageTurn;
        this.streamBuilder = streamBuilder;
        this.wsContext = wsContext;
        this.session = session;
        this.chatModel = chatModel;
    }

    public List<WebEvent<?>> mapEvent(AgentEvent event) {
        String parentRunId = null;
        String taskAgentName = null;
        String taskId = null;
        String parentCallId = null;
        String taskDescription = null;
        String taskPrompt = null;

        if (event instanceof TaskWrapEvent) {
            TaskWrapEvent twc = (TaskWrapEvent) event;
            if (twc.getRealEvent() instanceof ContextSizeEvent ||
                    twc.getRealEvent() instanceof ToolCallStartEvent ||
                    twc.getRealEvent() instanceof ToolCallEndEvent ||
                    twc.getRealEvent() instanceof ReasonDeltaEvent ||
                    twc.getRealEvent() instanceof ReasonEndEvent ||
                    twc.getRealEvent() instanceof RunStartEvent ||
                    twc.getRealEvent() instanceof RunEndEvent) {
                // RunStartEvent → task.start：子代理 ReAct 一启动就发（早于首个 thought.delta）

                parentRunId = twc.getParentRunId();
                taskId = twc.getTaskId();
                parentCallId = twc.getParentCallId();
                taskAgentName = twc.getTaskAgentName();
                taskDescription = twc.getTaskDescription();
                taskPrompt = twc.getTaskPrompt();
                event = twc.getRealEvent();
            }
        }

        // 推理轮次标识：仅 Reason/Action 类事件携带，统一提取后注入信封层（与 taskId 平级），
        // 前端据此将同一轮的思考/正文/工具事件归入同一 reason 组。
        String reasonId = extractReasonId(event);

        List<WebEvent<?>> result = new ArrayList<>();

        if (event instanceof UiRenderEvent) {
            UiRenderEvent uiEvent = (UiRenderEvent) event;
            WebEvent<?> evt = WebEvent.ofUiRender(uiEvent.getPayload());
            fillMeta(evt, session, parentRunId, taskId, uiEvent.getReasonId(), taskAgentName, taskDescription, event.getRunId());
            result.add(evt);
        } else if (event instanceof UiPatchEvent) {
            UiPatchEvent uiPatch = (UiPatchEvent) event;
            WebEvent<?> evt = WebEvent.ofUiPatch(uiPatch.getPayload());
            fillMeta(evt, session, parentRunId, taskId, uiPatch.getReasonId(), taskAgentName, taskDescription, event.getRunId());
            result.add(evt);
        } else if (event instanceof ContextSizeEvent) {
            WebEvent<?> evt = onContextSizeEvent(chatModel, (ContextSizeEvent) event);
            fillMeta(evt, session, parentRunId, taskId, reasonId, taskAgentName, taskDescription, event.getRunId());
            result.add(evt);
        } else if (event instanceof ReasonDeltaEvent) {
            WebEvent<?> evt = onReasonDeltaEvent((ReasonDeltaEvent) event, taskAgentName);
            fillMeta(evt, session, parentRunId, taskId, reasonId, taskAgentName, taskDescription, event.getRunId());
            result.add(evt);
        } else if (event instanceof ReasonEndEvent) {
            WebEvent<?> evt = onReasonEndEvent(session, (ReasonEndEvent) event);
            fillMeta(evt, session, parentRunId, taskId, reasonId, taskAgentName, taskDescription, event.getRunId());
            result.add(evt);
        } else if (event instanceof HITLPendingEvent) {
            if (imageTurn != null) imageTurn.discardImages();
            List<WebEvent<?>> hitlEvents = onHITLPendingEvent(session, (HITLPendingEvent) event);
            for (WebEvent<?> evt : hitlEvents) {
                fillMeta(evt, session, parentRunId, taskId, reasonId, taskAgentName, taskDescription, event.getRunId());
                result.add(evt);
            }
        } else if (event instanceof ToolCallStartEvent) {
            WebEvent<?> evt = onToolCallStartEvent((ToolCallStartEvent) event, taskAgentName);
            fillMeta(evt, session, parentRunId, taskId, reasonId, taskAgentName, taskDescription, event.getRunId());
            result.add(evt);
        } else if (event instanceof ToolCallEndEvent) {
            WebEvent<?> evt = onToolCallEndEvent((ToolCallEndEvent) event, taskAgentName);
            fillMeta(evt, session, parentRunId, taskId, reasonId, taskAgentName, taskDescription, event.getRunId());
            result.add(evt);
        } else if (event instanceof TaskNoticeEvent) {
            // 后台任务结果在本轮推理前送达：上一轮留下的任务已与那一轮的流断开，靠报告结算它们的任务组
            WebEvent<?> evt = WebEvent.of(WebEventNames.TASK_NOTICE,
                    new TaskNoticePayload(((TaskNoticeEvent) event).getReport()));
            fillMeta(evt, session, parentRunId, taskId, reasonId, taskAgentName, taskDescription, event.getRunId());
            result.add(evt);
        } else if (event instanceof SteerAppliedEvent) {
            // 插话已注入工作记忆：前端据此清除待生效态并落气泡
            SteerAppliedEvent applied = (SteerAppliedEvent) event;
            WebEvent<?> evt = WebEvent.ofSteerAppliedItems(applied.getRunId(), applied.getItems());
            fillMeta(evt, session, parentRunId, taskId, reasonId, taskAgentName, taskDescription, event.getRunId());
            result.add(evt);
        } else if (event instanceof SteerDroppedEvent) {
            // 任务结束残留已转排队（持久化已在 harness 内完成，这里只做展示）
            SteerDroppedEvent droppedEvent = (SteerDroppedEvent) event;
            if (droppedEvent.getQueued().isEmpty() == false) {
                WebEvent<?> evt = WebEvent.ofSteerDroppedItems(droppedEvent.getRunId(), droppedEvent.getQueued());
                fillMeta(evt, session, parentRunId, taskId, reasonId, taskAgentName, taskDescription, event.getRunId());
                result.add(evt);
            }
            if (droppedEvent.hasFailed()) {
                // 入队失败项仍留在易失邮箱；必须明确告知用户尚未排队
                WebEvent<?> evt = WebEvent.ofError("插话尚未排队，已暂存；请清理队列后继续");
                fillMeta(evt, session, parentRunId, taskId, reasonId, taskAgentName, taskDescription, event.getRunId());
                result.add(evt);
            }
        } else if (event instanceof RunStartEvent) {
            if (taskId != null) {
                // 子代理 ReAct 启动：发 task.start 让前端先建 task-group 占位。
                // 主代理的 RunStartEvent 不外发（整轮开始由 HTTP 响应自身表达，无需事件）。
                WebEvent<?> taskStart = onTaskStartEvent(parentRunId, taskId, taskAgentName, taskDescription, taskPrompt);
                fillMeta(taskStart, session, parentRunId, taskId, reasonId, taskAgentName, taskDescription, event.getRunId());
                result.add(taskStart);
            }
        } else if (event instanceof RunEndEvent) {
            if (taskId != null) {
                // 子代理 ReAct 结束：仅发 task.done 让前端结算对应 task-group，
                // 绝不输出 system.trace —— trace 是整轮主代理的收尾统计，子代理输出会导致
                // 前端在 task-group 外多渲染一条 trace 徽标（“子代理任务完成后也输出 trace”）。
                WebEvent<?> taskDone = onTaskDoneEvent((RunEndEvent) event, parentRunId, taskId, taskDescription);
                fillMeta(taskDone, session, parentRunId, taskId, reasonId, taskAgentName, taskDescription, event.getRunId());
                result.add(taskDone);
            } else {
                // 主代理整轮结束：输出 system.trace（模型/token/耗时/最终答案）
                WebEvent<?> trace = onRunEndEvent(session, (RunEndEvent) event);
                fillMeta(trace, session, parentRunId, taskId, reasonId, taskAgentName, taskDescription, event.getRunId());
                result.add(trace);
            }
        }

        // 发起本次委派的父调用：同一 taskId 续跑时靠它区分各次调用（前端每次调用一个 task 组）
        if (parentCallId != null) {
            for (WebEvent<?> evt : result) {
                if (evt.getTaskId() != null && evt.getParentCallId() == null) {
                    evt.setParentCallId(parentCallId);
                }
            }
        }

        return result;
    }

    /**
     * 统一提取事件的 reasonId（仅 Reason 与 Action 类事件携带）。
     */
    private String extractReasonId(AgentEvent event) {
        if (event instanceof ReasonDeltaEvent) {
            return ((ReasonDeltaEvent) event).getReasonId();
        } else if (event instanceof ReasonEndEvent) {
            return ((ReasonEndEvent) event).getReasonId();
        } else if (event instanceof ToolCallStartEvent) {
            return ((ToolCallStartEvent) event).getReasonId();
        } else if (event instanceof ToolCallEndEvent) {
            return ((ToolCallEndEvent) event).getReasonId();
        }
        return null;
    }

    private void fillMeta(WebEvent<?> evt, AgentSession session, String parentRunId, String taskId,
                          String reasonId, String agentName, String taskDescription, String fallbackRunId) {
        if (evt == null) {
            return;
        }

        if (session != null && evt.getSessionId() == null) {
            evt.setSessionId(session.getSessionId());
        }

        if (parentRunId != null) {
            evt.setRunId(parentRunId);
        } else if (fallbackRunId != null && evt.getRunId() == null) {
            evt.setRunId(fallbackRunId);
        }

        if (taskId != null && evt.getTaskId() == null) {
            evt.setTaskId(taskId);
        }

        if (reasonId != null && evt.getReasonId() == null) {
            evt.setReasonId(reasonId);
        }

        if (agentName != null && evt.getAgentName() == null) {
            evt.setAgentName(agentName);
        }

        // 任务描述随每个子代理事件下发：前端第一个 thought.delta 就能拿到标题；
        // 若只靠 task.done，流式全程只能回退显示代理名。
        if (taskDescription != null && evt.getTaskDescription() == null) {
            evt.setTaskDescription(taskDescription);
        }
    }

    private WebEvent<?> onContextSizeEvent(ChatModel chatModel, ContextSizeEvent event) {
        long limit = 0;
        if (chatModel != null && chatModel.getConfig() != null) {
            limit = chatModel.getConfig().getContextLength();
        }
        if (limit <= 0) {
            limit = event.getContextLength(); // 默认上下文窗口，避免前端展示 "/ 0 (0%)"
        }
        if (limit <= 0) {
            limit = 128_000L;
        }

        Double cacheRate = null;
        if (event.getTrace() != null && event.getTrace().getMetrics() != null) {
            double cr = event.getTrace().getMetrics().getCacheRate();
            if (cr > 0) {
                cacheRate = cr;
            }
        }

        return WebEvent.of(WebEventNames.SYSTEM_CONTEXT, SystemContextPayload.builder()
                .tokens(event.getTokenCount())
                .count(event.getMessageCount())
                .contextLimit(limit)
                .cacheRate(cacheRate)
                .build());
    }

    private WebEvent<?> onReasonDeltaEvent(ReasonDeltaEvent event, String taskAgentName) {
        if (event.getChatEvent() != null) {
            if (event.getChatEvent().is(ChatEventType.THINKING_END)) {
                //思考结束：外发 thought.done，前端据此立即结束该 reasonId 的思考块（停转转）。
                //思考之后同轮可能再无正文/工具事件（如 steer 截断、仅思考的轮次），
                //此前只能等 system.done 兑底收尾，spinner 会空转到整轮结束。
                return WebEvent.ofThoughtDone(event.getReasonId(), event.getText());
            } else if (event.getChatEvent().is(ChatEventType.TEXT_END)) {
                //文本结束
                //WebEventNames.MESSAGE_DONE;
            }
        }

        if (event.isThinking()) {
            return WebEvent.ofReason(event.getReasonId(), event.getText());
        } else {
            // 正文必须携带 reasonId，前端据此将同一轮正文分组；
            // 丢失后多轮正文会塔缩到同一 __default__ 分组，导致最终消息错接到前一组。
            return WebEvent.ofText(event.getReasonId(), event.getText());
        }
    }

    private List<WebEvent<?>> onHITLPendingEvent(AgentSession session, HITLPendingEvent event) {
        List<WebEvent<?>> result = new ArrayList<>();
        if (event == null || event.getPendingTasks() == null || event.getPendingTasks().isEmpty()) {
            return result;
        }
        for (HITLTask task : event.getPendingTasks()) {
            if (task == null) continue;
            result.add(buildHitlEvent(session, task));
        }
        return result;
    }

    private WebEvent<?> buildHitlEvent(AgentSession session, HITLTask task) {
        String toolName = task.getToolName();
        Map<String, Object> args = task.getArgs();
        String command = null;
        if (args != null) {
            command = (String) args.get("command");
        }
        return WebEvent.ofHitl(toolName, toolName, args, command, task.getCallUuid(), task.getComment());
    }

    private WebEvent<?> onToolCallStartEvent(ToolCallStartEvent event, String taskAgentName) {
        String toolName = event.getToolName();
        if (ToolViewUtil.isInternalTool(toolName)) {
            return WebEvent.EMPTY;
        }

        Map<String, Object> args = event.getArgs();
        String toolTitle = ToolViewUtil.buildToolTitle(toolName, args, taskAgentName, event.getAgentName());
        WebEvent<ToolStartPayload> evt = WebEvent.ofToolCallStart(toolName, toolTitle, args);
        evt.getPayload().setCallId(event.getCallId());
        return evt;
    }

    private WebEvent<?> onToolCallEndEvent(ToolCallEndEvent event, String taskAgentName) {
        String toolName = event.getToolName();
        if (ToolViewUtil.isInternalTool(toolName)) {
            return WebEvent.EMPTY;
        }

        String toolTitle = ToolViewUtil.buildToolTitle(toolName, event.getArgs(), taskAgentName, event.getAgentName());

        return WebEvent.of(WebEventNames.TOOL_END, ToolEndPayload.builder()
                .callId(event.getCallId())
                .name(toolName)
                .title(toolTitle)
                // task_wait / task_stop：原文是给模型看的各任务结果（子任务卡片里已有），卡片里只显示摘要
                .result(TaskToolView.textOf(event.getResult(), event.getText()))
                .isError(event.isError())
                .args(event.getArgs())
                .taskReport(TaskToolView.reportOf(event.getResult()))
                .build());
    }

    /**
     * 专门向 im 推行执行过程
     */
    private WebEvent<?> onReasonEndEvent(AgentSession session, ReasonEndEvent event) {
        //如果流已取消，则不输出

        String sessionId = session.getSessionId();
        String resultContent = event.getText();

        // 模型调用工具前常只输出空白正文（如 "\n\n"，或去掉 <think> 后只剩换行），
        // 不拦会在 IM 端每次工具调用都刷出一个空气泡。判定口径与引擎 ReasonTask 的空响应重试一致。
        if (Channel.isBlankText(resultContent) == false) {
            resultContent = resultContent.trim();
            // 推送过程消息（过程思考的结果）。主代理最终答复统一由 RunEndEvent 分发。
            if (event.isToolCalls()) {
                streamBuilder.replyToBoundChannel(wsContext, sessionId, resultContent, false);
            } else {
                String agentSelectedTmp = (String) session.attrs().get(HarnessEngine.ATTR_AGENT_EFFECTIVE);
                String eventAgentName = event.getTrace() == null ? null : event.getTrace().getAgentName();

                if (eventAgentName == null || !eventAgentName.equals(agentSelectedTmp)) {
                    // 次代理结果属于过程消息；源代理结果留给 RunEndEvent 统一广播。
                    streamBuilder.replyToBoundChannel(wsContext, sessionId, resultContent, false);
                }
            }
        }

//        ReActTrace trace = event.getTrace();
//        Metrics metrics = trace.getMetrics();
//        if (metrics != null) {
//            double cacheRate = metrics.getCacheRate();
//            if (cacheRate > 0) {
//                return WebEvent.of(WebEventNames.SYSTEM_CONTEXT, SystemContextPayload.builder()
//                        .tokens(null)
//                        .count(null)
//                        .contextLimit(null)
//                        .cacheRate(cacheRate)
//                        .build());
//            }
//        }

        return WebEvent.EMPTY;
    }

    private WebEvent<?> onTaskStartEvent(String runId, String taskId,
                                         String taskAgentName, String taskDescription, String taskPrompt) {
        return WebEvent.of(WebEventNames.TASK_START, TaskStartPayload.builder()
                .taskId(taskId)
                .parentTaskId(runId)
                .title(taskDescription)
                .agentName(taskAgentName)
                .prompt(taskPrompt)
                .build());
    }

    private WebEvent<?> onTaskDoneEvent(RunEndEvent event, String runId, String taskId,
                                        String taskDescription) {
        // 与任务结果同口径：被停止（task_stop、轮次结束、父代理被停止）为被中断，模型服务失败 / 回合用尽算失败。
        // 不看 isAbnormal()：returnDirect 工具与 Feedback 也会标异常结束，但任务是完成了的
        String failureKind = (event == null) ? null : TaskTalent.failureKindOf(event);
        String status = failureKind == null ? "done"
                : (TaskTalent.isStopKind(failureKind) ? "interrupted" : "error");
        return WebEvent.of(WebEventNames.TASK_DONE, TaskDonePayload.builder()
                .taskId(taskId)
                .parentTaskId(runId)
                .title(taskDescription)
                .status(status)
                .build());
    }

    private WebEvent<?> onRunEndEvent(AgentSession session, RunEndEvent event) {
        if (event == null || event.getTrace() == null) {
            return WebEvent.EMPTY;
        }

        ReActTrace trace = event.getTrace();
        String model = (chatModel != null && chatModel.getConfig() != null) ? chatModel.getConfig().getModel() : null;
        Long totalTokens = (trace.getMetrics() != null) ? trace.getMetrics().getTotalTokens() : 0L;
        long elapsedSeconds = 0L;
        if (trace.getBeginTimeMs() > 0) {
            elapsedSeconds = (System.currentTimeMillis() - trace.getBeginTimeMs()) / 1000;
        }

        String finalAnswer = trace.getFinalAnswer();
        if (Assert.isEmpty(finalAnswer)) {
            finalAnswer = event.getText();
        }

        String agentSelectedTmp = (String) session.attrs().get(HarnessEngine.ATTR_AGENT_EFFECTIVE);
        String eventAgentName = event.getTrace() == null ? null : event.getTrace().getAgentName();

        // 如果是主代理侧补发最后答案
        if (eventAgentName == null
                || "main".equals(eventAgentName)
                || eventAgentName.equals(agentSelectedTmp)) {
            if (imageTurn != null) {
                streamBuilder.replyRunEnd(wsContext, session, imageTurn, event.getRunId(), finalAnswer, event.isAbnormal());
            } else if (!event.isAbnormal()) {
                streamBuilder.replyToBoundChannel(wsContext, session.getSessionId(), finalAnswer, true);
            } else {
                streamBuilder.replyErrorToBoundChannels(wsContext, session,
                        new IllegalStateException("任务执行异常结束"));
            }
        }

        return WebEvent.ofTrace(model, totalTokens, elapsedSeconds, finalAnswer);
    }
}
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
package org.noear.solon.codecli.api.web.service;

import org.noear.solon.ai.agent.AgentSession;
import org.noear.solon.ai.agent.AgentSessionProvider;
import org.noear.solon.ai.agent.AgentTrace;
import org.noear.solon.ai.agent.react.ReActTrace;
import org.noear.solon.ai.chat.message.AssistantMessage;
import org.noear.solon.ai.chat.message.ChatMessage;
import org.noear.solon.ai.chat.message.ToolMessage;
import org.noear.solon.ai.chat.prompt.Prompt;
import org.noear.solon.ai.chat.tool.ToolCall;
import org.noear.solon.ai.harness.agent.TaskTalent;
import org.noear.solon.ai.harness.extension.steer.SteerProtocol;
import org.noear.solon.codecli.api.web.event.WebEvent;
import org.noear.solon.codecli.api.web.event.WebEventNames;
import org.noear.solon.codecli.api.web.event.payload.ToolEndPayload;
import org.noear.solon.codecli.api.web.pipeline.ToolPresentationFilter;
import org.noear.solon.codecli.api.web.pipeline.ToolViewUtil;
import org.noear.solon.codecli.util.TaskToolView;
import org.noear.solon.ai.harness.util.TraceUtil;
import org.noear.solon.core.util.Assert;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * 「最后一轮执行过程」还原服务。
 *
 * <p>Web 端刷新页面后，历史消息只能还原纯文本（ndjson 仅落用户输入与最终回答，
 * 中间的思考、插话与工具调用只存在于 {@link ReActTrace} 的 WorkingMemory 里）。本服务把
 * WorkingMemory 中最近一轮的过程抽成一条<b>线性事件序列</b>，交由前端合成与实时流同构的
 * {@code thought.delta} / {@code message.delta} / {@code tool.start} / {@code tool.end}
 * 事件回放，使最后一条 AI 消息也能展开执行过程。</p>
 *
 * <h3>为什么是线性事件而不是「工具轮」</h3>
 * <p>早期实现以「带 toolCalls 的 AssistantMessage」为回放单元，代价是三类内容凭空消失：
 * 不带工具的纯思考消息（推理模型把答案也写进 reasoning 通道时很常见）、被过滤工具那一轮的
 * 思考与正文、以及夹在它们之间的插话（只能整体挤到尾部，丢失真实位置）。改为线性扫描后，
 * 每条消息无论有无 toolCalls 都产出自己的思考/正文，插话按原位插入。</p>
 *
 * <h3>历史消息与最终回答的判别</h3>
 * <p>WorkingMemory 开头还包含 {@code session.getLatestMessages()} 载入的历史上下文，
 * 线性扫描不能像「有无 toolCalls」那样天然排除它们，否则整段历史会被重复渲染一遍。
 * 判据用 {@link AgentTrace#META_RUN_ID}：该标记在消息落 ndjson 的同一处打上
 * （{@code ReActAgent} 里 {@code session.addMessage} 前后），因此
 * 「带 {@code _runId} 且不等于当前 runId」精确等价于「属于往轮、已由历史渲染」；
 * 「带当前 runId 的 assistant」就是本轮最终回答，其正文归历史渲染，
 * 但<b>思考仍需回放</b>（历史只存正文投影，思考会丢）。</p>
 *
 * <h3>插话（steer）</h3>
 * <p>运行中插话是零持久化的（steer 的投递链路不写 ndjson），它唯一的留存处就是
 * WorkingMemory 里那条带 {@code source=steer} 的 UserMessage。若不回放，刷新后用户会看到
 * 「AI 忽然改了方向」却找不到自己那句纠偏。</p>
 *
 * <h3>子代理过程</h3>
 * <p>子代理跑在自己的子会话里（task_id 即子会话 ID），主 trace 只留一次 task 调用与最终产出。
 * task / task_start 的结果消息带 {@link TaskTalent#META_SUBTASKS} 索引，据此从子会话提供者取回
 * 子 trace，用同一套线性扫描抽出事件，挂在该工具事件的 {@code subtasks} 上，供前端还原成 task-group。
 * 子会话是新建的空会话，没有历史渲染，所以子代理的最终回答正文也要回放。</p>
 *
 * <h3>执行中的那一步</h3>
 * <p>引擎要等一步的工具全部执行完才把调用与结果写进 WorkingMemory，此前调用只在 lastReasonMessage 里。
 * 子任务运行中刷新、或进程在子任务中途退出后重启时，结果消息还不存在，索引改从父 trace 的
 * {@link TaskTalent#EXTRA_RUNNING_SUBTASKS} 取，见 {@code extractPendingStep}。</p>
 *
 * @author noear
 */
public class LastTraceService {
    /**
     * 单条工具结果的最大保留字节数（超出截断，前端显示省略提示）
     */
    private static final int MAX_RESULT_CHARS = 16 * 1024;
    /**
     * 本次响应所有工具结果的合计上限（超出后续结果只保留占位）
     */
    private static final int MAX_TOTAL_CHARS = 256 * 1024;
    /**
     * 单段思考/正文的最大保留字符数（回放只为还原现场，不必也不该搬运整篇长文）
     */
    private static final int MAX_SEGMENT_CHARS = 32 * 1024;

    private static final String THINK_OPEN = "<think>";
    private static final String THINK_CLOSE = "</think>";

    /**
     * 事件类型：插话
     */
    public static final String KIND_STEER = "steer";
    /**
     * 事件类型：思考段（前端进可折叠思考块）
     */
    public static final String KIND_THINKING = "thinking";
    /**
     * 事件类型：正文段（前端进气泡正文）
     */
    public static final String KIND_NOTE = "note";
    /**
     * 事件类型：工具调用
     */
    public static final String KIND_TOOL = "tool";

    /**
     * 还原指定会话最后一轮的执行过程。
     *
     * @param session     会话（可为 null）
     * @param running     该会话当前是否仍在运行
     * @param lastUserMsg ndjson 中最后一条用户消息内容，用于对齐校验（可为 null 表示跳过校验）
     * @return 供前端回放的结构化数据，永不返回 null
     */
    public Map<String, Object> buildLastTrace(AgentSession session, boolean running, String lastUserMsg) {
        return buildLastTrace(session, running, lastUserMsg, null);
    }

    /**
     * 还原指定会话最后一轮的执行过程（含子代理过程）。
     *
     * @param subSessions 子代理会话提供者（null 表示不还原子代理过程）。只会带本会话标识、以只取不建的方式调用
     */
    public Map<String, Object> buildLastTrace(AgentSession session, boolean running, String lastUserMsg,
                                              AgentSessionProvider subSessions) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("aligned", false);
        data.put("running", running);
        data.put("runId", null);
        data.put("events", new ArrayList<>());
        data.put("truncated", false);

        ReActTrace trace = TraceUtil.getCurrentTrace(session);
        if (trace == null) {
            return data;
        }

        // 子会话挂在本会话之下：一律带本会话标识、只读地取（也就只能取到本会话委派的子任务，且不会建出空壳）
        final Function<String, AgentSession> subtaskOf;
        if (subSessions == null) {
            subtaskOf = null;
        } else {
            final AgentSessionProvider provider = subSessions;
            final String parentSessionId = session.getSessionId();
            subtaskOf = taskId -> provider.getSession(taskId, parentSessionId, false);
        }

        Prompt workingMemory = trace.getWorkingMemory();
        if (workingMemory == null || Assert.isEmpty(workingMemory.getMessages())) {
            return data;
        }

        // 对齐校验：trace 描述的任务必须就是 ndjson 里最后那条用户消息发起的任务。
        // fork 会话（只复制 messages.ndjson，不复制 snapshot）、/compact、/clear 之后
        // 两者会错位，此时宁可退回纯文本，也不能把上一轮的过程挂到别的消息下面。
        if (isAligned(trace, lastUserMsg) == false) {
            return data;
        }

        List<Map<String, Object>> events = new ArrayList<>();
        Budget budget = new Budget();
        extractEvents(workingMemory.getMessages(), trace.getRunId(), trace.getAgentName(), events, budget, false, subtaskOf,
                trace.getExtra(TaskTalent.EXTRA_RUNNING_SUBTASKS));
        extractPendingStep(trace, events, budget, subtaskOf);
        boolean truncated = budget.truncated;

        if (hasVisible(events) == false) {
            // 无可回放的过程（纯对话轮 / 全被判为历史），保持 aligned=false 让前端走原路径。
            // 单独一句插话不足以支撑回放：它靠上下文才有意义，孤零零一句反而让人困惑
            return data;
        }

        data.put("aligned", true);
        // getRunId() 在 runId 为空时会懒生成；此处 WorkingMemory 非空说明任务已跑过，runId 必已存在
        data.put("runId", trace.getRunId());
        data.put("events", events);
        data.put("truncated", truncated);
        return data;
    }

    /**
     * trace 与 ndjson 最后一条用户消息是否对应同一轮任务。
     */
    private boolean isAligned(ReActTrace trace, String lastUserMsg) {
        if (lastUserMsg == null) {
            return true; // 调用方选择跳过校验
        }

        Prompt originalPrompt = trace.getOriginalPrompt();
        if (originalPrompt == null) {
            return false;
        }

        String promptContent = originalPrompt.getUserContent();
        if (Assert.isEmpty(promptContent)) {
            return false;
        }

        // 用户输入在入库前后可能有细微空白差异，按 trim 比对
        return promptContent.trim().equals(lastUserMsg.trim());
    }

    /**
     * 是否存在「插话之外」的可回放内容。
     *
     * <p>插话不能单独成立：它依附于 AI 的思考/工具过程才有语境。</p>
     */
    private boolean hasVisible(List<Map<String, Object>> events) {
        for (Map<String, Object> e : events) {
            if (KIND_STEER.equals(e.get("kind")) == false) {
                return true;
            }
        }
        return false;
    }

    /**
     * 工具结果体积预算：主过程与子代理过程共用一个上限。
     */
    private static class Budget {
        int totalChars;
        boolean truncated;
    }

    /**
     * 线性扫描 WorkingMemory，按原序抽出可回放事件。
     *
     * @param messages     WorkingMemory 消息（子代理过程为按调用切出的那一段）
     * @param currentRunId 当前 trace 的 runId，用于判别历史消息与最终回答
     * @param agentName    执行这段过程的代理（工具标题前缀，与实时流同一口径；main 或 null 不加）
     * @param subtask      是否为子代理过程（子会话无历史渲染，最终回答正文也要回放）
     * @param subtaskOf    按 task_id 只读取本会话子会话（null 表示不展开子代理过程）
     * @param running      父 trace 的运行中索引（{@link TaskTalent#EXTRA_RUNNING_SUBTASKS}，可为 null）：结果上没有子任务索引时的兜底
     */
    private void extractEvents(List<ChatMessage> messages, String currentRunId, String agentName, List<Map<String, Object>> events,
                               Budget budget, boolean subtask, Function<String, AgentSession> subtaskOf,
                               Object running) {
        int group = 0;
        boolean assistantSeen = false;

        for (int i = 0; i < messages.size(); i++) {
            ChatMessage msg = messages.get(i);

            // 往轮消息（历史上下文）整条跳过，否则线性扫描会把整段历史重复渲染一遍
            if (isFromEarlierRun(msg, currentRunId)) {
                continue;
            }

            String steerText = SteerProtocol.textOf(msg);
            if (steerText != null) {
                /* assistantSeen 才收：SteerProtocol 的位置保证（插话只会出现在第一条 assistant 之后）
                 * 是公开协议。据此可排除两类假阳性：存量会话里已持久化到 ndjson 的旧插话行
                 * （已由历史渲染为独立 .msg-row，再回放会重复），以及用户亲手敲了一句以插话前缀开头的提问。 */
                if (assistantSeen) {
                    Map<String, Object> e = new LinkedHashMap<>();
                    e.put("kind", KIND_STEER);
                    e.put("text", steerText);
                    events.add(e);
                }
                continue;
            }

            if ((msg instanceof AssistantMessage) == false) {
                /* 非插话的 UserMessage 一律跳过：本轮任务提示（带当前 runId）已由历史渲染，
                 * ReasonTask 注入的「输出格式修正 / 自我反思」是系统内务，
                 * 文本模式的 Observation 也不走这条回放路径。 */
                continue;
            }

            AssistantMessage am = (AssistantMessage) msg;
            assistantSeen = true;
            group++;

            /* 最终回答（带当前 runId）：正文已落 ndjson 由历史渲染，重复输出会出现两份答案；
             * 但思考只存在于 WorkingMemory，历史渲染时被 stripThinkTags 剥掉了，必须回放。 */
            boolean isFinalAnswer = subtask == false && isCurrentRunAssistant(am, currentRunId);

            for (Segment seg : splitSegments(am)) {
                if (seg.think == false && isFinalAnswer) {
                    continue;
                }

                Map<String, Object> e = new LinkedHashMap<>();
                e.put("kind", seg.think ? KIND_THINKING : KIND_NOTE);
                e.put("group", group);
                e.put("text", clampSegment(seg.text));
                events.add(e);
            }

            List<ToolCall> toolCalls = am.getToolCalls();
            if (Assert.isEmpty(toolCalls)) {
                continue;
            }

            for (int c = 0; c < toolCalls.size(); c++) {
                ToolCall call = toolCalls.get(c);
                if (call == null || ToolViewUtil.isReplayHidden(call.getName())) {
                    continue;
                }

                String callId = call.getUuid();
                if (Assert.isEmpty(callId)) {
                    // 无 uuid 无法与实时事件对齐去重，跳过该条而不是造一个假 id
                    continue;
                }

                ToolMessage resultMsg = findToolResult(messages, i, call, c);
                /* 被停止的那批由引擎补进工作记忆，结果可能不带子任务索引：委派前登记的运行中索引能关联到子会话的，
                 * 说明子任务确已启动，不是被拒的委派 */
                List<Map<String, Object>> startedSubtasks = null;
                if (isRejectedDelegation(call, resultMsg)) {
                    Object index = (running instanceof Map) ? ((Map<?, ?>) running).get(callId) : null;
                    if (subtaskOf != null && index instanceof List) {
                        startedSubtasks = extractSubtasks((List<?>) index, callId, true, subtaskOf, budget);
                    }
                    if (startedSubtasks == null || startedSubtasks.isEmpty()) {
                        continue;
                    }
                }

                Map<String, Object> turn = new LinkedHashMap<>();
                turn.put("kind", KIND_TOOL);
                // 同一条 AssistantMessage 的思考、正文与工具卡共享 group（前端据此生成 reasonId）
                // 才能聚成一组；跨消息必须换 group，否则后一条的思考会挤进已收尾的思考块
                turn.put("group", group);
                turn.put("callId", callId);
                turn.put("name", call.getName());
                turn.put("title", ToolViewUtil.buildToolTitle(call.getName(), call.getArguments(), null, agentName));
                // tool.start 用模型给的原始参数（与实时流一致：展示层过滤只作用于 tool.end）
                turn.put("args", copyArgs(call.getArguments()));

                if (resultMsg == null) {
                    // 工具已发起但结果未落库：仍在执行中 / 被中断
                    turn.put("done", false);
                } else {
                    String result = nullToEmpty(resultMsg.getContent());
                    // task_wait / task_stop：原文是给模型看的各任务结果，卡片里只显示摘要（与实时流 WebEventMapper 同一口径）。
                    // 摘要只有每任务一行，不受总额度限制：子任务过程先展开、先占额度，否则排在后面的它最容易被省略
                    String taskSummary = TaskToolView.summaryOf(resultMsg);
                    turn.put("done", true);
                    // 成败由结构化标记决定（前端不解析文案）；截断分支也要保留
                    turn.put("isError", resultMsg.isError());
                    if (taskSummary != null) {
                        applyPresentation(turn, call.getName(), taskSummary, copyArgs(call.getArguments()));
                        turn.put("taskReport", TaskToolView.reportOf(resultMsg));
                    } else if (budget.totalChars >= MAX_TOTAL_CHARS) {
                        turn.put("result", "");
                        turn.put("omitted", true);
                        budget.truncated = true;
                    } else {
                        /* 交给实时流同一个展示层过滤器加工，而不是直接把工具原始返回当结果下发。
                         * 少了这一步，write/todowrite 的正文（真正要展示的内容藏在 args 里）不会被
                         * 提到 result，edit 的 diff 根本不会被算出来，LSP 诊断也不会结构化 ——
                         * 表现就是这几类卡片在回放里「显示了但没有结果内容」。
                         *
                         * 截断必须放在加工之后：write/todowrite 会用 args 里的正文整体替换 result，
                         * 先截断原始返回（往往只是一行「写入成功」）根本拦不住体积。 */
                        applyPresentation(turn, call.getName(), result, copyArgs(call.getArguments()));

                        String shown = (String) turn.get("result");
                        if (shown != null && shown.length() > MAX_RESULT_CHARS) {
                            turn.put("result", shown.substring(0, MAX_RESULT_CHARS));
                            turn.put("resultTruncated", true);
                            turn.put("resultChars", shown.length());
                            budget.totalChars += MAX_RESULT_CHARS;
                            budget.truncated = true;
                        } else {
                            budget.totalChars += (shown == null) ? 0 : shown.length();
                        }
                    }

                    if (subtaskOf != null) {
                        List<Map<String, Object>> subtasks = (startedSubtasks != null) ? startedSubtasks
                                : extractSubtasks(resultMsg, callId, subtaskOf, budget);
                        if (subtasks.isEmpty() == false) {
                            turn.put("subtasks", subtasks);
                        }
                    }
                }

                events.add(turn);
            }
        }
    }

    /**
     * 回放「还没写进工作记忆的那一步」：工具执行期间，引擎要等这一步的工具全部执行完，才把调用与结果
     * 成对写进工作记忆，此前调用只在 {@link ReActTrace#getLastReasonMessage()} 里。
     *
     * <p>输出这一步的思考与正文；工具只输出能关联到子会话的 task / task_start 调用（done=false，挂上子代理过程）。
     * 其余调用不输出：同一批里排在前面的可能已执行完，但结果无处可取，画出来只会是一张假的转圈卡片；
     * 运行中的那张卡由实时 tool.end 补上。</p>
     *
     * <p>关联来源：父 trace 的 {@link TaskTalent#EXTRA_RUNNING_SUBTASKS}（调用 id → 子任务索引），
     * 没有时退回调用参数里的 task_id（续跑）；两者都要用子会话记下的 parentCallId 反向校验。
     * 进程中途退出时，委派前那次父快照已把这一步连同索引存下，重启后同样可回放。</p>
     */
    private void extractPendingStep(ReActTrace trace, List<Map<String, Object>> events, Budget budget,
                                    Function<String, AgentSession> subtaskOf) {
        AssistantMessage pending = trace.getLastReasonMessage();
        if (pending == null || Assert.isEmpty(pending.getToolCalls())) {
            return;
        }
        if (isInWorkingMemory(trace.getWorkingMemory().getMessages(), pending)) {
            return;
        }

        int group = 1;
        for (Map<String, Object> e : events) {
            Object g = e.get("group");
            if (g instanceof Integer && (Integer) g >= group) {
                group = (Integer) g + 1;
            }
        }

        for (Segment seg : splitSegments(pending)) {
            Map<String, Object> e = new LinkedHashMap<>();
            e.put("kind", seg.think ? KIND_THINKING : KIND_NOTE);
            e.put("group", group);
            e.put("text", clampSegment(seg.text));
            events.add(e);
        }

        if (subtaskOf == null) {
            return;
        }

        Object running = trace.getExtra(TaskTalent.EXTRA_RUNNING_SUBTASKS);
        for (ToolCall call : pending.getToolCalls()) {
            if (call == null || Assert.isEmpty(call.getUuid())) {
                continue;
            }
            if (TaskTalent.TOOL_TASK.equals(call.getName()) == false
                    && TaskTalent.TOOL_TASK_START.equals(call.getName()) == false) {
                continue;
            }

            Object index = (running instanceof Map) ? ((Map<?, ?>) running).get(call.getUuid()) : null;
            if ((index instanceof List) == false) {
                index = indexFromArgs(call);
            }

            List<Map<String, Object>> subtasks = extractSubtasks((List<?>) index, call.getUuid(), true, subtaskOf, budget);
            if (subtasks.isEmpty()) {
                continue;
            }

            Map<String, Object> turn = new LinkedHashMap<>();
            turn.put("kind", KIND_TOOL);
            turn.put("group", group);
            turn.put("callId", call.getUuid());
            turn.put("name", call.getName());
            turn.put("title", ToolViewUtil.buildToolTitle(call.getName(), call.getArguments(), null, trace.getAgentName()));
            turn.put("args", copyArgs(call.getArguments()));
            turn.put("done", false);
            turn.put("subtasks", subtasks);
            events.add(turn);
        }
    }

    /**
     * 没有启动子任务就被拒的 task / task_start 调用（结果是错误且不带子任务索引：续跑撞车、找不到代理、嵌套、父代理已停止等）。
     * 实时流里它没有任何卡片（task 系列是内部工具、也没有 task.start），回放同样不画，否则刷新后多出一张。
     * 不带索引但成功的是 4.1.1 的旧数据，仍按普通工具卡显示。
     */
    static boolean isRejectedDelegation(ToolCall call, ToolMessage resultMsg) {
        if (resultMsg == null || resultMsg.isError() == false) {
            return false;
        }
        if (TaskTalent.TOOL_TASK.equals(call.getName()) == false
                && TaskTalent.TOOL_TASK_START.equals(call.getName()) == false) {
            return false;
        }
        return (resultMsg.getMetadataAs(TaskTalent.META_SUBTASKS) instanceof List) == false;
    }

    /** 这一步是否已成对写进工作记忆（按调用 uuid 判定） */
    private static boolean isInWorkingMemory(List<ChatMessage> messages, AssistantMessage pending) {
        ToolCall first = pending.getToolCalls().get(0);
        String uuid = (first == null) ? null : first.getUuid();
        if (Assert.isEmpty(uuid)) {
            // 无法判定时按「已在」处理：宁可不回放，也不重复输出
            return true;
        }
        for (int i = messages.size() - 1; i >= 0; i--) {
            ChatMessage msg = messages.get(i);
            if (msg instanceof AssistantMessage && Assert.isNotEmpty(((AssistantMessage) msg).getToolCalls())) {
                for (ToolCall call : ((AssistantMessage) msg).getToolCalls()) {
                    if (call != null && uuid.equals(call.getUuid())) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /**
     * 没有登记索引时的兑底：续跑调用的参数里本就带着 task_id（即子会话 ID）。
     * 新任务的 ID 是委派时才生成的，这里取不到。
     */
    private static List<Map<String, Object>> indexFromArgs(ToolCall call) {
        List<Map<String, Object>> out = new ArrayList<>();
        Map<String, Object> args = call.getArguments();
        if (args == null) {
            return out;
        }

        addArgsItem(out, args);
        return out;
    }

    private static void addArgsItem(List<Map<String, Object>> out, Map<?, ?> op) {
        String taskId = asString(op.get("task_id"));
        if (TaskTalent.isTaskId(taskId) == false) {
            return;
        }
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("taskId", taskId);
        item.put("agentName", asString(op.get("agent_name")));
        item.put("description", asString(op.get("description")));
        out.add(item);
    }

    /**
     * 按 task / task_start 结果上的子任务索引取回子代理过程（旧版本数据可能一次多项）。
     */
    private List<Map<String, Object>> extractSubtasks(ToolMessage resultMsg, String callId,
                                                      Function<String, AgentSession> subtaskOf, Budget budget) {
        Object index = resultMsg.getMetadataAs(TaskTalent.META_SUBTASKS);
        if ((index instanceof List) == false) {
            return new ArrayList<>();
        }
        return extractSubtasks((List<?>) index, callId, false, subtaskOf, budget);
    }

    /**
     * 按子任务索引取回子代理过程。
     *
     * <p>取不到子会话（内存提供者已过期、宿主未落盘、新任务还没启动）就跳过该项，前端退回只显示那张工具卡。
     * 只取不建：{@code subtaskOf} 由 {@link #buildLastTrace} 绑定本会话标识构造，内部是 {@code getSession(id, parentId, false)}，
     * 不存在时返回 null 且无副作用。</p>
     *
     * <p>按调用切片：同一子任务续跑多次时，子会话里是多次调用连在一起的过程，每次调用只取带自己调用戳
     * （{@link TaskTalent#META_PARENT_CALL_ID}）的那一段，见 {@link #sliceByCall}；成败优先取索引项上本次调用的
     * status / failureKind（子会话 meta 只记最近一次）。</p>
     *
     * @param callId        这些子任务所属的父 task / task_start 调用（ToolCall uuid）；null 时不切片（旧口径）
     * @param requireLatest 只收子会话 parentCallId 与 callId 相等的项（运行中索引的反向校验：
     *                      不等说明还没启动，或已被后来的调用续跑）
     */
    private List<Map<String, Object>> extractSubtasks(List<?> index, String callId, boolean requireLatest,
                                                      Function<String, AgentSession> subtaskOf, Budget budget) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object item : index) {
            if ((item instanceof Map) == false) {
                continue;
            }
            Map<?, ?> ref = (Map<?, ?>) item;
            String taskId = asString(ref.get("taskId"));
            String agentName = asString(ref.get("agentName"));
            if (Assert.isEmpty(taskId) || Assert.isEmpty(agentName)) {
                continue;
            }

            AgentSession sub;
            try {
                sub = subtaskOf.apply(taskId);
            } catch (Throwable e) {
                continue;
            }
            if (sub == null) {
                continue;
            }

            Object meta = sub.getContext().get(TaskTalent.META_SUBTASK);
            String latestCallId = (meta instanceof Map) ? asString(((Map<?, ?>) meta).get("parentCallId")) : null;
            if (requireLatest && (callId == null || callId.equals(latestCallId) == false)) {
                continue;
            }

            ReActTrace subTrace = TaskTalent.subtaskTraceOf(sub);
            if (subTrace == null) {
                continue;
            }
            Prompt memory = subTrace.getWorkingMemory();
            if (memory == null || Assert.isEmpty(memory.getMessages())) {
                continue;
            }

            List<Map<String, Object>> subEvents = new ArrayList<>();
            extractEvents(sliceByCall(memory.getMessages(), callId, latestCallId), subTrace.getRunId(), agentName,
                    subEvents, budget, true, null, null);

            Map<String, Object> st = new LinkedHashMap<>();
            st.put("taskId", taskId);
            st.put("agentName", agentName);
            st.put("description", asString(ref.get("description")));
            if (ref.get("status") != null) {
                // 本次调用自己的结果（不随之后的续跑改变）
                st.put("status", asString(ref.get("status")));
                st.put("failureKind", asString(ref.get("failureKind")));
            } else if (meta instanceof Map && (callId == null || latestCallId == null || callId.equals(latestCallId))) {
                // 运行中索引 / 旧数据：只有最近一次调用才能借用子会话 meta 的状态
                st.put("status", asString(((Map<?, ?>) meta).get("status")));
                st.put("failureKind", asString(((Map<?, ?>) meta).get("failureKind")));
            }
            st.put("events", subEvents);
            out.add(st);
        }

        return out;
    }

    private static String asString(Object v) {
        return (v == null) ? null : String.valueOf(v);
    }

    /**
     * 切出属于某次调用的子过程消息。
     *
     * <ul>
     *   <li>有调用戳的：按戳；</li>
     *   <li>没戳、且在最后一条有戳消息之后的：属于最近一次调用（子会话 meta 的 parentCallId，可能还在跑）。
     *       TaskTalent 只在续跑开始前给上一次调用补戳，最近一次调用的消息不带戳；</li>
     *   <li>没戳、夹在有戳消息之间的：跳过（只有压缩摘要会这样，本来也不回放）。</li>
     * </ul>
     *
     * <p>旧数据完全没有戳：整段归最近一次调用，较早的调用只显示结果。callId 或 latestCallId 为 null 时不切片（旧口径）。
     * 工具调用与其结果带同一个戳，切片后仍相邻，不影响 {@link #findToolResult}。</p>
     *
     * @param callId       要取的调用
     * @param latestCallId 子会话 meta 记的最近一次调用
     */
    static List<ChatMessage> sliceByCall(List<ChatMessage> messages, String callId, String latestCallId) {
        if (callId == null || latestCallId == null) {
            return messages;
        }

        int lastStamped = -1;
        for (int i = messages.size() - 1; i >= 0; i--) {
            if (messages.get(i).hasMetadata(TaskTalent.META_PARENT_CALL_ID)) {
                lastStamped = i;
                break;
            }
        }

        boolean ownsTail = callId.equals(latestCallId);
        List<ChatMessage> out = new ArrayList<>();
        for (int i = 0; i < messages.size(); i++) {
            ChatMessage msg = messages.get(i);
            Object stamp = msg.getMetadataAs(TaskTalent.META_PARENT_CALL_ID);
            if (stamp != null) {
                if (callId.equals(String.valueOf(stamp))) {
                    out.add(msg);
                }
            } else if (i > lastStamped && ownsTail) {
                out.add(msg);
            }
        }
        return out;
    }

    /**
     * 该消息是否属于往轮（WorkingMemory 开头由 {@code session.getLatestMessages()} 载入的历史）。
     *
     * <p>{@link AgentTrace#META_RUN_ID} 与落 ndjson 同点打上，故「有 runId 且不等于当前」
     * 精确等价于「往轮已持久化消息」。极老的快照可能没有 runId，此时退回
     * {@link AgentTrace#META_FIRST}：该标记只加在系统提示与载入的历史/本轮提示上，
     * 过程中产生的中间消息永远没有它，故「有 _first 而无 runId」判为历史是安全的。</p>
     */
    private boolean isFromEarlierRun(ChatMessage msg, String currentRunId) {
        Object runId = msg.getMetadataAs(AgentTrace.META_RUN_ID);
        if (runId == null) {
            return msg.hasMetadata(AgentTrace.META_FIRST);
        }
        return String.valueOf(runId).equals(currentRunId) == false;
    }

    /**
     * 是否为本轮最终回答（已落 ndjson，正文由历史渲染）。
     */
    private boolean isCurrentRunAssistant(AssistantMessage msg, String currentRunId) {
        Object runId = msg.getMetadataAs(AgentTrace.META_RUN_ID);
        return runId != null && String.valueOf(runId).equals(currentRunId);
    }

    /**
     * 一段思考或正文。
     */
    private static class Segment {
        final boolean think;
        final String text;

        Segment(boolean think, String text) {
            this.think = think;
            this.text = text;
        }
    }

    /**
     * 把一条聚合消息还原成有序的「思考/正文」段序列。
     *
     * <p>solon-ai 4.1 起想法与正文分居 {@code thinking} / {@code text} 两个字段，这是新数据的
     * 正式形态，直接按双通道取即可。但仅取两个字段并不够 —— {@code text} 里仍可能内嵌
     * {@code <think>} 标签，此时必须按标签切段并保持原序：</p>
     * <ul>
     *   <li>升级前的存量快照：想法缝在 {@code content} 里（可能<b>多对</b>标签与正文交替），
     *       反序列化落到旧字段后，{@code getThinking()} 只认第一对、{@code getText()} 只剥到第一个
     *       闭标签为止，剩下的标签会原样留在正文里；</li>
     *   <li>部分模型把标签直接写进 content 通道，方言未及归并时同样表现为正文内嵌标签。</li>
     * </ul>
     * <p>不切段的后果是：第二段思考被当成答案铺进气泡、段间没有边界，且 {@code <think>}
     * 字面标签直接显示给用户 —— 也就是「几个思考消息和答案消息合到了一起」。</p>
     *
     * <p>旧版 {@code isThinking()} 标记不参与判定：该标记只取自聚合时最后一帧的通道状态，
     * 不能代表整条消息的内容类型；新版消息已移除该状态，直接以 {@code thinking}/{@code text}
     * 双通道和旧数据中的标签为准。</p>
     */
    private List<Segment> splitSegments(AssistantMessage msg) {
        List<Segment> out = new ArrayList<>();

        // 新版消息把 thinking 与 text 分开；使用 raw getter，避免旧字段兼容 getter
        // 把 content 截成第一对标签，导致后续交替段丢失。
        String thinking = msg.getThinkingRaw();
        if (Assert.isNotEmpty(thinking)) {
            addSegment(out, true, thinking);
        }

        String text = msg.getTextRaw();
        if (text == null && thinking == null) {
            // 旧快照只有 content 字段；不能调用 getText()，因为它会先剥掉
            // 第一对标签，使后续交替段和未闭合思考无法恢复。
            text = msg.getContent();
        }
        if (Assert.isEmpty(text)) {
            return out;
        }

        boolean hasOpen = text.indexOf(THINK_OPEN) >= 0;
        boolean hasClose = text.indexOf(THINK_CLOSE) >= 0;
        if (hasOpen || hasClose) {
            // text 中的标签仅作为旧数据兼容格式解析；新版独立 text 始终按正文处理。
            splitTaggedText(out, text, hasClose
                    && (!hasOpen || text.indexOf(THINK_CLOSE) < text.indexOf(THINK_OPEN)));
        } else {
            addSegment(out, false, text);
        }

        return out;
    }

    /**
     * 解析兼容旧快照/部分模型产生的内嵌 think 标签。
     * 标签本身不下发；未闭合的开标签把剩余内容视为 thinking。
     * 若只剩孤立闭标签，则闭标签前的内容按 thinking 处理，保护被截断的旧快照。
     */
    private void splitTaggedText(List<Segment> out, String text, boolean startsThinking) {
        int offset = 0;
        boolean thinking = startsThinking;

        while (offset < text.length()) {
            String tag = thinking ? THINK_CLOSE : THINK_OPEN;
            int tagIndex = text.indexOf(tag, offset);
            if (tagIndex < 0) {
                addSegment(out, thinking, text.substring(offset));
                return;
            }

            addSegment(out, thinking, text.substring(offset, tagIndex));
            offset = tagIndex + tag.length();
            thinking = !thinking;
        }
    }

    /**
     * 收一段（纯空白段丢弃：它只是标签之间的换行，上屏会变成一个空气泡）。
     */
    private void addSegment(List<Segment> out, boolean think, String text) {
        if (text == null || text.trim().isEmpty()) {
            return;
        }
        out.add(new Segment(think, text));
    }

    private String clampSegment(String text) {
        return (text.length() > MAX_SEGMENT_CHARS) ? text.substring(0, MAX_SEGMENT_CHARS) : text;
    }

    /**
     * 用实时流同一个 {@link ToolPresentationFilter} 加工 tool.end 的展示字段。
     *
     * <p>该过滤器承担三件事，缺一就会让卡片「显示了却没内容」：
     * write/todowrite 把真正要展示的正文从 args 提到 result（并从 args 摘除以免重复铺一遍），
     * edit 依据 args.edits 算出统一 diff，write/edit 把 LSP 诊断从结果文本里剥离成结构化字段。</p>
     *
     * <p>lspState 传 null：历史回放无法知道当时的语言服务器状态，只解析结果文本里已有的诊断块，
     * 不去声称「文件已检查且干净」。</p>
     */
    private void applyPresentation(Map<String, Object> turn, String name, String result, Map<String, Object> args) {
        ToolEndPayload payload = ToolEndPayload.builder()
                .name(name)
                .result(result)
                .args(args)
                .build();

        try {
            new ToolPresentationFilter().apply(WebEvent.of(WebEventNames.TOOL_END, payload));
        } catch (Throwable e) {
            // 展示层加工失败不能拖垮回放，退回未加工的原始结果
            turn.put("result", result);
            turn.put("endArgs", args);
            return;
        }

        turn.put("result", nullToEmpty(payload.getResult()));
        // tool.end 用加工后的 args（edits 已换成 diff、content/todos 已摘除）
        turn.put("endArgs", payload.getArgs());
        if (Assert.isNotEmpty(payload.getDiff())) {
            turn.put("diff", payload.getDiff());
        }
        if (payload.getLsp() != null) {
            turn.put("lsp", payload.getLsp());
        }
    }

    /**
     * 复制一份可变 args：过滤器会就地增删键，绝不能污染 WorkingMemory 里的 ToolCall.arguments
     * （那是会话与审计看到的模型原始参数）。
     */
    private Map<String, Object> copyArgs(Map<String, Object> args) {
        return (args == null) ? new HashMap<>() : new HashMap<>(args);
    }

    /**
     * 为指定 ToolCall 找到对应的结果消息。
     *
     * <p>优先按 {@code ToolMessage.toolCallId == ToolCall.id} 精确匹配；
     * 提供方未回传 id 时，退化为「同一批 ToolMessage 中的第 index 条」。</p>
     *
     * @param assistantIndex 发起调用的 AssistantMessage 下标
     * @param callIndex      该调用在本批 toolCalls 中的序号
     */
    private ToolMessage findToolResult(List<ChatMessage> messages, int assistantIndex, ToolCall call, int callIndex) {
        String callId = call.getId();
        List<ToolMessage> batch = new ArrayList<>();

        // 紧随其后的连续 ToolMessage 即本批结果
        for (int i = assistantIndex + 1; i < messages.size(); i++) {
            ChatMessage next = messages.get(i);
            if (next instanceof ToolMessage) {
                batch.add((ToolMessage) next);
            } else {
                break;
            }
        }

        if (batch.isEmpty()) {
            return null;
        }

        if (Assert.isNotEmpty(callId)) {
            for (ToolMessage tm : batch) {
                if (callId.equals(tm.getToolCallId())) {
                    return tm;
                }
            }
        }

        // id 缺失或未命中：按名字 + 序号兜底
        if (callIndex < batch.size()) {
            ToolMessage tm = batch.get(callIndex);
            if (Assert.isEmpty(tm.getName()) || tm.getName().equals(call.getName())) {
                return tm;
            }
        }

        return null;
    }

    private String nullToEmpty(String s) {
        return (s == null) ? "" : s;
    }
}

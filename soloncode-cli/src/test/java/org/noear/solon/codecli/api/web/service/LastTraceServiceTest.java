package org.noear.solon.codecli.api.web.service;

import org.junit.jupiter.api.Test;
import org.noear.solon.ai.agent.AgentSession;
import org.noear.solon.ai.agent.AgentSessionProvider;
import org.noear.solon.ai.agent.AgentTrace;
import org.noear.solon.ai.agent.react.ReActTrace;
import org.noear.solon.ai.agent.session.InMemoryAgentSession;
import org.noear.solon.ai.chat.message.AssistantMessage;
import org.noear.solon.ai.chat.message.ChatMessage;
import org.noear.solon.ai.chat.tool.ToolCall;
import org.noear.solon.ai.chat.tool.ToolResult;
import org.noear.solon.codecli.config.AgentFlags;
import org.noear.solon.codecli.util.TaskToolViewTest;
import org.noear.solon.ai.harness.agent.TaskTalent;
import org.noear.solon.ai.harness.extension.steer.SteerProtocol;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 「最后一轮执行过程」还原逻辑的边界验证。
 *
 * <p>回放产出的是一条线性事件序列（steer / thinking / note / tool，严格保持 WorkingMemory 原序）。
 * 重点覆盖四条：往轮历史不能被误当成本轮过程、最终回答的正文不能重复回放（思考却必须回放）、
 * 一条聚合消息里的多段思考/正文必须分段保序、无过程可回放时退回 aligned=false 走原纯文本路径。</p>
 *
 * @author noear
 */
public class LastTraceServiceTest {
    private final LastTraceService service = new LastTraceService();

    @Test
    public void session_null_should_not_align() {
        Map<String, Object> data = service.buildLastTrace(null, false, null);
        assertEquals(false, data.get("aligned"));
        assertTrue(((List<?>) data.get("events")).isEmpty());
    }

    @Test
    public void no_trace_in_context_should_not_align() {
        InMemoryAgentSession session = new InMemoryAgentSession("s1");
        Map<String, Object> data = service.buildLastTrace(session, false, null);
        assertEquals(false, data.get("aligned"));
    }

    @Test
    public void plain_chat_without_process_should_not_align() {
        // 仅有往轮历史与本轮最终回答：两者都已由 ndjson 历史渲染，无过程可回放
        ReActTrace trace = new ReActTrace();
        addHistory(trace, ChatMessage.ofUser("上一轮的问题"));
        addHistory(trace, ChatMessage.ofAssistant("上一轮的回答"));
        addHistory(trace, ChatMessage.ofUser("你好"));
        addFinalAnswer(trace, "你好呀");

        Map<String, Object> data = service.buildLastTrace(newSession(trace), false, null);
        assertEquals(false, data.get("aligned"), "无过程时应退回纯文本路径");
    }

    @Test
    public void earlier_run_messages_should_be_ignored() {
        /* 线性扫描不再靠「有无 toolCalls」天然排除历史上下文，必须靠 _runId 判别，
         * 否则整段历史会被重复渲染一遍。 */
        ReActTrace trace = new ReActTrace();
        AssistantMessage old = new AssistantMessage("<think>上一轮的思考</think>上一轮的回答");
        old.addMetadata(AgentTrace.META_RUN_ID, "run-old");
        old.addMetadata(AgentTrace.META_FIRST, 1);
        trace.getWorkingMemory().addMessage(old);

        ToolCall call = new ToolCall("0", "call_1", "read", "{}", new HashMap<>());
        trace.getWorkingMemory().addMessage(newToolCallMessage("本轮说明", call));
        trace.getWorkingMemory().addMessage(ChatMessage.ofTool("ok", "read", "call_1"));

        List<Map<?, ?>> events = events(service.buildLastTrace(newSession(trace), false, null));
        assertEquals(Arrays.asList("note", "tool"), kinds(events), "往轮的思考与回答都不该出现");
        assertEquals("本轮说明", events.get(0).get("text"));
    }

    @Test
    public void tool_call_should_be_extracted_with_result() {
        ReActTrace trace = new ReActTrace();
        addHistory(trace, ChatMessage.ofUser("看下 pom"));

        Map<String, Object> args = new HashMap<>();
        args.put("file_path", "pom.xml");
        ToolCall call = new ToolCall("0", "call_1", "read", "{}", args);
        trace.getWorkingMemory().addMessage(newToolCallMessage("我来读一下", call));
        trace.getWorkingMemory().addMessage(ChatMessage.ofTool("<project>...</project>", "read", "call_1"));
        addFinalAnswer(trace, "这是一个 Maven 项目");

        Map<String, Object> data = service.buildLastTrace(newSession(trace), true, null);
        assertEquals(true, data.get("aligned"));
        assertEquals(true, data.get("running"));

        List<Map<?, ?>> events = events(data);
        assertEquals(Arrays.asList("note", "tool"), kinds(events), "最终回答的正文不得重复回放");

        assertEquals("我来读一下", events.get(0).get("text"));

        Map<?, ?> turn = events.get(1);
        assertEquals("read", turn.get("name"));
        assertEquals("read", turn.get("title"));
        assertEquals(call.getUuid(), turn.get("callId"), "callId 必须是 ToolCall.uuid，与实时事件一致");
        assertEquals(true, turn.get("done"));
        assertEquals("<project>...</project>", turn.get("result"));
    }

    @Test
    public void top_level_subagent_tool_title_should_have_agent_prefix() {
        /* 输入面板选了子代理时，顶层就是它在跑：实时流的工具标题带 "explore/" 前缀，
         * 刷新后的回放必须一致，否则看起来像落回了主代理；main 不加前缀。 */
        for (String agent : Arrays.asList("explore", "main")) {
            ReActTrace trace = new ReActTrace() {
                @Override
                public String getAgentName() {
                    return agent;
                }
            };
            ToolCall call = new ToolCall("0", "call_1", "read", "{}", new HashMap<>());
            trace.getWorkingMemory().addMessage(newToolCallMessage(null, call));
            trace.getWorkingMemory().addMessage(ChatMessage.ofTool("ok", "read", "call_1"));

            List<Map<?, ?>> events = events(service.buildLastTrace(newSession(trace), false, null));
            assertEquals("main".equals(agent) ? "read" : "explore/read", events.get(0).get("title"), agent);
        }
    }

    @Test
    public void rejected_delegation_should_not_be_replayed() {
        /* 没启动子任务就被拒的 task_start（如续跑撞车）实时流里没有卡片，刷新后也不能多出一张；
         * 不带索引但成功的（4.1.1 旧数据）仍按普通工具卡显示；别的工具的错误照常显示。 */
        ReActTrace trace = new ReActTrace();

        ToolCall rejected = new ToolCall("0", "call_1", TaskTalent.TOOL_TASK_START, "{}", new HashMap<>());
        trace.getWorkingMemory().addMessage(newToolCallMessage(null, rejected));
        trace.getWorkingMemory().addMessage(ChatMessage.ofTool(
                ToolResult.error("<task_result>ERROR: still running</task_result>"), TaskTalent.TOOL_TASK_START, "call_1", false));

        ToolCall legacy = new ToolCall("1", "call_2", TaskTalent.TOOL_TASK, "{}", new HashMap<>());
        trace.getWorkingMemory().addMessage(newToolCallMessage(null, legacy));
        trace.getWorkingMemory().addMessage(ChatMessage.ofTool(
                ToolResult.success("<task_result>ok</task_result>"), TaskTalent.TOOL_TASK, "call_2", false));

        ToolCall bad = new ToolCall("2", "call_3", "edit", "{}", new HashMap<>());
        trace.getWorkingMemory().addMessage(newToolCallMessage(null, bad));
        trace.getWorkingMemory().addMessage(ChatMessage.ofTool(
                ToolResult.error("文件不存在"), "edit", "call_3", false));

        List<Map<?, ?>> events = events(service.buildLastTrace(newSession(trace), false, null));
        List<Object> names = new ArrayList<>();
        for (Map<?, ?> e : events) {
            names.add(e.get("name"));
        }
        assertEquals(Arrays.asList(TaskTalent.TOOL_TASK, "edit"), names, "被拒的委派不回放");
    }

    @Test
    public void tool_error_flag_should_be_replayed() {
        /* 成败由结构化标记回放：前端据此渲染错误样式，不再匹配「成功完成」之类文案
         * （文案随语言变化，匹配必然失效）。 */
        ReActTrace trace = new ReActTrace();

        ToolCall bad = new ToolCall("0", "call_1", "edit", "{}", new HashMap<>());
        trace.getWorkingMemory().addMessage(newToolCallMessage(null, bad));
        trace.getWorkingMemory().addMessage(ChatMessage.ofTool(
                ToolResult.error("错误：文件不存在，无法进行编辑。"), "edit", "call_1", false));

        ToolCall good = new ToolCall("1", "call_2", "edit", "{}", new HashMap<>());
        trace.getWorkingMemory().addMessage(newToolCallMessage(null, good));
        trace.getWorkingMemory().addMessage(ChatMessage.ofTool(
                ToolResult.success("文件 a.txt 成功完成 1 处修改。"), "edit", "call_2", false));

        List<Map<?, ?>> events = events(service.buildLastTrace(newSession(trace), false, null));
        assertEquals(2, events.size());
        assertEquals(true, events.get(0).get("isError"), "失败必须带 isError");
        assertEquals(false, events.get(1).get("isError"), "成功必须是 false");
    }

    @Test
    public void system_tool_should_be_filtered() {
        ReActTrace trace = new ReActTrace();
        ToolCall call = new ToolCall("0", "call_1", "goal_create", "{}", new HashMap<>());
        trace.getWorkingMemory().addMessage(newToolCallMessage(null, call));
        trace.getWorkingMemory().addMessage(ChatMessage.ofTool("done", "goal_create", "call_1"));

        Map<String, Object> data = service.buildLastTrace(newSession(trace), false, null);
        assertEquals(false, data.get("aligned"), "系统侧工具被过滤后无过程可回放");
    }

    @Test
    public void filtered_tool_round_should_still_replay_its_text() {
        /* 早期实现只在真正吐出工具卡时才挂载思考/正文，于是整轮工具被过滤（内部工具 / 无 uuid）
         * 时那段思考与正文一并消失。线性扫描下它们独立成事件，不再依附工具卡。 */
        ReActTrace trace = new ReActTrace();
        ToolCall call = new ToolCall("0", "call_1", "goal_create", "{}", new HashMap<>());
        trace.getWorkingMemory().addMessage(
                newToolCallMessage("<think>先记一笔</think>我记录一下", call));
        trace.getWorkingMemory().addMessage(ChatMessage.ofTool("done", "goal_create", "call_1"));

        List<Map<?, ?>> events = events(service.buildLastTrace(newSession(trace), false, null));
        assertEquals(Arrays.asList("thinking", "note"), kinds(events));
    }

    @Test
    public void task_tool_should_be_visible_in_replay() {
        /* 实时流隐藏 task，是因为子代理自己的工具事件会另外汇聚成 task-group；
         * 而子代理过程记在它自己的 trace 里，主 trace 只留下这一次调用。回放若也隐藏，
         * 整段子代理工作会凭空消失 —— 即用户看到的「有些工具调用没显示」。 */
        ReActTrace trace = new ReActTrace();
        ToolCall call = new ToolCall("0", "call_1", "task", "{}", new HashMap<>());
        trace.getWorkingMemory().addMessage(newToolCallMessage(null, call));
        trace.getWorkingMemory().addMessage(ChatMessage.ofTool("子代理的最终产出", "task", "call_1"));

        Map<String, Object> data = service.buildLastTrace(newSession(trace), false, null);
        assertEquals(true, data.get("aligned"));

        List<Map<?, ?>> events = events(data);
        assertEquals(1, events.size());
        assertEquals("task", events.get(0).get("name"));
        assertEquals("子代理的最终产出", events.get(0).get("result"));
    }

    @Test
    public void task_wait_should_be_replayed_with_summary() {
        /* task_wait / task_stop 是主代理自己的动作：与实时流一样出卡片（看得出调了几次），
         * 结果是给模型看的各任务结果原文，卡片里按结果上的任务报告换成摘要。 */
        ReActTrace trace = new ReActTrace();
        ToolCall call = new ToolCall("0", "call_w", TaskTalent.TOOL_TASK_WAIT, "{}", new HashMap<>());
        trace.getWorkingMemory().addMessage(newToolCallMessage(null, call));
        trace.getWorkingMemory().addMessage(TaskToolViewTest.resultWith(TaskTalent.TOOL_TASK_WAIT, "call_w",
                TaskToolViewTest.item("查代码", TaskTalent.STATUS_SUCCESS, null)));

        List<Map<?, ?>> events = events(service.buildLastTrace(newSession(trace), false, null));
        assertEquals(1, events.size());
        assertEquals(TaskTalent.TOOL_TASK_WAIT, events.get(0).get("name"));
        assertEquals("查代码: done", events.get(0).get("result"));
        // 与实时流一样带上任务报告，前端据此画状态图标
        assertEquals(1, ((List<?>) events.get(0).get("taskReport")).size());
    }

    @Test
    public void task_wait_summary_should_survive_exhausted_budget() {
        /* 子任务过程先展开、先占总额度，排在后面的 task_wait 最容易被省略；
         * 它的摘要只有每任务一行，不受额度限制，其它工具照常省略。 */
        ReActTrace trace = new ReActTrace();
        String big = String.join("", Collections.nCopies(16 * 1024, "x"));
        for (int i = 0; i < 17; i++) {
            ToolCall read = new ToolCall(String.valueOf(i), "call_r" + i, "read", "{}", new HashMap<>());
            trace.getWorkingMemory().addMessage(newToolCallMessage(null, read));
            trace.getWorkingMemory().addMessage(ChatMessage.ofTool(big, "read", "call_r" + i));
        }
        ToolCall wait = new ToolCall("w", "call_w", TaskTalent.TOOL_TASK_WAIT, "{}", new HashMap<>());
        trace.getWorkingMemory().addMessage(newToolCallMessage(null, wait));
        trace.getWorkingMemory().addMessage(TaskToolViewTest.resultWith(TaskTalent.TOOL_TASK_WAIT, "call_w",
                TaskToolViewTest.item("查代码", TaskTalent.STATUS_SUCCESS, null)));

        List<Map<?, ?>> events = events(service.buildLastTrace(newSession(trace), false, null));
        assertEquals(18, events.size());
        assertEquals(true, events.get(16).get("omitted"), "额度用完后其它工具照常省略");
        Map<?, ?> waitEvent = events.get(17);
        assertEquals(TaskTalent.TOOL_TASK_WAIT, waitEvent.get("name"));
        assertNull(waitEvent.get("omitted"), "task_wait 的摘要不受额度限制");
        assertEquals("查代码: done", waitEvent.get("result"));
    }

    @Test
    public void edit_tool_should_carry_diff_and_slim_args() {
        /* 实时流的 tool.end 走 ToolPresentationFilter：edits 被换算成统一 diff。
         * 回放若不走同一个过滤器，diff 视图就是空的 —— 即「显示了却没结果内容」。 */
        Map<String, Object> edit = new HashMap<>();
        edit.put("old_StrStartLine", 3);
        edit.put("old_str", "aaa");
        edit.put("new_str", "bbb");

        Map<String, Object> args = new HashMap<>();
        args.put("file_path", "a.txt");
        args.put("edits", Collections.singletonList(edit));

        ReActTrace trace = new ReActTrace();
        ToolCall call = new ToolCall("0", "call_1", "edit", "{}", args);
        trace.getWorkingMemory().addMessage(newToolCallMessage(null, call));
        trace.getWorkingMemory().addMessage(ChatMessage.ofTool("修改成功", "edit", "call_1"));

        Map<?, ?> turn = events(service.buildLastTrace(newSession(trace), false, null)).get(0);

        String diff = (String) turn.get("diff");
        assertNotNull(diff, "edit 必须算出 diff");
        assertTrue(diff.contains("-aaa") && diff.contains("+bbb"), diff);

        Map<?, ?> endArgs = (Map<?, ?>) turn.get("endArgs");
        assertNull(endArgs.get("edits"), "加工后的 args 不再带 edits");

        Map<?, ?> startArgs = (Map<?, ?>) turn.get("args");
        assertNotNull(startArgs.get("edits"), "tool.start 仍用模型给的原始参数");
        assertNotNull(call.getArguments().get("edits"), "绝不能污染 WorkingMemory 里的原始参数");
    }

    @Test
    public void write_tool_result_should_be_content() {
        // 实时流把 args.content 提到 result 并从 args 摘除，回放必须一致
        Map<String, Object> args = new HashMap<>();
        args.put("file_path", "a.txt");
        args.put("content", "hello world");

        ReActTrace trace = new ReActTrace();
        ToolCall call = new ToolCall("0", "call_1", "write", "{}", args);
        trace.getWorkingMemory().addMessage(newToolCallMessage(null, call));
        trace.getWorkingMemory().addMessage(ChatMessage.ofTool("文件成功写入: a.txt", "write", "call_1"));

        Map<?, ?> turn = events(service.buildLastTrace(newSession(trace), false, null)).get(0);
        assertEquals("hello world", turn.get("result"), "write 卡片展示的是写入内容");
        assertNull(((Map<?, ?>) turn.get("endArgs")).get("content"));
    }

    @Test
    public void unmatched_last_user_message_should_not_align() {
        ReActTrace trace = new ReActTrace();
        ToolCall call = new ToolCall("0", "call_1", "read", "{}", new HashMap<>());
        trace.getWorkingMemory().addMessage(newToolCallMessage(null, call));
        trace.getWorkingMemory().addMessage(ChatMessage.ofTool("ok", "read", "call_1"));

        // originalPrompt 为空（fork 出来的会话 / 未跑过的快照）：给定 lastUserMsg 时必须判为不对齐
        Map<String, Object> data = service.buildLastTrace(newSession(trace), false, "另一条消息");
        assertEquals(false, data.get("aligned"));
    }

    @Test
    public void thinking_and_answer_should_be_split() {
        // 推理模型的一条消息里同时包含思考与正文，实时流是 thought.delta 与 message.delta
        // 两个事件，回放也必须拆开，否则思考内容会被当成答案铺在气泡里
        ReActTrace trace = new ReActTrace();
        ToolCall call = new ToolCall("0", "call_1", "read", "{}", new HashMap<>());
        trace.getWorkingMemory().addMessage(
                newToolCallMessage("<think>先看看工程结构</think>我来读一下", call));
        trace.getWorkingMemory().addMessage(ChatMessage.ofTool("ok", "read", "call_1"));

        List<Map<?, ?>> events = events(service.buildLastTrace(newSession(trace), false, null));
        assertEquals(Arrays.asList("thinking", "note", "tool"), kinds(events));
        assertEquals("先看看工程结构", events.get(0).get("text"));
        assertEquals("我来读一下", events.get(1).get("text"), "正文必须是剥除 think 标签后的纯内容");
    }

    @Test
    public void alternating_think_segments_should_stay_separate() {
        /* 这是「几个思考消息和答案消息被合到一起」的根因用例。
         * text 里可以内嵌多对标签（非流式路径前置 reasoning / 旧快照遗留）：
         * 简单地取 getThinking()+getText() 只能拿到「一段思考 + 整段带标签正文」，
         * 第二段思考会被当成答案铺进气泡，段间也没有边界。 */
        ReActTrace trace = new ReActTrace();
        ToolCall call = new ToolCall("0", "call_1", "read", "{}", new HashMap<>());
        trace.getWorkingMemory().addMessage(
                newToolCallMessage("<think>T1</think>A1<think>T2</think>A2", call));
        trace.getWorkingMemory().addMessage(ChatMessage.ofTool("ok", "read", "call_1"));

        List<Map<?, ?>> events = events(service.buildLastTrace(newSession(trace), false, null));
        assertEquals(Arrays.asList("thinking", "note", "thinking", "note", "tool"), kinds(events));
        assertEquals(Arrays.asList("T1", "A1", "T2", "A2"), texts(events.subList(0, 4)));
        // 同一条消息的所有段共享 group，前端据此聚成一个 reason 分组
        for (Map<?, ?> e : events) {
            assertEquals(1, e.get("group"));
        }
    }

    @Test
    public void thinking_message_without_tool_calls_should_be_replayed() {
        /* 推理模型可能把答案也写进 reasoning 通道：整条消息 isThinking=true，
         * 流末才补 </think>，且不带 toolCalls。早期以「工具轮」为回放单元时这类消息整条丢弃，
         * 刷新后一大段内容凭空消失（实时流里它是以 thought.delta 显示过的）。 */
        ReActTrace trace = new ReActTrace();
        ToolCall call = new ToolCall("0", "call_1", "read", "{}", new HashMap<>());
        trace.getWorkingMemory().addMessage(newToolCallMessage(null, call));
        trace.getWorkingMemory().addMessage(ChatMessage.ofTool("ok", "read", "call_1"));
        trace.getWorkingMemory().addMessage(
                new AssistantMessage("", "思考连着答案都在这里"));

        List<Map<?, ?>> events = events(service.buildLastTrace(newSession(trace), false, null));
        assertEquals(Arrays.asList("tool", "thinking"), kinds(events));
        assertEquals("思考连着答案都在这里", events.get(1).get("text"));
        assertEquals(2, events.get(1).get("group"), "它是另一条消息，必须换 group 否则会挤进已收尾的思考块");
    }

    @Test
    public void thinking_and_answer_channels_should_preserve_answer_and_tool_calls() {
        /* 一条聚合消息可以同时有思考、正文和 toolCalls。新版 AssistantMessage 已移除
         * 最后一帧通道状态，回放必须直接按 thinking/text 双通道读取，不能吞掉正文与工具卡。
         *
         * 新形态下思考/正文分居 thinking/text 双通道，交替顺序已不可恢复：
         * 源串还原为 <think>T1T2</think>A1，切出「一段思考 + 一段正文」——
         * 思考在前是存储形态保留的唯一顺序信息（也是推理模型的实际行为）。 */
        ReActTrace trace = new ReActTrace();
        ToolCall call = new ToolCall("0", "call_1", "read", "{}", new HashMap<>());
        trace.getWorkingMemory().addMessage(new AssistantMessage("A1",
                "T1T2", Collections.singletonList(call), null));
        trace.getWorkingMemory().addMessage(ChatMessage.ofTool("ok", "read", "call_1"));

        List<Map<?, ?>> events = events(service.buildLastTrace(newSession(trace), false, null));
        assertEquals(Arrays.asList("thinking", "note", "tool"), kinds(events));
        assertEquals(Arrays.asList("T1T2", "A1"), texts(events.subList(0, 2)));
    }

    @Test
    public void trailing_text_after_close_tag_is_answer_even_while_thinking() {
        /* 末帧在思考，但尾段已经被 </think> 界定过 —— 该段确实来自 content 通道，必须算正文。
         * isThinking 仅在「整条无任何标签」时才用于定性。 */
        ReActTrace trace = new ReActTrace();
        ToolCall call = new ToolCall("0", "call_1", "read", "{}", new HashMap<>());
        trace.getWorkingMemory().addMessage(new AssistantMessage(
                "我来读一下",
                "先想一下", Collections.singletonList(call), null));
        trace.getWorkingMemory().addMessage(ChatMessage.ofTool("ok", "read", "call_1"));

        List<Map<?, ?>> events = events(service.buildLastTrace(newSession(trace), false, null));
        assertEquals(Arrays.asList("thinking", "note", "tool"), kinds(events));
        assertEquals("我来读一下", events.get(1).get("text"));
    }

    @Test
    public void untagged_channels_use_semantic_fields() {
        // 新版双通道已有明确语义：text 是正文，thinking 是思考，不再依赖末帧状态推断
        ReActTrace trace = new ReActTrace();
        ToolCall call = new ToolCall("0", "call_1", "read", "{}", new HashMap<>());
        trace.getWorkingMemory().addMessage(newToolCallMessage("没标签的正文", call));
        trace.getWorkingMemory().addMessage(ChatMessage.ofTool("ok", "read", "call_1"));
        trace.getWorkingMemory().addMessage(new AssistantMessage("", "没标签的思考"));

        List<Map<?, ?>> events = events(service.buildLastTrace(newSession(trace), false, null));
        assertEquals(Arrays.asList("note", "tool", "thinking"), kinds(events));
    }

    @Test
    public void dangling_think_open_should_not_be_lost() {
        /* 任务在思考中被打断：content 只有开标签没有闭合。此时 getThinking() 因不含 </think>
         * 返回空、getAnswer() 因含 <think> 也返回空，整段凭空消失。 */
        ReActTrace trace = new ReActTrace();
        ToolCall call = new ToolCall("0", "call_1", "read", "{}", new HashMap<>());
        trace.getWorkingMemory().addMessage(newToolCallMessage("<think>刚想到一半就被打断", call));
        trace.getWorkingMemory().addMessage(ChatMessage.ofTool("ok", "read", "call_1"));

        List<Map<?, ?>> events = events(service.buildLastTrace(newSession(trace), false, null));
        assertEquals(Arrays.asList("thinking", "tool"), kinds(events));
        assertEquals("刚想到一半就被打断", events.get(0).get("text"));
    }

    @Test
    public void close_tag_without_open_should_be_thinking() {
        // 开标签在裁剪 / 序列化往返中丢失时，前半段仍应按思考处理而不是铺进气泡
        ReActTrace trace = new ReActTrace();
        ToolCall call = new ToolCall("0", "call_1", "read", "{}", new HashMap<>());
        trace.getWorkingMemory().addMessage(newToolCallMessage("孤立的思考</think>随后的正文", call));
        trace.getWorkingMemory().addMessage(ChatMessage.ofTool("ok", "read", "call_1"));

        List<Map<?, ?>> events = events(service.buildLastTrace(newSession(trace), false, null));
        assertEquals(Arrays.asList("thinking", "note", "tool"), kinds(events));
        assertEquals(Arrays.asList("孤立的思考", "随后的正文"), texts(events.subList(0, 2)));
    }

    @Test
    public void events_should_carry_group_number() {
        // 前端按 group 生成 reasonId：同消息聚为一组，跨消息必须换组，
        // 否则后一条的思考会挤进已收尾的思考块
        ReActTrace trace = new ReActTrace();
        ToolCall c1 = new ToolCall("0", "call_1", "read", "{}", new HashMap<>());
        ToolCall c2 = new ToolCall("0", "call_2", "read", "{}", new HashMap<>());
        ToolCall c3 = new ToolCall("1", "call_3", "grep", "{}", new HashMap<>());

        trace.getWorkingMemory().addMessage(
                new AssistantMessage("", "", Arrays.asList(c1, c2), null));
        trace.getWorkingMemory().addMessage(ChatMessage.ofTool("a", "read", "call_1"));
        trace.getWorkingMemory().addMessage(ChatMessage.ofTool("b", "read", "call_2"));
        trace.getWorkingMemory().addMessage(newToolCallMessage(null, c3));
        trace.getWorkingMemory().addMessage(ChatMessage.ofTool("c", "grep", "call_3"));

        List<Map<?, ?>> events = events(service.buildLastTrace(newSession(trace), false, null));
        assertEquals(3, events.size());
        assertEquals(1, events.get(0).get("group"));
        assertEquals(1, events.get(1).get("group"), "同一批并行调用属于同一组");
        assertEquals(2, events.get(2).get("group"));
        assertEquals("a", events.get(0).get("result"));
        assertEquals("b", events.get(1).get("result"), "并行调用的结果不得错位");
    }

    @Test
    public void steer_should_be_replayed_in_place() {
        /* 插话零持久化（不写 ndjson），唯一留存处就是 WorkingMemory 里那条带前缀的 user 消息。
         * 它由 onReasonStart 注入，故在序列中排在「受它影响的那一轮」之前 —— 必须按原位回放，
         * 早期实现把它挂到后继工具轮上，两条插话会被挤到一起而丢失真实间隔。 */
        ReActTrace trace = new ReActTrace();
        ToolCall c1 = new ToolCall("0", "call_1", "read", "{}", new HashMap<>());
        ToolCall c2 = new ToolCall("1", "call_2", "grep", "{}", new HashMap<>());

        trace.getWorkingMemory().addMessage(newToolCallMessage(null, c1));
        trace.getWorkingMemory().addMessage(ChatMessage.ofTool("a", "read", "call_1"));
        ChatMessage steer = ChatMessage.ofUser(SteerProtocol.prefix() + "改用 grep 找");
        steer.addMetadata("source", SteerProtocol.SOURCE);
        trace.getWorkingMemory().addMessage(steer);
        trace.getWorkingMemory().addMessage(newToolCallMessage(null, c2));
        trace.getWorkingMemory().addMessage(ChatMessage.ofTool("b", "grep", "call_2"));

        List<Map<?, ?>> events = events(service.buildLastTrace(newSession(trace), false, null));
        assertEquals(Arrays.asList("tool", "steer", "tool"), kinds(events));
        assertEquals("改用 grep 找", events.get(1).get("text"), "必须剥掉注入前缀，还原用户原话");
    }

    @Test
    public void steer_without_metadata_should_be_recognized_by_prefix() {
        // 快照序列化往返后 metadata 未必保留，前缀写在正文里必存，故须能单靠前缀识别
        ReActTrace trace = new ReActTrace();
        ToolCall c1 = new ToolCall("0", "call_1", "read", "{}", new HashMap<>());

        trace.getWorkingMemory().addMessage(newToolCallMessage(null, c1));
        trace.getWorkingMemory().addMessage(ChatMessage.ofTool("a", "read", "call_1"));
        trace.getWorkingMemory().addMessage(ChatMessage.ofUser(SteerProtocol.prefix() + "别改测试"));
        trace.getWorkingMemory().addMessage(new AssistantMessage("", "好的"));

        List<Map<?, ?>> events = events(service.buildLastTrace(newSession(trace), false, null));
        assertEquals(Arrays.asList("tool", "steer", "thinking"), kinds(events));
        assertEquals("别改测试", events.get(1).get("text"));
    }

    @Test
    public void steer_before_final_answer_should_be_kept() {
        // 注入在「产出最终回答」那一轮之前的插话没有后继工具轮，早期实现只能整体挤到尾部；
        // 线性回放下它就落在最终回答之前的真实位置
        ReActTrace trace = new ReActTrace();
        ToolCall c1 = new ToolCall("0", "call_1", "read", "{}", new HashMap<>());

        trace.getWorkingMemory().addMessage(newToolCallMessage(null, c1));
        trace.getWorkingMemory().addMessage(ChatMessage.ofTool("a", "read", "call_1"));
        trace.getWorkingMemory().addMessage(ChatMessage.ofUser(SteerProtocol.prefix() + "直接给结论"));
        addFinalAnswer(trace, "结论是……");

        List<Map<?, ?>> events = events(service.buildLastTrace(newSession(trace), false, null));
        assertEquals(Arrays.asList("tool", "steer"), kinds(events));
        assertEquals("直接给结论", events.get(1).get("text"));
    }

    @Test
    public void prefixed_message_before_first_assistant_should_not_be_steer() {
        // WorkingMemory 开头是 ndjson 载入的历史上下文。存量会话里已持久化的旧插话行
        // 已由历史渲染成独立 .msg-row，再回放一次就是重复；守卫 1 保证真插话必在首轮之后
        ReActTrace trace = new ReActTrace();
        ToolCall c1 = new ToolCall("0", "call_1", "read", "{}", new HashMap<>());

        trace.getWorkingMemory().addMessage(ChatMessage.ofUser(SteerProtocol.prefix() + "上一轮的旧插话"));
        trace.getWorkingMemory().addMessage(newToolCallMessage(null, c1));
        trace.getWorkingMemory().addMessage(ChatMessage.ofTool("a", "read", "call_1"));

        List<Map<?, ?>> events = events(service.buildLastTrace(newSession(trace), false, null));
        assertEquals(Collections.singletonList("tool"), kinds(events));
    }

    @Test
    public void final_answer_thinking_should_be_replayed_without_its_note() {
        /* 最终回答的正文已落 ndjson 由历史渲染，重复输出就是两份答案；
         * 但它的思考只存在于 WorkingMemory（历史渲染时被 stripThinkTags 剥掉），必须回放。 */
        ReActTrace trace = new ReActTrace();
        ToolCall c1 = new ToolCall("0", "call_1", "read", "{}", new HashMap<>());
        trace.getWorkingMemory().addMessage(newToolCallMessage(null, c1));
        trace.getWorkingMemory().addMessage(ChatMessage.ofTool("a", "read", "call_1"));
        addFinalAnswer(trace, "<think>最后梳理一遍</think>这是答案");

        List<Map<?, ?>> events = events(service.buildLastTrace(newSession(trace), false, null));
        assertEquals(Arrays.asList("tool", "thinking"), kinds(events));
        assertEquals("最后梳理一遍", events.get(1).get("text"));
    }

    @Test
    public void steer_alone_should_not_align() {
        // 插话不能单独支撑回放：它依附于 AI 的思考/工具过程才有语境
        ReActTrace trace = new ReActTrace();
        trace.getWorkingMemory().addMessage(new AssistantMessage("", ""));
        trace.getWorkingMemory().addMessage(ChatMessage.ofUser(SteerProtocol.prefix() + "换个思路"));

        Map<String, Object> data = service.buildLastTrace(newSession(trace), false, null);
        assertEquals(false, data.get("aligned"));
    }

    @Test
    public void blank_segments_should_be_dropped() {
        // 标签之间只有换行时不该产出空段（上屏会变成一个空气泡）
        ReActTrace trace = new ReActTrace();
        ToolCall call = new ToolCall("0", "call_1", "read", "{}", new HashMap<>());
        trace.getWorkingMemory().addMessage(newToolCallMessage("\n<think>想一下</think>\n\n", call));
        trace.getWorkingMemory().addMessage(ChatMessage.ofTool("ok", "read", "call_1"));

        List<Map<?, ?>> events = events(service.buildLastTrace(newSession(trace), false, null));
        assertEquals(Arrays.asList("thinking", "tool"), kinds(events));
    }

    @Test
    public void real_session_web_mt9xbfvb_shape_should_replay_in_order() {
        /* 定点回归：按会话 web-mt9xbfvb 快照里的真实形态重建 WorkingMemory。
         * 该会话里模型把答案写进了 reasoning 通道（两条纯 thinking 且无 toolCalls 的消息），
         * 早期实现以「工具轮」为回放单位时这两大段内容整条丢弃，两条插话又双双落进尾部
         * 挤在一起 —— 即用户看到的「几个思考消息和答案消息合到了一起」。 */
        ReActTrace trace = new ReActTrace();
        String runId = trace.getRunId();

        // #0 本轮任务提示（已落 ndjson）
        ChatMessage goal = ChatMessage.ofUser("查下杭州明天的天气");
        goal.addMetadata(AgentTrace.META_RUN_ID, runId);
        goal.addMetadata(AgentTrace.META_FIRST, 1);
        trace.getWorkingMemory().addMessage(goal);

        // #1 思考 + 工具调用
        ToolCall call = new ToolCall("0", "call_1", "websearch", "{}", new HashMap<>());
        trace.getWorkingMemory().addMessage(newToolCallMessage("<think>需要实时信息，搜一下。</think>", call));
        // #2 工具结果
        trace.getWorkingMemory().addMessage(ChatMessage.ofTool("杭州天气…", "websearch", "call_1"));
        // #3 插话
        ChatMessage steer1 = ChatMessage.ofUser(SteerProtocol.prefix() + "去哪儿玩好？");
        steer1.addMetadata("source", SteerProtocol.SOURCE);
        trace.getWorkingMemory().addMessage(steer1);
        // #4 思考与答案同在 reasoning 通道，无 toolCalls
        trace.getWorkingMemory().addMessage(new AssistantMessage("", "雨天推荐…"));
        // #5 ReasonTask 注入的格式修正指令（系统内务，不得上屏）
        trace.getWorkingMemory().addMessage(ChatMessage.ofUser("【系统指令：输出格式修正】…"));
        // #6 第二条插话
        ChatMessage steer2 = ChatMessage.ofUser(SteerProtocol.prefix() + "要多少钱？");
        steer2.addMetadata("source", SteerProtocol.SOURCE);
        trace.getWorkingMemory().addMessage(steer2);
        // #7 同 #4 形态
        trace.getWorkingMemory().addMessage(new AssistantMessage("", "花费大概…"));
        // #8 再一条格式修正指令
        trace.getWorkingMemory().addMessage(ChatMessage.ofUser("【系统指令：输出格式修正】…"));
        // #9 最终回答（已落 ndjson）
        addFinalAnswer(trace, "杭州明天…");

        List<Map<?, ?>> events = events(service.buildLastTrace(newSession(trace), false, null));
        assertEquals(Arrays.asList("thinking", "tool", "steer", "thinking", "steer", "thinking"),
                kinds(events), "两条插话不得相邻，两大段纯思考内容不得丢失");
        assertEquals("去哪儿玩好？", events.get(2).get("text"));
        assertEquals("要多少钱？", events.get(4).get("text"));
        // 三段思考分属三条消息，必须是三个不同的 group（否则会被拼进同一个折叠块）
        assertEquals(1, events.get(0).get("group"));
        assertEquals(2, events.get(3).get("group"));
        assertEquals(3, events.get(5).get("group"));
    }

    /** 构造一条「带 toolCalls 的助手消息」——即模型发起工具调用的那一轮 */
    @Test
    public void subtask_process_should_be_attached_from_sub_session() {
        /* 子代理跑在自己的子会话里：主 trace 只有一次 task 调用，结果消息带 _subtasks 索引，
         * 回放据此从子会话提供者取回子 trace。子会话没有历史渲染，最终回答正文也要回放。 */
        Map<String, AgentSession> store = new HashMap<>();
        AgentSessionProvider subSessions = (id, parentId, create) ->
                create ? store.computeIfAbsent(id, InMemoryAgentSession::of) : store.get(id);
        String taskId = "task-0123456789abcdef0123456789abcdef";

        ReActTrace subTrace = new ReActTrace();
        ToolCall read = new ToolCall("0", "call_s1", "read", "{}", new HashMap<>());
        subTrace.getWorkingMemory().addMessage(newToolCallMessage(null, read));
        subTrace.getWorkingMemory().addMessage(ChatMessage.ofTool("ok", "read", "call_s1"));
        addFinalAnswer(subTrace, "子任务结论");
        AgentSession sub = subSessions.getSession(taskId, null, true);
        sub.getContext().put("__explore", subTrace);
        Map<String, Object> meta = new HashMap<>();
        meta.put("agentName", "explore");
        meta.put("traceKey", "__explore");
        meta.put("status", TaskTalent.STATUS_FAILURE);
        meta.put("failureKind", "rate_limit");
        sub.getContext().put(TaskTalent.META_SUBTASK, meta);

        ReActTrace trace = new ReActTrace();
        ToolCall task = new ToolCall("0", "call_t1", TaskTalent.TOOL_TASK, "{}", new HashMap<>());
        trace.getWorkingMemory().addMessage(newToolCallMessage(null, task));
        Map<String, Object> ref = new HashMap<>();
        ref.put("taskId", taskId);
        ref.put("agentName", "explore");
        ref.put("description", "查代码");
        ToolResult result = ToolResult.error("<task_result>...</task_result>");
        result.metas().put(TaskTalent.META_SUBTASKS, Collections.singletonList(ref));
        trace.getWorkingMemory().addMessage(ChatMessage.ofTool(result, TaskTalent.TOOL_TASK, "call_t1", false));

        List<Map<?, ?>> events = events(service.buildLastTrace(newSession(trace), false, null, subSessions));
        assertEquals(1, events.size());
        List<?> subtasks = (List<?>) events.get(0).get("subtasks");
        assertNotNull(subtasks, "task 工具事件必须挂上子代理过程");
        Map<?, ?> st = (Map<?, ?>) subtasks.get(0);
        assertEquals(taskId, st.get("taskId"));
        assertEquals("explore", st.get("agentName"));
        assertEquals("查代码", st.get("description"));
        assertEquals(TaskTalent.STATUS_FAILURE, st.get("status"));

        List<Map<?, ?>> subEvents = new ArrayList<>();
        for (Object o : (List<?>) st.get("events")) {
            subEvents.add((Map<?, ?>) o);
        }
        assertEquals(Arrays.asList("tool", "note"), kinds(subEvents), "子代理的最终回答正文也要回放");
        assertEquals("子任务结论", subEvents.get(1).get("text"));
        assertEquals("explore/read", subEvents.get(0).get("title"), "子代理的工具标题与实时流一致，带代理前缀");

        // 子会话取不到（过期 / 未落盘）：退回普通工具卡
        List<Map<?, ?>> fallback = events(service.buildLastTrace(newSession(trace), false, null,
                (id, parentId, create) -> null));
        assertNull(fallback.get(0).get("subtasks"));
    }

    /**
     * 同一子任务在同一轮里先失败、再带 task_id 续跑：主 trace 有两次 task 调用（A、B），子会话里是两次运行连在一起的过程。
     * stamped=true：与 TaskTalent 写出的一致——A 的消息在续跑前补了戳，最近一次 B 的不带戳、归 meta；索引项带各自 status。
     * false：旧数据（都没有）。
     */
    private List<Map<?, ?>> twoCallsOnOneSubtask(boolean stamped, String[] callIds) {
        Map<String, AgentSession> store = new HashMap<>();
        String taskId = "task-0123456789abcdef0123456789abcdef";

        ToolCall taskA = new ToolCall("0", "call_tA", TaskTalent.TOOL_TASK, "{}", new HashMap<>());
        ToolCall taskB = new ToolCall("0", "call_tB", TaskTalent.TOOL_TASK, "{}", new HashMap<>());
        callIds[0] = taskA.getUuid();
        callIds[1] = taskB.getUuid();

        // 子会话：第一次 read_a 后失败；续跑指令后 read_b，再给出结论
        ReActTrace subTrace = new ReActTrace();
        ToolCall readA = new ToolCall("0", "call_ra", "read", "{}", new HashMap<>());
        ToolCall readB = new ToolCall("0", "call_rb", "read", "{}", new HashMap<>());
        ChatMessage[] runA = {ChatMessage.ofUser("去查"), newToolCallMessage("先看 a", readA),
                ChatMessage.ofTool("a", "read", "call_ra"), ChatMessage.ofAssistant("限流了")};
        ChatMessage[] runB = {ChatMessage.ofUser("继续"), newToolCallMessage("再看 b", readB),
                ChatMessage.ofTool("b", "read", "call_rb"), ChatMessage.ofAssistant("结论 B")};
        for (ChatMessage m : runA) {
            if (stamped) m.addMetadata(TaskTalent.META_PARENT_CALL_ID, taskA.getUuid());
            subTrace.getWorkingMemory().addMessage(m);
        }
        for (ChatMessage m : runB) {
            subTrace.getWorkingMemory().addMessage(m);
        }
        AgentSession sub = InMemoryAgentSession.of(taskId);
        sub.getContext().put("__explore", subTrace);
        Map<String, Object> meta = new HashMap<>();
        meta.put("agentName", "explore");
        meta.put("traceKey", "__explore");
        meta.put("status", TaskTalent.STATUS_SUCCESS);
        meta.put("parentCallId", taskB.getUuid());
        sub.getContext().put(TaskTalent.META_SUBTASK, meta);
        store.put(taskId, sub);

        ReActTrace trace = new ReActTrace();
        ToolCall[] calls = {taskA, taskB};
        String[] statuses = {TaskTalent.STATUS_FAILURE, TaskTalent.STATUS_SUCCESS};
        for (int i = 0; i < 2; i++) {
            trace.getWorkingMemory().addMessage(newToolCallMessage(null, calls[i]));
            Map<String, Object> ref = indexItem(taskId, 1);
            if (stamped) {
                ref.put("status", statuses[i]);
                if (i == 0) ref.put("failureKind", "rate_limit");
            }
            ToolResult result = i == 0 ? ToolResult.error("<task_result>A</task_result>") : ToolResult.success("<task_result>B</task_result>");
            result.metas().put(TaskTalent.META_SUBTASKS, Collections.singletonList(ref));
            trace.getWorkingMemory().addMessage(ChatMessage.ofTool(result, TaskTalent.TOOL_TASK, calls[i].getId(), false));
        }

        return events(service.buildLastTrace(newSession(trace), false, null, (id, parentId, c) -> store.get(id)));
    }

    private static Map<?, ?> onlySubtask(Map<?, ?> turn) {
        List<?> subtasks = (List<?>) turn.get("subtasks");
        assertNotNull(subtasks, String.valueOf(turn));
        assertEquals(1, subtasks.size());
        return (Map<?, ?>) subtasks.get(0);
    }

    private static List<Object> subTexts(Map<?, ?> st) {
        List<Object> out = new ArrayList<>();
        for (Object o : (List<?>) st.get("events")) {
            Map<?, ?> e = (Map<?, ?>) o;
            out.add("tool".equals(e.get("kind")) ? "tool:" + e.get("result") : e.get("text"));
        }
        return out;
    }

    @Test
    public void resumed_subtask_should_replay_each_call_with_its_own_slice_and_status() {
        String[] callIds = new String[2];
        List<Map<?, ?>> events = twoCallsOnOneSubtask(true, callIds);
        assertEquals(2, events.size());
        assertEquals(callIds[0], events.get(0).get("callId"));
        assertEquals(callIds[1], events.get(1).get("callId"));

        Map<?, ?> a = onlySubtask(events.get(0));
        Map<?, ?> b = onlySubtask(events.get(1));
        // 各回放各的，不重叠
        assertEquals(Arrays.asList("先看 a", "tool:a", "限流了"), subTexts(a));
        assertEquals(Arrays.asList("再看 b", "tool:b", "结论 B"), subTexts(b));
        // 第一次的失败不被子会话 meta（只记最近一次）刷成成功
        assertEquals(TaskTalent.STATUS_FAILURE, a.get("status"));
        assertEquals("rate_limit", a.get("failureKind"));
        assertEquals(TaskTalent.STATUS_SUCCESS, b.get("status"));
    }

    @Test
    public void legacy_subtask_without_stamps_should_give_whole_process_to_latest_call() {
        String[] callIds = new String[2];
        List<Map<?, ?>> events = twoCallsOnOneSubtask(false, callIds);

        Map<?, ?> a = onlySubtask(events.get(0));
        Map<?, ?> b = onlySubtask(events.get(1));
        // 旧数据分不出来：较早的调用只留组、不借最近一次的状态；整段归最近一次（不再重复回放两份）
        assertEquals(Collections.emptyList(), subTexts(a));
        assertNull(a.get("status"));
        assertEquals(Arrays.asList("先看 a", "tool:a", "限流了", "再看 b", "tool:b", "结论 B"), subTexts(b));
        assertEquals(TaskTalent.STATUS_SUCCESS, b.get("status"));
    }

    @Test
    public void unstamped_tail_should_belong_to_latest_call() {
        // 最近一次调用（续跑指令及之后）不带戳：最后一条有戳消息之后的都归它（运行中刷新也一样）
        List<ChatMessage> messages = new ArrayList<>();
        ChatMessage oldRun = ChatMessage.ofAssistant("旧");
        oldRun.addMetadata(TaskTalent.META_PARENT_CALL_ID, "A");
        ChatMessage summary = ChatMessage.ofUser("压缩摘要");
        ChatMessage resume = ChatMessage.ofUser("继续");
        ChatMessage tail = ChatMessage.ofAssistant("新");
        messages.add(summary);
        messages.add(oldRun);
        messages.add(resume);
        messages.add(tail);

        assertEquals(Arrays.asList(oldRun), LastTraceService.sliceByCall(messages, "A", "B"), "夹在中间没戳的（摘要）跳过");
        assertEquals(Arrays.asList(resume, tail), LastTraceService.sliceByCall(messages, "B", "B"));
        assertSame(messages, LastTraceService.sliceByCall(messages, "A", null), "不知道最近一次时不切片");
    }

    // ---------- 执行中的那一步（调用只在 lastReasonMessage 里） ----------

    /** 子会话：一步 read 工具，状态与发起它的父调用按参数给 */
    private void putSubSession(Map<String, AgentSession> store, String taskId, String parentCallId, String status) {
        ReActTrace subTrace = new ReActTrace();
        ChatMessage prompt = ChatMessage.ofUser("去查");
        subTrace.getWorkingMemory().addMessage(prompt);
        ToolCall read = new ToolCall("0", "call_r_" + taskId, "read", "{}", new HashMap<>());
        subTrace.getWorkingMemory().addMessage(newToolCallMessage(null, read));
        subTrace.getWorkingMemory().addMessage(ChatMessage.ofTool("ok", "read", "call_r_" + taskId));

        AgentSession sub = InMemoryAgentSession.of(taskId);
        sub.getContext().put("__explore", subTrace);
        Map<String, Object> meta = new HashMap<>();
        meta.put("agentName", "explore");
        meta.put("traceKey", "__explore");
        meta.put("status", status);
        if (parentCallId != null) {
            meta.put("parentCallId", parentCallId);
        }
        sub.getContext().put(TaskTalent.META_SUBTASK, meta);
        store.put(taskId, sub);
    }

    private Map<String, Object> indexItem(String taskId, int n) {
        Map<String, Object> item = new HashMap<>();
        item.put("taskId", taskId);
        item.put("agentName", "explore");
        item.put("description", "d" + n);
        return item;
    }

    /** 主 trace：本轮任务提示 + 已完成的一步 bash；执行中的一步由用例自己设 */
    private ReActTrace mainTraceWithOneDoneStep() {
        ReActTrace trace = new ReActTrace();
        ChatMessage goal = ChatMessage.ofUser("调研一下");
        goal.addMetadata(AgentTrace.META_RUN_ID, trace.getRunId());
        goal.addMetadata(AgentTrace.META_FIRST, 1);
        trace.getWorkingMemory().addMessage(goal);
        ToolCall bash = new ToolCall("0", "call_b", "bash", "{}", new HashMap<>());
        trace.getWorkingMemory().addMessage(newToolCallMessage(null, bash));
        trace.getWorkingMemory().addMessage(ChatMessage.ofTool("ok", "bash", "call_b"));
        return trace;
    }

    @Test
    public void pending_task_start_should_attach_started_subtask_via_running_index() {
        Map<String, AgentSession> store = new HashMap<>();
        AgentSessionProvider subSessions = (id, parentId, create) -> store.get(id);
        String started = "task-0123456789abcdef0123456789abcdef";

        ReActTrace trace = mainTraceWithOneDoneStep();
        ToolCall sibling = new ToolCall("0", "call_g", "grep", "{}", new HashMap<>());
        ToolCall multi = new ToolCall("1", "call_m", TaskTalent.TOOL_TASK_START, "{}", new HashMap<>());
        trace.setLastReasonMessage(new AssistantMessage("分头去查", "拆成两路", Arrays.asList(sibling, multi), null));
        Map<String, Object> running = new HashMap<>();
        running.put(multi.getUuid(), Arrays.asList(indexItem(started, 1)));
        trace.setExtra(TaskTalent.EXTRA_RUNNING_SUBTASKS, running);
        putSubSession(store, started, multi.getUuid(), TaskTalent.STATUS_RUNNING);

        List<Map<?, ?>> events = events(service.buildLastTrace(newSession(trace), true, null, subSessions));
        assertEquals(Arrays.asList("tool", "thinking", "note", "tool"), kinds(events),
                "执行中的一步：思考、正文与能关联到子会话的 task_start；同批的 grep 不输出");
        assertEquals(2, events.get(1).get("group"), "执行中的一步单独成组");
        assertEquals(2, events.get(3).get("group"));

        Map<?, ?> turn = events.get(3);
        assertEquals(multi.getUuid(), turn.get("callId"));
        assertEquals(false, turn.get("done"));
        List<?> subtasks = (List<?>) turn.get("subtasks");
        assertEquals(1, subtasks.size());
        Map<?, ?> st = (Map<?, ?>) subtasks.get(0);
        assertEquals(started, st.get("taskId"));
        assertEquals(TaskTalent.STATUS_RUNNING, st.get("status"));
        assertEquals(1, ((List<?>) st.get("events")).size());

        // 不给子会话提供者：只回放思考与正文
        assertEquals(Arrays.asList("tool", "thinking", "note"),
                kinds(events(service.buildLastTrace(newSession(trace), true, null))));
    }

    @Test
    public void pending_index_with_other_parent_call_should_be_ignored() {
        // 子会话已被后来的调用续跑（parentCallId 不是这次）：反向校验不过，不挂
        Map<String, AgentSession> store = new HashMap<>();
        String taskId = "task-0123456789abcdef0123456789abcdef";
        ReActTrace trace = mainTraceWithOneDoneStep();
        ToolCall task = new ToolCall("0", "call_t", TaskTalent.TOOL_TASK, "{}", new HashMap<>());
        trace.setLastReasonMessage(newToolCallMessage(null, task));
        Map<String, Object> running = new HashMap<>();
        running.put(task.getUuid(), Collections.singletonList(indexItem(taskId, 1)));
        trace.setExtra(TaskTalent.EXTRA_RUNNING_SUBTASKS, running);
        putSubSession(store, taskId, "other-call", TaskTalent.STATUS_RUNNING);

        List<Map<?, ?>> events = events(service.buildLastTrace(newSession(trace), true, null, (id, parentId, c) -> store.get(id)));
        assertEquals(Collections.singletonList("tool"), kinds(events), "只剩已完成的 bash");
    }

    @Test
    public void pending_step_already_in_working_memory_should_not_repeat() {
        // 这一步已成对写入（lastReasonMessage 仍指向它）：不能再输出一份
        ReActTrace trace = mainTraceWithOneDoneStep();
        AssistantMessage done = (AssistantMessage) trace.getWorkingMemory().getMessages().get(1);
        trace.setLastReasonMessage(done);

        List<Map<?, ?>> events = events(service.buildLastTrace(newSession(trace), false, null, (id, parentId, c) -> null));
        assertEquals(Collections.singletonList("tool"), kinds(events));
    }

    @Test
    public void pending_resume_without_index_should_fall_back_to_task_id_arg() {
        // 没有登记索引时，续跑调用参数里的 task_id 就是子会话 ID（同样要过反向校验）
        Map<String, AgentSession> store = new HashMap<>();
        String taskId = "task-0123456789abcdef0123456789abcdef";
        Map<String, Object> args = new HashMap<>();
        args.put("agent_name", "explore");
        args.put("description", "接着查");
        args.put("task_id", taskId);
        ToolCall task = new ToolCall("0", "call_t", TaskTalent.TOOL_TASK, "{}", args);
        ReActTrace trace = mainTraceWithOneDoneStep();
        trace.setLastReasonMessage(newToolCallMessage(null, task));
        putSubSession(store, taskId, task.getUuid(), TaskTalent.STATUS_RUNNING);

        List<Map<?, ?>> events = events(service.buildLastTrace(newSession(trace), true, null, (id, parentId, c) -> store.get(id)));
        assertEquals(Arrays.asList("tool", "tool"), kinds(events));
        Map<?, ?> st = (Map<?, ?>) ((List<?>) events.get(1).get("subtasks")).get(0);
        assertEquals(taskId, st.get("taskId"));
        assertEquals("接着查", st.get("description"));
    }

    @Test
    public void subtask_lookup_should_carry_parent_session_id() {
        // 子会话挂在父会话之下：只带本会话 ID 取，且只取不建
        Map<String, AgentSession> store = new HashMap<>();
        String taskId = "task-0123456789abcdef0123456789abcdef";
        ToolCall task = new ToolCall("0", "call_t", TaskTalent.TOOL_TASK, "{}", new HashMap<>());
        ReActTrace trace = mainTraceWithOneDoneStep();
        trace.setLastReasonMessage(newToolCallMessage(null, task));
        Map<String, Object> running = new HashMap<>();
        running.put(task.getUuid(), Collections.singletonList(indexItem(taskId, 1)));
        trace.setExtra(TaskTalent.EXTRA_RUNNING_SUBTASKS, running);
        putSubSession(store, taskId, task.getUuid(), TaskTalent.STATUS_RUNNING);

        List<String> calls = new ArrayList<>();
        AgentSessionProvider nested = (id, parentId, create) -> {
            calls.add(id + "@" + parentId + ":" + create);
            return "s1".equals(parentId) ? store.get(id) : null;
        };

        List<Map<?, ?>> events = events(service.buildLastTrace(newSession(trace), true, null, nested));
        assertEquals(Arrays.asList("tool", "tool"), kinds(events));
        assertEquals(Collections.singletonList(taskId + "@s1:false"), calls);
    }

    @Test
    public void interrupted_task_without_result_index_should_use_running_index() {
        /* 用户停止时引擎把被打断的那批补进工作记忆，task 的结果是错误、且可能不带 _subtasks（旧引擎补「结果未知」说明时丢了元数据）。
         * 委派前登记的运行中索引还在：凭它（并过 parentCallId 反向校验）照样挂上子代理过程，不能当成被拒的委派吞掉 ——
         * 否则这一轮只有这次调用时整轮没有可回放内容，刷新后只剩一行「已中断」。 */
        Map<String, AgentSession> store = new HashMap<>();
        String taskId = "task-0123456789abcdef0123456789abcdef";
        ReActTrace trace = mainTraceWithOneDoneStep();
        ToolCall task = new ToolCall("0", "call_t", TaskTalent.TOOL_TASK, "{}", new HashMap<>());
        AssistantMessage step = newToolCallMessage("交给子代理", task);
        trace.getWorkingMemory().addMessage(step);
        trace.getWorkingMemory().addMessage(ChatMessage.ofTool(
                ToolResult.error("<task_result>interrupted</task_result>\n\nInterrupted while running"), TaskTalent.TOOL_TASK, "call_t", false));
        trace.setLastReasonMessage(step);
        Map<String, Object> running = new HashMap<>();
        running.put(task.getUuid(), Collections.singletonList(indexItem(taskId, 1)));
        trace.setExtra(TaskTalent.EXTRA_RUNNING_SUBTASKS, running);
        putSubSession(store, taskId, task.getUuid(), TaskTalent.STATUS_FAILURE);

        Map<String, Object> data = service.buildLastTrace(newSession(trace), false, null, (id, parentId, c) -> store.get(id));
        assertEquals(true, data.get("aligned"));
        List<Map<?, ?>> events = events(data);
        assertEquals(Arrays.asList("tool", "note", "tool"), kinds(events));
        Map<?, ?> turn = events.get(2);
        assertEquals(task.getUuid(), turn.get("callId"));
        assertEquals(true, turn.get("done"));
        Map<?, ?> st = onlySubtask(turn);
        assertEquals(taskId, st.get("taskId"));
        assertEquals(TaskTalent.STATUS_FAILURE, st.get("status"));
        assertEquals(1, ((List<?>) st.get("events")).size());

        // 子会话已被别的调用续跑：反向校验不过，仍按被拒的委派处理
        putSubSession(store, taskId, "other-call", TaskTalent.STATUS_FAILURE);
        List<Map<?, ?>> other = events(service.buildLastTrace(newSession(trace), false, null, (id, parentId, c) -> store.get(id)));
        assertEquals(Arrays.asList("tool", "note"), kinds(other));
    }

    private AssistantMessage newToolCallMessage(String content, ToolCall call) {
        return new AssistantMessage(content, "", Collections.singletonList(call), null);
    }

    /** 模拟 ndjson 载入的往轮消息：带别的 runId 与「初心」标记 */
    private void addHistory(ReActTrace trace, ChatMessage msg) {
        msg.addMetadata(AgentTrace.META_RUN_ID, "run-old");
        msg.addMetadata(AgentTrace.META_FIRST, 1);
        trace.getWorkingMemory().addMessage(msg);
    }

    /** 模拟本轮最终回答：带当前 runId（与落 ndjson 同点打上） */
    private void addFinalAnswer(ReActTrace trace, String content) {
        AssistantMessage msg = new AssistantMessage(content);
        msg.addMetadata(AgentTrace.META_RUN_ID, trace.getRunId());
        trace.getWorkingMemory().addMessage(msg);
    }

    private InMemoryAgentSession newSession(ReActTrace trace) {
        InMemoryAgentSession session = new InMemoryAgentSession("s1");
        session.getContext().put(AgentFlags.TRACE_KEY_MAIN, trace);
        return session;
    }

    @SuppressWarnings("unchecked")
    private List<Map<?, ?>> events(Map<String, Object> data) {
        List<Map<?, ?>> out = new ArrayList<>();
        for (Object o : (List<Object>) data.get("events")) {
            out.add((Map<?, ?>) o);
        }
        return out;
    }

    private List<String> kinds(List<Map<?, ?>> events) {
        List<String> out = new ArrayList<>();
        for (Map<?, ?> e : events) {
            out.add(String.valueOf(e.get("kind")));
        }
        return out;
    }

    private List<String> texts(List<Map<?, ?>> events) {
        List<String> out = new ArrayList<>();
        for (Map<?, ?> e : events) {
            out.add(String.valueOf(e.get("text")));
        }
        return out;
    }
}

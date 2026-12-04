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
package org.noear.solon.codecli.util;

import org.noear.solon.ai.harness.agent.TaskTalent;
import org.noear.solon.ai.harness.extension.goal.GoalTalent;
import org.noear.solon.ai.talents.memory.MemoryTalent;
import org.noear.solon.core.util.Assert;
import org.noear.solon.lang.Nullable;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 各入口（Web、CLI、ACP、桌面）共用的「哪些工具不出卡片」与 task_wait / task_stop 的结果摘要。
 *
 * <p>只有 task / task_start 不出卡片：它们由子任务卡片（task-group）承载，再出一张是重复。
 * task_wait / task_stop 是主代理自己的动作，照常出卡片——否则长时间等待时界面像卡住，
 * 也看不出调了几次（超时、结果放不下时都会再调）、出错没有任何提示。</p>
 *
 * <p>它们的原始结果是各任务的 {@code <task_result>} 原文（合计可达 24KB），内容就是子任务卡片里的结论，
 * 卡片里改用 {@link #summaryOf} 的摘要：每个任务一行「标记 + 任务描述」，不含文案，因此与界面语言无关。</p>
 *
 * @author noear
 * @since 2026.12
 */
public final class TaskToolView {
    /** 已成功 */
    public static final String MARK_SUCCESS = "✓";
    /** 已失败 */
    public static final String MARK_FAILURE = "✗";
    /** 已停止（被 task_stop 停下，或随父代理被停止） */
    public static final String MARK_STOPPED = "⊘";
    /** 还没取回（运行中、排队中，或已结束但这次放不下） */
    public static final String MARK_PENDING = "○";

    /** 摘要里任务描述的最大字符数（描述来自模型，防止异常值撑爆卡片） */
    private static final int DESCRIPTION_MAX = 80;

    /** 子代理正文：先整体去掉，正文里可能恰好有这些标签（服务端已拆开正文里的 ]]>，CDATA 一定正确闭合） */
    private static final Pattern CDATA = Pattern.compile("<!\\[CDATA\\[.*?]]>", Pattern.DOTALL);
    private static final Pattern TASK_RESULT = Pattern.compile("<task_result>(.*?)</task_result>", Pattern.DOTALL);
    private static final Pattern BACKGROUND_TASKS = Pattern.compile("<background_tasks>(.*?)</background_tasks>", Pattern.DOTALL);
    private static final Pattern BACKGROUND_TASK = Pattern.compile("<task>(.*?)</task>", Pattern.DOTALL);

    private TaskToolView() {
    }

    /**
     * 是否为不出卡片的内部工具：task / task_start（由子任务卡片承载）、记忆与目标工具（系统侧动作）。
     *
     * <p>不处理空工具名，由各入口按自己的口径判定。</p>
     */
    public static boolean isInternalTool(@Nullable String toolName) {
        return TaskTalent.isTaskStartTool(toolName)
                || MemoryTalent.isMemoryTool(toolName)
                || GoalTalent.isGoalTool(toolName);
    }

    /** 是否为后台任务的控制工具（task_wait / task_stop）：出卡片，结果换成摘要 */
    public static boolean isTaskControlTool(@Nullable String toolName) {
        return TaskTalent.TOOL_TASK_WAIT.equals(toolName) || TaskTalent.TOOL_TASK_STOP.equals(toolName);
    }

    /**
     * task_wait / task_stop 结果的摘要：每个任务一行「标记 + 任务描述」，取回的在前、没取回的在后。
     *
     * @param toolName 工具名
     * @param text     工具结果原文
     * @param isError  工具结果是否为错误
     * @return 不是这两个工具，或结果里没有任务信息（找不到任务、没有可等的、等待被停止等，原文本就很短）时返回 null，
     * 调用方照常显示原文
     */
    public static @Nullable String summaryOf(@Nullable String toolName, @Nullable String text, boolean isError) {
        if (isTaskControlTool(toolName) == false || Assert.isEmpty(text)) {
            return null;
        }

        final boolean stop = TaskTalent.TOOL_TASK_STOP.equals(toolName);
        final String outline = CDATA.matcher(text).replaceAll("");
        final StringBuilder buf = new StringBuilder();

        Matcher m = TASK_RESULT.matcher(outline);
        while (m.find()) {
            String body = m.group(1);
            String status = tagOf(body, "result_status");
            String mark;
            if ("success".equals(status)) {
                mark = MARK_SUCCESS;
            } else if (isStopKind(tagOf(body, "failure_kind"))) {
                mark = MARK_STOPPED;
            } else if (stop && isError == false) {
                // task_stop 停下还没跑起来的任务：结果记为失败但不带失败类型，工具本身算成功
                mark = MARK_STOPPED;
            } else {
                mark = MARK_FAILURE;
            }
            appendLine(buf, mark, nameOf(body));
        }

        Matcher list = BACKGROUND_TASKS.matcher(outline);
        if (list.find()) {
            Matcher t = BACKGROUND_TASK.matcher(list.group(1));
            while (t.find()) {
                appendLine(buf, MARK_PENDING, nameOf(t.group(1)));
            }
        }

        return buf.length() == 0 ? null : buf.toString();
    }

    private static boolean isStopKind(@Nullable String failureKind) {
        return failureKind != null && TaskTalent.isStopKind(failureKind);
    }

    private static void appendLine(StringBuilder buf, String mark, String name) {
        if (buf.length() > 0) {
            buf.append('\n');
        }
        buf.append(mark).append(' ').append(name);
    }

    /** 任务的显示名：描述优先，没有时用代理名 */
    private static String nameOf(String body) {
        String name = tagOf(body, "description");
        if (Assert.isEmpty(name)) {
            name = tagOf(body, "agent_name");
        }
        if (Assert.isEmpty(name)) {
            return "task";
        }

        name = name.replaceAll("\\s+", " ").trim();
        if (name.length() > DESCRIPTION_MAX) {
            name = name.substring(0, DESCRIPTION_MAX) + "…";
        }
        return name;
    }

    private static @Nullable String tagOf(String body, String tag) {
        int start = body.indexOf("<" + tag + ">");
        if (start < 0) {
            return null;
        }
        start += tag.length() + 2;
        int end = body.indexOf("</" + tag + ">", start);
        if (end < 0) {
            return null;
        }
        return unescapeXml(body.substring(start, end));
    }

    /** 与 TaskTalent.escapeXml 对应（&amp; 最后还原，免得把 &amp;lt; 还原成 <） */
    private static String unescapeXml(String text) {
        return text.replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&");
    }
}

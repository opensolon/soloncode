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

import org.noear.solon.ai.chat.message.ChatMessage;
import org.noear.solon.ai.harness.agent.TaskTalent;
import org.noear.solon.ai.harness.extension.goal.GoalTalent;
import org.noear.solon.ai.talents.memory.MemoryTalent;
import org.noear.solon.core.util.Assert;
import org.noear.solon.lang.Nullable;

import java.util.List;
import java.util.Map;

/**
 * 各入口（Web、CLI、ACP、桌面）共用的「哪些工具不出卡片」与 task_wait / task_stop 的结果摘要。
 *
 * <p>只有 task / task_start 不出卡片：它们由子任务卡片（task-group）承载，再出一张是重复。
 * task_wait / task_stop 是主代理自己的动作，照常出卡片——否则长时间等待时界面像卡住，
 * 也看不出调了几次（超时、结果放不下时都会再调）、出错没有任何提示。</p>
 *
 * <p>它们的原始结果是写给模型看的各任务结果原文（合计可达 24KB，内容就是子任务卡片里的结论），
 * 卡片里改用摘要（{@link #textOf}）。摘要只读引擎挂在结果上的任务报告（{@link #reportOf}），
 * 不解析结果文本：每个任务一行「任务描述: 状态词」，只用 ASCII 标点与英文状态词——
 * 不用 ✓ ✗ 这类符号，它们在 GBK 终端（Windows CLI）编不出来、部分字体缺字形。
 * Web 另按任务报告画图标，摘要只作悬停与兜底。</p>
 *
 * @author noear
 * @since 2026.12
 */
public final class TaskToolView {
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

    /**
     * 工具卡片里显示的结果：task_wait / task_stop 换成摘要，其余照原文。
     *
     * @param result 工具结果消息
     * @param text   结果原文
     */
    public static String textOf(@Nullable ChatMessage result, String text) {
        String summary = summaryOf(result);
        return summary != null ? summary : text;
    }

    /**
     * task_wait / task_stop 结果上的任务报告（{@link TaskTalent#META_TASK_REPORT}，每项 taskId / agentName /
     * description / status / failureKind；取回的在前、没取回的在后）。
     *
     * @param result 工具结果消息
     * @return 没有任务报告（不是这两个工具，或找不到任务、没有可等的、等待被停止等）时返回 null
     */
    public static @Nullable List<?> reportOf(@Nullable ChatMessage result) {
        Object report = result == null ? null : result.getMetadataAs(TaskTalent.META_TASK_REPORT);
        if ((report instanceof List) == false || ((List<?>) report).isEmpty()) {
            return null;
        }
        return (List<?>) report;
    }

    /**
     * task_wait / task_stop 结果的摘要：每个任务一行「任务描述: 状态词」，顺序同报告。
     * 状态词：done 成功、failed 失败、stopped 被停止、pending 还没取回（运行中、排队中，或已结束但这次放不下）。
     *
     * @param result 工具结果消息
     * @return 没有任务报告时返回 null（原文本就很短，照原文显示）
     */
    public static @Nullable String summaryOf(@Nullable ChatMessage result) {
        List<?> report = reportOf(result);
        if (report == null) {
            return null;
        }

        StringBuilder buf = new StringBuilder();
        for (Object v : report) {
            if ((v instanceof Map) == false) {
                continue;
            }
            Map<?, ?> item = (Map<?, ?>) v;
            if (buf.length() > 0) {
                buf.append('\n');
            }
            buf.append(nameOf(item)).append(": ")
                    .append(stateOf(stringOf(item.get("status")), stringOf(item.get("failureKind"))));
        }
        return buf.length() == 0 ? null : buf.toString();
    }

    private static String stateOf(@Nullable String status, @Nullable String failureKind) {
        if (TaskTalent.STATUS_SUCCESS.equals(status)) {
            return "done";
        }
        if (TaskTalent.STATUS_FAILURE.equals(status)) {
            return TaskTalent.isStopKind(failureKind) ? "stopped" : "failed";
        }
        return "pending";
    }

    /** 任务的显示名：描述优先，没有时用代理名 */
    private static String nameOf(Map<?, ?> item) {
        String name = stringOf(item.get("description"));
        if (Assert.isEmpty(name)) {
            name = stringOf(item.get("agentName"));
        }
        return Assert.isEmpty(name) ? "task" : name;
    }

    private static @Nullable String stringOf(@Nullable Object v) {
        return v == null ? null : v.toString();
    }
}

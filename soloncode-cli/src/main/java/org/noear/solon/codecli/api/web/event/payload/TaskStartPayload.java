package org.noear.solon.codecli.api.web.event.payload;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/**
 * 子代理任务开始：与 {@link TaskDonePayload} 成对，让前端在子代理首个思考/工具事件之前
 * 就能建出 task-group 占位（子代理构建 + 首次模型调用期间界面不再空白）。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TaskStartPayload implements Serializable {
    private String taskId;
    private String parentTaskId;
    private String title;
    private String agentName;
    /**
     * 本次调用交给子代理的任务指令（续跑时是这次「接着做」的指令），前端用作 task 组标题的悬停说明。
     * 只放在 task.start 里，不进信封层：每个子代理事件都带一遍整段指令太浪费。
     */
    private String prompt;
}

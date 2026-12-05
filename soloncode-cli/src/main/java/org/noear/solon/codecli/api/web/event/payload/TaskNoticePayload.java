package org.noear.solon.codecli.api.web.event.payload;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.util.List;

/**
 * task.notice：后台任务结果在本轮推理前送达（TaskNoticeEvent）。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class TaskNoticePayload implements Serializable {
    /**
     * 任务报告（结构同 TaskTalent.META_TASK_REPORT），与 system.user_input 的 taskReport 同一结构、同一处理
     */
    private List<?> taskReport;
}

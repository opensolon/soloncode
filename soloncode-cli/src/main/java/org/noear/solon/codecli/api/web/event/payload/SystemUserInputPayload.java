package org.noear.solon.codecli.api.web.event.payload;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SystemUserInputPayload implements Serializable {
    private String id;
    private String text;
    private String source;
    private String sourceLabel;
    private List<String> images;
    /**
     * 后台子任务完成通知的任务报告（结构同 TaskTalent.META_TASK_REPORT）：前端据此把上一轮「后台运行中」的任务组结算为终态，
     * 不解析通知正文。其它输入没有。
     */
    private List<?> taskReport;
}

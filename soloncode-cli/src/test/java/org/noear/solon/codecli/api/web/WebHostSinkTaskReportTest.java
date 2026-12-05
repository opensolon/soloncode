package org.noear.solon.codecli.api.web;

import org.junit.jupiter.api.Test;
import org.noear.solon.ai.harness.agent.TaskTalent;
import org.noear.solon.codecli.api.web.event.WebEvent;
import org.noear.solon.codecli.api.web.event.payload.SystemUserInputPayload;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 后台子任务完成通知上屏时，把宿主随输入带来的任务报告（HarnessHost.ATTR_TASK_REPORT）一并下发，
 * 前端据此结算上一轮的任务组，不解析通知正文。
 */
class WebHostSinkTaskReportTest {

    private static WebEvent<SystemUserInputPayload> notice() {
        return WebEvent.ofUserInput("通知正文", TaskTalent.SOURCE_TASK_NOTICE);
    }

    @Test
    void reportIsParsedIntoPayload() {
        String json = "[{\"taskId\":\"task-1\",\"description\":\"查代码\",\"status\":\"failure\",\"failureKind\":\"cancelled\"}]";

        List<?> report = WebHostSink.withTaskReport(notice(), json).getPayload().getTaskReport();

        assertNotNull(report);
        assertEquals(1, report.size());
        Map<?, ?> item = (Map<?, ?>) report.get(0);
        assertEquals("task-1", item.get("taskId"));
        assertEquals("failure", item.get("status"));
        assertEquals("cancelled", item.get("failureKind"));
    }

    @Test
    void missingOrBadReportLeavesPayloadAlone() {
        assertNull(WebHostSink.withTaskReport(notice(), null).getPayload().getTaskReport(), "其它输入没有该属性");
        assertNull(WebHostSink.withTaskReport(notice(), "not json").getPayload().getTaskReport(), "坏数据不影响上屏");
        assertNull(WebHostSink.withTaskReport(notice(), "{\"taskId\":\"x\"}").getPayload().getTaskReport(), "不是数组");
    }
}

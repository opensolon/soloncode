package org.noear.solon.codecli.api.web;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 任务组状态变化时无障碍名称（标题按钮 aria-label）与悬停说明（title）的同步契约。
 *
 * <p>回归：后台任务结束后 settleNoticedTaskGroups 把 .task-group 从 is-background 改成 is-done，
 * 但走的是「只改外观」分支，没刷新 aria-label，展开按钮仍读「…后台运行中，已展开/已收起」；
 * 展开 / 收起又按建组时闭包里的旧 segment（status 仍是 background）重算，改了也会被打回去。
 *
 * @author noear
 */
class TaskGroupStatusA11yWebContractTest {

    @Test
    @DisplayName("task.held：结算任务组并提示结果待送达，不开流、不堆叠提示；22 种语言都有文案")
    void taskHeldSettlesGroupsAndShowsSingleHint() throws IOException {
        String streaming = resourceText("/static/js/chat/chat-streaming.js");
        String handler = streaming.substring(streaming.indexOf("if (event === 'task.held')"),
                streaming.indexOf("if (event === 'task.notice')"));
        assertTrue(handler.contains("showTaskHeldNotice(heldSess, p.taskReport)"));
        assertTrue(handler.contains("bufferPendingStreamChunk(heldSess, webEvt)"), "回放历史期间先缓存");
        assertFalse(handler.contains("acceptingStream") || handler.contains("isStreaming"), "只展示，不动流式态");

        String js = resourceText("/static/js/chat/chat-message.js");
        String show = js.substring(js.indexOf("function showTaskHeldNotice(sess, report)"),
                js.indexOf("function ensureAssistantBubble(sess)"));
        assertTrue(show.indexOf("settleNoticedTaskGroups(sess, report)") < show.indexOf("appendSystemNotice(sess, I18n.t('msg.taskHeld'))"));
        assertTrue(show.contains("sess.container.lastElementChild === row"), "提示仍在末尾时复用");

        for (String lang : new String[]{"ar", "bn", "br", "bs", "da", "de", "en", "es", "fr", "gr", "it", "ja",
                "ko", "no", "pl", "ru", "th", "tr", "uk", "vi", "zh-CN", "zh-TW"}) {
            assertTrue(resourceText("/static/i18n/" + lang + ".json").contains("\"msg.taskHeld\""), lang);
        }
    }

    @Test
    @DisplayName("状态外观集中在一处：class、title、图标、aria-label 一起刷新")
    void statusViewRefreshesTitleIconAndAccessibleName() throws IOException {
        String js = resourceText("/static/js/chat/chat-message.js");

        String view = js.substring(js.indexOf("function applyTaskGroupStatusView(segment)"),
                js.indexOf("function setTaskGroupStatus(segment, status)"));
        assertTrue(view.contains("removeClass('is-running is-done is-error is-interrupted is-background')"));
        assertTrue(view.contains("addClass('is-' + status)"));
        assertTrue(view.contains("I18n.t('msg.taskInterruptedHint')"));
        assertTrue(view.contains("I18n.t('msg.taskBackgroundHint')"));
        assertTrue(view.contains("removeAttribute('title')"), "其它状态必须撤掉后台/中断的悬停说明");
        assertTrue(view.contains("updateTaskGroupStatusIcon(segment)"));
        assertTrue(view.contains("header.setAttribute('aria-label', buildTaskGroupAriaLabel(segment, $(group).hasClass('expanded')))"),
                "无障碍名称必须随状态同步重算，并保留当前展开 / 收起状态");

        String set = js.substring(js.indexOf("function setTaskGroupStatus(segment, status)"),
                js.indexOf("function recordTaskGroupToolStart("));
        assertTrue(set.contains("applyTaskGroupStatusView(segment)"), "正常状态更新走统一外观刷新");
        assertFalse(set.contains("addClass('is-' + status)"), "不得再在这里单独改 class，避免与只改外观的路径口径分叉");
    }

    @Test
    @DisplayName("后台任务通知结算（含只改外观分支）同步无障碍名称，之后展开 / 收起也不回到「后台运行中」")
    void settleNoticedTaskGroupsSyncsAccessibleName() throws IOException {
        String js = resourceText("/static/js/chat/chat-message.js");

        String settle = js.substring(js.indexOf("function settleNoticedTaskGroups(sess, report)"),
                js.indexOf("function detachTaskSegment(sess, segment)"));
        int lookup = settle.indexOf("var view = els[i]._taskSegment ||");
        int record = settle.indexOf("view.status = status;");
        int apply = settle.indexOf("applyTaskGroupStatusView(view)");
        assertTrue(lookup >= 0 && record > lookup && apply > record,
                "只改外观分支须把终态记回组上绑定的 segment，再统一刷新外观与 aria-label");
        assertFalse(settle.contains("removeClass('is-background')"), "不得只换 class 而漏掉无障碍名称");
        assertFalse(settle.contains("updateTaskGroupStatusIcon({"), "不得绕过统一外观刷新单独改图标");
        assertFalse(settle.contains("scheduleTaskGroupMetaUpdate"), "只改外观：不重绘 L2 最近动作");

        String create = js.substring(js.indexOf("function createTaskGroupElement(sess, segment)"),
                js.indexOf("function findTaskGroupEl(sess, taskId, parentCallId)"));
        assertTrue(create.contains("group._taskSegment = segment;"), "建组时把 segment 绑到组上");
        assertTrue(create.contains("buildTaskGroupAriaLabel(group._taskSegment || segment, expanded)"),
                "展开 / 收起按组当前绑定的 segment 重算，不能用建组时闭包里的旧状态");

        String ensure = js.substring(js.indexOf("function ensureStreamSegment("));
        assertTrue(ensure.contains("existingGroup._taskSegment = taskSegment;"),
                "迟到事件从 DOM 重建索引时，组上绑定换成新 segment，后续状态变化与展开读同一份");
    }

    private String resourceText(String path) throws IOException {
        try (InputStream in = TaskGroupStatusA11yWebContractTest.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new IOException("resource not found: " + path);
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int len;
            while ((len = in.read(buffer)) > 0) {
                out.write(buffer, 0, len);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}

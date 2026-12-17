package org.noear.solon.codecli.api.web;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Web 输入框命令、子代理和技能补全契约测试。
 *
 * @author noear
 */
public class InputCompletionWebContractTest {
    @Test
    void inlineAgentAndSkillCompletion_tracksAndReplacesCurrentToken() throws IOException {
        String javascript = resourceText("/static/js/chat/chat-commands.js");

        assertTrue(javascript.contains("function findCompletionToken(value, cursorPos)"),
                "补全必须按光标定位当前 token");
        assertTrue(javascript.contains("function replaceCompletionToken(value, context, name)"),
                "候选选择必须按记录的 token 范围替换");
        assertTrue(javascript.contains("([@$])([A-Za-z0-9._-]*)$"),
                "@agent 与 $skill 必须支持正文 token 边界补全");
        assertTrue(javascript.contains("val.charAt(0) === '/'"),
                "斜杠命令必须继续限制在输入开头");
        assertTrue(javascript.contains("cmdTokenContext = tokenContext;"),
                "显示候选时必须保存当前 token 上下文");
        assertTrue(javascript.contains("var currentContext = findCompletionToken(inputEl.value, inputEl.selectionStart)"),
                "选择候选时必须按最新光标位置重新定位 token");
        assertTrue(javascript.contains("cmdTokenContext = null;"),
                "关闭补全后必须清理 token 上下文");

        assertFalse(javascript.contains("for (var i = val.length - 1; i >= 0; i--)"),
                "不能再从全文末尾反查触发符，否则多个提及会替换错位");
        assertFalse(javascript.contains("val.indexOf('/') === 0 || val.indexOf('@') === 0"),
                "不能继续要求整条输入必须以 @ 或 $ 开头");
    }

    @Test
    void toolbarKeepsSlashAsCommandAndInsertsInlineMentionsWithoutTrailingSpace() throws IOException {
        String javascript = resourceText("/static/js/chat/chat-commands.js");

        assertTrue(javascript.contains("if (prefix === '/')"),
                "工具栏必须区分斜杠命令与行内提及");
        assertTrue(javascript.contains("if (val.trim())"),
                "已有正文时工具栏不得插入不可执行的行内斜杠命令");
        assertTrue(javascript.contains("before + boundary + prefix + after"),
                "@ 与 $ 按钮应在当前光标边界插入触发符");
        assertFalse(javascript.contains("textBefore + prefix + ' ' + textAfter"),
                "触发符后不能预插空格，否则补全面板无法继续过滤名称");
    }

    @Test
    void skillCompletionInsertsCatalogReferenceAndSkipsDisabled() throws IOException {
        String javascript = resourceText("/static/js/chat/chat-commands.js");
        String controller = new String(Files.readAllBytes(Paths.get(
                "src/main/java/org/noear/solon/codecli/api/web/controller/ChatWebController.java")),
                StandardCharsets.UTF_8);

        // 后端：每个技能一条，ref 与技能清单同口径（重名时是完整标识），name 保持短名给技能市场标「已安装」
        assertTrue(controller.contains("SkillTalent.referenceName(currentEngine.getSkillCatalog(), skill)"),
                "$ 补全的名字要与技能清单同口径");
        assertTrue(controller.contains("item.put(\"ref\", ref)") && controller.contains("item.put(\"enabled\", enabled)"));
        assertTrue(controller.contains("item.put(\"name\", skill.getName())"), "技能市场按短名标已安装");
        assertFalse(controller.contains("added.contains(skill.getName())"), "不再按短名去重（同名的第二个选不到）");

        // 前端：禁用的不出现，显示与插入用 ref
        assertTrue(javascript.contains("if (filterType === 'skill' && cmd.enabled === false) continue;"));
        assertTrue(javascript.contains("replaceCompletionToken(inputEl.value, currentContext, completionName(cmd))"));
        assertTrue(javascript.contains("(cmd && cmd.type === 'skill' && cmd.ref) ? cmd.ref : cmd.name"));
    }

    @Test
    void skillSearchKeepsStableCandidateMapping() throws IOException {
        String javascript = resourceText("/static/js/chat/chat-commands.js");

        assertTrue(javascript.contains("data-base-index"),
                "技能搜索必须保存候选的稳定原始索引");
        assertTrue(javascript.contains("allSkillItems[parseInt($item.attr('data-base-index'))]"),
                "多次搜索过滤后仍应映射到正确技能");
        assertTrue(javascript.contains(".cmd-complete-item:visible"),
                "键盘导航只能遍历当前可见候选");
    }

    @Test
    void automationPromptReusesInputPanelCompletion() throws IOException {
        String history = resourceText("/static/js/chat/chat-commands.js");
        String automation = resourceText("/static/js/management/management-automation.js");
        String css = resourceText("/static/css/app.css");

        assertTrue(history.contains("function attachCmdComplete(inputEl, completeEl, opts)"),
                "输入面板的补全必须提供可挂接到任意 textarea 的入口");
        assertTrue(history.contains("window.CmdComplete = {"),
                "挂接入口必须暴露给其它页面脚本");
        assertTrue(history.contains("$('.cmd-complete.show').removeClass('show')"),
                "关闭补全必须覆盖外部挂接的补全框");

        assertTrue(automation.contains("'<div class=\"cmd-complete auto-cmd-complete\"></div>'"),
                "自动任务编辑器必须放置补全框");
        assertTrue(automation.contains("window.CmdComplete.attach(input, el,"),
                "自动任务提示词必须复用输入面板的 / @ $ 补全，而不是另写一套");
        assertTrue(css.contains(".auto-cmd-complete.is-fixed"),
                "列表是滚动容器，补全框必须改 fixed 定位避免被裁掉");
    }

    private String resourceText(String path) throws IOException {
        InputStream input = InputCompletionWebContractTest.class.getResourceAsStream(path);
        if (input == null) {
            throw new IOException("Missing test resource: " + path);
        }
        try (InputStream in = input; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            int len;
            while ((len = in.read(buffer)) >= 0) {
                out.write(buffer, 0, len);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}

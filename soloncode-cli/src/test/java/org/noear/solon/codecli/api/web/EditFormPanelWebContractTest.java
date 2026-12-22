package org.noear.solon.codecli.api.web;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertTrue;

public class EditFormPanelWebContractTest {
    @Test
    void automationAndOtherForms_useCenteredFixedSizeModalWithoutNavigationAnimation() throws IOException {
        String html = resourceText("/static/web.html");
        String css = resourceText("/static/css/settings.css");
        String appCss = resourceText("/static/css/app.css");
        String management = resourceText("/static/js/management/management-viewer.js");
        String automation = resourceText("/static/js/management/management-automation.js");
        String agents = resourceText("/static/js/management/management-agents.js");
        String mcp = resourceText("/static/js/management/management-mcp.js");
        String mounts = resourceText("/static/js/management/management-mounts.js");
        String skills = resourceText("/static/js/management/management-skills.js");
        String mcpMarket = resourceText("/static/js/management/management-mcp-market.js");
        String memory = resourceText("/static/js/management/management-memory.js");
        String llm = resourceText("/static/js/settings/settings-llm.js");
        String providers = resourceText("/static/js/settings/settings-llm-providers.js");

        assertTrue(html.contains("id=\"editFormOverlay\"") && html.contains("id=\"editFormPanel\""));
        // 尺寸只随视口取值（同一窗口下固定，不随内容跳动）：小屏保持原尺寸，高分屏按比例放大并封顶
        assertTrue(css.contains(".edit-form-panel { position: relative; width: clamp(720px, 62vw, 1120px); height: clamp(500px, 84vh, 1000px); max-width: 95vw; max-height: 90vh;"),
                "编辑弹层在高分屏下随视口放大");
        assertTrue(css.contains(".settings-panel {\n    width: clamp(900px, 72vw, 1360px);\n    height: clamp(600px, 82vh, 980px);"),
                "设置面板在高分屏下随视口放大，且不随编辑弹层调整");
        assertTrue(css.contains("animation: none !important;"));
        assertTrue(management.contains("window.EditFormPanel = {") && management.contains("editPanel.appendChild(element);"));
        assertTrue(automation.contains("window.EditFormPanel.show(formPanel, backToList, {hideBack: true, hideCancel: true});"));
        assertTrue(automation.contains("class=\"auto-prompt\" rows=\"5\""), "自动化任务描述文本域为五行");
        assertTrue(appCss.contains(".automation-prompt-field .auto-input-box > textarea.auto-prompt,")
                && appCss.contains(".automation-prompt-field .auto-input-box > textarea.auto-prompt:focus { border: none; outline: none; resize: none; background: transparent; box-shadow: none;"),
                "自动化任务描述文本域局部无边框/背景/内阴影且不可缩放，focus 时保留外层卡片效果");
        assertTrue(appCss.contains(".auto-input-box:focus-within { border-color: var(--accent); box-shadow: var(--shadow), 0 0 0 3px rgba(79,110,247,0.06); }"), "聚焦反馈仍由外层输入卡片提供");
        assertTrue(automation.contains("class=\"automation-row open\""), "自动化任务弹窗保持展开行状态，避免 mem-row 的 overflow:hidden 裁切选择器下拉层");
        assertTrue(automation.contains("formPanel.querySelector('[data-automation-back]').onclick = backToList;"), "表单移入弹窗后应在新容器中绑定返回按钮，避免空指针中断选择器事件绑定");
        assertTrue(agents.contains("window.EditFormPanel.show($formView[0]"));
        assertTrue(agents.contains("{hideBack: true, hideCancel: true}"));
        assertTrue(mcp.contains("{hideBack: !mcpFormReturnToMarket, hideCancel: true}"));
        assertTrue(mcp.contains("window._settingsMcpMarket.show()"), "MCP 表单返回应回到连接器市场");
        assertTrue(mounts.contains("window.EditFormPanel.show($mountsFormView[0]"));
        assertTrue(mounts.contains("{hideBack: true, hideCancel: true}"));
        assertTrue(skills.contains("window.EditFormPanel.show($skillsViewMarket[0]"));
        assertTrue(skills.contains("{hideBack: true, hideCancel: true}"), "技能市场作为一级窗口隐藏返回键");
        assertTrue(skills.contains("switchView('installed')"), "技能市场返回应回到已安装列表");
        assertTrue(mcpMarket.contains("window.EditFormPanel.show($mcpMarketView[0]"));
        assertTrue(mcpMarket.contains("{hideBack: true, hideCancel: true}"), "连接器市场作为一级窗口隐藏返回键");
        assertTrue(mcpMarket.contains("function () { showListView(); }"), "连接器市场返回应回到连接器列表");
        assertTrue(memory.contains("window.EditFormPanel.show(formPanel, showListView, {hideBack: true, hideCancel: true});"), "记忆编辑一级窗口不显示返回/取消");
        assertTrue(management.contains("selectors.push('.settings-back-btn')") && management.contains("selectors.push('.auto-cancel', '.memory-cancel')"));
        assertTrue(automation.contains("I18n.t('common.save')"), "自动化任务按钮文案为保存");
        assertTrue(agents.contains("$saveBtn.show().text(I18n.t('common.save'));"), "编辑智能体按钮文案为保存");
        assertTrue(mcp.contains("$mcpSaveBtn.text(I18n.t('common.save'));"), "编辑连接器按钮文案为保存");
        assertTrue(mounts.contains("$mountsSaveBtn.text(I18n.t('common.save'));"), "编辑挂载按钮文案为保存");
        assertTrue(management.contains("window.EditFormPanel.hide(false);"), "关闭按钮、遮罩或 Escape 应触发关闭流程");
        assertTrue(!html.contains("id=\"agentsFormCopyBtn\"") && !html.contains("id=\"mcpFormCopyBtn\""), "智能体与连接器编辑表单不显示复制按钮");
        int mcpCheck = html.indexOf("id=\"mcpCheckBtn\"");
        int mcpDelete = html.indexOf("id=\"mcpFormDeleteBtn\"");
        int mcpSave = html.indexOf("id=\"mcpSaveBtn\"");
        assertTrue(mcpCheck >= 0 && mcpCheck < mcpDelete && mcpDelete < mcpSave, "连接器删除位于检测右侧、保存左侧");
        assertTrue(html.contains("data-i18n=\"mcp.checkBtn\">测试</span>"), "连接器测试按钮与其它测试按钮同名");
        int mountsDelete = html.indexOf("id=\"mountsFormDeleteBtn\"");
        int mountsSave = html.indexOf("id=\"mountsSaveBtn\"");
        assertTrue(mountsDelete >= 0 && mountsDelete < mountsSave, "挂载删除按钮位于保存左侧");
        assertTrue(mounts.contains("$('#mountsFormDeleteBtn').hide();"), "新建挂载时隐藏删除按钮");
        assertTrue(automation.indexOf("class=\"settings-form-action-btn danger auto-delete\"") < automation.indexOf("class=\"btn-primary auto-save\""), "自动化任务删除位于保存左侧");
        assertTrue(automation.contains("class=\"settings-form-action-btn danger auto-delete\" type=\"button\"><svg"), "自动化任务删除按钮带图标");
        assertTrue(memory.indexOf("class=\"settings-form-action-btn danger memory-del\"") < memory.indexOf("class=\"btn-primary memory-save\""), "长记忆删除位于保存左侧");
        assertTrue(llm.contains("$('#llmFormDeleteBtn').toggle(!!isEdit)"), "模型删除仅在编辑模式显示");
        assertTrue(!html.contains("id=\"llmFormCopyBtn\""), "模型编辑表单不显示复制按钮");
        int llmDelete = html.indexOf("id=\"llmFormDeleteBtn\"");
        int llmSave = html.indexOf("id=\"llmSaveBtn\"");
        assertTrue(llmDelete >= 0 && llmDelete < llmSave, "模型删除位于保存左侧");
        int providerDelete = html.indexOf("id=\"providerFormDeleteBtn\"");
        int providerSave = html.indexOf("id=\"providerSaveBtn\"");
        assertTrue(providerDelete >= 0 && providerDelete < providerSave, "供应商删除位于保存左侧");
        assertTrue(providers.contains("$('#providerFormDeleteBtn').toggle(!!provider)"), "供应商删除仅在编辑模式显示");
        assertTrue(html.contains("data-i18n=\"llm.testBtn\">测试</span>"), "模型测试按钮文案简化");
        assertTrue(automation.contains("I18n.t('common.save')"));
    }

    private String resourceText(String path) throws IOException {
        try (InputStream input = getClass().getResourceAsStream(path)) {
            if (input == null) throw new IOException("Missing test resource: " + path);
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int length;
            while ((length = input.read(buffer)) >= 0) output.write(buffer, 0, length);
            return new String(output.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}

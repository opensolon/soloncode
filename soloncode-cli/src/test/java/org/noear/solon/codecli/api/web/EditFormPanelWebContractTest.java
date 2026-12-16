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
        String management = resourceText("/static/js/app-management.js");
        String automation = resourceText("/static/js/app-automation.js");
        String agents = resourceText("/static/js/app-settings-agents.js");
        String mcp = resourceText("/static/js/app-settings-mcp.js");
        String mounts = resourceText("/static/js/app-settings-mounts.js");
        String skills = resourceText("/static/js/app-settings-skill.js");
        String mcpMarket = resourceText("/static/js/app-settings-mcp-market.js");
        String memory = resourceText("/static/js/app-memory.js");

        assertTrue(html.contains("id=\"editFormOverlay\"") && html.contains("id=\"editFormPanel\""));
        assertTrue(css.contains(".edit-form-panel { position: relative; width: 720px; height: 500px; max-width: 95vw; max-height: 90vh;"));
        assertTrue(css.contains(".settings-panel {\n    width: 900px;\n    height: 600px;"), "设置面板尺寸不随编辑面板调整");
        assertTrue(css.contains("animation: none !important;"));
        assertTrue(management.contains("window.EditFormPanel = {") && management.contains("editPanel.appendChild(element);"));
        assertTrue(automation.contains("window.EditFormPanel.show(formPanel, backToList, {hideBack: true, hideCancel: true});"));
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

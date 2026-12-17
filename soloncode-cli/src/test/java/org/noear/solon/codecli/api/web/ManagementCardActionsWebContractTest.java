package org.noear.solon.codecli.api.web;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

/** Contracts for the opt-in body/footer layout used by management cards. */
public class ManagementCardActionsWebContractTest {
    @Test
    void everyManagementCardSeparatesItsBodyAndFooter() throws IOException {
        for (String file : new String[]{"management/management-automation.js", "management/management-agents.js",
                "management/management-mcp.js", "management/management-mounts.js", "management/management-skills.js"}) {
            String js = resource("js/" + file);
            assertTrue(js.contains("management-card-body"), file);
            assertTrue(js.contains("management-card-footer"), file);
            assertTrue(js.contains("management-card-meta"), file);
            assertTrue(js.contains("management-card-actions"), file);
            assertTrue(js.contains("type=\"button\""), file);
            assertTrue(js.contains("aria-label=\""), file);
        }
        String memoryCards = resource("js/management/management-memory.js");
        assertTrue(memoryCards.contains("management-card-body"));
        assertTrue(memoryCards.contains("management-card-footer"));
        assertTrue(memoryCards.contains("mem-row-time"));
        String automation = section(resource("js/management/management-automation.js"), "function rowHtml(t)", "function renderList()");
        ordered(automation, "mem-row-key automation-row-title", "management-card-footer", "automation-row-schedule", "' + badgeHtml + '");
        assertFalse(automation.contains("automation-status-dot"), "开关已表达状态，移除状态小圆点");
        assertFalse(automation.contains("automation-state "), "状态不再用文字徽标");
        // 查看对话 / 立即执行 / 编辑为图标按钮；暂停 / 恢复改用与智能体卡片一致的开关控件
        ordered(automation, "actionBtn('auto-session'", "actionBtn('auto-trigger'", "actionBtn('auto-edit'", "toggle-switch", "class=\"auto-toggle\"");
        String actionBtnFn = section(resource("js/management/management-automation.js"), "function actionBtn(", "}");
        assertFalse(actionBtnFn.contains("<span>"), "actionBtn 仅图标，不再拼接文字 span");
        assertFalse(automation.contains("actionBtn('auto-toggle'"), "暂停 / 恢复不再是图标按钮而是开关");
        assertFalse(automation.contains("role=\"button\""), "整卡不再可点击进入编辑");
        assertFalse(automation.contains("aria-expanded"));
        assertFalse(automation.contains("auto-delete"));
        String memory = section(resource("js/management/management-memory.js"), "function rowHtml(it)", "function editorHtml(it, isNew)");
        ordered(memory, "management-card-body", "management-card-title-row", "mem-row-key", "management-card-title-badges", "management-card-footer", "mem-row-time", "memory-edit");
        assertFalse(memory.contains("mem-caret"), "记忆卡片头部不显示多余箭头图标");
        assertFalse(memory.contains("role=\"button\""), "记忆整卡不再可点击，改由编辑图标按钮触发");
        assertFalse(memory.contains("memory-del"));
    }

    @Test
    void businessSelectorsAndFinalToggleOrderArePreservedWithoutNewDeletes() throws IOException {
        String agents = section(resource("js/management/management-agents.js"), "function renderList(items)", "function allToolIds()");
        ordered(agents, "management-card-body", "management-card-title-row", "management-card-title-badges", "management-card-footer", "agents-hide-btn", "settings-action-btn edit", "agents-toggle");
        assertTrue(agents.contains("escapeAttr(sourceScope)"));
        assertFalse(agents.contains("role=\"button\""), "agents must not gain whole-card navigation");
        assertFalse(agents.contains("settings-action-btn delete"));
        String mcp = section(resource("js/management/management-mcp.js"), "function renderMcpList(list)", "// MCP 列表事件委托");
        ordered(mcp, "management-card-title-row", "management-card-title-badges", "settings-inline-tag", "mounts-scope-badge", "management-card-footer", "mcp-view-btn", "mcp-edit-btn", "mcp-toggle");
        assertFalse(mcp.contains("role=\"button\""), "MCP 整卡不再可点击进入工具列表");
        assertTrue(mcp.contains("class=\"settings-action-btn mcp-view-btn\"") && mcp.contains("SVG_LIST"), "工具列表为图标按钮");
        assertFalse(mcp.contains("settings-action-btn delete"));
        String mounts = section(resource("js/management/management-mounts.js"), "function renderMountsList(list)", "function getMountType(alias)");
        ordered(mounts, "management-card-title-row", "management-card-title-badges", "mounts-scope-badge", "mounts-writeable-badge", "management-card-footer", "mounts-view-btn", "mounts-edit-btn", "mounts-toggle");
        assertTrue(mounts.contains("(isSystem ? '' : '<button type=\"button\" class=\"settings-action-btn edit mounts-edit-btn\""));
        assertFalse(mounts.contains("role=\"button\""), "挂载整卡不再可点击进入内容列表");
        assertTrue(mounts.contains("class=\"settings-action-btn mounts-view-btn\"") && mounts.contains("SVG_LIST"), "内容列表为图标按钮");
        assertFalse(mounts.contains("settings-action-btn delete"));
        String skills = resource("js/management/management-skills.js");
        String installed = section(skills, "function renderInstalledPageHtml(pageNum)", "function appendLoadMoreIfNeeded()");
        ordered(installed, "management-card-footer", "skills-installed-upgrade-btn", "skills-installed-delete-btn", "skills-installed-toggle");
        assertTrue(installed.contains("data-alias-path"));
        String market = section(skills, "function renderSkillsList(skills, installedMap, append)", "// ==================== 事件绑定");
        ordered(market, "management-card-body", "management-card-footer", "skill-item-meta", "management-card-actions", "skill-install-wrap");
        assertTrue(market.contains("skill-install-dropdown"));
        assertTrue(market.contains("$skillsList.append(html)"));
        assertFalse(market.contains("toggle-switch"));
        assertFalse(market.contains("settings-action-btn delete"));
        assertTrue(skills.contains("var $item = $btn.closest('.settings-list-item');"));
    }

    @Test
    void navigationBoundariesAndExistingEditorBindingsRemainIntact() throws IOException {
        for (String file : new String[]{"management/management-mcp.js", "management/management-mounts.js"}) {
            String js = resource("js/" + file);
            // 整卡点击与键盘委托均已移除：只留图标按钮与开关
            assertFalse(js.contains(".on('keydown', '.management-card-body', function (e)"), file);
            assertFalse(js.contains("if ($(e.target).closest('.management-card-footer').length) return;"), file);
        }
        String automation = resource("js/management/management-automation.js");
        assertFalse(automation.contains("head.onclick"), "整卡不再绑定点击编辑，改由 .auto-edit 按钮触发");
        assertTrue(automation.contains("row.querySelector('.auto-edit').onclick = function (e) { e.stopPropagation(); openDetail(id); }"));
        assertTrue(automation.contains("var ref = taskRef(task);"));
        assertTrue(automation.contains("var toggle = row.querySelector('.auto-toggle');"));
        assertTrue(automation.contains("toggle.onchange = function"));
        assertTrue(automation.contains("formPanel.querySelector('.automation-row')"));
        assertTrue(automation.contains("rows=\"5\""));
        String memory = resource("js/management/management-memory.js");
        assertTrue(memory.contains("root.querySelectorAll('.memory-edit')"), "记忆编辑改由图标按钮触发");
        for (String selector : new String[]{".memory-save", ".memory-cancel", ".memory-del"}) {
            assertTrue(memory.contains(selector));
        }
    }

    @Test
    void footersWrapAndFocusWithoutChangingExistingGridWidths() throws IOException {
        String css = resource("css/app.css");
        String footer = section(css, ".management-card > .management-card-footer {", "}");
        assertTrue(footer.contains("flex-wrap: wrap"));
        assertTrue(footer.contains("margin-top: auto"));
        assertTrue(footer.contains("padding-top: 12px"));
        assertTrue(footer.contains("border-top: 1px solid var(--border-color)"));
        String actions = section(css, ".management-card .management-card-actions {", "}");
        assertTrue(actions.contains("justify-content: flex-end"));
        assertTrue(actions.contains("margin-left: auto"));
        assertTrue(css.contains(".management-card .toggle-switch input:focus-visible + .toggle-slider"));
        assertFalse(css.contains("automation-card-open-hint"));
        assertFalse(section(css, ".automation-row-head {", "}").contains("min-height"));
        assertTrue(css.contains("minmax(min(100%, 450px), 1fr)"));
        assertTrue(css.contains("minmax(min(100%, 370px), 1fr)"));
        String settings = resource("css/settings.css");
        assertTrue(settings.contains("grid-template-columns: repeat(auto-fill, minmax(min(100%, 370px), 1fr));"));
        assertTrue(settings.contains(") > .management-card { flex-direction: column; align-items: stretch; gap: 12px; }"));
    }

    private void ordered(String text, String... tokens) {
        int last = -1;
        for (String token : tokens) {
            int next = text.indexOf(token, last + 1);
            assertTrue(next > last, "missing/out of order: " + token);
            last = next;
        }
    }

    private String section(String text, String start, String end) {
        int from = text.indexOf(start);
        assertTrue(from >= 0, start);
        int to = text.indexOf(end, from + start.length());
        assertTrue(to > from, end);
        return text.substring(from, to);
    }

    private String resource(String name) throws IOException {
        InputStream input = getClass().getResourceAsStream("/static/" + name);
        if (input == null) throw new IOException("Missing resource: " + name);
        try (InputStream in = input; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            int length;
            while ((length = in.read(buffer)) >= 0) out.write(buffer, 0, length);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}

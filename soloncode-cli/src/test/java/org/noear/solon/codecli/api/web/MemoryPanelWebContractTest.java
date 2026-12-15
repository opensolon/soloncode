package org.noear.solon.codecli.api.web;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * 心智记忆面板关闭链路的静态资源契约测试。
 *
 * @author noear
 */
public class MemoryPanelWebContractTest {
    @Test
    void organizeAction_completelyClosesViewerBeforeFillingCommand() throws IOException {
        String javascript = resourceText("/static/js/app-memory.js");

        assertTrue(javascript.contains("centerViewer.style.display = 'none';"),
                "关闭记忆面板必须隐藏共享 Viewer，不能只移除样式类");
        assertTrue(javascript.contains("if (chatView) chatView.style.display = '';"),
                "关闭记忆面板后必须清除聊天视图的内联隐藏状态");
        assertTrue(javascript.contains("if (newChatView) newChatView.style.display = '';"),
                "关闭记忆面板后必须清除欢迎视图的内联隐藏状态");

        int organizeHandler = javascript.indexOf("centerViewerMemOrganize.addEventListener('click'");
        int closeCall = javascript.indexOf("closeOverlay();", organizeHandler);
        int fillCall = javascript.indexOf("window.fillMemoryText();", organizeHandler);
        assertTrue(organizeHandler >= 0 && closeCall > organizeHandler && fillCall > closeCall,
                "整理记忆必须先完整关闭面板，再向当前输入框填入命令");
    }

    @Test
    void memoryAndAutomation_shareTwoLevelEmptyStateAndDetailStructure() throws IOException {
        String memory = resourceText("/static/js/app-memory.js");
        String automation = resourceText("/static/js/app-automation.js");
        for (String javascript : new String[]{memory, automation}) {
            assertTrue(javascript.contains("class=\"panel-list-empty\""));
            assertTrue(javascript.contains("class=\"panel-list-empty-title\""));
            assertTrue(javascript.contains("class=\"panel-list-empty-desc\""));
        }
        assertTrue(memory.contains("I18n.t('memory.empty.title')"));
        assertTrue(memory.contains("I18n.t('memory.empty.desc')"));
        assertTrue(automation.contains("I18n.t('automation.empty.title')"));
        assertTrue(automation.contains("I18n.t('automation.empty.desc')"));
        assertTrue(memory.contains("class=\"module-detail-page settings-view settings-view-form\""));
        assertTrue(memory.contains("class=\"module-detail-body\""));
        assertTrue(memory.contains("class=\"settings-back-btn memory-detail-back\""));
        assertTrue(memory.contains("listView.style.display = 'none';"));
        assertTrue(automation.contains("class=\"settings-view settings-view-form module-detail-page\""));
        assertTrue(automation.contains("class=\"module-detail-body\""));
        assertTrue(automation.contains("data-automation-back"));
        assertTrue(automation.contains("list.style.display = 'none';"));

        String css = resourceText("/static/css/app.css");
        assertTrue(css.contains(".panel-list-empty { padding: 36px 16px; text-align: center;"));
        assertTrue(css.contains(".panel-list-empty-title { color: var(--text-secondary); font-size: var(--fs-md); }"));
        assertTrue(css.contains(".panel-list-empty-desc { margin-top: 4px; color: var(--text-tertiary); font-size: var(--fs-sm); }"));
        assertFalse(css.contains(".memory-list-empty"));
        assertFalse(css.contains(".automation-empty"));
    }

    @Test
    void keepsOriginalListStyleWithSearchAndIndexNotice() throws IOException {
        String memory = resourceText("/static/js/app-memory.js");
        // 一级列表保持单栏：行 = 箭头 + 名称 + 作用域徽标 + 时间（不显示描述、不分组）
        assertTrue(memory.contains("<span class=\"mem-scope-badge ' + scopeCls + '\">"));
        assertTrue(memory.contains("it.scope === 'user' ? '' : I18n.t('memory.scopeWorkspace')"));
        assertFalse(memory.contains("mem-row-desc") || memory.contains("mem-group"));
        // 新建、清空在面板头部
        assertTrue(memory.contains("if (_memNewBtn) _memNewBtn.style.display = '';"));
        assertTrue(memory.contains("if (_memClearBtn) _memClearBtn.style.display = '';"));
        // 搜索（文件名、名字、描述）与刷新
        assertTrue(memory.contains("id=\"memorySearch\"") && memory.contains("id=\"memoryRefresh\""));
        assertTrue(memory.contains("[it.path, it.name, it.description]"));
        // 索引由模型维护：不作为条目显示；对不上时在列表上方提示并可「同步索引」
        assertTrue(memory.contains("'/web/chat/memory/reindex'"));
        assertTrue(memory.contains("class=\"mem-index-notice\""));
        // 清空逐个作用域调用（接口要求 scope）
        assertTrue(memory.contains("post('/web/chat/memory/clear', { scope: scope })"));
        // 整理记忆填 /memory（Java 命令，后面的文字会当作补充要求）
        String loop = resourceText("/static/js/app-loop.js");
        assertFalse(memory.contains("/memory clean") || loop.contains("/memory clean"));
        assertTrue(loop.contains("input.value = '/memory';"));
    }

    @Test
    void emptyStateCopy_isAvailableInEverySupportedLocale() throws IOException {
        String[] locales = {"ar", "bn", "br", "bs", "da", "de", "en", "es", "fr", "gr", "it",
                "ja", "ko", "no", "pl", "ru", "th", "tr", "uk", "vi", "zh-CN", "zh-TW"};
        for (String locale : locales) {
            String json = resourceText("/static/i18n/" + locale + ".json");
            for (String key : new String[]{"memory.empty.title", "memory.empty.desc",
                    "automation.empty.title", "automation.empty.desc",
                    "memory.subtitle", "memory.searchPlaceholder", "memory.refresh",
                    "memory.disabled.title", "memory.disabled.desc", "memory.noMatch",
                    "memory.index.orphans", "memory.index.missing", "memory.index.notice",
                    "memory.index.truncated", "memory.index.tip", "memory.index.sync", "memory.index.synced",
                    "memory.fileName", "memory.fileNameRequired", "memory.confirmClear", "memory.cleared",
                    "memory.scope", "memory.scopeGlobal", "memory.scopeWorkspace"}) {
                assertTrue(json.matches("(?s).*\"" + java.util.regex.Pattern.quote(key)
                        + "\"\\s*:\\s*\"[^\"]+\".*"), locale + " missing " + key);
            }
        }
    }

    @Test
    void managementSurfaces_keepOneInsetAndThemeAwareFlatBackground() throws IOException {
        String css = resourceText("/static/css/app.css");
        assertTrue(css.contains(".center-viewer:is(.module-view, .other-view) { background: var(--bg-primary); }"));
        assertTrue(css.contains(".module-view .module-surface, .other-view .other-panel { flex: 1; min-height: 0; min-width: 0; overflow: auto; padding: 0; background: var(--bg-primary); }"));
        assertTrue(css.contains(".module-view .module-page, .other-view .module-page { box-sizing: border-box; background: var(--bg-primary); border-radius: 0; margin: 0; padding: 24px; min-width: 0; }"));
        assertTrue(css.contains(".module-view .module-page, .other-view .module-page { padding: 14px; }"));
        assertFalse(css.contains(".module-page { background: var(--bg-primary); border-radius: 12px;"));
        assertTrue(css.contains(".module-detail-host {"));
        assertTrue(css.contains(".module-detail-body {"));
    }

    private String resourceText(String path) throws IOException {
        InputStream input = MemoryPanelWebContractTest.class.getResourceAsStream(path);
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

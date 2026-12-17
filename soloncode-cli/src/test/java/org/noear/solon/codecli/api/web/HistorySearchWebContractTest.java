package org.noear.solon.codecli.api.web;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 聊天记录检索的两处入口：
 * <ul>
 *   <li>侧栏：搜索框收进「最近对话」标题行，默认只显示一个放大镜按钮，点击原地展开，
 *       不再单独占用一整行垂直空间；</li>
 *   <li>命令面板：Cmd/Ctrl+K 唤起居中浮层，带键盘导航。</li>
 * </ul>
 * 两者共用 /web/chat/search 与同一套结果渲染。
 */
public class HistorySearchWebContractTest {

    /** 与 src/main/resources/static/i18n 下的语言包一一对应（新增语言包时同步这里）。 */
    private static final String[] LOCALES = {"ar", "bn", "br", "bs", "da", "de", "en", "es", "fr", "gr", "it", "ja",
            "ko", "no", "pl", "ru", "th", "tr", "uk", "vi", "zh-CN", "zh-TW"};

    @Test
    public void sidebarSearchLivesInsideTitleRow() throws IOException {
        String html = resourceText("/static/web.html");

        int titleRow = html.indexOf("id=\"sidebarTitleRow\"");
        int searchBox = html.indexOf("id=\"sidebarSearchBox\"");
        int titleRowEnd = html.indexOf("<div class=\"sidebar-search-results\"", titleRow);

        assertTrue(titleRow >= 0 && searchBox > titleRow && searchBox < titleRowEnd,
                "搜索框必须位于「最近对话」标题行内部，不能独占一行");
        assertTrue(html.contains("id=\"historySearchToggle\""), "标题行需要常驻的搜索入口按钮");
        assertTrue(html.contains("aria-controls=\"historySearchInput\""), "入口按钮要关联被展开的输入框");

        String css = resourceText("/static/css/app.css");
        assertTrue(css.contains(".sidebar-search { position: relative; display: none;"),
                "搜索框默认收起（由标题行的 search-open 类展开）");
        assertTrue(css.contains(".sidebar-title-row.search-open .sidebar-search { display: block; }"));
    }

    /**
     * 搜索在最右、清空在其左；桌面端两者平时隐藏、悬停标题行出现，触屏上搜索入口常驻。
     */
    @Test
    public void titleRowButtonsOrderAndVisibility() throws IOException {
        String html = resourceText("/static/web.html");
        int row = html.indexOf("id=\"sidebarTitleRow\"");
        int clear = html.indexOf("id=\"clearHistoryBtn\"", row);
        int toggle = html.indexOf("id=\"historySearchToggle\"", row);
        int rowEnd = html.indexOf("<div class=\"sidebar-search-results\"", row);
        assertTrue(clear > row && toggle > clear && toggle < rowEnd,
                "搜索按钮必须在清空按钮右侧（标题行最右）");

        String css = resourceText("/static/css/app.css");
        int media = css.indexOf("@media (hover: hover) and (pointer: fine) {\n    .sidebar-search-toggle { opacity: 0; }");
        assertTrue(media >= 0, "精确指针设备上搜索入口平时隐藏（触屏不在此列，保持可见）");
        assertTrue(css.contains(".sidebar-title-row:hover .sidebar-clear-history-btn:disabled { opacity: 0.25; }"),
                "清空按钮禁用时也应平时隐藏，只在悬停时变淡显示");
        assertTrue(css.contains(".sidebar-title-row.search-open .sidebar-clear-history-btn { display: none; }"),
                "搜索展开时应隐藏清空按钮，避免误点");
    }

    /**
     * 两个图标的常态色都是 text-secondary，显示（悬停标题行）时的透明度也必须一致，
     * 否则一个深一个浅，看起来像用了不同的颜色。
     */
    @Test
    public void titleRowIconsShareSameColorAndOpacity() throws IOException {
        String css = resourceText("/static/css/app.css");

        assertTrue(css.contains(".sidebar-title-row:hover .sidebar-search-toggle { opacity: 1; }"),
                "搜索按钮显示时的透明度应与清空按钮一致（opacity 1）");
        assertTrue(css.contains(".sidebar-search-toggle { width: 24px; height: 24px; padding: 4px;") 
                && css.substring(css.indexOf(".sidebar-search-toggle { width: 24px"),
                        css.indexOf("flex-shrink: 0; }", css.indexOf(".sidebar-search-toggle { width: 24px")) + "flex-shrink: 0; }".length())
                        .contains("color: var(--text-secondary)"),
                "搜索按钮的常态色应与清空按钮相同（text-secondary）");
    }

    @Test
    public void quickFindOverlayAndShortcutExist() throws IOException {
        String html = resourceText("/static/web.html");
        String history = resourceText("/static/js/chat/chat-history.js");

        assertTrue(html.contains("id=\"quickFindOverlay\""), "Cmd/Ctrl+K 面板容器缺失");
        assertTrue(html.contains("id=\"quickFindInput\""));
        assertTrue(html.contains("id=\"quickFindResults\""));
        assertTrue(html.contains("role=\"listbox\""), "结果区需要 listbox 语义以配合键盘导航");

        assertTrue(history.contains("initQuickFind()") && history.contains("bindQuickFindShortcut()"),
                "面板必须在 DOM 就绪后初始化并绑定快捷键");
        assertTrue(history.contains("e.metaKey") && history.contains("e.key === 'k'"),
                "快捷键需同时支持 macOS 的 Cmd+K 与其它平台的 Ctrl+K");
        assertTrue(history.contains("activateQuickFindActive"), "Enter 必须能打开当前选中项");
        assertTrue(history.contains("moveQuickFindActive"), "上下键必须能切换选中项");
    }

    /**
     * 两个入口共用一份请求与渲染，避免以后只改一侧造成行为分叉。
     */
    @Test
    public void bothEntrancesShareSearchRendering() throws IOException {
        String history = resourceText("/static/js/chat/chat-history.js");

        assertTrue(countOccurrences(history, "searchHitsHtml(") >= 3,
                "结果 HTML 应抽成公共函数，供侧栏与命令面板共用");
        assertTrue(countOccurrences(history, "'/web/chat/search'") == 2,
                "两个入口各发一次请求，都走同一个后端接口");
    }

    @Test
    public void quickFindHintIsLocalized() throws IOException {
        for (String locale : LOCALES) {
            String pack = resourceText("/static/i18n/" + locale + ".json");
            assertTrue(pack.contains("\"history.quickFindHint\""),
                    "语言包 " + locale + ".json 缺少 history.quickFindHint");
        }
        assertTrue(resourceText("/static/web.html").contains("data-i18n=\"history.quickFindHint\""),
                "面板底部提示必须走语言包，不能写死中文");
    }

    @Test
    public void sidebarSearchClosesWithoutLosingList() throws IOException {
        String history = resourceText("/static/js/chat/chat-history.js");

        assertTrue(history.contains("function openSidebarSearch()") && history.contains("function closeSidebarSearch()"));
        assertTrue(history.contains("function resetSidebarSearchState()"),
                "清空关键词与收起标题行应拆成两步，避免互相递归");
        int reset = history.indexOf("function resetSidebarSearchState()");
        int clear = history.indexOf("function clearHistorySearch(", reset);
        assertTrue(clear > reset, "clearHistorySearch 应复用 resetSidebarSearchState");
        assertTrue(history.substring(clear, history.indexOf("function runHistorySearch(", clear))
                        .contains("closeSidebarSearch()"),
                "keepOpen=false 时必须收起标题行");
    }

    private static int countOccurrences(String text, String needle) {
        int count = 0;
        for (int i = text.indexOf(needle); i >= 0; i = text.indexOf(needle, i + needle.length())) count++;
        return count;
    }

    private static String resourceText(String path) throws IOException {
        try (InputStream in = HistorySearchWebContractTest.class.getResourceAsStream(path)) {
            if (in == null) throw new IOException("Missing resource: " + path);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            for (int n; (n = in.read(buffer)) >= 0; ) out.write(buffer, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}

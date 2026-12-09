package org.noear.solon.codecli.api.web.settings;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.noear.snack4.ONode;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 设置面板「日志与诊断」tab 契约：日志配置从「通用」页移到独立 tab。
 *
 * <p>字段仍存在 general 分组里、随 /web/settings/general 读取；保存走局部更新接口
 * /web/settings/logs/save，通用保存不再带日志字段（后端行为见 LogsSettingsSaveTest）。
 * 页面拆成两张卡片：「日志级别」与「日志文件」。</p>
 */
public class LogsSettingsTabContractTest {

    private static final String[] NEW_KEYS = {
            "settings.tab.logs",
            "general.logging.sectionDesc",
            "general.logging.levelDesc",
            "general.logging.fileTitle",
            "general.logging.fileDesc",
            "general.logging.fileMaxSizeInvalid",
            "general.logging.maxHistoryInvalid"
    };

    @Test
    @DisplayName("页面：侧栏有「日志与诊断」tab（紧跟外观），日志控件只在该 tab 内，通用页不再有")
    void html() throws IOException {
        String html = resourceText("/static/web.html");
        assertEquals(2, count(html, "data-i18n=\"settings.tab.logs\">日志与诊断<"), "侧栏与页面标题的兜底文字");
        assertTrue(html.contains("data-i18n=\"general.logging.levelDefault\">默认 (INFO)<"));

        int appearanceBtn = html.indexOf("data-tab=\"appearance\"");
        int logsBtn = html.indexOf("data-tab=\"logs\"");
        int featuresGroup = html.indexOf("data-i18n=\"settings.group.features\"");
        assertTrue(appearanceBtn > 0 && logsBtn > appearanceBtn && featuresGroup > logsBtn,
                "日志 tab 放在外观之后、「功能」分组之前");

        int generalTab = html.indexOf("id=\"settingsTabGeneral\"");
        int appearanceTab = html.indexOf("id=\"settingsTabAppearance\"");
        int logsTab = html.indexOf("id=\"settingsTabLogs\"");
        int nextTab = html.indexOf("class=\"settings-tab-content\"", logsTab + 1);
        assertTrue(generalTab > 0 && appearanceTab > generalTab && logsTab > appearanceTab && nextTab > logsTab);

        String[] ids = {"generalLogLevel", "generalLogFileMaxSize", "generalLogMaxHistory",
                "generalLogOpenDirBtn", "logsSaveBtn"};
        for (String id : ids) {
            int at = html.indexOf("id=\"" + id + "\"");
            assertTrue(at > logsTab && at < nextTab, id + " 必须在日志 tab 内");
            assertEquals(1, count(html, "id=\"" + id + "\""), id + " 不能重复");
        }

        // 两张卡片：级别在前，文件在后；打开目录按钮在「日志文件」卡头
        int levelCard = html.indexOf("data-i18n=\"general.logging.level\"", logsTab);
        int fileCard = html.indexOf("data-i18n=\"general.logging.fileTitle\"", logsTab);
        int openDir = html.indexOf("id=\"generalLogOpenDirBtn\"");
        assertTrue(levelCard > logsTab && fileCard > levelCard && openDir > fileCard);
        assertTrue(html.contains("data-i18n=\"general.logging.levelDesc\""));
        assertTrue(html.contains("data-i18n=\"general.logging.fileDesc\""));

        assertFalse(html.contains("data-i18n=\"general.logging.title\""), "旧卡片标题已拆掉");
        assertFalse(html.contains("data-i18n=\"general.logging.desc\""), "旧的合并说明已拆成两句");
    }

    @Test
    @DisplayName("脚本：切到日志 tab 走通用的 load；保存走独立接口，通用保存体不再带日志字段")
    void js() throws IOException {
        String settings = resourceText("/static/js/app-settings.js");
        assertTrue(settings.contains("$('#settingsTabLogs').addClass('active');"));
        assertEquals(2, count(settings, "targetTab === 'logs'"), "tab 点击与重载当前 tab 两处都要处理");

        String general = resourceText("/static/js/app-settings-general.js");
        assertTrue(general.contains("$(document).on('click', '#generalSaveBtn, #appearanceSaveBtn', function () {"),
                "通用/外观的保存入口不再包含日志页按钮");
        assertTrue(general.contains("$(document).on('click', '#logsSaveBtn', function () {"));
        assertTrue(general.contains("url: '/web/settings/logs/save'"));

        int saveGeneral = general.indexOf("function saveGeneralSettings(");
        int saveGeneralEnd = general.indexOf("function saveLogSettings(");
        assertTrue(saveGeneral > 0 && saveGeneralEnd > saveGeneral);
        String generalBody = general.substring(saveGeneral, saveGeneralEnd);
        assertFalse(generalBody.contains("logLevel"), "通用保存体不能再带日志字段");
        assertFalse(generalBody.contains("logFileMaxSize"));
        assertFalse(generalBody.contains("logMaxHistory"));

        // 日志页可能先于通用页打开：表单未回填就提交会把日志重置为默认，必须先补 load
        int logsClick = general.indexOf("$(document).on('click', '#logsSaveBtn'");
        assertTrue(general.indexOf("if (!generalLoaded)", logsClick) > logsClick);
    }

    @Test
    @DisplayName("i18n：22 个语言包都有新键，旧的 title/desc 已移除")
    void i18n() throws IOException {
        File dir = new File("src/main/resources/static/i18n");
        File[] files = dir.listFiles((d, n) -> n.endsWith(".json"));
        assertTrue(files != null && files.length == 22, "i18n 语言包数量应为 22");
        for (File f : files) {
            String txt = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            ONode.ofJson(txt);
            for (String key : NEW_KEYS) {
                assertEquals(1, count(txt, "\"" + key + "\""), f.getName() + " 缺少或重复键: " + key);
            }
            assertFalse(txt.contains("\"general.logging.title\""), f.getName());
            assertFalse(txt.contains("\"general.logging.desc\""), f.getName());
        }

        String zh = resourceText("/static/i18n/zh-CN.json");
        assertTrue(zh.contains("\"settings.tab.logs\": \"日志与诊断\""));
        assertTrue(zh.contains("\"general.logging.levelDefault\": \"默认 (INFO)\""), "默认级别与 app.yml 一致");
        assertTrue(zh.contains("\"general.logging.maxHistoryPlaceholder\": \"7（默认）\""), "默认存档周期与 app.yml 一致");
        assertTrue(zh.contains("\"general.logging.fileTitle\": \"日志文件\""));
    }

    private static int count(String text, String needle) {
        int n = 0;
        for (int i = text.indexOf(needle); i >= 0; i = text.indexOf(needle, i + 1)) {
            n++;
        }
        return n;
    }

    private String resourceText(String path) throws IOException {
        try (InputStream in = LogsSettingsTabContractTest.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new IOException("resource not found: " + path);
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}

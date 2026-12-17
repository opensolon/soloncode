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
 * 「通用 - 功能开关」里的长记忆开关（general.memoryEnabled / general.memoryExtractEnabled）。
 *
 * <p>两个开关并入「功能开关」卡，与其它开关同样是「名称 + 说明 + toggle-switch」；原独立的记忆卡片已移除。</p>
 */
public class MemoryFeatureToggleSettingsTest {

    @Test
    @DisplayName("前端：长记忆开关位于功能开关卡内、样式与其它开关一致，读写保持不变")
    void frontend() throws IOException {
        String html = resourceText("/static/web.html");
        int features = html.indexOf("data-i18n=\"general.features.title\"");
        int loop = html.indexOf("id=\"generalLoopEnabled\"");
        int memory = html.indexOf("id=\"generalMemoryEnabled\"");
        int extract = html.indexOf("id=\"generalMemoryExtractEnabled\"");
        assertTrue(features > 0 && loop > features && memory > loop && extract > memory,
                "长记忆开关必须在「功能开关」卡内、Loop 开关之后，后台提取紧随其后");
        assertEquals(1, count(html, "id=\"generalMemoryEnabled\""), "开关只能有一处");
        assertEquals(1, count(html, "id=\"generalMemoryExtractEnabled\""));
        assertFalse(html.contains("data-i18n=\"general.memory.title\""), "独立的记忆卡片已并入功能开关");

        String memoryRow = html.substring(html.lastIndexOf("general-toggle-row", memory), memory);
        assertTrue(memoryRow.contains("class=\"general-toggle-name\" data-i18n=\"general.features.memoryName\""),
                "与其它开关一样有名称，且用独立键，不影响侧栏的 sidebar.memory");
        assertTrue(memoryRow.contains("data-i18n=\"general.memory.enabledDesc\""));
        String extractRow = html.substring(html.lastIndexOf("general-toggle-row", extract), extract);
        assertTrue(extractRow.contains("class=\"general-toggle-name\" data-i18n=\"general.features.memoryExtractName\""));
        assertTrue(extractRow.contains("data-i18n=\"general.memory.extractDesc\""));

        String js = resourceText("/static/js/settings/settings-general.js");
        assertTrue(js.contains("$('#generalMemoryEnabled').prop('checked', d.memoryEnabled !== false);"), "缺键按开启回显");
        assertTrue(js.contains("memoryEnabled: $('#generalMemoryEnabled').is(':checked'),"));
    }

    @Test
    @DisplayName("i18n：22 个语言包都有名称键，且不再保留无用的卡片标题键")
    void i18nComplete() throws IOException {
        File[] files = new File("src/main/resources/static/i18n").listFiles((d, n) -> n.endsWith(".json"));
        assertTrue(files != null && files.length == 22, "i18n 语言包数量应为 22");
        for (File f : files) {
            String txt = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            ONode.ofJson(txt);
            for (String key : new String[]{"sidebar.memory", "general.features.memoryName", "general.features.memoryExtractName",
                    "general.memory.enabledDesc", "general.memory.extractDesc"}) {
                assertEquals(1, count(txt, "\"" + key + "\""), f.getName() + " 键缺失或重复: " + key);
            }
            assertFalse(txt.contains("\"general.memory.title\""), f.getName() + " 仍有无用键 general.memory.title");
        }
        String zh = resourceText("/static/i18n/zh-CN.json");
        assertTrue(zh.contains("\"general.features.memoryName\": \"Memory 长记忆\""));
        assertTrue(zh.contains("\"sidebar.memory\": \"长记忆\""), "侧栏文案不变");
    }

    private static int count(String text, String needle) {
        int n = 0;
        for (int i = text.indexOf(needle); i >= 0; i = text.indexOf(needle, i + 1)) {
            n++;
        }
        return n;
    }

    private String resourceText(String path) throws IOException {
        try (InputStream in = MemoryFeatureToggleSettingsTest.class.getResourceAsStream(path)) {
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

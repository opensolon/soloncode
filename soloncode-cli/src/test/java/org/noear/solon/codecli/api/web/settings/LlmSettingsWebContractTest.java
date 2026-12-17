package org.noear.solon.codecli.api.web.settings;

import org.junit.jupiter.api.Test;
import org.noear.snack4.ONode;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 大模型设置页（参考 DeepSeek Harness 改版）的前端契约：
 * 模型页按供应商分组 + 统一添加入口、高级设置折叠、密钥只写、供应商预设/测试/设默认、删除停用前说明影响范围。
 */
public class LlmSettingsWebContractTest {
    private static String read(String path) throws IOException {
        return new String(Files.readAllBytes(Paths.get(path)), StandardCharsets.UTF_8);
    }

    @Test
    void modelPageIsGroupedWithOneAddEntry() throws IOException {
        String html = read("src/main/resources/static/web.html");
        String llm = read("src/main/resources/static/js/app-settings-llm.js");

        assertTrue(html.contains("id=\"llmAddMenu\""), "添加入口是一个菜单");
        assertTrue(html.contains("data-add=\"provider\"") && html.contains("data-add=\"model\""), "菜单给出两种添加方式");
        assertTrue(llm.contains("'/web/settings/llm/overview'"), "模型页数据来自按供应商分组的总览");
        assertTrue(llm.contains("'/web/settings/llm/models/default'"), "列表行内可设为默认");
        assertTrue(llm.contains("llm-start-card"), "无模型时给出两张起步卡片");
        assertTrue(llm.contains("SEARCH_FROM = 12"), "模型多时才显示搜索");
    }

    @Test
    void advancedFieldsAreFolded() throws IOException {
        String html = read("src/main/resources/static/web.html");
        int adv = html.indexOf("id=\"llmAdvanced\"");
        int advEnd = html.indexOf("</details>", adv);
        assertTrue(adv > 0 && advEnd > adv);
        String body = html.substring(adv, advEnd);
        for (String id : new String[]{"llmHeaders", "llmTimeout", "llmConcurrency", "llmDefaultOptions"}) {
            assertTrue(body.contains("id=\"" + id + "\""), id + " 应在高级设置里");
        }
        assertFalse(body.contains("id=\"llmApiKey\""), "密钥属于基础字段");

        int padv = html.indexOf("id=\"providerAdvanced\"");
        assertTrue(padv > 0 && html.indexOf("id=\"providerHeaders\"", padv) < html.indexOf("</details>", padv));
    }

    @Test
    void apiKeysAreWriteOnlyInTheBrowser() throws IOException {
        String llm = read("src/main/resources/static/js/app-settings-llm.js");
        String providers = read("src/main/resources/static/js/app-settings-providers.js");
        assertFalse(llm.contains("item.apiKey"), "模型表单不再读取明文密钥");
        assertFalse(providers.contains("provider.apiKey"), "供应商表单不再读取明文密钥");
        assertTrue(llm.contains("llm.apiKeyKept") && providers.contains("llm.apiKeyKept"), "已配置时以占位提示代替明文");
        assertTrue(llm.contains("payload.originalName = llmEditName"), "测试已有模型时由后端补已存密钥");
        assertTrue(providers.contains("name: currentProvider ? currentProvider.name : ''"), "拉取模型时由后端补已存密钥");
    }

    @Test
    void providerFormSupportsPresetTestDefaultAndImpact() throws IOException {
        String html = read("src/main/resources/static/web.html");
        String providers = read("src/main/resources/static/js/app-settings-providers.js");
        assertTrue(html.contains("id=\"providerPreset\""));
        assertTrue(html.contains("id=\"providerDefaultModel\""));
        int test = html.indexOf("id=\"providerTestBtn\"");
        int del = html.indexOf("id=\"providerFormDeleteBtn\"");
        int save = html.indexOf("id=\"providerSaveBtn\"");
        assertTrue(test > 0 && test < del && del < save, "测试位于删除左侧、保存在最右");

        assertTrue(providers.contains("'/web/settings/llm/presets'"));
        assertTrue(providers.contains("'/web/settings/llm/providers/test'"));
        assertTrue(providers.contains("'/web/settings/llm/providers/impact'"), "删除/停用前取影响范围");
        assertTrue(providers.contains("ctxOverrides") && providers.contains("defaultModelId"));
        assertTrue(providers.contains("provider.syncFailed"), "同步失败要明确提示");
    }

    @Test
    void inheritedConnectionIsReadOnly() throws IOException {
        String html = read("src/main/resources/static/web.html");
        String llm = read("src/main/resources/static/js/app-settings-llm.js");
        assertTrue(html.contains("id=\"llmInheritNote\""));
        assertTrue(llm.contains("CONNECTION_FIELDS = '#llmStandard, #llmApiUrl, #llmApiKey, #llmHeaders'"));
        assertTrue(llm.contains("item.providerManaged"));
    }

    @Test
    void i18nKeysExistInAllLocalesWithoutSymbols() throws IOException {
        String html = read("src/main/resources/static/web.html");
        String llm = read("src/main/resources/static/js/app-settings-llm.js");
        String providers = read("src/main/resources/static/js/app-settings-providers.js");

        File[] files = new File("src/main/resources/static/i18n").listFiles((d, n) -> n.endsWith(".json"));
        assertNotNull(files);
        assertEquals(22, files.length);

        Pattern used = Pattern.compile("I18n\\.t\\('((?:llm|provider)\\.[\\w.]+)'|data-i18n(?:-placeholder|-title)?=\"((?:llm|provider)\\.[\\w.]+)\"");
        for (File f : files) {
            ONode root = ONode.ofJson(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
            for (String src : new String[]{html, llm, providers}) {
                Matcher m = used.matcher(src);
                while (m.find()) {
                    String key = m.group(1) != null ? m.group(1) : m.group(2);
                    assertTrue(root.hasKey(key), f.getName() + " 缺少键: " + key);
                    String value = root.get(key).getString();
                    assertFalse(value.matches(".*[\\u2713\\u2714\\u2717\\u2718\\u2298\\u25CB\\u26A0\\u25CF].*"), f.getName() + " 文案不用符号: " + key);
                }
            }
        }
    }
}

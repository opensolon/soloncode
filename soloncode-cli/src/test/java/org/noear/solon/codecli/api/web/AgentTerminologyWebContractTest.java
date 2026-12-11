package org.noear.solon.codecli.api.web;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 界面用词契约：Agent 在中文界面统一称「智能体」（主智能体 / 子智能体），不再与「代理」混用。
 *
 * <p>「代理」在设置页里已经表示 HTTP 代理，两种意思同屏会混淆；「专家」不是体系里的概念，
 * 技能工具的标签不能写成「专家技能」（技能与智能体是两回事）。</p>
 */
class AgentTerminologyWebContractTest {

    private static final File I18N_DIR = new File("src/main/resources/static/i18n");

    private static String text(File f) throws IOException {
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    @Test
    @DisplayName("中文语言包与 web.html 默认文案：Agent 统一称智能体，不出现子代理 / 主代理")
    void chineseUsesAgentTermOnly() throws IOException {
        String cn = text(new File(I18N_DIR, "zh-CN.json"));
        String tw = text(new File(I18N_DIR, "zh-TW.json"));
        String html = text(new File("src/main/resources/static/web.html"));

        for (String bad : new String[]{"子代理", "主代理", "代理配置"}) {
            assertFalse(cn.contains(bad), "zh-CN.json 不得出现「" + bad + "」");
            assertFalse(html.contains(bad), "web.html 默认文案不得出现「" + bad + "」");
        }
        for (String bad : new String[]{"子代理", "主代理", "代理設定"}) {
            assertFalse(tw.contains(bad), "zh-TW.json 不得出現「" + bad + "」");
        }

        // 「代理」只留给网络代理
        assertTrue(cn.contains("\"general.proxy.title\": \"HTTP 代理\""));
        assertTrue(cn.contains("\"permission.tool.task\": \"子智能体任务委派\""));
        assertTrue(tw.contains("\"permission.tool.task\": \"子智慧體任務委派\""));
    }

    @Test
    @DisplayName("技能工具标签：22 个语言包都不能写成「专家技能」")
    void skillToolLabelHasNoExpert() throws IOException {
        File[] files = I18N_DIR.listFiles((d, n) -> n.endsWith(".json"));
        assertTrue(files != null && files.length == 22, "i18n 语言包数量应为 22");

        for (File f : files) {
            String txt = text(f);
            for (String key : new String[]{"agents.tool.skill", "permission.tool.skill"}) {
                String value = valueOf(txt, key);
                assertTrue(value != null && !value.isEmpty(), f.getName() + " 缺少 " + key);
                String lower = value.toLowerCase(Locale.ROOT);
                assertFalse(value.contains("专家") || value.contains("專家") || lower.contains("expert")
                                || lower.contains("experten"),
                        f.getName() + " 的 " + key + " 不能带「专家」语义：" + value);
            }
        }

        assertTrue(text(new File(I18N_DIR, "zh-CN.json")).contains("\"agents.tool.skill\": \"加载技能\""));
    }

    /** 取单行 "key": "value" 的值（语言包是扁平键，值里不含换行） */
    private static String valueOf(String txt, String key) {
        String head = "\"" + key + "\": \"";
        int i = txt.indexOf(head);
        if (i < 0) return null;
        int start = i + head.length();
        int end = txt.indexOf("\"", start);
        return end < 0 ? null : txt.substring(start, end);
    }
}

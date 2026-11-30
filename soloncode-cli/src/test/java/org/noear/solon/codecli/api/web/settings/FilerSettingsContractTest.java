package org.noear.solon.codecli.api.web.settings;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.noear.snack4.ONode;
import org.noear.solon.ai.ignore.IgnoreRules;
import org.noear.solon.codecli.config.entity.GeneralGroupDo;
import org.noear.solon.codecli.workspace.WorkspaceManager;
import org.noear.solon.codecli.workspace.filer.FilerIgnoreRules;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 「文件排除」设置与文件树工具栏的前后端契约。
 *
 * <p>锁死三件事：设置项确实能落到排除规则上、页面有对应控件、i18n 文案齐全。</p>
 */
public class FilerSettingsContractTest {

    private static String resourceText(String path) throws IOException {
        try (InputStream in = FilerSettingsContractTest.class.getResourceAsStream(path)) {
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

    @Test
    @DisplayName("设置项 → 排除规则：AI 规则只含版本库目录 + 追加；搜索规则再叠加内置清单（可放行）")
    void settingsResolveToIgnoreRules() {
        GeneralGroupDo g = new GeneralGroupDo();
        IgnoreRules ai = WorkspaceManager.resolveIgnoreRules(g);
        IgnoreRules search = WorkspaceManager.resolveSearchRules(g);

        // 未配置时：AI 规则 = 框架默认表；搜索规则 = 内置清单
        assertEquals(new java.util.TreeSet<>(IgnoreRules.defaultIgnoredNames()), new java.util.TreeSet<>(ai.getIgnoredNames()));
        assertEquals(FilerIgnoreRules.builtinNames(),
                new ArrayList<>(new java.util.TreeSet<>(search.getIgnoredNames())),
                "未配置时搜索规则必须等于内置清单");

        g.setFilerAllowDirs(new ArrayList<>(Arrays.asList(".venv", "node_modules")));
        g.setFilerExtraDirs(new ArrayList<>(Arrays.asList("out")));
        IgnoreRules customAi = WorkspaceManager.resolveIgnoreRules(g);
        IgnoreRules customSearch = WorkspaceManager.resolveSearchRules(g);

        assertFalse(customSearch.getIgnoredNames().contains(".venv"), "放行后搜索不再按名字排除");
        assertFalse(customSearch.isIgnored("node_modules", true), "放行后搜索不再跳过");
        assertTrue(customSearch.isIgnored("out", true), "自定义追加作用于搜索");
        assertTrue(customAi.isIgnored("out", true), "自定义追加作用于 AI");
        assertFalse(customAi.isIgnored("node_modules", true), "AI 规则不含内置清单");
        assertTrue(customSearch.isIgnored(".git", true), "版本库目录仍固定排除");
        assertTrue(customAi.isIgnored(".git", true), "版本库目录仍固定排除");

        // 用户把附件目录写进自定义排除也藏不掉（固定可见优先，与合成顺序无关）
        g.setFilerExtraDirs(new ArrayList<>(Arrays.asList(".files")));
        assertFalse(WorkspaceManager.resolveIgnoreRules(g).isIgnored(".files", true));
    }

    @Test
    @DisplayName("页面：通用设置里有「文件排除」卡；显示隐藏项在文件树工具栏刷新按钮左侧")
    void pageHasFilerCard() throws IOException {
        String html = resourceText("/static/web.html");

        assertTrue(html.contains("data-i18n=\"general.filer.title\""), "必须有「文件显示」卡片标题");
        assertTrue(html.contains("id=\"generalFilerBuiltinList\""), "必须有内置清单勾选容器");
        assertTrue(html.contains("id=\"generalFilerExtraDirs\""), "必须有自定义追加输入框");
        assertFalse(html.contains("generalFilerShowHidden"), "「显示隐藏项」已从设置页移到文件树工具栏");
        int toggle = html.indexOf("id=\"fileHiddenToggleBtn\"");
        int refresh = html.indexOf("id=\"fileRefreshBtn\"");
        assertTrue(toggle > 0 && refresh > toggle, "显示隐藏项按钮紧挨刷新按钮（在其左侧）");
        assertTrue(html.substring(toggle - 120, toggle).contains("active"), "默认显示（按钮初始为 active）");
        assertTrue(html.contains("id=\"generalFilerRespectGitignore\""), "必须有「遵守 .gitignore」开关");

        // 卡片必须落在「通用」页签内，且不引入系统属性配置入口
        int general = html.indexOf("data-i18n=\"general.title\"");
        int filer = html.indexOf("data-i18n=\"general.filer.title\"");
        assertTrue(general >= 0 && filer > general, "卡片必须排在「通用」区段之后");
        assertFalse(html.contains("filer.excludeDirs"),
                "系统属性配置入口已移除，页面不应再出现它");
    }

    @Test
    @DisplayName("i18n：所有语言都有文件排除与工具栏的 key，且不再有 showHiddenDesc")
    void allLocalesHaveFilerKeys() throws IOException {
        String[] locales = {"zh-CN", "zh-TW", "en", "ja", "ko", "de", "fr", "es", "it", "ru", "uk",
                "pl", "tr", "vi", "th", "ar", "bs", "br", "da", "gr", "no", "bn"};
        String[] keys = {"general.filer.title", "general.filer.desc", "general.filer.builtinLabel",
                "general.filer.extraLabel", "general.filer.extraPlaceholder", "general.filer.note",
                "general.filer.respectGitignoreDesc", "workspace.toggleHidden"};

        List<String> missing = new ArrayList<>();
        for (String locale : locales) {
            String json = resourceText("/static/i18n/" + locale + ".json");
            for (String key : keys) {
                if (!json.contains("\"" + key + "\"")) {
                    missing.add(locale + ":" + key);
                }
            }
            if (json.contains("\"general.filer.showHiddenDesc\"")) {
                missing.add(locale + ": stale general.filer.showHiddenDesc");
            }
        }
        assertTrue(missing.isEmpty(), "缺少 i18n 文案: " + missing);
    }

    @Test
    @DisplayName("保存校验：只接受单个目录名，拒绝路径、.. 与通配符（参照 deepseek-harness）")
    void saveRejectsPathAndWildcardNames() {
        assertEquals(null, WebSettingsController.findInvalidFilerName(
                ONode.ofJson("[\"dist\", \" out \", \"\", \".idea\"]")));
        assertEquals(null, WebSettingsController.findInvalidFilerName(null));
        for (String bad : Arrays.asList("*.log", "a/b", "a\\\\b", "..", "tmp?", "{a,b}", "!keep", "[ab]")) {
            String json = "[\"ok\", \"" + bad + "\"]";
            assertTrue(WebSettingsController.findInvalidFilerName(ONode.ofJson(json)) != null,
                    "应拒绝: " + bad);
        }
    }
}

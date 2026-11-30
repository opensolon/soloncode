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
 * 「文件树显示」设置的前后端契约。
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
    @DisplayName("设置项 → 排除规则：allow 放行、extra 追加，未配置时等于框架默认 + 应用层默认")
    void settingsResolveToIgnoreRules() {
        GeneralGroupDo g = new GeneralGroupDo();
        IgnoreRules defaults = WorkspaceManager.resolveIgnoreRules(g);

        // 未配置时 = 框架默认表（应用层不预置自有项）
        assertEquals(FilerIgnoreRules.builtinNames(),
                new ArrayList<>(new java.util.TreeSet<>(defaults.getIgnoredNames())),
                "未配置时必须等于内置清单（老用户升级后外观不变）");
        for (String name : IgnoreRules.defaultIgnoredNames()) {
            assertTrue(defaults.isIgnored(name, true), "框架默认项必须保持排除: " + name);
        }

        g.setFilerAllowDirs(new ArrayList<>(Arrays.asList(".venv", "node_modules")));
        g.setFilerExtraDirs(new ArrayList<>(Arrays.asList("dist")));
        IgnoreRules custom = WorkspaceManager.resolveIgnoreRules(g);

        assertFalse(custom.isIgnored(".venv", true), "放行后不再隐藏");
        assertFalse(custom.isIgnored("node_modules", true), "放行后不再隐藏");
        assertTrue(custom.isIgnored("dist", true), "自定义追加生效");
        assertTrue(custom.isIgnored(".git", true), "未放行的默认项保持排除");
        assertFalse(custom.isIgnored(".venv", false), "放行的点号名不再被「点号开头即隐藏」拦下");
        assertFalse(custom.getAlwaysVisible().contains(".venv"), "放行不压过 .gitignore");
        assertTrue(custom.isIgnored(".git", true), "版本库目录仍固定排除");

        // 用户把附件目录写进自定义排除也藏不掉（固定可见优先，与合成顺序无关）
        g.setFilerExtraDirs(new ArrayList<>(Arrays.asList(".files")));
        assertFalse(WorkspaceManager.resolveIgnoreRules(g).isIgnored(".files", true));
    }

    @Test
    @DisplayName("页面：通用设置里有「文件树显示」卡与两个控件")
    void pageHasFilerCard() throws IOException {
        String html = resourceText("/static/web.html");

        assertTrue(html.contains("data-i18n=\"general.filer.title\""), "必须有「文件树显示」卡片标题");
        assertTrue(html.contains("id=\"generalFilerBuiltinList\""), "必须有内置清单勾选容器");
        assertTrue(html.contains("id=\"generalFilerExtraDirs\""), "必须有自定义追加输入框");
        assertTrue(html.contains("id=\"generalFilerShowHidden\""), "必须有「显示隐藏项」开关");
        assertTrue(html.contains("id=\"generalFilerRespectGitignore\""), "必须有「遵守 .gitignore」开关");

        // 卡片必须落在「通用」页签内，且不引入系统属性配置入口
        int general = html.indexOf("data-i18n=\"general.title\"");
        int filer = html.indexOf("data-i18n=\"general.filer.title\"");
        assertTrue(general >= 0 && filer > general, "卡片必须排在「通用」区段之后");
        assertFalse(html.contains("filer.excludeDirs"),
                "系统属性配置入口已移除，页面不应再出现它");
    }

    @Test
    @DisplayName("i18n：所有语言都补齐了新增的 8 个 key")
    void allLocalesHaveFilerKeys() throws IOException {
        String[] locales = {"zh-CN", "zh-TW", "en", "ja", "ko", "de", "fr", "es", "it", "ru", "uk",
                "pl", "tr", "vi", "th", "ar", "bs", "br", "da", "gr", "no", "bn"};
        String[] keys = {"general.filer.title", "general.filer.desc", "general.filer.builtinLabel",
                "general.filer.extraLabel", "general.filer.extraPlaceholder", "general.filer.note",
                "general.filer.showHiddenDesc", "general.filer.respectGitignoreDesc"};

        List<String> missing = new ArrayList<>();
        for (String locale : locales) {
            String json = resourceText("/static/i18n/" + locale + ".json");
            for (String key : keys) {
                if (!json.contains("\"" + key + "\"")) {
                    missing.add(locale + ":" + key);
                }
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

package org.noear.solon.codecli.workspace.filer;

import org.noear.solon.ai.ignore.IgnoreRules;
import org.noear.solon.codecli.config.entity.GeneralGroupDo;
import org.noear.solon.codecli.workspace.WorkspaceFiles;
import org.noear.solon.codecli.workspace.WorkspaceManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.*;

/**
 * FilerIgnoreRules / IgnoreRules 单元测试
 *
 * <p>核心不变式：<b>文件树里能展示的节点，必须也在文件监听范围内</b>。
 * 两侧规则一旦分叉，就会出现「树里看得见、但改动永远不推送」的静默不刷新
 * （历史上 venv/vendor 与 .files 就是这么漏的）。</p>
 *
 * <p>规则本体已收口到 {@link IgnoreRules}（引擎级唯一来源），本类额外覆盖应用层的约定：
 * {@code .files} 强制可见（藏掉会让附件功能失效）、版本库目录固定排除、「显示隐藏项」开关。</p>
 *
 * <p>注意：排除规则只决定「显示与监听范围」，不是访问控制。隐藏的目录仍可按路径直接读写。</p>
 */
public class FilerIgnoreRulesTest {

    private Path tempRoot;

    @BeforeEach
    public void setUp() throws Exception {
        tempRoot = Files.createTempDirectory("filer-rules-");
    }

    @AfterEach
    public void tearDown() throws Exception {
        if (tempRoot != null) {
            Files.walk(tempRoot)
                    .sorted((a, b) -> b.getNameCount() - a.getNameCount())
                    .forEach(p -> {
                        try {
                            Files.deleteIfExists(p);
                        } catch (Exception ignored) {
                        }
                    });
        }
    }

    @Test
    public void testExcludedNames() {
        // 只断言框架默认表（技术栈通用名）。
        // .soloncode/.claude/.opencode 这类宿主或其它工具的目录名<b>不在</b>默认表内：
        // 参考 opencode 与 deepseek-harness 也都不收录自己的状态目录。
        String[] excluded = {
                ".git", ".svn", ".hg", ".gradle", ".mvn", ".pytest_cache", "__pycache__",
                ".venv", "venv", "node_modules", "vendor", "target", "build", "dist", "coverage"
        };
        for (String name : excluded) {
            assertTrue(FilerIgnoreRules.appDefaults().isIgnored(name, true), name + " should be ignored");
        }
    }

    @Test
    public void testHostProductDirsAreNotPreset() {
        // 应用层不替用户决定隐藏其它工具的目录，也不预置自己的状态目录名
        for (String name : Arrays.asList(".soloncode", ".claude", ".opencode")) {
            assertFalse(IgnoreRules.defaultIgnoredNames().contains(name),
                    name + " 不应出现在框架默认表里");
        }
    }

    @Test
    public void testHiddenWhitelistAndNormalNames() {
        assertFalse(FilerIgnoreRules.appDefaults().isIgnored(".files", true), ".files is whitelisted for directories");
        assertTrue(FilerIgnoreRules.appDefaults().isIgnored(".env", true), "other dot-prefixed entries stay ignored");

        assertFalse(FilerIgnoreRules.appDefaults().isIgnored("src", true));
        assertFalse(FilerIgnoreRules.appDefaults().isIgnored("README.md", true));
        assertFalse(FilerIgnoreRules.appDefaults().isIgnored("", true), "empty name should not be ignored");
        assertFalse(FilerIgnoreRules.appDefaults().isIgnored(null, true), "null name should not be ignored");

        // 白名单只对目录生效：同名普通文件仍按隐藏文件处理
        assertTrue(FilerIgnoreRules.appDefaults().isIgnored(".files", false));
    }

    @Test
    public void testIgnoredPathChecksEverySegment() {
        assertTrue(FilerIgnoreRules.appDefaults().isIgnoredPath(Paths.get("src/node_modules/lib/index.js")));
        assertTrue(FilerIgnoreRules.appDefaults().isIgnoredPath(Paths.get("a/.git/config")));
        assertTrue(FilerIgnoreRules.appDefaults().isIgnoredPath(Paths.get("web/vendor/jquery.js")));

        assertFalse(FilerIgnoreRules.appDefaults().isIgnoredPath(Paths.get("src/main/java/App.java")));
        assertFalse(FilerIgnoreRules.appDefaults().isIgnoredPath(Paths.get(".files/uploads/photo.png")),
                ".files is shown in the tree, so it must be watched as well");
        assertFalse(FilerIgnoreRules.appDefaults().isIgnoredPath(null));
    }

    /**
     * 锁死不变式：展示侧（FileService 文件树）与本规则同源，两者判定必须一致（走真实接口，不反射私有方法）。
     */
    @Test
    public void testFileServiceSharesTheSameRules() throws Exception {
        FileService fileService = new FileService(tempRoot.toString(), null);
        IgnoreRules rules = FilerIgnoreRules.appDefaults();

        String[] dirs = {"venv", "vendor", "node_modules", "target", ".git", ".files", "src"};
        for (String name : dirs) {
            Files.createDirectories(tempRoot.resolve(name));
        }
        String[] files = {"a.txt", ".env", ".DS_Store"};
        for (String name : files) {
            Files.write(tempRoot.resolve(name), "x".getBytes());
        }

        Set<String> shown = new TreeSet<>();
        for (Map node : fileService.tree("", 1).getData()) {
            shown.add(String.valueOf(node.get("name")));
        }
        for (String name : dirs) {
            assertEquals(!rules.isIgnored(name, true), shown.contains(name),
                    "tree visibility and watch coverage must agree on directory: " + name);
        }
        for (String name : files) {
            assertEquals(!rules.isIgnored(name, false), shown.contains(name),
                    "tree visibility and watch coverage must agree on file: " + name);
        }
    }

    /**
     * allow：把依赖目录从默认排除表里放行（放行后既展示也监听，不破坏不变式）
     */
    @Test
    public void testAllowReleasesDefaultExcludedDirs() {
        IgnoreRules rules = IgnoreRules.defaults().unignore(Arrays.asList("venv", "vendor"));

        assertFalse(rules.isIgnored("venv", true), "venv should be released by allow");
        assertFalse(rules.isIgnored("vendor", true), "vendor should be released by allow");
        assertTrue(rules.isIgnored("node_modules", true), "unrelated defaults stay excluded");
    }

    /**
     * allow 中点号开头的项不能再被「点号开头一律忽略」拦下，否则配置看似生效实际无效；
     * 但放行不等于固定可见，不压过 .gitignore。
     */
    @Test
    public void testAllowDotPrefixedDirBecomesVisible() {
        IgnoreRules rules = IgnoreRules.defaults().unignore(Collections.singletonList(".venv"));

        assertFalse(rules.isIgnored(".venv", true), ".venv must be actually visible after allow");
        assertFalse(rules.getAlwaysVisible().contains(".venv"), "allow must not override .gitignore");
    }

    /**
     * extra 优先于 allow：同时出现时以「排除」为准，且不能漏到隐藏白名单里
     */
    @Test
    public void testExtraExcludesAndWinsOverAllow() {
        IgnoreRules rules = IgnoreRules.defaults()
                .unignore(Arrays.asList(".files", "venv"))
                .ignore(Arrays.asList("dist", ".files"));

        assertTrue(rules.isIgnored("dist", true), "extra should be excluded");
        assertTrue(rules.isIgnored(".files", true), "extra wins over allow");
        assertFalse(rules.getAlwaysVisible().contains(".files"),
                "excluded dirs must never stay in the visible whitelist");
        assertFalse(rules.isIgnored("venv", true));
    }

    /**
     * 应用层不预置任何宿主/其他工具的目录名：{@code .soloncode}、{@code .claude}、{@code .opencode}
     * 都不在默认排除表里，要隐藏只能由用户在设置页自己勾。
     *
     * <p>参照 opencode 与 deepseek-harness：两者也都不收录自己的状态目录。</p>
     */
    @Test
    public void testAppLayerDoesNotPresetHostDirs() {
        IgnoreRules rules = FilerIgnoreRules.appDefaults();

        for (String name : Arrays.asList(".soloncode", ".claude", ".opencode")) {
            assertFalse(rules.getIgnoredNames().contains(name),
                    name + " 不应由应用层预设为排除项");
            assertFalse(rules.getAlwaysIgnored().contains(name),
                    name + " 也不应被做成不可放行的强制项");
        }
        // 内置清单 = 框架默认表（版本库目录本就在默认表里），不掺入应用层自有项
        assertEquals(new ArrayList<>(new TreeSet<>(IgnoreRules.defaultIgnoredNames())),
                FilerIgnoreRules.builtinNames(),
                "设置页的内置清单必须就是统一排除表");
        assertTrue(FilerIgnoreRules.builtinNames().containsAll(FilerIgnoreRules.lockedNames()),
                "置灰项必须出现在内置清单里");
    }

    /**
     * 版本库目录固定排除（参照 opencode / deepseek-harness：AI 搜索都写死排除）：
     * 即使 settings.json 里放行了、开了显示隐藏项，仍然排除。
     */
    @Test
    public void testVersionControlDirsAreLocked() {
        GeneralGroupDo g = new GeneralGroupDo();
        g.setFilerAllowDirs(new ArrayList<>(Arrays.asList(".git", ".svn", ".hg", "node_modules")));
        g.setFilerShowHidden(true);

        IgnoreRules rules = WorkspaceManager.resolveIgnoreRules(g);

        assertEquals(Arrays.asList(".git", ".hg", ".svn"), FilerIgnoreRules.lockedNames());
        for (String name : FilerIgnoreRules.lockedNames()) {
            assertTrue(rules.isIgnored(name, true), name + " 放行无效");
            assertTrue(rules.getAlwaysIgnored().contains(name));
        }
        assertFalse(rules.isIgnored("node_modules", true), "其它内置项仍可放行");

        // 终端工具关掉点号隐藏后，固定排除仍然生效（AI 的 grep/glob 不进版本库）
        assertTrue(rules.hideDotNames(false).isIgnored(".git", true));
    }

    /**
     * 「显示隐藏项」开关（参照 deepseek-harness 的 showHidden，默认关）。
     */
    @Test
    public void testShowHiddenSwitch() {
        GeneralGroupDo g = new GeneralGroupDo();
        assertFalse(g.isFilerShowHidden(), "默认不显示隐藏项");
        IgnoreRules hidden = WorkspaceManager.resolveIgnoreRules(g);
        assertTrue(hidden.isIgnored(".idea", true));
        assertTrue(hidden.isIgnored(".env", false));

        g.setFilerShowHidden(true);
        IgnoreRules shown = WorkspaceManager.resolveIgnoreRules(g);
        assertFalse(shown.isIgnored(".idea", true), "打开后点号目录可见");
        assertFalse(shown.isIgnored(".env", false), "打开后点号文件可见");
        assertTrue(shown.isIgnored(".venv", true), "排除表里的点号项仍按排除表");
        assertTrue(shown.isIgnored(".git", true), "版本库目录仍固定排除");
        assertFalse(shown.isIgnored(WorkspaceFiles.FILES_ROOT, true));
    }

    /**
     * 唯一不可被用户配置抹掉的是附件目录：它必须可见（藏掉直接导致附件功能失效）。
     */
    @Test
    public void testFilesRootStaysVisible() {
        // 走真实链路：即使用户把 .files 填进了「额外排除」
        GeneralGroupDo g = new GeneralGroupDo();
        g.setFilerExtraDirs(new ArrayList<>(Collections.singletonList(WorkspaceFiles.FILES_ROOT)));

        IgnoreRules rules = WorkspaceManager.resolveIgnoreRules(g);

        assertFalse(rules.isIgnored(WorkspaceFiles.FILES_ROOT, true),
                "附件目录必须始终可见，即使用户把它加入了额外排除");
    }

    @Test
    public void testNormalizeIgnoresBlankNullAndPaths() {
        assertTrue(IgnoreRules.normalize(null).isEmpty());
        assertTrue(IgnoreRules.normalize(Collections.singletonList("   ")).isEmpty());

        Set<String> names = IgnoreRules.normalize(Arrays.asList(" a ", "a", "", null, "x/y", "..", "../z"));
        assertEquals(1, names.size());
        assertTrue(names.contains("a"));
    }
}

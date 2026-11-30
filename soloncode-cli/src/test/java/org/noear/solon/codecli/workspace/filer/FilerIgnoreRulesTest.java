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
 * FilerIgnoreRules 单元测试：应用层的三套规则（AI / 搜索 / 文件树）。
 *
 * <ul>
 *   <li>AI 规则：框架默认（版本库目录）+ .gitignore + 用户追加，不按依赖、构建输出等名字排除（与 opencode 一致）；</li>
 *   <li>搜索规则：AI 规则 + 常见重目录（可逐项放行）；</li>
 *   <li>文件树规则：显示全部，只固定排除版本库目录与 .DS_Store、Thumbs.db（与 VS Code、Zed 一致）。</li>
 * </ul>
 *
 * <p>注意：排除规则只决定「显示与遍历范围」，不是访问控制。被排除的目录仍可按路径直接读写。</p>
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
    public void aiRulesOnlyExcludeVersionControlByName() {
        IgnoreRules ai = FilerIgnoreRules.appDefaults();
        for (String name : Arrays.asList(".git", ".svn", ".hg", ".jj")) {
            assertTrue(ai.isIgnored(name, true), name + " should be ignored");
        }
        for (String name : Arrays.asList("node_modules", "vendor", "target", "build", "dist", "venv")) {
            assertFalse(ai.isIgnored(name, true), name + " 交给 .gitignore，不按名字排除");
        }
        assertTrue(ai.isIgnored(".env", true), "AI 规则沿用框架默认的点号隐藏（终端工具另有 show_hidden）");
        assertFalse(ai.isIgnored(".files", true), "附件目录固定可见");
    }

    @Test
    public void searchRulesAddCommonHeavyDirsMinusAllowed() {
        IgnoreRules search = FilerIgnoreRules.searchRules(FilerIgnoreRules.appDefaults(), null);
        for (String name : FilerIgnoreRules.heavyDirs()) {
            assertTrue(search.isIgnored(name, true), name + " 文件搜索默认跳过");
        }

        IgnoreRules allowed = FilerIgnoreRules.searchRules(FilerIgnoreRules.appDefaults(), Arrays.asList("vendor", ".git"));
        assertFalse(allowed.isIgnored("vendor", true), "放行后不跳过");
        assertTrue(allowed.isIgnored("node_modules", true), "未放行的照旧");
        assertTrue(allowed.isIgnored(".git", true), "版本库目录放行无效");
    }

    @Test
    public void extraDirsWinOverAllowInSearch() {
        GeneralGroupDo g = new GeneralGroupDo();
        g.setFilerAllowDirs(new ArrayList<>(Collections.singletonList("dist")));
        g.setFilerExtraDirs(new ArrayList<>(Collections.singletonList("dist")));

        assertTrue(WorkspaceManager.resolveSearchRules(g).isIgnored("dist", true), "额外排除压过放行");
        assertTrue(WorkspaceManager.resolveIgnoreRules(g).isIgnored("dist", true), "额外排除同样作用于 AI");
    }

    @Test
    public void allowDirsOnlyAffectSearch() {
        GeneralGroupDo g = new GeneralGroupDo();
        g.setFilerAllowDirs(new ArrayList<>(Arrays.asList("node_modules", ".venv")));

        IgnoreRules ai = WorkspaceManager.resolveIgnoreRules(g);
        assertTrue(ai.isIgnored(".venv", true), "放行内置清单不改变 AI 规则（AI 规则不含内置清单）");
        assertFalse(WorkspaceManager.resolveSearchRules(g).isIgnored("node_modules", true));
    }

    @Test
    public void treeRulesShowEverythingButVcsAndSystemFiles() {
        IgnoreRules tree = FilerIgnoreRules.treeRules(true);
        for (String name : Arrays.asList(".idea", ".vscode", ".env", "node_modules", "target", "build", ".files")) {
            assertFalse(tree.isIgnored(name, true), name + " 文件树显示");
            assertFalse(tree.isIgnored(name, false), name + " 文件树显示");
        }
        for (String name : FilerIgnoreRules.lockedNames()) {
            assertTrue(tree.isIgnored(name, true), name + " 版本库目录不显示");
        }
        assertTrue(tree.isIgnored(".DS_Store", false));
        assertTrue(tree.isIgnored("Thumbs.db", false));
        assertTrue(tree.isRespectGitignore(), "只用于灰显标记");
        assertFalse(FilerIgnoreRules.treeRules(false).isRespectGitignore());

        assertTrue(tree.isIgnoredPath(Paths.get("a/.git/config")));
        assertFalse(tree.isIgnoredPath(Paths.get("src/node_modules/lib/index.js")));
        assertFalse(tree.isIgnoredPath(Paths.get(".files/uploads/photo.png")));
    }

    @Test
    public void treeRulesIgnoreUserExtraDirs() {
        GeneralGroupDo g = new GeneralGroupDo();
        g.setFilerExtraDirs(new ArrayList<>(Collections.singletonList("dist")));
        assertFalse(WorkspaceManager.resolveTreeRules(g).isIgnored("dist", true), "文件树显示全部，不受排除配置影响");
    }

    /**
     * 走真实接口：文件树显示点号项与依赖目录，只藏版本库目录与系统元数据文件。
     */
    @Test
    public void fileServiceTreeShowsEverything() throws Exception {
        FileService fileService = new FileService(tempRoot.toString(), null);

        for (String name : Arrays.asList("venv", "vendor", "node_modules", "target", ".git", ".idea", ".files", "src")) {
            Files.createDirectories(tempRoot.resolve(name));
        }
        for (String name : Arrays.asList("a.txt", ".env", ".DS_Store")) {
            Files.write(tempRoot.resolve(name), "x".getBytes());
        }

        Set<String> shown = new TreeSet<>();
        for (Map node : fileService.tree("", 1).getData()) {
            shown.add(String.valueOf(node.get("name")));
        }
        assertEquals(new TreeSet<>(Arrays.asList("venv", "vendor", "node_modules", "target", ".idea", ".files", "src",
                "a.txt", ".env")), shown);
    }

    @Test
    public void fileServiceSearchSkipsHeavyDirs() throws Exception {
        FileService fileService = new FileService(tempRoot.toString(), null);
        Files.createDirectories(tempRoot.resolve("node_modules/pkg"));
        Files.write(tempRoot.resolve("node_modules/pkg/needle.js"), "x".getBytes());
        Files.createDirectories(tempRoot.resolve("src"));
        Files.write(tempRoot.resolve("src/needle.java"), "x".getBytes());

        Set<String> found = new TreeSet<>();
        for (Map node : fileService.search("needle").getData()) {
            found.add(String.valueOf(node.get("path")));
        }
        assertEquals(new TreeSet<>(Collections.singletonList("src/needle.java")), found);

        // 放行后照常搜到
        fileService.reloadRules(null, FilerIgnoreRules.searchRules(null, Collections.singletonList("node_modules")));
        found.clear();
        for (Map node : fileService.search("needle").getData()) {
            found.add(String.valueOf(node.get("path")));
        }
        assertTrue(found.contains("node_modules/pkg/needle.js"), found.toString());
    }

    /**
     * 应用层不预置任何宿主/其他工具的目录名：{@code .soloncode}、{@code .claude}、{@code .opencode}。
     */
    @Test
    public void appLayerDoesNotPresetHostDirs() {
        IgnoreRules rules = FilerIgnoreRules.appDefaults();
        for (String name : Arrays.asList(".soloncode", ".claude", ".opencode")) {
            assertFalse(rules.getIgnoredNames().contains(name), name + " 不应由应用层预设为排除项");
            assertFalse(rules.getAlwaysIgnored().contains(name), name + " 也不应被做成不可放行的强制项");
            assertFalse(FilerIgnoreRules.builtinNames().contains(name));
        }
        // 内置清单 = 常见重目录 + 版本库目录
        Set<String> expected = new TreeSet<>(FilerIgnoreRules.heavyDirs());
        expected.addAll(IgnoreRules.defaultIgnoredNames());
        assertEquals(new ArrayList<>(expected), FilerIgnoreRules.builtinNames());
        assertTrue(FilerIgnoreRules.builtinNames().containsAll(FilerIgnoreRules.lockedNames()),
                "置灰项必须出现在内置清单里");
    }

    /**
     * 版本库目录固定排除：即使 settings.json 里放行了，AI 与搜索规则仍然排除。
     */
    @Test
    public void versionControlDirsAreLocked() {
        GeneralGroupDo g = new GeneralGroupDo();
        g.setFilerAllowDirs(new ArrayList<>(Arrays.asList(".git", ".svn", ".hg", ".jj", "node_modules")));

        assertEquals(Arrays.asList(".git", ".hg", ".jj", ".svn"), FilerIgnoreRules.lockedNames());
        for (IgnoreRules rules : Arrays.asList(WorkspaceManager.resolveIgnoreRules(g), WorkspaceManager.resolveSearchRules(g))) {
            for (String name : FilerIgnoreRules.lockedNames()) {
                assertTrue(rules.isIgnored(name, true), name + " 放行无效");
                assertTrue(rules.getAlwaysIgnored().contains(name));
            }
            // 终端工具关掉点号隐藏后，固定排除仍然生效（AI 的 grep/glob 不进版本库）
            assertTrue(rules.hideDotNames(false).isIgnored(".git", true));
        }
        assertFalse(WorkspaceManager.resolveSearchRules(g).isIgnored("node_modules", true), "其它内置项仍可放行");
    }

    /**
     * 唯一不可被用户配置抹掉的是附件目录：它必须可见（藏掉直接导致附件功能失效）。
     */
    @Test
    public void filesRootStaysVisible() {
        GeneralGroupDo g = new GeneralGroupDo();
        g.setFilerExtraDirs(new ArrayList<>(Collections.singletonList(WorkspaceFiles.FILES_ROOT)));

        assertFalse(WorkspaceManager.resolveIgnoreRules(g).isIgnored(WorkspaceFiles.FILES_ROOT, true),
                "附件目录必须始终可见，即使用户把它加入了额外排除");
        assertFalse(WorkspaceManager.resolveSearchRules(g).isIgnored(WorkspaceFiles.FILES_ROOT, true));
        assertFalse(WorkspaceManager.resolveTreeRules(g).isIgnored(WorkspaceFiles.FILES_ROOT, true));
    }

    @Test
    public void normalizeIgnoresBlankNullAndPaths() {
        assertTrue(IgnoreRules.normalize(null).isEmpty());
        assertTrue(IgnoreRules.normalize(Collections.singletonList("   ")).isEmpty());

        Set<String> names = IgnoreRules.normalize(Arrays.asList(" a ", "a", "", null, "x/y", "..", "../z"));
        assertEquals(1, names.size());
        assertTrue(names.contains("a"));
    }
}

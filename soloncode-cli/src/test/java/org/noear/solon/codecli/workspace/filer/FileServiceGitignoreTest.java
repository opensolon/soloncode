package org.noear.solon.codecli.workspace.filer;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.noear.solon.ai.ignore.IgnoreRules;
import org.noear.solon.codecli.config.entity.GeneralGroupDo;
import org.noear.solon.codecli.workspace.WorkspaceManager;
import org.noear.solon.core.handle.Result;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 文件面板遵守 .gitignore：文件树照常列出、只打 ignored 标记（前端灰显）；文件搜索跳过被忽略的条目。
 *
 * <p>参照 deepseek-harness：侧栏搜索默认遵守 .gitignore，文件树不因 .gitignore 隐藏东西。</p>
 */
public class FileServiceGitignoreTest {

    @TempDir
    Path tmp;

    private void write(Path root, String rel, String text) throws Exception {
        Path file = root.resolve(rel);
        Files.createDirectories(file.getParent());
        Files.write(file, text.getBytes(StandardCharsets.UTF_8));
    }

    private Path repo() throws Exception {
        Path root = Files.createDirectories(tmp.resolve("ws"));
        Files.createDirectories(root.resolve(".git"));
        write(root, ".gitignore", "out/\n*.secret\n");
        write(root, "src/App.java", "x");
        write(root, "out/gen/App2.java", "x");
        write(root, "conf/app.secret", "x");
        return root;
    }

    private static Map find(List<Map> nodes, String name) {
        for (Map n : nodes) {
            if (name.equals(n.get("name"))) {
                return n;
            }
        }
        return null;
    }

    @Test
    @SuppressWarnings("unchecked")
    void treeListsIgnoredEntriesWithMarker() throws Exception {
        Path root = repo();
        FileService service = new FileService(root.toString(), null);

        Result<List<Map>> top = service.tree("", 2);
        assertEquals(200, top.getCode());
        Map out = find(top.getData(), "out");
        Map src = find(top.getData(), "src");
        assertTrue(out != null && src != null, "被忽略的目录照常列出: " + top.getData());
        assertEquals(Boolean.TRUE, out.get("ignored"));
        assertNull(src.get("ignored"), "未被忽略的不带标记");

        Map secret = find((List<Map>) find(top.getData(), "conf").get("children"), "app.secret");
        assertEquals(Boolean.TRUE, secret.get("ignored"));

        // 懒加载展开被忽略的目录：子项同样带标记（父目录被忽略即全部忽略）
        Result<List<Map>> gen = service.tree("out", 1);
        assertEquals(Boolean.TRUE, find(gen.getData(), "gen").get("ignored"));
    }

    @Test
    void searchSkipsIgnoredEntries() throws Exception {
        Path root = repo();
        FileService service = new FileService(root.toString(), null);

        List<Map> hits = service.search("app").getData();
        assertTrue(hits.stream().anyMatch(m -> "src/App.java".equals(m.get("path"))), String.valueOf(hits));
        assertFalse(hits.stream().anyMatch(m -> String.valueOf(m.get("path")).startsWith("out/")), String.valueOf(hits));
        assertFalse(hits.stream().anyMatch(m -> String.valueOf(m.get("path")).endsWith(".secret")), String.valueOf(hits));
    }

    /**
     * 排除表只管目录：名为 build/dist 的文件（常见的无扩展名构建脚本）在文件树与搜索里都可见；
     * 文件树显示全部（同名目录也显示），搜索按内置清单跳过同名目录。
     */
    @Test
    void ignoreListDoesNotHideSameNamedFiles() throws Exception {
        Path root = repo();
        write(root, "build", "#!/bin/sh");
        write(root, "target/classes/A.class", "x");
        FileService service = new FileService(root.toString(), null);

        List<Map> top = service.tree("", 1).getData();
        assertTrue(find(top, "build") != null, "名为 build 的文件应该可见: " + top);
        assertTrue(find(top, "target") != null, "文件树显示全部: " + top);
        assertTrue(service.search("build").getData().stream().anyMatch(m -> "build".equals(m.get("path"))),
                "文件搜索能搜到名为 build 的文件");
        assertFalse(service.search("A.class").getData().stream().anyMatch(m -> String.valueOf(m.get("path")).startsWith("target/")),
                "搜索跳过内置清单里的同名目录");

        IgnoreRules rules = FilerIgnoreRules.appDefaults();
        assertFalse(rules.isIgnoredPath(java.nio.file.Paths.get("build")), "监听事件：末段类型未知时不应漏推");
        assertTrue(rules.isIgnoredPath(java.nio.file.Paths.get("build/out.txt")), "中间段必然是目录，仍按排除表");
    }

    /**
     * 无 Git 仓库时，内置排除目录仍在文件树中显示但灰显；.gitignore 也以工作区根为锚点生效。
     */
    @Test
    void gitignoreAndBuiltinExclusionsApplyOutsideRepository() throws Exception {
        Path root = Files.createDirectories(tmp.resolve("plain"));
        write(root, ".gitignore", "out/\n*.secret\n");
        write(root, "src/App.java", "x");
        write(root, "out/gen/App2.java", "x");
        write(root, "conf/app.secret", "x");
        write(root, "node_modules/pkg/index.js", "x");
        FileService service = new FileService(root.toString(), null)
                .reloadRules(FilerIgnoreRules.treeRules(true), FilerIgnoreRules.compose(null, null));

        List<Map> top = service.tree("", 2).getData();
        assertEquals(Boolean.TRUE, find(top, "out").get("ignored"), "没有 .git 也打 .gitignore 标记: " + top);
        assertEquals(Boolean.TRUE, find(top, "node_modules").get("ignored"), "没有 .git 时内置排除仍标灰，但节点保持可见");
        List<Map> hits = service.search("app").getData();
        assertTrue(hits.stream().anyMatch(m -> "src/App.java".equals(m.get("path"))), String.valueOf(hits));
        assertFalse(hits.stream().anyMatch(m -> String.valueOf(m.get("path")).startsWith("out/")),
                "没有 .git 也跳过被忽略的目录: " + hits);
        assertFalse(hits.stream().anyMatch(m -> String.valueOf(m.get("path")).endsWith(".secret")),
                "没有 .git 也跳过被忽略的文件: " + hits);
    }

    @Test
    void settingDrivesTheSwitch() {
        GeneralGroupDo g = new GeneralGroupDo();
        assertTrue(g.isFilerRespectGitignore(), "默认遵守 .gitignore");
        assertTrue(WorkspaceManager.resolveIgnoreRules(g).isRespectGitignore());

        g.setFilerRespectGitignore(false);
        IgnoreRules off = WorkspaceManager.resolveIgnoreRules(g);
        assertFalse(off.isRespectGitignore());
        assertFalse(FilerIgnoreRules.decorate(off).isRespectGitignore(), "应用层兜底不得改回开关");
    }
}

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

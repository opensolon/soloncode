package org.noear.solon.codecli.api.web;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.noear.solon.ai.agent.session.InMemoryAgentSession;
import org.noear.solon.ai.harness.HarnessEngine;
import org.noear.solon.ai.harness.extension.memory.MemoryExtension;
import org.noear.solon.ai.mount.source.InMemoryMountSource;
import org.noear.solon.ai.mount.source.MountSource;
import org.noear.solon.core.handle.Result;

import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 心智记忆面板接口：直接读写记忆才能的挂载来源（md 文件 + MEMORY.md 索引）
 */
class MemoryControllerTest {

    @TempDir
    Path workspace;

    private InMemoryMountSource project;
    private InMemoryMountSource user;

    private MemoryController controller() throws Exception {
        project = new InMemoryMountSource();
        user = new InMemoryMountSource();
        project.writeString("MEMORY.md", "- [jdk8](jdk8.md) — 只用 Java 8\n");
        project.writeString("jdk8.md", "---\nname: jdk8\ndescription: 只用 Java 8\nmetadata:\n  type: project\n---\n不要用 var。\n");
        HarnessEngine engine = HarnessEngine.of(workspace.toString(), null)
                .sessionProvider((id, parentId, create) -> InMemoryAgentSession.of(id))
                .extensionAdd(MemoryExtension.builder().workspaceSource(project).userSource(user).build())
                .build();
        return new MemoryController(engine);
    }

    @Test
    void listGetSaveRemoveClear() throws Exception {
        MemoryController c = controller();

        Result<Map<String, Object>> list = c.list();
        assertEquals(200, list.getCode());
        assertEquals(Boolean.TRUE, list.getData().get("enabled"));
        List<Map<String, Object>> groups = groups(list);
        assertEquals(2, groups.size());
        assertEquals("workspace", groups.get(0).get("scope"), "工作区在前");
        assertEquals("user", groups.get(1).get("scope"));
        assertEquals(1, groups.get(0).get("count"));
        Map<String, Object> wsIndex = index(groups.get(0));
        assertEquals("workspace:MEMORY.md", wsIndex.get("key"));
        assertEquals(Boolean.TRUE, wsIndex.get("exists"));
        assertEquals(1, wsIndex.get("lines"));
        assertEquals(Boolean.FALSE, index(groups.get(1)).get("exists"), "用户层还没有索引");
        Map<String, Object> jdk8 = items(groups.get(0)).get(0);
        assertEquals("workspace:jdk8.md", jdk8.get("key"));
        assertEquals("jdk8", jdk8.get("name"));
        assertEquals("只用 Java 8", jdk8.get("description"));
        assertEquals("project", jdk8.get("type"));

        Result<Map<String, Object>> got = c.get("workspace:jdk8.md");
        assertEquals(200, got.getCode());
        assertEquals("不要用 var。\n", got.getData().get("content"), "面板只看正文，不含 frontmatter");

        // 新建到跨项目目录：文件名由名字生成，并在该目录的 MEMORY.md 加一行
        String text = "---\nname: terse\ndescription: 回答要简短\nmetadata:\n  type: feedback\n---\n不要结尾总结。";
        Result<Map<String, Object>> saved = c.save(null, "terse answers", text, "user");
        assertEquals(200, saved.getCode(), saved.getDescription());
        assertEquals("user:terse-answers.md", saved.getData().get("key"));
        assertEquals(text + "\n", user.readStringOrNull("terse-answers.md"));
        assertEquals("- [terse](terse-answers.md) — 回答要简短\n", user.readStringOrNull("MEMORY.md"), "标题用 frontmatter 的 name");
        assertNotEquals(200, c.save(null, "terse answers", text, "user").getCode(), "同名不覆盖");

        // 覆盖已有条目：描述没变，索引不动
        project.writeString("MEMORY.md", "# 模型写的标题\n- [JDK 8](jdk8.md) — 模型写的钩子\n");
        assertEquals(200, c.save("workspace:jdk8.md", null, "---\nname: jdk8\ndescription: 只用 Java 8\n---\n改了", null).getCode());
        assertTrue(project.readStringOrNull("jdk8.md").endsWith("改了\n"));
        assertEquals("# 模型写的标题\n- [JDK 8](jdk8.md) — 模型写的钩子\n", project.readStringOrNull("MEMORY.md"));
        // 改了描述：只换它那一行的钩子，标题与其它行不动
        assertEquals(200, c.save("workspace:jdk8.md", null, "---\nname: jdk8\ndescription: 只能用 Java 8 语法\n---\n改了", null).getCode());
        assertEquals("# 模型写的标题\n- [JDK 8](jdk8.md) — 只能用 Java 8 语法\n", project.readStringOrNull("MEMORY.md"));

        // 索引由模型维护：面板不直接改、不直接删
        assertNotEquals(200, c.save("workspace:MEMORY.md", null, "x", null).getCode());
        assertNotEquals(200, c.save(null, "MEMORY", "x", "workspace").getCode());
        assertNotEquals(200, c.remove("workspace:MEMORY.md").getCode());
        assertNotNull(project.stat("MEMORY.md"));

        // 删除：文件与索引行一起去掉
        assertEquals(200, c.remove("workspace:jdk8.md").getCode());
        assertNull(project.stat("jdk8.md"));
        assertEquals("# 模型写的标题\n", project.readStringOrNull("MEMORY.md"));

        // 非法标识
        assertNotEquals(200, c.get("workspace:../x.md").getCode());
        assertNotEquals(200, c.get("nope").getCode());
        assertNotEquals(200, c.remove("workspace:a/b.md").getCode());

        // 按作用域清空：只动这一层；scope 必填
        assertNotEquals(200, c.clear(null).getCode());
        assertNotEquals(200, c.clear("all").getCode());
        Result<Integer> cleared = c.clear("user");
        assertEquals(200, cleared.getCode());
        assertEquals(2, cleared.getData().intValue()); // user terse-answers.md + user MEMORY.md
        assertNotNull(project.stat("MEMORY.md"), "工作区不受影响");
        assertEquals(1, c.clear("workspace").getData().intValue());
        for (Map<String, Object> g : groups(c.list())) {
            assertEquals(0, g.get("count"));
            assertEquals(Boolean.FALSE, index(g).get("exists"));
        }
    }

    @Test
    void workspaceMemorySourceAllowsWorkspaceMemoryDirectorySymlink() throws Exception {
        Path realMemory = workspace.resolve("actual-memory");
        java.nio.file.Files.createDirectories(realMemory);
        java.nio.file.Files.write(realMemory.resolve("linked.md"), "content".getBytes("UTF-8"));
        Path memoryLink = workspace.resolve(".soloncode/memory");
        java.nio.file.Files.createDirectories(memoryLink.getParent());
        java.nio.file.Files.createSymbolicLink(memoryLink, realMemory);

        MountSource source = org.noear.solon.codecli.workspace.MemoryProvider.workspaceSource(workspace.toString());
        assertNotNull(source.stat("linked.md"), "工作区记忆目录链接应可按挂载内相对路径读取");
    }

    @Test
    void listKeepsGlobalMemoryWhenWorkspaceSourceFails() throws Exception {
        InMemoryMountSource global = new InMemoryMountSource();
        global.writeString("global.md", "---\nname: global\ndescription: 全局记忆\n---\n全局内容\n");
        InMemoryMountSource workspaceDelegate = new InMemoryMountSource();
        MountSource brokenWorkspace = (MountSource) Proxy.newProxyInstance(
                MountSource.class.getClassLoader(), new Class<?>[]{MountSource.class},
                (proxy, method, args) -> {
                    if ("stat".equals(method.getName())) throw new IOException("workspace source unavailable");
                    return method.invoke(workspaceDelegate, args);
                });
        HarnessEngine engine = HarnessEngine.of(workspace.toString(), null)
                .sessionProvider((id, parentId, create) -> InMemoryAgentSession.of(id))
                .extensionAdd(MemoryExtension.builder().workspaceSource(brokenWorkspace).userSource(global).build())
                .build();

        Result<Map<String, Object>> result = new MemoryController(engine).list();
        assertEquals(200, result.getCode());
        List<Map<String, Object>> groups = groups(result);
        assertEquals(1, groups.size(), "工作区来源失败不应阻断 user 作用域返回");
        assertEquals("user", groups.get(0).get("scope"));
        assertEquals("user:global.md", items(groups.get(0)).get(0).get("key"));
        assertFalse(result.getData().containsKey("warnings"), "存储层权限错误不能泄漏到面板 API");
    }

    @Test
    void listReportsIndexReconciliationAsTheModelSeesIt() throws Exception {
        MemoryController c = controller();
        project.writeString("orphan.md", "---\nname: orphan\ndescription: 漏写索引\n---\nx\n");
        project.writeString("MEMORY.md", "- [jdk8](jdk8.md) — 只用 Java 8\n- [gone](gone.md) — 已删\n");

        Map<String, Object> idx = index(groups(c.list()).get(0));
        assertEquals(2, idx.get("lines"));
        assertEquals(1, idx.get("orphanTotal"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> orphans = (List<Map<String, Object>>) idx.get("orphans");
        assertEquals("orphan.md", orphans.get(0).get("path"));
        assertEquals("漏写索引", orphans.get(0).get("description"));
        assertEquals(java.util.Collections.singletonList("gone.md"), idx.get("missing"));
        assertEquals(Boolean.FALSE, idx.get("truncated"));
    }

    @Test
    void panelEditsBodyOnlyAndFrontmatterIsKeptOrGenerated() throws Exception {
        MemoryController c = controller();

        // 已有条目：提交正文，原 frontmatter 原样保留
        assertEquals(200, c.save("workspace:jdk8.md", null, "不要用 var、record。", null).getCode());
        assertEquals("---\nname: jdk8\ndescription: 只用 Java 8\nmetadata:\n  type: project\n---\n\n不要用 var、record。\n",
                project.readStringOrNull("jdk8.md"));
        assertEquals("不要用 var、record。\n", c.get("workspace:jdk8.md").getData().get("content"));

        // 新建：按文件名、正文首行与作用域生成 frontmatter，索引补一行
        Result<Map<String, Object>> saved = c.save(null, "tabs", "# 缩进用 tab\n不要用空格。", "user");
        assertEquals(200, saved.getCode(), saved.getDescription());
        assertEquals("---\nname: \"tabs\"\ndescription: \"缩进用 tab\"\nmetadata:\n  type: user\n---\n\n# 缩进用 tab\n不要用空格。\n",
                user.readStringOrNull("tabs.md"));
        assertEquals("- [tabs](tabs.md) — 缩进用 tab\n", user.readStringOrNull("MEMORY.md"));

        // 没有 frontmatter 的旧文件：只写正文
        project.writeString("plain.md", "纯正文\n");
        assertEquals(200, c.save("workspace:plain.md", null, "改过的正文", null).getCode());
        assertEquals("改过的正文\n", project.readStringOrNull("plain.md"));
    }

    @Test
    void splitFrontmatterHandlesEdgeCases() {
        assertArrayEquals(new String[]{"---\na: 1\n---\n", "body\n"}, MemoryController.splitFrontmatter("---\na: 1\n---\n\nbody\n"));
        assertArrayEquals(new String[]{"---\na: 1\n---\n", ""}, MemoryController.splitFrontmatter("---\na: 1\n---"));
        assertArrayEquals(new String[]{"", "---\nnot closed\n"}, MemoryController.splitFrontmatter("---\nnot closed\n"));
        assertArrayEquals(new String[]{"", "plain"}, MemoryController.splitFrontmatter("plain"));
        assertArrayEquals(new String[]{"---\na: 1\n---\n", "b"}, MemoryController.splitFrontmatter("\uFEFF---\r\na: 1\r\n---\r\nb"));
    }

    @Test
    void reindexRepairsIncrementally() throws Exception {
        MemoryController c = controller();
        project.writeString("orphan.md", "---\nname: orphan\ndescription: 漏写索引\n---\nx\n");
        project.writeString("MEMORY.md", "- [JDK 8](jdk8.md) — 模型写的钩子\n- [gone](gone.md) — 已删\n");

        Result<Map<String, Object>> r = c.reindex("workspace");
        assertEquals(200, r.getCode(), r.getDescription());
        assertEquals(Boolean.TRUE, r.getData().get("changed"));
        assertEquals(1, r.getData().get("added"));
        assertEquals(1, r.getData().get("removed"));
        assertEquals("- [JDK 8](jdk8.md) — 模型写的钩子\n- [orphan](orphan.md) — 漏写索引\n", project.readStringOrNull("MEMORY.md"));

        Map<String, Object> idx = index(groups(c.list()).get(0));
        assertEquals(0, idx.get("orphanTotal"));
        assertEquals(Boolean.FALSE, c.reindex("workspace").getData().get("changed"));
        assertNotEquals(200, c.reindex(null).getCode());
    }

    @Test
    void listWhenMemoryDisabledOrSingleScope() throws Exception {
        InMemoryMountSource only = new InMemoryMountSource();
        InMemoryMountSource global = new InMemoryMountSource();
        global.writeString("global.md", "---\nname: global\ndescription: 跨工作区记忆\n---\n全局内容\n");
        MemoryExtension ext = MemoryExtension.builder().workspaceSource(only).userSource(global).build();
        HarnessEngine engine = HarnessEngine.of(workspace.toString(), null)
                .sessionProvider((id, parentId, create) -> InMemoryAgentSession.of(id))
                .extensionAdd(ext)
                .build();
        MemoryController c = new MemoryController(engine);

        List<Map<String, Object>> groups = groups(c.list());
        assertEquals(2, groups.size(), "已挂载的工作区和用户作用域都应出现");
        assertEquals("workspace", groups.get(0).get("scope"));
        assertEquals("user", groups.get(1).get("scope"));
        assertEquals("user:global.md", items(groups.get(1)).get(0).get("key"));
        assertEquals(200, c.clear("user").getCode(), "已挂载的全局作用域可管理");

        ext.setEnabled(false);
        Result<Map<String, Object>> off = c.list();
        assertEquals(200, off.getCode());
        assertEquals(Boolean.FALSE, off.getData().get("enabled"));
        assertEquals(2, groups(off).size(), "禁用运行时记忆不应让管理面板隐藏已挂载的作用域");
        assertEquals("workspace", groups(off).get(0).get("scope"));
        assertEquals("user", groups(off).get(1).get("scope"));
        assertEquals(0, items(groups(off).get(1)).size());

        MemoryController none = new MemoryController(HarnessEngine.of(workspace.toString(), null)
                .sessionProvider((id, parentId, create) -> InMemoryAgentSession.of(id)).build());
        assertEquals(Boolean.FALSE, none.list().getData().get("enabled"), "没装配记忆扩展");
    }

    @Test
    void countLinesIgnoresBlankLines() {
        assertEquals(0, MemoryController.countLines(null));
        assertEquals(2, MemoryController.countLines("- a\n\n- b\n"));
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> groups(Result<Map<String, Object>> list) {
        return (List<Map<String, Object>>) list.getData().get("groups");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> index(Map<String, Object> group) {
        return (Map<String, Object>) group.get("index");
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> items(Map<String, Object> group) {
        return (List<Map<String, Object>>) group.get("items");
    }

    @Test
    void fileNameOfKeepsSafeCharacters() {
        assertEquals("Java-项目规约.md", MemoryController.fileNameOf("Java 项目规约"));
        assertEquals("a.md", MemoryController.fileNameOf("a.md"));
        assertNull(MemoryController.fileNameOf("///"));
        assertFalse(MemoryController.isValidPath(".hidden.md"));
        assertFalse(MemoryController.isValidPath("a.txt"));
        assertTrue(MemoryController.isValidPath("MEMORY.md"));
    }
}

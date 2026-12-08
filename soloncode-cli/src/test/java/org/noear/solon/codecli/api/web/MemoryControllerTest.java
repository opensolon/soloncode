package org.noear.solon.codecli.api.web;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.noear.solon.ai.agent.session.InMemoryAgentSession;
import org.noear.solon.ai.harness.HarnessEngine;
import org.noear.solon.ai.harness.extension.memory.MemoryExtension;
import org.noear.solon.ai.mount.source.InMemoryMountSource;
import org.noear.solon.core.handle.Result;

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

        Result<List<Map<String, Object>>> list = c.list();
        assertEquals(200, list.getCode());
        assertEquals(2, list.getData().size());
        assertEquals("workspace:MEMORY.md", list.getData().get(0).get("key"));
        assertEquals("index", list.getData().get(0).get("type"));
        Map<String, Object> jdk8 = list.getData().get(1);
        assertEquals("workspace:jdk8.md", jdk8.get("key"));
        assertEquals("jdk8", jdk8.get("name"));
        assertEquals("只用 Java 8", jdk8.get("description"));
        assertEquals("project", jdk8.get("type"));

        Result<Map<String, Object>> got = c.get("workspace:jdk8.md");
        assertEquals(200, got.getCode());
        assertTrue(String.valueOf(got.getData().get("content")).contains("不要用 var。"));

        // 新建到跨项目目录：文件名由名字生成，并在该目录的 MEMORY.md 加一行
        String text = "---\nname: terse\ndescription: 回答要简短\nmetadata:\n  type: feedback\n---\n不要结尾总结。";
        Result<Map<String, Object>> saved = c.save(null, "terse answers", text, "user");
        assertEquals(200, saved.getCode(), saved.getDescription());
        assertEquals("user:terse-answers.md", saved.getData().get("key"));
        assertEquals(text + "\n", user.readStringOrNull("terse-answers.md"));
        assertEquals("- [terse-answers](terse-answers.md) — 回答要简短\n", user.readStringOrNull("MEMORY.md"));
        assertNotEquals(200, c.save(null, "terse answers", text, "user").getCode(), "同名不覆盖");

        // 覆盖已有条目
        assertEquals(200, c.save("workspace:jdk8.md", null, "---\nname: jdk8\ndescription: 只用 Java 8\n---\n改了", null).getCode());
        assertTrue(project.readStringOrNull("jdk8.md").endsWith("改了\n"));

        // 删除：文件与索引行一起去掉
        assertEquals(200, c.remove("workspace:jdk8.md").getCode());
        assertNull(project.stat("jdk8.md"));
        assertEquals("\n", project.readStringOrNull("MEMORY.md"));

        // 非法标识
        assertNotEquals(200, c.get("workspace:../x.md").getCode());
        assertNotEquals(200, c.get("nope").getCode());
        assertNotEquals(200, c.remove("workspace:a/b.md").getCode());

        Result<Integer> cleared = c.clear();
        assertEquals(200, cleared.getCode());
        assertEquals(3, cleared.getData().intValue()); // project MEMORY.md + user terse-answers.md + user MEMORY.md
        assertEquals(0, c.list().getData().size());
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

package org.noear.solon.codecli.api.web.settings;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.noear.snack4.ONode;
import org.noear.solon.ai.harness.HarnessEngine;
import org.noear.solon.ai.harness.agent.TaskTalent;
import org.noear.solon.codecli.config.entity.GeneralGroupDo;
import org.noear.solon.codecli.session.SessionManager;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 「通用 - 功能开关 - Task 子代理任务异步机制」（general.taskAsyncEnabled）全链路测试。
 *
 * <p>语义：子代理为必选能力（旧版 general.subagentEnabled 已删）；本开关只控制后台并行
 * （task_start / task_wait / task_stop），关闭后只能用同步的 task 逐个委派。默认开启。
 * 同批把 Bash 异步机制（general.bashAsyncEnabled）的默认值改为开启。</p>
 */
public class TaskAsyncEnabledSettingsTest {

    @TempDir
    Path tempDir;

    @Test
    @DisplayName("实体：Task 异步与 Bash 异步默认都开启；旧配置残留的 subagentEnabled 键被忽略")
    void entityDefaults() {
        GeneralGroupDo g = new GeneralGroupDo();
        assertTrue(g.isTaskAsyncEnabled());
        assertTrue(g.isBashAsyncEnabled());

        GeneralGroupDo legacy = new GeneralGroupDo();
        ONode.ofJson("{\"subagentEnabled\":false,\"hitlEnabled\":true}").bindTo(legacy);
        assertTrue(legacy.isTaskAsyncEnabled(), "旧的子代理总开关不迁移成任何设置");
        assertTrue(legacy.isHitlEnabled(), "同组其它键照常绑定");
        assertFalse(ONode.ofBean(legacy).toJson().contains("subagentEnabled"), "保存时不再写回旧键");

        GeneralGroupDo off = new GeneralGroupDo();
        ONode.ofJson("{\"taskAsyncEnabled\":false,\"bashAsyncEnabled\":false}").bindTo(off);
        assertFalse(off.isTaskAsyncEnabled());
        assertFalse(off.isBashAsyncEnabled(), "显式关闭的旧配置保持关闭");
    }

    @Test
    @DisplayName("运行期：下发到引擎后只留同步 task，重新开启后四个工具都回来")
    void applyToEngineAtRuntime() throws Exception {
        Path workspace = Files.createDirectories(tempDir.resolve("ws"));
        HarnessEngine engine = HarnessEngine.of(workspace.toString(), ".soloncode/")
                .sessionProvider(new SessionManager(workspace.toString()))
                .build();
        assertTrue(engine.isTaskAsyncEnabled());

        engine.setTaskAsyncEnabled(false);
        assertEquals("[task]", toolNames(engine.getTaskTalent()));
        assertTrue(engine.getTaskTalent().isEnabled(), "子代理本身仍可用");

        engine.setTaskAsyncEnabled(true);
        assertEquals("[task, task_start, task_stop, task_wait]", toolNames(engine.getTaskTalent()));
    }

    @Test
    @DisplayName("接线：构建期带上、保存后热下发、copyGeneral 带上；不再引用 subagentEnabled")
    void wiring() throws IOException {
        String manager = javaSource("workspace/WorkspaceManager.java");
        assertTrue(manager.contains(".taskAsyncEnabled(wsSettings.getGeneral().isTaskAsyncEnabled())"));
        assertFalse(manager.contains("subagentEnabled("));

        String controller = javaSource("api/web/settings/WebSettingsController.java");
        assertTrue(controller.contains("engine.setTaskAsyncEnabled(g.isTaskAsyncEnabled());"));
        assertFalse(controller.contains("setSubagentEnabled("));

        String settings = javaSource("config/AgentSettings.java");
        assertTrue(settings.contains("target.setTaskAsyncEnabled(source.isTaskAsyncEnabled());"),
                "copyGeneral 必须带上，否则其它工作区 reloadInPlace 后拿不到新值");
    }

    @Test
    @DisplayName("前端：功能开关改为 Task 子智能体任务异步机制；Bash 异步缺键时显示为开启")
    void frontend() throws IOException {
        String html = resourceText("/static/web.html");
        assertTrue(html.contains("id=\"generalTaskAsyncEnabled\""));
        assertTrue(html.contains("data-i18n=\"general.features.taskAsyncName\""));
        assertFalse(html.contains("generalSubagentEnabled"));
        assertFalse(html.contains("general.features.subagent"));

        String js = resourceText("/static/js/settings/settings-general.js");
        assertTrue(js.contains("taskAsyncEnabled: $('#generalTaskAsyncEnabled').is(':checked')"));
        assertTrue(js.contains("d.taskAsyncEnabled !== false"));
        assertTrue(js.contains("d.bashAsyncEnabled !== false"), "Bash 异步缺键时按默认开启显示");
        assertFalse(js.contains("subagentEnabled"), "保存体不能再带旧键");
    }

    @Test
    @DisplayName("i18n：22 个语言包都有新键、已删旧键")
    void i18n() throws IOException {
        File dir = new File("src/main/resources/static/i18n");
        File[] files = dir.listFiles((d, n) -> n.endsWith(".json"));
        assertTrue(files != null && files.length == 22, "i18n 语言包数量应为 22");
        for (File f : files) {
            String txt = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            ONode.ofJson(txt);
            assertTrue(txt.contains("\"general.features.taskAsyncName\""), f.getName());
            assertTrue(txt.contains("\"general.features.taskAsyncDesc\""), f.getName());
            assertFalse(txt.contains("\"general.features.subagentName\""), f.getName());
            assertFalse(txt.contains("\"general.features.subagentDesc\""), f.getName());
        }

        String zh = resourceText("/static/i18n/zh-CN.json");
        assertTrue(zh.contains("\"general.features.taskAsyncName\": \"Task 子智能体任务异步机制\""));
        assertFalse(zh.contains("一般没必要"), "Bash 异步已默认开启，描述不能再劝关");
    }

    private static String toolNames(TaskTalent talent) {
        List<String> names = new ArrayList<>();
        talent.getTools(null).forEach(t -> names.add(t.name()));
        Collections.sort(names);
        return names.toString();
    }

    /** 读主源码（java 文件不在 classpath，按 user.dir 相对定位） */
    private String javaSource(String relative) throws IOException {
        Path p = Paths.get("src/main/java/org/noear/solon/codecli", relative);
        if (!Files.exists(p)) {
            throw new IOException("source not found: " + p.toAbsolutePath());
        }
        return new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
    }

    private String resourceText(String path) throws IOException {
        try (InputStream in = TaskAsyncEnabledSettingsTest.class.getResourceAsStream(path)) {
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
}

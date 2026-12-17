package org.noear.solon.codecli.api.web.settings;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.noear.solon.ai.agent.session.InMemoryAgentSession;
import org.noear.solon.ai.harness.HarnessEngine;
import org.noear.solon.ai.harness.agent.TaskTalent;
import org.noear.solon.ai.chat.ChatConfig;
import org.noear.solon.ai.chat.talent.Talent;
import org.noear.solon.core.util.RankEntity;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collection;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 工具权限里的 task（子代理任务）全链路契约。
 *
 * <p>位置规则（用户定论）：</p>
 * <ul>
 *   <li>「设置 / 通用 / 工具权限」<b>有</b> task —— 关掉它就是关掉整个子代理委派（引擎全局
 *       {@code disallowedTools} 命中 task，主代理不装配 TaskTalent，四个 task 系工具全部消失）；</li>
 *   <li>「智能体编辑」的工具列表<b>没有</b> task —— 子代理不能再委派（只允许一层），
 *       给智能体可选 task 会误导。</li>
 * </ul>
 */
public class TaskToolPermissionTest {

    @TempDir
    Path tempDir;

    @Test
    @DisplayName("引擎：全局禁用 task 后主代理不再装配 TaskTalent（不是只藏工具，是整个 Talent 不挂）")
    void disallowingTaskRemovesTaskTalentFromMainAgent() throws Exception {
        assertTrue(taskTalentNames(true).contains("TaskTalent"),
                "默认主代理必须装配 TaskTalent，否则下面的断言没有意义");
        assertFalse(taskTalentNames(false).contains("TaskTalent"),
                "全局禁用 task 后主代理不能挂 TaskTalent（四个 task 系工具会一并消失）");
    }

    @Test
    @DisplayName("引擎：全局禁用 task 与 taskEnabled 总开关是两条独立路径，效果一致")
    void disallowedTaskMatchesTaskEnabledSwitch() throws Exception {
        // 关总开关：TaskTalent 仍挂着但处于停用
        HarnessEngine off = newEngine(Collections.emptyList(), false);
        assertFalse(off.isTaskEnabled());
        assertFalse(off.getTaskTalent().isEnabled());

        // 全局禁用 task：TaskTalent 根本不挂（走工具权限这条路）
        assertFalse(taskTalentNames(false).contains("TaskTalent"));
    }

    @Test
    @DisplayName("前端：全局工具权限有 task 项，智能体编辑的工具列表没有")
    void frontendPlacement() throws IOException {
        String permissionJs = resourceText("/static/js/settings/settings-permission.js");
        assertTrue(permissionJs.contains("{ id: 'task', name: 'task'"),
                "设置 / 工具权限必须提供 task 开关，否则用户没有办法关掉子代理委派");
        assertTrue(permissionJs.contains("permission.tool.task"),
                "task 项要有自己的文案键，不能复用 todo");

        String agentsJs = resourceText("/static/js/management/management-agents.js");
        assertFalse(agentsJs.contains("{ id: 'task'"),
                "智能体编辑的工具列表不能有 task：子代理不能再委派（只允许一层）");
        assertFalse(agentsJs.contains("agents.tool.task"));
    }

    @Test
    @DisplayName("i18n：22 个语言包都有 permission.tool.task，且非空")
    void toolTaskLabelExistsInEveryLocale() throws IOException {
        File dir = new File("src/main/resources/static/i18n");
        File[] files = dir.listFiles((d, n) -> n.endsWith(".json"));
        assertTrue(files != null && files.length == 22, "i18n 语言包数量应为 22");
        for (File f : files) {
            String txt = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            assertTrue(txt.contains("\"permission.tool.task\":"),
                    f.getName() + " 缺少 permission.tool.task，工具权限里的 task 会显示裸 key");
            assertFalse(txt.contains("\"permission.tool.task\": \"\""),
                    f.getName() + " 的 permission.tool.task 不能为空");
        }

        String zh = resourceText("/static/i18n/zh-CN.json");
        assertTrue(zh.contains("\"permission.tool.task\": \"子智能体任务委派\""));
    }

    @Test
    @DisplayName("接线：工具权限保存后经 toolPermissionReset 热下发，无需重启")
    void wiring() throws IOException {
        String controller = javaSource("api/web/settings/WebSettingsController.java");
        assertTrue(controller.contains("engine.toolPermissionReset(p.getTools(), p.getDisallowedTools());"),
                "工具权限必须走 toolPermissionReset 重建主代理，task 才会即时失效");
        assertTrue(controller.contains("applyPermissionToAllEngines("),
                "保存后要广播到所有已加载工作区");
    }

    // ---------- helpers ----------

    private HarnessEngine newEngine(List<String> disallowedTools, boolean taskEnabled) {
        ChatConfig main = new ChatConfig();
        main.setName("main");
        main.setModel("m-main");
        main.setApiUrl("https://example.invalid/v1");
        main.setApiKey("k");

        // taskEnabled 走构建期：运行期 setter 受 runtimeMutable 约束，而本用例要的正是构建期配置
        return HarnessEngine.of(tempDir.toString(), null)
                .sessionProvider((id, parentId, c) -> InMemoryAgentSession.of(id))
                .modelAdd(main).defaultModel("main")
                .toolsAdd(Collections.singletonList("**"))
                .disallowedToolsAdd(disallowedTools)
                .taskEnabled(taskEnabled)
                .build();
    }

    /** 主代理实际装配到的 Talent 名（task 被全局禁用时 TaskTalent 不在其中） */
    private List<String> taskTalentNames(boolean taskAllowed) throws Exception {
        HarnessEngine engine = taskAllowed
                ? newEngine(Collections.emptyList(), true)
                : newEngine(Collections.singletonList("task"), true);

        java.util.List<String> names = new java.util.ArrayList<>();
        for (RankEntity<Talent> item : engine.getMainAgent().getConfig()
                .getDefaultOptions().getModelOptions().talents()) {
            if (item != null && item.target != null) {
                names.add(item.target.getClass().getSimpleName());
            }
        }
        return names;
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
        try (InputStream in = TaskToolPermissionTest.class.getResourceAsStream(path)) {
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

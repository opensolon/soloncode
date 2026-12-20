package org.noear.solon.codecli.api.web.settings;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.noear.snack4.ONode;
import org.noear.solon.ai.harness.HarnessEngine;
import org.noear.solon.ai.mount.source.FileMountSource;
import org.noear.solon.ai.mount.Mount;
import org.noear.solon.ai.mount.MountType;
import org.noear.solon.codecli.config.AgentSettings;
import org.noear.solon.codecli.util.MountPathUtil;
import org.noear.solon.codecli.workspace.WorkspaceContext;
import org.noear.solon.codecli.workspace.WorkspaceMeta;
import org.noear.solon.core.handle.Result;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class AgentSettingsControllerTest {
    @TempDir
    Path tempDir;

    private String oldUserHome;
    private String oldUserDir;
    private HarnessEngine engine;
    private AgentSettingsController controller;

    @BeforeEach
    void setUp() throws Exception {
        oldUserHome = System.getProperty("user.home");
        oldUserDir = System.getProperty("user.dir");

        Path workspace = tempDir.resolve("workspace");
        System.setProperty("user.home", tempDir.resolve("home").toString());
        System.setProperty("user.dir", workspace.toString());

        engine = HarnessEngine.of(workspace.toString(), ".soloncode/")
                .sessionProvider(new org.noear.solon.codecli.session.SessionManager(workspace.toString()))
                .mountAdd(Mount.builder().alias(AgentSettingsController.USER_ALIAS).type(MountType.AGENTS)
                        .source(FileMountSource.of(MountPathUtil.resolve("~/.soloncode/agents/", workspace.toString()))).primary(true).build())
                .mountAdd(Mount.builder().alias(AgentSettingsController.WORKSPACE_ALIAS).type(MountType.AGENTS)
                        .source(FileMountSource.of(MountPathUtil.resolve("./.soloncode/agents/", workspace.toString()))).primary(true).build())
                .build();

        /* 多工作区改造后，控制器不再构造注入引擎，而是经 currentContext() 按当前工作区动态取。
         * 单测里不能真建 WorkspaceManager（它依赖 Solon 容器，JobManager 静态初始化会失败），
         * 改为直接给出一个只带 engine 的轻量上下文 —— 智能体课题只用到 engine()。 */
        WorkspaceMeta meta = new WorkspaceMeta("default", "workspace", workspace.toString(),
                System.currentTimeMillis(), true);
        final WorkspaceContext wctx = new WorkspaceContext(meta, engine,
                null, null, null, null, null, null, new AgentSettings());

        controller = new AgentSettingsController(null) {
            @Override
            public WorkspaceContext currentContext() {
                return wctx;
            }
        };
    }

    @AfterEach
    void tearDown() {
        System.setProperty("user.home", oldUserHome);
        System.setProperty("user.dir", oldUserDir);
    }

    @Test
    void addGetAndRemoveWorkspaceAgent() throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "backend-dev");
        body.put("scope", "workspace");
        body.put("description", "backend expert");
        body.put("tools", Arrays.asList("read", "edit"));
        body.put("systemPrompt", "Do backend work.");

        Result added = controller.agentsAdd(ONode.ofBean(body).toJson());
        assertEquals(200, added.getCode());

        Path file = java.nio.file.Paths.get(engine.getWorkspace(), ".soloncode/agents/backend-dev.md").toAbsolutePath().normalize();
        assertTrue(Files.exists(file));
        String markdown = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        assertTrue(markdown.contains("name: \"backend-dev\""));
        assertTrue(markdown.contains("description: \"backend expert\""));
        assertTrue(markdown.contains("tools: [\"read\",\"edit\"]"));
        assertFalse(markdown.contains("disallowedTools"));
        assertFalse(markdown.contains("maxTurns"));
        assertTrue(markdown.endsWith("Do backend work.\n"));

        Result detail = controller.agentsGet("backend-dev", "workspace");
        assertEquals(200, detail.getCode());
        String detailJson = ONode.ofBean(detail.getData()).toJson();
        assertTrue(detailJson.contains("backend expert"));
        assertTrue(detailJson.contains("Do backend work."));
        assertFalse(detailJson.contains("markdown"));

        Result removed = controller.agentsRemove(json("name", "backend-dev", "scope", "workspace"));
        assertEquals(200, removed.getCode());
        assertFalse(Files.exists(file));
    }

    @Test
    void agentMcpPermissionRoundTrips() throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "mcp-agent");
        body.put("scope", "workspace");
        body.put("description", "MCP assistant");
        body.put("tools", Arrays.asList("read", "mcp"));
        body.put("systemPrompt", "Use MCP tools.");
        assertEquals(200, controller.agentsAdd(ONode.ofBean(body).toJson()).getCode());
        Path file = java.nio.file.Paths.get(engine.getWorkspace(), ".soloncode/agents/mcp-agent.md").toAbsolutePath().normalize();
        assertTrue(new String(Files.readAllBytes(file), StandardCharsets.UTF_8).contains("tools: [\"read\",\"mcp\"]"));
        Result detail = controller.agentsGet("mcp-agent", "workspace");
        assertEquals(200, detail.getCode());
        assertTrue(ONode.ofBean(detail.getData()).toJson().contains("\"mcp\""));
        body.put("tools", Arrays.asList("read"));
        body.put("originalName", "mcp-agent");
        body.put("originalScope", "workspace");
        assertEquals(200, controller.agentsUpdate(ONode.ofBean(body).toJson()).getCode());
        assertFalse(new String(Files.readAllBytes(file), StandardCharsets.UTF_8).contains("\"mcp\""));
    }

    @Test
    void rejectInvalidNameAndMissingFormFields() {
        Result invalidName = controller.agentsAdd(formJson("../bad", "user", "bad", "bad"));
        assertNotEquals(200, invalidName.getCode());

        Result missingDescription = controller.agentsAdd(formJson("good", "user", "", "prompt"));
        assertNotEquals(200, missingDescription.getCode());

        Result missingPrompt = controller.agentsAdd(formJson("good", "user", "description", ""));
        assertNotEquals(200, missingPrompt.getCode());
    }

    @Test
    void updatePreservesAdvancedFrontMatter() throws Exception {
        Path root = java.nio.file.Paths.get(engine.getWorkspace(), ".soloncode/agents").toAbsolutePath().normalize();
        Files.createDirectories(root);
        Path file = root.resolve("advanced.md");
        String original = "---\n"
                + "name: \"advanced\"\n"
                + "description: \"old\"\n"
                + "tools: [\"read\"]\n"
                + "model: \"coder\"\n"
                + "hidden: true\n"
                + "hooks:\n  before: \"check\"\n"
                + "---\n\nOld prompt.\n";
        Files.write(file, original.getBytes(StandardCharsets.UTF_8));

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "advanced");
        body.put("scope", "workspace");
        body.put("originalName", "advanced");
        body.put("originalScope", "workspace");
        body.put("description", "new description");
        body.put("tools", Arrays.asList("read", "grep"));
        body.put("systemPrompt", "New prompt.");

        Result updated = controller.agentsUpdate(ONode.ofBean(body).toJson());
        assertEquals(200, updated.getCode());
        String markdown = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        assertTrue(markdown.contains("description: \"new description\""));
        assertTrue(markdown.contains("tools: [\"read\",\"grep\"]"));
        assertTrue(markdown.contains("model: \"coder\""));
        assertTrue(markdown.contains("hidden: true"));
        assertTrue(markdown.contains("hooks:\n  before: \"check\""));
        assertTrue(markdown.endsWith("New prompt.\n"));
    }

    @Test
    void emptyToolsMeansNoToolPermission() throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "text-only");
        body.put("scope", "workspace");
        body.put("description", "text only");
        body.put("tools", java.util.Collections.emptyList());
        body.put("systemPrompt", "Answer with text.");

        assertEquals(200, controller.agentsAdd(ONode.ofBean(body).toJson()).getCode());
        Path file = java.nio.file.Paths.get(engine.getWorkspace(), ".soloncode/agents/text-only.md").toAbsolutePath().normalize();
        String markdown = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        assertTrue(markdown.contains("tools: []"));
    }

    @Test
    void invalidAgentCanBeOpenedAndRepaired() throws Exception {
        Path root = java.nio.file.Paths.get(engine.getWorkspace(), ".soloncode/agents").toAbsolutePath().normalize();
        Files.createDirectories(root);
        Path file = root.resolve("broken.md");
        Files.write(file, "---\nname: other\n---\n\nRecover this prompt.\n".getBytes(StandardCharsets.UTF_8));

        Result detail = controller.agentsGet("broken", "workspace");
        assertEquals(200, detail.getCode());
        String detailJson = ONode.ofBean(detail.getData()).toJson();
        assertTrue(detailJson.contains("\"valid\":false"));
        assertTrue(detailJson.contains("Recover this prompt."));

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "broken");
        body.put("scope", "workspace");
        body.put("originalName", "broken");
        body.put("originalScope", "workspace");
        body.put("description", "repaired");
        body.put("tools", Arrays.asList("read"));
        body.put("systemPrompt", "Repaired prompt.");
        assertEquals(200, controller.agentsUpdate(ONode.ofBean(body).toJson()).getCode());
        assertTrue(new String(Files.readAllBytes(file), StandardCharsets.UTF_8).contains("name: \"broken\""));
    }

    @Test
    void listMarksWorkspaceOverrideAsEffective() throws Exception {
        Path userRoot = tempDir.resolve("home/.soloncode/agents");
        Path workspaceRoot = tempDir.resolve("workspace/.soloncode/agents");
        Files.createDirectories(userRoot);
        Files.createDirectories(workspaceRoot);
        String user = "---\nname: same\ndescription: user\ntools: [\"read\"]\n---\n\nUser.\n";
        String workspace = "---\nname: same\ndescription: workspace\ntools: [\"grep\"]\n---\n\nWorkspace.\n";
        Files.write(userRoot.resolve("same.md"), user.getBytes(StandardCharsets.UTF_8));
        Files.write(workspaceRoot.resolve("same.md"), workspace.getBytes(StandardCharsets.UTF_8));

        String json = ONode.ofBean(controller.agentsList(false, null).getData()).toJson();
        assertFalse(json.contains("\"overriddenBy\""));
        assertTrue(json.contains("\"overridesUser\":true"));
    }

    @Test
    void listShowsOnlyEffectiveDefinitionAndWorkspaceBadgeSource() throws Exception {
        Path userRoot = tempDir.resolve("home/.soloncode/agents");
        Path workspaceRoot = tempDir.resolve("workspace/.soloncode/agents");
        Files.createDirectories(userRoot);
        Files.createDirectories(workspaceRoot);
        String user = "---\nname: general\ndescription: user override\ntools: [\"read\"]\n---\n\nUser.\n";
        String workspace = "---\nname: workspace-only\ndescription: workspace\ntools: [\"grep\"]\n---\n\nWorkspace.\n";
        Files.write(userRoot.resolve("general.md"), user.getBytes(StandardCharsets.UTF_8));
        Files.write(workspaceRoot.resolve("workspace-only.md"), workspace.getBytes(StandardCharsets.UTF_8));

        String json = ONode.ofBean(controller.agentsList(false, null).getData()).toJson();
        assertTrue(json.contains("user override"));
        assertTrue(json.contains("workspace-only"));
        assertFalse(json.contains("\"scope\":\"builtin\""));
        assertFalse(json.contains("\"sourceScope\":\"builtin\""));
        assertTrue(json.contains("\"sourceScope\":\"user\""));
        assertFalse(json.contains("当前生效"));
    }

    @Test
    void listHidesEffectiveAgentWhenHiddenIsTrue() throws Exception {
        Path userRoot = tempDir.resolve("home/.soloncode/agents");
        Path workspaceRoot = tempDir.resolve("workspace/.soloncode/agents");
        Files.createDirectories(userRoot);
        Files.createDirectories(workspaceRoot);
        String visible = "---\nname: visible-agent\ndescription: visible\ntools: [\"read\"]\nhidden: false\n---\n\nVisible.\n";
        String hidden = "---\nname: hidden-agent\ndescription: hidden\ntools: [\"read\"]\nhidden: true\n---\n\nHidden.\n";
        Files.write(userRoot.resolve("visible-agent.md"), visible.getBytes(StandardCharsets.UTF_8));
        Files.write(workspaceRoot.resolve("hidden-agent.md"), hidden.getBytes(StandardCharsets.UTF_8));

        // 默认（自动化任务选择器等既有消费方）：隐藏项不返回
        String json = ONode.ofBean(controller.agentsList(false, null).getData()).toJson();
        assertTrue(json.contains("visible-agent"));
        assertFalse(json.contains("hidden-agent"));

        // includeHidden=true（设置面板）：隐藏项返回、携带 hidden 标记、排在末尾
        Result included = controller.agentsList(true, null);
        assertEquals(200, included.getCode());
        String full = ONode.ofBean(included.getData()).toJson();
        assertTrue(full.contains("visible-agent"));
        assertTrue(full.contains("hidden-agent"));
        assertTrue(full.contains("\"hidden\":true"));
        int visibleIdx = full.indexOf("visible-agent");
        int hiddenIdx = full.indexOf("hidden-agent");
        assertTrue(visibleIdx >= 0 && hiddenIdx > visibleIdx, "hidden agent should sort after visible agent");
    }

    @Test
    void editingBuiltinCreatesUserOverride() throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "general");
        body.put("scope", "user");
        body.put("sourceName", "general");
        body.put("sourceScope", "user");
        body.put("sourceBuiltin", true);
        body.put("description", "custom general");
        body.put("tools", Arrays.asList("read"));
        body.put("systemPrompt", "Custom general prompt.");

        assertEquals(200, controller.agentsAdd(ONode.ofBean(body).toJson()).getCode());
        Path file = tempDir.resolve("home/.soloncode/agents/general.md");
        assertTrue(Files.exists(file));
        assertTrue(new String(Files.readAllBytes(file), StandardCharsets.UTF_8).contains("custom general"));
    }

    @Test
    void editingWorkspaceAgentCanMoveToUserScope() throws Exception {
        Map<String, Object> add = new LinkedHashMap<>();
        add.put("name", "move-agent");
        add.put("scope", "workspace");
        add.put("description", "old");
        add.put("tools", Arrays.asList("read"));
        add.put("systemPrompt", "old prompt");
        assertEquals(200, controller.agentsAdd(ONode.ofBean(add).toJson()).getCode());

        Map<String, Object> update = new LinkedHashMap<>();
        update.put("name", "move-agent");
        update.put("scope", "user");
        update.put("originalName", "move-agent");
        update.put("originalScope", "workspace");
        update.put("description", "new");
        update.put("tools", Arrays.asList("grep"));
        update.put("systemPrompt", "new prompt");
        assertEquals(200, controller.agentsUpdate(ONode.ofBean(update).toJson()).getCode());
        assertTrue(Files.exists(tempDir.resolve("home/.soloncode/agents/move-agent.md")));
        assertFalse(Files.exists(tempDir.resolve("workspace/.soloncode/agents/move-agent.md")));
    }
    @Test
    void builtinStillReadableAfterOverrideFileExists() throws Exception {
        Path root = java.nio.file.Paths.get(engine.getWorkspace(), ".soloncode/agents").toAbsolutePath().normalize();
        Files.createDirectories(root);
        Files.write(root.resolve("general.md"), "---\nname: general\ndescription: override\ntools: [\"read\"]\n---\n\nOverride.\n".getBytes(StandardCharsets.UTF_8));
        engine.getAgentCatalog().refreshByMount(AgentSettingsController.WORKSPACE_ALIAS);

        Result builtin = controller.agentsGet("general", "user");
        assertEquals(200, builtin.getCode());
        assertFalse(ONode.ofBean(builtin.getData()).toJson().contains("Override."));
    }


    @Test
    void toggleWorkspaceAgentPersistsEnabledState() throws Exception {
        Path root = tempDir.resolve("workspace/.soloncode/agents");
        Files.createDirectories(root);
        Path file = root.resolve("toggle-agent.md");
        Files.write(file, "---\nname: toggle-agent\ndescription: toggle\ntools: [\"read\"]\n---\n\nPrompt.\n".getBytes(StandardCharsets.UTF_8));

        Result disabled = controller.agentsToggle(json("name", "toggle-agent", "scope", "workspace", "enabled", "false"));
        assertEquals(200, disabled.getCode());
        String markdown = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        assertTrue(markdown.contains("enabled: false"));
        assertTrue(ONode.ofBean(controller.agentsList(false, null).getData()).toJson().contains("\"enabled\":false"));

        Result enabled = controller.agentsToggle(json("name", "toggle-agent", "scope", "workspace", "enabled", "true"));
        assertEquals(200, enabled.getCode());
        markdown = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        assertTrue(markdown.contains("enabled: true"));
        assertFalse(markdown.contains("enabled: false"));
    }

    @Test
    void toggleBuiltinCreatesUserOverride() throws Exception {
        Result disabled = controller.agentsToggle(json("name", "general", "scope", "user", "enabled", "false"));
        assertEquals(200, disabled.getCode());
        Path file = tempDir.resolve("home/.soloncode/agents/general.md");
        assertTrue(Files.exists(file));
        assertTrue(new String(Files.readAllBytes(file), StandardCharsets.UTF_8).contains("enabled: false"));
    }

    @Test
    void hideAndUnhideWorkspaceAgent() throws Exception {
        Path root = tempDir.resolve("workspace/.soloncode/agents");
        Files.createDirectories(root);
        Path file = root.resolve("hide-agent.md");
        Files.write(file, "---\nname: hide-agent\ndescription: hide\ntools: [\"read\"]\n---\n\nPrompt.\n".getBytes(StandardCharsets.UTF_8));

        Result hidden = controller.agentsHide(json("name", "hide-agent", "scope", "workspace", "hidden", "true"));
        assertEquals(200, hidden.getCode());
        String markdown = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        assertTrue(markdown.contains("hidden: true"));
        assertFalse(ONode.ofBean(controller.agentsList(false, null).getData()).toJson().contains("hide-agent"));
        assertTrue(ONode.ofBean(controller.agentsList(true, null).getData()).toJson().contains("hide-agent"));

        Result unhidden = controller.agentsHide(json("name", "hide-agent", "scope", "workspace", "hidden", "false"));
        assertEquals(200, unhidden.getCode());
        markdown = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        assertTrue(markdown.contains("hidden: false"));
        assertFalse(markdown.contains("hidden: true"));
        assertTrue(ONode.ofBean(controller.agentsList(false, null).getData()).toJson().contains("hide-agent"));
    }

    @Test
    void hideBuiltinCreatesUserOverride() throws Exception {
        Result hidden = controller.agentsHide(json("name", "general", "scope", "user", "hidden", "true"));
        assertEquals(200, hidden.getCode());
        Path file = tempDir.resolve("home/.soloncode/agents/general.md");
        assertTrue(Files.exists(file));
        String markdown = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        assertTrue(markdown.contains("hidden: true"));
        assertTrue(markdown.contains("\"general\"")); // 内置定义 name 为 JSON 引号风格
    }

    @Test
    void hideRejectsBrokenMarkdownWithoutTouchingFile() throws Exception {
        Path root = tempDir.resolve("workspace/.soloncode/agents");
        Files.createDirectories(root);
        Path file = root.resolve("broken-hide.md");
        String original = "---\nname: broken-hide\n description broken yaml: [[\n";
        Files.write(file, original.getBytes(StandardCharsets.UTF_8));

        Result result = controller.agentsHide(json("name", "broken-hide", "scope", "workspace", "hidden", "true"));
        assertNotEquals(200, result.getCode());
        // 原子性：失败时原文件字节不变
        assertEquals(original, new String(Files.readAllBytes(file), StandardCharsets.UTF_8));
    }

    @Test
    void automationListStaysFilteredWithoutIncludeHidden() throws Exception {
        Path root = tempDir.resolve("workspace/.soloncode/agents");
        Files.createDirectories(root);
        Files.write(root.resolve("auto-hidden.md"),
                "---\nname: auto-hidden\ndescription: auto\ntools: [\"read\"]\nhidden: true\n---\n\nHidden.\n".getBytes(StandardCharsets.UTF_8));

        // 固化默认过滤语义：自动化任务选择器等既有消费方依赖不含隐藏项的默认列表
        Result def = controller.agentsList(false, null);
        assertEquals(200, def.getCode());
        assertFalse(ONode.ofBean(def.getData()).toJson().contains("auto-hidden"));
    }

    /**
     * 内置智能体的列表描述按界面语言（不传时用引擎语言，即默认中文）
     */
    @Test
    void builtinAgentDescriptionFollowsUiLocale() {
        String en = descriptionOf(controller.agentsList(false, "en"), "explore");
        assertTrue(en.startsWith("Exploration expert"), en);

        String def = descriptionOf(controller.agentsList(false, null), "explore");
        assertFalse(def.startsWith("Exploration expert"), def);
        assertEquals(def, descriptionOf(controller.agentsList(false, "zh-CN"), "explore"));
    }

    @SuppressWarnings("unchecked")
    private static String descriptionOf(Result result, String name) {
        assertEquals(200, result.getCode());
        for (Map<String, Object> item : (List<Map<String, Object>>) result.getData()) {
            if (name.equals(item.get("name"))) {
                return String.valueOf(item.get("description"));
            }
        }
        throw new AssertionError("agent not listed: " + name);
    }

    @Test
    void rejectOversizedDescription() {
        char[] chars = new char[1001];
        Arrays.fill(chars, 'a');
        Result result = controller.agentsAdd(formJson("large", "workspace", new String(chars), "prompt"));
        assertNotEquals(200, result.getCode());
    }

    @Test
    void builtinAgentUsesUserScopeButCannotBeRemovedWithoutOverride() {
        Result detail = controller.agentsGet("general", "user");
        assertEquals(200, detail.getCode());
        String detailJson = ONode.ofBean(detail.getData()).toJson();
        assertTrue(detailJson.contains("general"));
        assertTrue(detailJson.contains("systemPrompt"));

        Result removed = controller.agentsRemove(json("name", "general", "scope", "user"));
        assertNotEquals(200, removed.getCode());
    }

    @Test
    void addAgentWithModelWritesFrontMatterAndEchoesBack() throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "model-agent");
        body.put("scope", "workspace");
        body.put("description", "with model");
        body.put("tools", Arrays.asList("read"));
        body.put("model", "glm-4.7");
        body.put("systemPrompt", "Prompt.");

        assertEquals(200, controller.agentsAdd(ONode.ofBean(body).toJson()).getCode());
        Path file = java.nio.file.Paths.get(engine.getWorkspace(), ".soloncode/agents/model-agent.md").toAbsolutePath().normalize();
        String markdown = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        assertTrue(markdown.contains("model: \"glm-4.7\""));

        Result detail = controller.agentsGet("model-agent", "workspace");
        assertEquals(200, detail.getCode());
        assertTrue(ONode.ofBean(detail.getData()).toJson().contains("glm-4.7"));
    }

    @Test
    void emptyModelDoesNotWriteModelLine() throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "no-model");
        body.put("scope", "workspace");
        body.put("description", "no model");
        body.put("tools", Arrays.asList("read"));
        body.put("model", "");
        body.put("systemPrompt", "Prompt.");

        assertEquals(200, controller.agentsAdd(ONode.ofBean(body).toJson()).getCode());
        Path file = java.nio.file.Paths.get(engine.getWorkspace(), ".soloncode/agents/no-model.md").toAbsolutePath().normalize();
        String markdown = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        assertFalse(markdown.contains("model:"));
    }

    @Test
    void updateWithEmptyModelClearsExistingModel() throws Exception {
        Path root = java.nio.file.Paths.get(engine.getWorkspace(), ".soloncode/agents").toAbsolutePath().normalize();
        Files.createDirectories(root);
        Path file = root.resolve("clear-model.md");
        Files.write(file, ("---\nname: \"clear-model\"\ndescription: \"old\"\ntools: [\"read\"]\nmodel: \"coder\"\n---\n\nOld.\n").getBytes(StandardCharsets.UTF_8));

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "clear-model");
        body.put("scope", "workspace");
        body.put("originalName", "clear-model");
        body.put("originalScope", "workspace");
        body.put("description", "new");
        body.put("tools", Arrays.asList("read"));
        body.put("model", "");
        body.put("systemPrompt", "New.");

        assertEquals(200, controller.agentsUpdate(ONode.ofBean(body).toJson()).getCode());
        String markdown = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        assertFalse(markdown.contains("model:"));
    }

    @Test
    void addAgentWithSkillsAndMcpServersWritesFrontMatterAndEchoesBack() throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "office");
        body.put("scope", "workspace");
        body.put("description", "office work");
        body.put("tools", Arrays.asList("read", "skill", "mcp"));
        body.put("skills", Arrays.asList("@agent-skills/office", " @agent-skills/office ", "markitdown"));
        body.put("mcpServers", Arrays.asList("wps"));
        body.put("systemPrompt", "Do office work.");

        assertEquals(200, controller.agentsAdd(ONode.ofBean(body).toJson()).getCode());
        Path file = java.nio.file.Paths.get(engine.getWorkspace(), ".soloncode/agents/office.md").toAbsolutePath().normalize();
        String markdown = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        assertTrue(markdown.contains("skills: [\"@agent-skills/office\",\"markitdown\"]"), markdown);
        assertTrue(markdown.contains("mcpServers: [\"wps\"]"), markdown);

        // 引擎能解析出同样的声明
        String detailJson = ONode.ofBean(controller.agentsGet("office", "workspace").getData()).toJson();
        assertTrue(detailJson.contains("\"skills\":[\"@agent-skills/office\",\"markitdown\"]"), detailJson);
        assertTrue(detailJson.contains("\"mcpServers\":[\"wps\"]"), detailJson);
        String listJson = ONode.ofBean(controller.agentsList(false, null).getData()).toJson();
        assertTrue(listJson.contains("\"mcpServers\":[\"wps\"]"), listJson);
    }

    @Test
    void updateWithoutSelectionFieldsPreservesThem() throws Exception {
        Path root = java.nio.file.Paths.get(engine.getWorkspace(), ".soloncode/agents").toAbsolutePath().normalize();
        Files.createDirectories(root);
        Path file = root.resolve("keep-sel.md");
        Files.write(file, ("---\nname: \"keep-sel\"\ndescription: \"old\"\ntools: [\"skill\",\"mcp\"]\n"
                + "skills: [\"docx\"]\nmcpServers: [\"wps\"]\n---\n\nOld.\n").getBytes(StandardCharsets.UTF_8));

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "keep-sel");
        body.put("scope", "workspace");
        body.put("originalName", "keep-sel");
        body.put("originalScope", "workspace");
        body.put("description", "new");
        body.put("tools", Arrays.asList("skill", "mcp"));
        body.put("systemPrompt", "New.");

        assertEquals(200, controller.agentsUpdate(ONode.ofBean(body).toJson()).getCode());
        String markdown = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        assertTrue(markdown.contains("skills: [\"docx\"]"), markdown);
        assertTrue(markdown.contains("mcpServers: [\"wps\"]"), markdown);
        assertEquals(1, countOf(markdown, "skills:"));
        assertEquals(1, countOf(markdown, "mcpServers:"));
    }

    @Test
    void updateWithSelectionFieldsReplacesOrClearsThem() throws Exception {
        Path root = java.nio.file.Paths.get(engine.getWorkspace(), ".soloncode/agents").toAbsolutePath().normalize();
        Files.createDirectories(root);
        Path file = root.resolve("take-sel.md");
        Files.write(file, ("---\nname: \"take-sel\"\ndescription: \"old\"\ntools: [\"skill\",\"mcp\"]\n"
                + "skills:\n  - \"docx\"\nmcpServers: [\"wps\"]\n---\n\nOld.\n").getBytes(StandardCharsets.UTF_8));

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "take-sel");
        body.put("scope", "workspace");
        body.put("originalName", "take-sel");
        body.put("originalScope", "workspace");
        body.put("description", "new");
        body.put("tools", Arrays.asList("skill", "mcp"));
        body.put("skills", Arrays.asList("xlsx"));
        body.put("mcpServers", java.util.Collections.emptyList());
        body.put("systemPrompt", "New.");

        assertEquals(200, controller.agentsUpdate(ONode.ofBean(body).toJson()).getCode());
        String markdown = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        assertTrue(markdown.contains("skills: [\"xlsx\"]"), markdown);
        assertFalse(markdown.contains("docx"), markdown);
        assertFalse(markdown.contains("mcpServers"), markdown);
    }

    @Test
    void rejectTooManySelections() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "too-many");
        body.put("scope", "workspace");
        body.put("description", "d");
        body.put("tools", Arrays.asList("skill"));
        List<String> many = new java.util.ArrayList<>();
        for (int i = 0; i < 65; i++) many.add("s" + i);
        body.put("skills", many);
        body.put("systemPrompt", "p");
        assertNotEquals(200, controller.agentsAdd(ONode.ofBean(body).toJson()).getCode());
    }

    @Test
    void effortRoundTripsAndFollowsTakeoverRules() throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "deep");
        body.put("scope", "workspace");
        body.put("description", "d");
        body.put("tools", Arrays.asList("read"));
        body.put("effort", "high");
        body.put("systemPrompt", "p");
        assertEquals(200, controller.agentsAdd(ONode.ofBean(body).toJson()).getCode());

        Path file = java.nio.file.Paths.get(engine.getWorkspace(), ".soloncode/agents/deep.md").toAbsolutePath().normalize();
        String markdown = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        assertTrue(markdown.contains("effort: \"high\""), markdown);
        String detailJson = ONode.ofBean(controller.agentsGet("deep", "workspace").getData()).toJson();
        assertTrue(detailJson.contains("\"effort\":\"high\""), detailJson);

        // 不带 effort：保留原值
        body.remove("effort");
        body.put("originalName", "deep");
        body.put("originalScope", "workspace");
        assertEquals(200, controller.agentsUpdate(ONode.ofBean(body).toJson()).getCode());
        markdown = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        assertEquals(1, countOf(markdown, "effort:"), markdown);

        // 替换
        body.put("effort", "low");
        assertEquals(200, controller.agentsUpdate(ONode.ofBean(body).toJson()).getCode());
        markdown = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        assertTrue(markdown.contains("effort: \"low\""), markdown);
        assertEquals(1, countOf(markdown, "effort:"), markdown);

        // auto / 空串：清除
        body.put("effort", "auto");
        assertEquals(200, controller.agentsUpdate(ONode.ofBean(body).toJson()).getCode());
        markdown = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        assertFalse(markdown.contains("effort"), markdown);

        // 非法值拒绝
        body.put("effort", "ultra");
        assertNotEquals(200, controller.agentsUpdate(ONode.ofBean(body).toJson()).getCode());
    }

    private static int countOf(String text, String token) {
        int count = 0;
        for (int i = text.indexOf(token); i >= 0; i = text.indexOf(token, i + token.length())) count++;
        return count;
    }

    @Test
    void extensionMountAgentsAreListedReadableAndCopyable() throws Exception {
        // 模拟扩展方通过 engine.addMount 注册的 ClasspathMountSource 型 AGENTS 挂载
        org.noear.solon.ai.mount.source.ClasspathMountSource extensionSource =
                org.noear.solon.ai.mount.source.ClasspathMountSource.of("test-agents/");
        engine.addMount(org.noear.solon.ai.mount.Mount.builder()
                .alias("@ext-agents")
                .description("Extension agents")
                .type(org.noear.solon.ai.mount.MountType.AGENTS)
                .enabled(true)
                .writable(false)
                .visible(true)
                .source(extensionSource)
                .build());

        // 1) 列表可见
        String listJson = ONode.ofBean(controller.agentsList(false, null).getData()).toJson();
        assertTrue(listJson.contains("db-writer"), "extension mount agent should be listed");
        assertTrue(listJson.contains("Database expert provided by an extension classpath mount"));

        // 2) 可读取详情（无用户覆盖文件时，回退到挂载目录读取）
        Result detail = controller.agentsGet("db-writer", "user");
        assertEquals(200, detail.getCode());
        String detailJson = ONode.ofBean(detail.getData()).toJson();
        assertTrue(detailJson.contains("database migration expert from an extension mount"));
        assertTrue(detailJson.contains("\"builtin\":true"));

        // 3) 可复制：sourceBuiltin=true 时从挂载目录读原文
        Map<String, Object> copy = new LinkedHashMap<>();
        copy.put("name", "db-writer-custom");
        copy.put("scope", "user");
        copy.put("sourceName", "db-writer");
        copy.put("sourceScope", "user");
        copy.put("sourceBuiltin", true);
        copy.put("description", "copied desc");
        copy.put("tools", Arrays.asList("read"));
        copy.put("systemPrompt", "Copied prompt.");
        assertEquals(200, controller.agentsAdd(ONode.ofBean(copy).toJson()).getCode());
        Path copied = tempDir.resolve("home/.soloncode/agents/db-writer-custom.md");
        assertTrue(Files.exists(copied));

        extensionSource.close();
    }

    private String formJson(String name, String scope, String description, String systemPrompt) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("name", name);
        data.put("scope", scope);
        data.put("description", description);
        data.put("tools", Arrays.asList("read", "grep"));
        data.put("systemPrompt", systemPrompt);
        return ONode.ofBean(data).toJson();
    }

    private String json(String... pairs) {
        Map<String, Object> data = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            String value = pairs[i + 1];
            if ("true".equals(value) || "false".equals(value)) {
                data.put(pairs[i], Boolean.valueOf(value));
            } else {
                data.put(pairs[i], value);
            }
        }
        return ONode.ofBean(data).toJson();
    }
}

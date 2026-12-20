package org.noear.solon.codecli.api.web.settings;

import org.noear.snack4.ONode;
import org.noear.solon.ai.harness.agent.AgentDefinition;
import org.noear.solon.ai.i18n.AiI18n;
import org.noear.solon.ai.util.MarkdownUtil;
import org.noear.solon.ai.mount.catalog.AgentDescriptor;
import org.noear.solon.annotation.Body;
import org.noear.solon.annotation.Get;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.annotation.Param;
import org.noear.solon.annotation.Post;
import org.noear.solon.codecli.config.AgentFlags;
import org.noear.solon.codecli.workspace.WorkspaceManager;
import org.noear.solon.core.handle.Result;
import org.noear.solon.core.util.Assert;
import org.noear.solon.core.util.IoUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Web 设置：子代理 Markdown 文件管理。
 *
 * @author noear
 * @since 2026.7
 */
public class AgentSettingsController extends BaseSettingsController {
    static final String USER_ALIAS = "@user-agents";
    static final String WORKSPACE_ALIAS = "@workspace-agents";
    private static final Pattern NAME_PATTERN = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9_-]{0,63}$");
    private static final int MAX_DESCRIPTION_LENGTH = 1000;
    /** 声明的技能 / 连接器：只记名字，数量与单项长度做个兜底上限，防止异常输入撑大文件头 */
    private static final int MAX_SELECTION_COUNT = 64;
    private static final int MAX_SELECTION_NAME_LENGTH = 256;
    private static final int MAX_PROMPT_LENGTH = 256 * 1024;
    private static final int MAX_FILE_SIZE = 512 * 1024;
    private static final Pattern TOP_LEVEL_KEY_PATTERN = Pattern.compile("^[A-Za-z_][A-Za-z0-9_-]*\\s*:.*$");
    private static final Logger LOG = LoggerFactory.getLogger(AgentSettingsController.class);

    public AgentSettingsController(WorkspaceManager workspaceManager) {
        super(workspaceManager);
    }

    @Get
    @Mapping("/web/settings/agents")
    public Result agentsList(@Param(value = "includeHidden", defaultValue = "false") boolean includeHidden,
                             @Param(value = "locale", required = false) String locale) {
        // 内置智能体的描述按前端界面语言展示（没传时用引擎语言）；查看或编辑源文件仍是原文
        Locale listLocale = AiI18n.toLocale(locale);
        if (listLocale == null) {
            listLocale = engine().getLocale();
        }

        Map<String, AgentDefinition> builtinMap = loadCatalogAgentDefinitions();
        Map<String, Map<String, Object>> candidatesByName = new LinkedHashMap<>();
        for (AgentDefinition definition : builtinMap.values()) {
            Map<String, Object> item = toItem(definition, AgentFlags.SCOPE_USER, true);
            item.put("description", engine().getAgentDescription(definition, listLocale));
            item.put("sourceScope", AgentFlags.SCOPE_USER);
            item.put("editable", true);
            candidatesByName.put(definition.getName(), item);
        }
        addFileAgents(candidatesByName, AgentFlags.SCOPE_USER, userRoot(), builtinMap);
        addFileAgents(candidatesByName, AgentFlags.SCOPE_LOCAL, workspaceRoot(), builtinMap);

        List<Map<String, Object>> list = new ArrayList<>();
        for (Map<String, Object> item : candidatesByName.values()) {
            if (includeHidden || !Boolean.TRUE.equals(item.get("hidden"))) {
                list.add(item);
            }
        }
        // 隐藏项排在末尾，避免干扰常规视图（includeHidden 时才可能出现隐藏项）
        Collections.sort(list, new Comparator<Map<String, Object>>() {
            @Override
            public int compare(Map<String, Object> a, Map<String, Object> b) {
                boolean hiddenA = Boolean.TRUE.equals(a.get("hidden"));
                boolean hiddenB = Boolean.TRUE.equals(b.get("hidden"));
                if (hiddenA != hiddenB) return hiddenA ? 1 : -1;
                return String.valueOf(a.get("name")).compareToIgnoreCase(String.valueOf(b.get("name")));
            }
        });
        return Result.succeed(list);
    }

    @Get
    @Mapping("/web/settings/agents/get")
    public Result agentsGet(@Param("name") String name, @Param("scope") String scope) {
        String invalid = validateName(name);
        if (invalid != null) return Result.failure(invalid);

        try {
            String normalizedScope = normalizeScope(scope);
            Path file = resolveFile(normalizedScope, name);
            if (!Files.exists(file) && AgentFlags.SCOPE_USER.equals(normalizedScope)) {
                AgentDefinition definition = findBuiltin(name);
                if (definition != null) {
                    Map<String, Object> data = toItem(definition, AgentFlags.SCOPE_USER, true);
                    data.put("systemPrompt", definition.getSystemPrompt());
                    data.put("editable", true);
                    return Result.succeed(data);
                }
            }

            if (!Files.exists(file) || Files.isDirectory(file)) return Result.failure("智能体不存在: " + name);
            if (Files.isSymbolicLink(file)) return Result.failure("不允许读取符号链接文件");
            if (Files.size(file) > MAX_FILE_SIZE) return Result.failure("智能体文件过大，最大允许 512 KB");
            String markdown = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
            try {
                AgentDefinition definition = parseAndValidate(markdown, name);
                Map<String, Object> data = toItem(definition, normalizeScope(scope), false);
                data.put("systemPrompt", definition.getSystemPrompt());
                data.put("editable", true);
                return Result.succeed(data);
            } catch (IllegalArgumentException e) {
                Map<String, Object> data = new LinkedHashMap<>();
                data.put("name", name);
                data.put("description", "");
                data.put("tools", Collections.emptyList());
                data.put("systemPrompt", extractSystemPrompt(markdown));
                data.put("scope", normalizeScope(scope));
                data.put("editable", true);
                data.put("valid", false);
                data.put("parseError", e.getMessage());
                return Result.succeed(data);
            }
        } catch (Exception e) {
            LOG.warn("[Settings] Failed to read agent {}: {}", name, e.getMessage());
            return Result.failure("读取失败: " + e.getMessage());
        }
    }

    @Post
    @Mapping("/web/settings/agents/add")
    public Result agentsAdd(@Body String json) {
        return saveAgent(json, false);
    }

    @Post
    @Mapping("/web/settings/agents/update")
    public Result agentsUpdate(@Body String json) {
        return saveAgent(json, true);
    }

    @Post
    @Mapping("/web/settings/agents/remove")
    public Result agentsRemove(@Body String json) {
        try {
            ONode root = ONode.ofJson(json);
            String name = root.get("name").getString();
            String scope = normalizeScope(root.get("scope").getString());
            String invalid = validateName(name);
            if (invalid != null) return Result.failure(invalid);

            Path file = resolveFile(scope, name);
            if (!Files.exists(file)) return Result.failure("智能体不存在: " + name);
            if (Files.isDirectory(file) || Files.isSymbolicLink(file)) return Result.failure("拒绝删除非普通智能体文件");
            Files.delete(file);
            refresh(scope);
            if (AgentFlags.SCOPE_USER.equals(scope)) {
                refreshAgentsInOtherWorkspaces(USER_ALIAS);
            }
            return Result.succeed("删除成功");
        } catch (IllegalArgumentException e) {
            return Result.failure(e.getMessage());
        } catch (Exception e) {
            LOG.warn("[Settings] Failed to remove agent: {}", e.getMessage());
            return Result.failure("删除失败: " + e.getMessage());
        }
    }

    @Post
    @Mapping("/web/settings/agents/toggle")
    public Result agentsToggle(@Body String json) {
        try {
            return toggleFlag(json, "enabled");
        } catch (IllegalArgumentException e) {
            return Result.failure(e.getMessage());
        } catch (Exception e) {
            LOG.warn("[Settings] Failed to toggle agent: {}", e.getMessage());
            return Result.failure("操作失败: " + e.getMessage());
        }
    }

    @Post
    @Mapping("/web/settings/agents/hide")
    public Result agentsHide(@Body String json) {
        try {
            return toggleFlag(json, "hidden");
        } catch (IllegalArgumentException e) {
            return Result.failure(e.getMessage());
        } catch (Exception e) {
            LOG.warn("[Settings] Failed to hide agent: {}", e.getMessage());
            return Result.failure("操作失败: " + e.getMessage());
        }
    }

    /**
     * enabled / hidden 切换共用内核：读原文件（或内置目录回退）→ 改写 Front Matter 单键 →
     * 临时文件原子替换 → 刷新当前工作区及其它工作区挂载。
     *
     * @param key front matter 键名，仅支持 "enabled" / "hidden"
     */
    private Result toggleFlag(String json, String key) throws Exception {
        Path temp = null;
        try {
            ONode root = ONode.ofJson(json);
            String name = root.get("name").getString();
            String scope = normalizeScope(root.get("scope").getString());
            boolean flagValue = root.get(key).getBoolean();
            String invalid = validateName(name);
            if (invalid != null) return Result.failure(invalid);

            Path target = resolveFile(scope, name);
            String markdown;
            if (Files.exists(target)) {
                if (!Files.isRegularFile(target) || Files.isSymbolicLink(target)) {
                    return Result.failure("智能体文件不可编辑: " + name);
                }
                if (Files.size(target) > MAX_FILE_SIZE) return Result.failure("智能体文件过大，无法切换状态");
                markdown = new String(Files.readAllBytes(target), StandardCharsets.UTF_8);
                parseAndValidate(markdown, name);
            } else if (AgentFlags.SCOPE_USER.equals(scope)) {
                markdown = readCatalogAgentMarkdown(name, null);
            } else {
                return Result.failure("智能体不存在: " + name);
            }

            markdown = setFrontMatterValue(markdown, key, String.valueOf(flagValue));
            parseAndValidate(markdown, name);
            Path targetRoot = target.getParent();
            ensureWritableRoot(targetRoot);
            temp = Files.createTempFile(targetRoot, ".agent-", ".tmp");
            Files.write(temp, markdown.getBytes(StandardCharsets.UTF_8));
            moveReplace(temp, target);
            temp = null;
            refresh(scope);
            if (AgentFlags.SCOPE_USER.equals(scope)) {
                refreshAgentsInOtherWorkspaces(USER_ALIAS);
            }
            if ("enabled".equals(key)) {
                return Result.succeed(flagValue ? "启用成功" : "停用成功");
            }
            return Result.succeed(flagValue ? "隐藏成功" : "取消隐藏成功");
        } finally {
            if (temp != null) {
                try { Files.deleteIfExists(temp); } catch (Exception ignored) { }
            }
        }
    }

    @Post
    @Mapping("/web/settings/agents/refresh")
    public Result agentsRefresh() {
        try {
            engine().getAgentCatalog().refreshByMount(USER_ALIAS);
            engine().getAgentCatalog().refreshByMount(WORKSPACE_ALIAS);
            refreshAgentsInOtherWorkspaces(USER_ALIAS);
            return Result.succeed("刷新成功");
        } catch (Exception e) {
            LOG.warn("[Settings] Failed to refresh agents: {}", e.getMessage());
            return Result.failure("刷新失败: " + e.getMessage());
        }
    }

    private Result saveAgent(String json, boolean update) {
        Path temp = null;
        try {
            ONode root = ONode.ofJson(json);
            String scope = normalizeScope(root.get("scope").getString());
            String name = root.get("name").getString();
            String description = root.get("description").getString();
            String systemPrompt = root.get("systemPrompt").getString();
            String model = root.get("model").getString();
            if (model != null) model = model.trim();
            List<String> tools = readStringList(root.get("tools"));
            // skills / mcpServers：字段缺省 = 不接管（保留原文件里的值）；传数组 = 接管（空数组即清除）
            List<String> skills = root.hasKey("skills") ? readTrimmedList(root.get("skills")) : null;
            List<String> mcpServers = root.hasKey("mcpServers") ? readTrimmedList(root.get("mcpServers")) : null;
            // effort：字段缺省 = 不接管；传空串或 auto = 清除（用模型默认）
            String effort = null;
            if (root.hasKey("effort")) {
                effort = root.get("effort").getString();
                effort = effort == null ? "" : effort.trim();
            }
            if (effort != null && (effort.isEmpty() || "auto".equalsIgnoreCase(effort))) {
                effort = "";
            }
            String originalName = root.get("originalName").getString();
            String originalScopeValue = root.get("originalScope").getString();
            String originalScope = Assert.isEmpty(originalScopeValue) ? scope : normalizeScope(originalScopeValue);

            String invalid = validateName(name);
            if (invalid != null) return Result.failure(invalid);
            if (Assert.isEmpty(description)) return Result.failure("描述不能为空");
            if (Assert.isEmpty(systemPrompt)) return Result.failure("系统提示词不能为空");
            if (description.length() > MAX_DESCRIPTION_LENGTH) return Result.failure("描述最长 1000 个字符");
            if (systemPrompt.length() > MAX_PROMPT_LENGTH) return Result.failure("系统提示词最大允许 256 KB");
            invalid = validateSelection("技能", skills);
            if (invalid != null) return Result.failure(invalid);
            invalid = validateSelection("连接器", mcpServers);
            if (invalid != null) return Result.failure(invalid);
            if (Assert.isNotEmpty(effort)) {
                String normalizedEffort = AgentDefinition.normalizeEffort(effort);
                if (normalizedEffort == null || !normalizedEffort.equalsIgnoreCase(effort)) {
                    return Result.failure("推理强度只能是 low / medium / high / max");
                }
                effort = normalizedEffort;
            }

            String originalMarkdown = null;
            if (update) {
                if (Assert.isEmpty(originalName)) originalName = name;
                invalid = validateName(originalName);
                if (invalid != null) return Result.failure(invalid);
                Path original = resolveFile(originalScope, originalName);
                if (!Files.exists(original) || Files.isDirectory(original) || Files.isSymbolicLink(original)) {
                    return Result.failure("原智能体不存在或不可编辑: " + originalName);
                }
                if (Files.size(original) > MAX_FILE_SIZE) return Result.failure("原智能体文件过大，无法通过表单编辑");
                originalMarkdown = new String(Files.readAllBytes(original), StandardCharsets.UTF_8);
            } else {
                String sourceName = root.get("sourceName").getString();
                String sourceScope = root.get("sourceScope").getString();
                boolean sourceBuiltin = root.get("sourceBuiltin").getBoolean();
                if (!Assert.isEmpty(sourceName) && (sourceBuiltin || !Assert.isEmpty(sourceScope))) {
                    String sourceInvalid = validateName(sourceName);
                    if (sourceInvalid != null) return Result.failure(sourceInvalid);
                    if (sourceBuiltin) {
                        originalMarkdown = readCatalogAgentMarkdown(sourceName, null);
                    } else {
                        Path source = resolveFile(sourceScope, sourceName);
                        if (Files.isRegularFile(source) && !Files.isSymbolicLink(source) && Files.size(source) <= MAX_FILE_SIZE) {
                            originalMarkdown = new String(Files.readAllBytes(source), StandardCharsets.UTF_8);
                        }
                    }
                }
            }

            String markdown = buildMarkdown(name, description, tools, model, effort, skills, mcpServers, systemPrompt, originalMarkdown);
            if (markdown.getBytes(StandardCharsets.UTF_8).length > MAX_FILE_SIZE) return Result.failure("智能体文件最大允许 512 KB");
            parseAndValidate(markdown, name);

            Path target = resolveFile(scope, name);
            if (Files.isSymbolicLink(target)) return Result.failure("不允许覆盖符号链接文件");

            if (!update && Files.exists(target)) return Result.failure("同作用域智能体已存在: " + name);
            if (update) {
                Path original = resolveFile(originalScope, originalName);
                if (!Files.exists(original) || Files.isDirectory(original) || Files.isSymbolicLink(original)) {
                    return Result.failure("原智能体不存在或不可编辑: " + originalName);
                }
                if (!original.equals(target) && Files.exists(target)) return Result.failure("目标智能体已存在: " + name);
            }

            Path targetRoot = target.getParent();
            ensureWritableRoot(targetRoot);
            temp = Files.createTempFile(targetRoot, ".agent-", ".tmp");
            Files.write(temp, markdown.getBytes(StandardCharsets.UTF_8));
            moveReplace(temp, target);
            temp = null;

            if (update) {
                Path original = resolveFile(originalScope, Assert.isEmpty(originalName) ? name : originalName);
                if (!original.equals(target)) Files.deleteIfExists(original);
            }

            refresh(scope);
            if (update && !scope.equals(originalScope)) refresh(originalScope);
            // 用户级智能体文件为公用资产：其它工作区的 @user-agents 也需刷新
            if (AgentFlags.SCOPE_USER.equals(scope)) {
                refreshAgentsInOtherWorkspaces(USER_ALIAS);
            }
            return Result.succeed(update ? "更新成功" : "添加成功");
        } catch (IllegalArgumentException e) {
            return Result.failure(e.getMessage());
        } catch (Exception e) {
            LOG.warn("[Settings] Failed to save agent: {}", e.getMessage());
            return Result.failure("保存失败: " + e.getMessage());
        } finally {
            if (temp != null) {
                try { Files.deleteIfExists(temp); } catch (Exception ignored) { }
            }
        }
    }

    private void addFileAgents(Map<String, Map<String, Object>> list, String scope, Path root,
                               Map<String, AgentDefinition> builtinMap) {
        if (!Files.isDirectory(root) || Files.isSymbolicLink(root)) return;
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(root, "*.md")) {
            for (Path file : stream) {
                if (Files.isSymbolicLink(file) || !Files.isRegularFile(file)) continue;
                String fileName = file.getFileName().toString();
                String name = fileName.substring(0, fileName.length() - 3);
                Map<String, Object> item;
                try {
                    if (Files.size(file) > MAX_FILE_SIZE) throw new IllegalArgumentException("文件超过 512 KB");
                    String markdown = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
                    AgentDefinition definition = parseAndValidate(markdown, name);
                    item = toItem(definition, scope, false);
                    item.put("sourceScope", scope);
                    item.put("editable", true);
                } catch (Exception e) {
                    item = new LinkedHashMap<>();
                    item.put("name", name);
                    item.put("description", e.getMessage());
                    item.put("scope", scope);
                    item.put("sourceScope", scope);
                    item.put("builtin", false);
                    item.put("editable", true);
                    item.put("valid", false);
                }
                boolean workspaceExists = hasAgentFile(workspaceRoot(), name);
                boolean userExists = hasAgentFile(userRoot(), name);
                if (AgentFlags.SCOPE_USER.equals(scope)) {
                    item.put("overridden", workspaceExists);
                    item.put("overriddenBy", workspaceExists ? AgentFlags.SCOPE_LOCAL : null);
                    item.put("effective", !workspaceExists);
                } else {
                    item.put("overridesUser", userExists);
                    item.put("effective", true);
                }
                item.put("fileName", fileName);
                list.put(name, item);
            }
        } catch (Exception e) {
            LOG.warn("[Settings] Failed to scan agent root {}: {}", root, e.getMessage());
        }
    }

    private Map<String, Object> toItem(AgentDefinition definition, String scope, boolean builtin) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("name", definition.getName());
        item.put("description", definition.getDescription());
        item.put("model", definition.getModel());
        // 归一后的值（xhigh 等兼容写法已换算）；未配为空串
        item.put("effort", definition.getEffort() == null ? "" : definition.getEffort());
        item.put("tools", definition.getMetadata().getTools());
        item.put("disallowedTools", definition.getMetadata().getDisallowedTools());
        item.put("skills", definition.getMetadata().getSkills() == null
                ? Collections.emptyList() : definition.getMetadata().getSkills());
        item.put("mcpServers", definition.getMetadata().getMcpServers() == null
                ? Collections.emptyList() : definition.getMetadata().getMcpServers());
        item.put("enabled", definition.getMetadata().isEnabled());
        item.put("hidden", definition.getMetadata().isHidden());
        item.put("scope", scope);
        item.put("builtin", builtin);
        item.put("valid", true);
        return item;
    }

    private AgentDefinition findBuiltin(String name) {
        return loadCatalogAgentDefinitions().get(name);
    }

    /**
     * 从引擎挂载目录读取智能体 Markdown 原文。
     * <p>内置智能体位于 {@code @harness-agents} 挂载（ClasspathMountSource），扩展方也可能注册
     * 自定义 AGENTS 挂载（如 JdbcMountSource），因此必须统一经 {@code AgentCatalog} 挂载接口读取，
     * 不能绕过挂载体系直接读 classpath。</p>
     *
     * @param mountAlias 来源挂载别名；null 表示在所有非文件挂载中按名查找
     */
    private String readCatalogAgentMarkdown(String name, String mountAlias) throws Exception {
        AgentDescriptor descriptor = null;
        if (mountAlias != null) {
            for (AgentDescriptor item : engine().getAgentCatalog().getAgentsByMount(mountAlias)) {
                if (name.equals(item.getName())) {
                    descriptor = item;
                    break;
                }
            }
        } else {
            descriptor = engine().getAgentCatalog().getAgent(name);
        }

        if (descriptor == null) {
            throw new IllegalArgumentException("内置智能体不存在: " + name);
        }
        
        try (InputStream input = descriptor.open()) {
            return IoUtil.transferToString(input);
        }
    }

    /** 挂载目录中的智能体（内置 + 扩展注册的 AGENTS 挂载），按名索引。 */
    private Map<String, AgentDefinition> loadCatalogAgentDefinitions() {
        Map<String, AgentDefinition> result = new LinkedHashMap<>();
        for (AgentDescriptor descriptor : engine().getAgentCatalog().getAgents()) {
            String name = descriptor.getName();
            if (name == null || result.containsKey(name)) continue;
            // @user-agents / @workspace-agents 属于文件型用户数据，由 addFileAgents 扫描，不在此列
            if (USER_ALIAS.equals(descriptor.getMountAlias()) || WORKSPACE_ALIAS.equals(descriptor.getMountAlias())) continue;
            try {
                String markdown;
                try (InputStream input = descriptor.open()) {
                    markdown = IoUtil.transferToString(input);
                }
                AgentDefinition definition = parseAndValidate(markdown, name);
                // 记下来源挂载：引擎按它识别内置智能体（只有内置的有语言版本）
                definition.setMountAlias(descriptor.getMountAlias());
                result.put(name, definition);
            } catch (Exception e) {
                LOG.debug("[Settings] Failed to load catalog agent {}: {}", name, e.getMessage());
            }
        }
        return result;
    }

    /** trim + 丢空 + 去重保序（与引擎 AgentSelections 的归一同口径） */
    private List<String> readTrimmedList(ONode node) {
        List<String> values = new ArrayList<>();
        for (String value : readStringList(node)) {
            String trimmed = value.trim();
            if (!trimmed.isEmpty() && !values.contains(trimmed)) {
                values.add(trimmed);
            }
        }
        return values;
    }

    private List<String> readStringList(ONode node) {
        List<String> values = new ArrayList<>();
        if (node != null && node.isArray()) {
            for (ONode item : node.getArray()) {
                String value = item.getString();
                if (!Assert.isEmpty(value) && !values.contains(value)) {
                    values.add(value);
                }
            }
        }
        return values;
    }

    /** 只做格式校验：不要求所选项当前存在（用户级定义可能引用只在某个工作区才有的技能），失效项由引擎运行时剔除 */
    private String validateSelection(String label, List<String> names) {
        if (names == null) return null;
        if (names.size() > MAX_SELECTION_COUNT) return label + "最多选择 " + MAX_SELECTION_COUNT + " 个";
        for (String item : names) {
            if (item.length() > MAX_SELECTION_NAME_LENGTH) return label + "名称过长: " + item;
            if (item.indexOf('\n') >= 0 || item.indexOf('\r') >= 0) return label + "名称不能包含换行";
        }
        return null;
    }

    private String buildMarkdown(String name, String description, List<String> tools,
                                 String model, String effort, List<String> skills, List<String> mcpServers,
                                 String systemPrompt, String originalMarkdown) {
        // model != null 表示前端明确接管模型设置（含清空）；null 表示保留旧 front matter 中的 model
        // effort / skills / mcpServers 同理：null 保留原值，非 null 接管（空即清除）
        boolean takeoverModel = model != null;
        List<String> preservedLines = extractPreservedFrontMatter(originalMarkdown, takeoverModel,
                effort != null, skills != null, mcpServers != null);
        StringBuilder markdown = new StringBuilder();
        markdown.append("---\n");
        markdown.append("name: ").append(ONode.ofBean(name).toJson()).append('\n');
        markdown.append("description: ").append(ONode.ofBean(description).toJson()).append('\n');
        markdown.append("tools: ").append(ONode.ofBean(tools).toJson()).append('\n');
        if (!Assert.isEmpty(model)) {
            markdown.append("model: ").append(ONode.ofBean(model).toJson()).append('\n');
        }
        if (!Assert.isEmpty(effort)) {
            markdown.append("effort: ").append(ONode.ofBean(effort).toJson()).append('\n');
        }
        if (skills != null && !skills.isEmpty()) {
            markdown.append("skills: ").append(ONode.ofBean(skills).toJson()).append('\n');
        }
        if (mcpServers != null && !mcpServers.isEmpty()) {
            markdown.append("mcpServers: ").append(ONode.ofBean(mcpServers).toJson()).append('\n');
        }
        for (String line : preservedLines) {
            markdown.append(line).append('\n');
        }
        markdown.append("---\n\n");
        markdown.append(systemPrompt.trim()).append('\n');
        return markdown.toString();
    }

    private String setFrontMatterValue(String markdown, String key, String value) {
        String normalized = markdown == null ? "" : markdown.replace("\r\n", "\n").replace('\r', '\n');
        String[] lines = normalized.split("\n", -1);
        if (lines.length == 0 || !"---".equals(lines[0].trim())) {
            throw new IllegalArgumentException("Markdown/YAML 格式无效: 缺少 Front Matter");
        }

        int end = -1;
        int keyLine = -1;
        for (int i = 1; i < lines.length; i++) {
            if ("---".equals(lines[i].trim())) {
                end = i;
                break;
            }
            if (!lines[i].isEmpty() && !Character.isWhitespace(lines[i].charAt(0))
                    && lines[i].startsWith(key + ":")) {
                keyLine = i;
            }
        }
        if (end < 0) throw new IllegalArgumentException("Markdown/YAML 格式无效: Front Matter 未闭合");

        StringBuilder result = new StringBuilder(normalized.length() + key.length() + value.length() + 4);
        for (int i = 0; i < lines.length; i++) {
            if (i == keyLine) {
                result.append(key).append(": ").append(value);
            } else {
                if (i == end && keyLine < 0) {
                    result.append(key).append(": ").append(value).append('\n');
                }
                result.append(lines[i]);
            }
            if (i < lines.length - 1) result.append('\n');
        }
        return result.toString();
    }

    private List<String> extractPreservedFrontMatter(String markdown, boolean takeoverModel, boolean takeoverEffort,
                                                     boolean takeoverSkills, boolean takeoverMcps) {
        List<String> result = new ArrayList<>();
        if (Assert.isEmpty(markdown)) return result;
        String normalized = markdown.replace("\r\n", "\n").replace('\r', '\n');
        String[] lines = normalized.split("\n", -1);
        if (lines.length == 0 || !"---".equals(lines[0].trim())) return result;
        boolean skip = false;
        for (int i = 1; i < lines.length; i++) {
            String line = lines[i];
            if ("---".equals(line.trim())) break;
            boolean topLevel = !line.isEmpty() && !Character.isWhitespace(line.charAt(0))
                    && TOP_LEVEL_KEY_PATTERN.matcher(line).matches();
            if (topLevel) {
                String key = line.substring(0, line.indexOf(':')).trim();
                skip = "name".equals(key) || "description".equals(key)
                        || "tools".equals(key)
                        || (takeoverModel && "model".equals(key))
                        || (takeoverEffort && "effort".equals(key))
                        || (takeoverSkills && "skills".equals(key))
                        || (takeoverMcps && "mcpServers".equals(key));
            }
            if (!skip) result.add(line);
        }
        while (!result.isEmpty() && result.get(result.size() - 1).trim().isEmpty()) {
            result.remove(result.size() - 1);
        }
        return result;
    }

    private String extractSystemPrompt(String markdown) {
        if (markdown == null) return "";
        String normalized = markdown.replace("\r\n", "\n").replace('\r', '\n');
        int first = normalized.indexOf("---");
        if (first != 0) return normalized.trim();
        int second = normalized.indexOf("\n---", 3);
        if (second < 0) return "";
        int start = normalized.indexOf('\n', second + 1);
        return start < 0 ? "" : normalized.substring(start + 1).trim();
    }

    private AgentDefinition parseAndValidate(String markdown, String expectedName) {
        AgentDefinition definition;
        try {
            definition = markdown == null || markdown.isEmpty()
                    ? new AgentDefinition()
                    : AgentDefinition.fromParsedMarkdown(MarkdownUtil.resolve(Arrays.asList(markdown.split("\\n"))));
        } catch (Exception e) {
            throw new IllegalArgumentException("Markdown/YAML 格式无效: " + e.getMessage());
        }
        String name = definition.getName();
        String invalid = validateName(name);
        if (invalid != null) throw new IllegalArgumentException(invalid);
        if (!expectedName.equals(name)) throw new IllegalArgumentException("文件名与 name 字段必须一致");
        return definition;
    }

    private String validateName(String name) {
        if (Assert.isEmpty(name)) return "name 为必填项";
        if (!NAME_PATTERN.matcher(name).matches()) return "名称仅允许字母、数字、下划线和连字符，且最长 64 个字符";
        return null;
    }

    private String normalizeScope(String scope) {
        if (AgentFlags.SCOPE_USER.equals(scope)) return AgentFlags.SCOPE_USER;
        if (AgentFlags.SCOPE_LOCAL.equals(scope)) return AgentFlags.SCOPE_LOCAL;
        throw new IllegalArgumentException("无效作用域");
    }

    private Path userRoot() {
        return Paths.get(AgentFlags.getUserHome(), AgentFlags.getHarnessAgents()).toAbsolutePath().normalize();
    }

    private Path workspaceRoot() {
        return Paths.get(engine().getWorkspace(), AgentFlags.getHarnessAgents()).toAbsolutePath().normalize();
    }

    private Path resolveFile(String scope, String name) {
        String normalizedScope = normalizeScope(scope);
        Path root = AgentFlags.SCOPE_USER.equals(normalizedScope) ? userRoot() : workspaceRoot();
        Path target = root.resolve(name + ".md").normalize();
        if (!target.startsWith(root)) throw new IllegalArgumentException("非法路径");
        return target;
    }

    private void ensureWritableRoot(Path root) throws Exception {
        if (Files.exists(root)) {
            if (!Files.isDirectory(root) || Files.isSymbolicLink(root)) {
                throw new IllegalArgumentException("智能体目录不是安全的普通目录");
            }
        } else {
            Files.createDirectories(root);
        }
    }

    private boolean hasAgentFile(Path root, String name) {
        if (name == null) return false;
        Path target = root.resolve(name + ".md").normalize();
        return target.startsWith(root) && Files.isRegularFile(target) && !Files.isSymbolicLink(target);
    }

    private void refresh(String scope) {
        engine().getAgentCatalog().refreshByMount(AgentFlags.SCOPE_USER.equals(scope) ? USER_ALIAS : WORKSPACE_ALIAS);
    }

    private void moveReplace(Path source, Path target) throws Exception {
        try {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private int scopeOrder(String scope) {
        if (AgentFlags.SCOPE_LOCAL.equals(scope)) return 0;
        if (AgentFlags.SCOPE_USER.equals(scope)) return 1;
        return 2;
    }
}

package org.noear.solon.codecli.api.web.settings;

import org.noear.snack4.ONode;
import org.noear.solon.ai.harness.HarnessEngine;
import org.noear.solon.ai.talents.lsp.LspManager;
import org.noear.solon.ai.talents.lsp.LspServerParameters;
import org.noear.solon.ai.mount.source.FileMountSource;
import org.noear.solon.ai.mount.Mount;
import org.noear.solon.ai.mount.MountType;
import org.noear.solon.codecli.config.AgentFlags;
import org.noear.solon.codecli.config.AgentSettings;
import org.noear.solon.codecli.config.admin.ConfigAdminService;
import org.noear.solon.codecli.config.admin.SettingsSync;
import org.noear.solon.codecli.config.admin.SettingsSync.AssetSyncContext;
import org.noear.solon.codecli.config.entity.ApiSourceDo;
import org.noear.solon.codecli.config.entity.LspServerDo;
import org.noear.solon.codecli.config.entity.McpServerDo;
import org.noear.solon.codecli.config.entity.ModelDo;
import org.noear.solon.codecli.config.entity.MountDo;
import org.noear.solon.codecli.model.discovery.ModelSpecService;
import org.noear.solon.codecli.model.discovery.ModelsAdapterManager;
import org.noear.solon.codecli.workspace.filer.FileWatchService;
import org.noear.solon.codecli.workspace.WorkspaceRuntimePort;
import org.noear.solon.codecli.util.MountPathUtil;
import org.noear.solon.codecli.market.skill.SkillMarketManager;
import org.noear.solon.codecli.api.web.service.SkinService;

import org.noear.solon.codecli.workspace.WorkspaceManager;
import org.noear.solon.codecli.workspace.WorkspaceContext;
import org.noear.solon.core.handle.Context;
import org.noear.solon.core.util.Assert;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;

/**
 *
 * @author noear 2026/7/23 created
 *
 */
public class BaseSettingsController {
    private static final Logger LOG = LoggerFactory.getLogger(BaseSettingsController.class);

    private final WorkspaceManager workspaceManager;

    /**
     * 本地皮肤服务（Zip 安装 / 列表 / 资源代理）
     */
    protected final SkinService skinService;

    /**
     * 技能市场适配器（通过构造函数注入，方便切换不同市场）
     */
    protected final SkillMarketManager marketManager;

    /**
     * 模型提供商工厂，用于拉取模型列表
     */
    protected final ModelsAdapterManager modelsAdapterManager;

    /**
     * 模型规格参考服务，用于从 models.json 获取上下文大小
     */
    protected final ModelSpecService modelSpecService;


    // fileWatchService()/runtimePort() 从当前工作区上下文动态提取；
    // 不再构造注入全局实例——注入字段从未被使用，且跨工作区场景下全局实例语义也是错的

    // 动态提取所属工作区的引擎和服务
    public WorkspaceContext currentContext() {
        Context ctx = Context.current();
        org.noear.solon.codecli.workspace.WorkspaceContext wctx = null;

        if (ctx != null) {
            wctx = ctx.attr("WORKSPACE_CTX");
        }

        if (wctx == null) {
            wctx = workspaceManager.getOrCreate(null);
        }
        return wctx;
    }

    protected HarnessEngine engine() { return currentContext().getEngine(); }
    protected AgentSettings settings() { return currentContext().getSettings(); }
    protected FileWatchService fileWatchService() { return currentContext().getFileWatchService(); }
    protected WorkspaceRuntimePort runtimePort() { return currentContext().getRuntimePort(); }

    protected WorkspaceManager workspaceManager() { return workspaceManager; }

    /**
     * 全部已加载工作区上下文。
     * <p>无 WorkspaceManager（轻量/单测上下文）时返回空集合：多工作区同步是「尽力而为」的增强，
     * 不应因缺少全局管理器而使当前工作区的保存失败。</p>
     */
    protected Iterable<WorkspaceContext> allContexts() {
        if (workspaceManager == null) {
            return Collections.emptyList();
        }
        return workspaceManager.getContexts();
    }

    /**
     * 返回所有已加载工作区的引擎（含默认工作区与当前工作区）。
     * <p>多工作区架构下，通用设置、工具权限等“全局”配置保存后必须热更新到全部引擎，
     * 而非仅当前 HTTP 请求所在工作区的引擎；否则其他已加载工作区的开关不会即时生效。</p>
     */
    protected List<HarnessEngine> engines() {
        List<HarnessEngine> list = new ArrayList<>();
        for (WorkspaceContext ctx : workspaceManager.getContexts()) {
            if (ctx != null && ctx.getEngine() != null) {
                list.add(ctx.getEngine());
            }
        }
        return list;
    }

    /**
     * 构造函数：支持自定义所有依赖。
     */
    public BaseSettingsController(WorkspaceManager workspaceManager) {
        this.workspaceManager = workspaceManager;

        this.skinService = SkinService.getInstance();
        this.marketManager = SkillMarketManager.getInstance();
        this.modelsAdapterManager = ModelsAdapterManager.getInstance();
        this.modelSpecService = ModelSpecService.getInstance();
    }

    /**
     * 配置管理服务（来源取当前请求工作区；与 /llm、/mcp、/openapi 命令共用同一套实现）
     */
    protected ConfigAdminService admin() {
        return new ConfigAdminService(currentContext(), this::allContexts);
    }

    /**
     * 将当前配置保存到 settings.json
     */
    protected void saveSettings() {
        settings().saveToFile();
    }

    /**
     * 按 Map 中指定 key 进行不区分大小写排序
     */
    protected void sortByName(List<? extends Map> list, String key) {
        list.sort((a, b) -> {
            String nameA = (String) a.getOrDefault(key, "");
            String nameB = (String) b.getOrDefault(key, "");
            return nameA.compareToIgnoreCase(nameB);
        });
    }

    // ==================== 多工作区同步：公用（全局）设置 ====================
    // 同步与差分逻辑统一在 SettingsSync（命令与设置页共用，不依赖请求上下文）

    /**
     * 带 scope 的「公用」资产设置保存后，同步到其它已加载工作区的上下文与引擎（来源取当前请求工作区）。
     *
     * <p>必须在 {@link #saveSettings()} 之后调用：其它工作区 reload 需读到最新磁盘值。</p>
     */
    protected void syncAssetsToOtherWorkspaces(String tag, Consumer<AssetSyncContext> syncer) {
        syncAssetsToOtherWorkspaces(tag, currentContext(), syncer);
    }

    /**
     * 同 {@link #syncAssetsToOtherWorkspaces(String, Consumer)}，但由调用方显式给出来源工作区。
     *
     * <p>后台线程（如 MCP 异步连接）无法使用 {@link #currentContext()}，必须用请求线程捕获的上下文，
     * 否则会落到默认工作区上。</p>
     */
    protected void syncAssetsToOtherWorkspaces(String tag, WorkspaceContext cur, Consumer<AssetSyncContext> syncer) {
        SettingsSync.syncToOthers(allContexts(), cur, tag, syncer);
    }

    /**
     * 让其它已加载工作区重新读盘（global + 各自 local 覆盖），不写盘、不改引擎。
     * <p>适用于 loop / general 中的纯界面字段 / 皮肤等「全局但无引擎对象」的设置：
     * 其它工作区只需把最新磁盘值叠加到自身 local 覆盖之上。</p>
     */
    protected void reloadOtherWorkspaces() {
        SettingsSync.reloadOthers(allContexts(), currentContext());
    }

    /**
     * 刷新其它工作区的子代理清单（用户级智能体文件为公用资产）。
     */
    protected void refreshAgentsInOtherWorkspaces(String alias) {
        WorkspaceContext cur = currentContext();
        for (WorkspaceContext ctx : allContexts()) {
            if (ctx == null || ctx == cur || ctx.getEngine() == null) {
                continue;
            }
            try {
                ctx.getEngine().getAgentCatalog().refreshByMount(alias);
            } catch (Exception e) {
                LOG.warn("[Settings] refresh agents {} in workspace {} failed: {}",
                        alias, ctx.getMeta().getId(), e.getMessage());
            }
        }
    }

    /**
     * 刷新其它工作区的挂载池内容（共享挂载下的技能/智能体变更）。
     */
    protected void refreshMountInOtherWorkspaces(String alias) {
        WorkspaceContext cur = currentContext();
        for (WorkspaceContext ctx : allContexts()) {
            if (ctx == null || ctx == cur || ctx.getEngine() == null) {
                continue;
            }
            try {
                ctx.getEngine().refreshMount(alias);
            } catch (Exception e) {
                LOG.warn("[Settings] refresh mount {} in workspace {} failed: {}",
                        alias, ctx.getMeta().getId(), e.getMessage());
            }
        }
    }

    // ==================== 多工作区同步：各资产 ====================

    /**
     * 模型（含默认模型）保存后同步到其它工作区。
     */
    protected void syncModelsToOtherWorkspaces() {
        SettingsSync.syncModels(allContexts(), currentContext());
    }

    /**
     * MCP 服务器保存后同步到其它工作区。
     */
    protected void syncMcpServersToOtherWorkspaces() {
        syncMcpServersToOtherWorkspaces(currentContext());
    }

    /**
     * MCP 服务器保存后同步到其它工作区（显式来源工作区版本，供后台线程使用）。
     */
    protected void syncMcpServersToOtherWorkspaces(WorkspaceContext cur) {
        SettingsSync.syncMcpServers(allContexts(), cur);
    }

    /**
     * OpenApi 服务器保存后同步到其它工作区。
     */
    protected void syncApiServersToOtherWorkspaces() {
        SettingsSync.syncApiServers(allContexts(), currentContext());
    }

    /**
     * LSP 服务器保存后同步到其它工作区。
     */
    protected void syncLspServersToOtherWorkspaces() {
        syncAssetsToOtherWorkspaces("lspServers", sync ->
                applyLspDiff(sync.engine, sync.before.lspServers, sync.after.lspServers, new ArrayList<>(), sync.warnings));
    }

    /**
     * 挂载池保存后同步到其它工作区。
     */
    protected void syncMountPoolsToOtherWorkspaces() {
        syncAssetsToOtherWorkspaces("mountPools", sync ->
                applyMountsDiff(sync.engine,
                        workspaceVisibleMounts(sync.workspace.getMeta().isDefault(), sync.before.mountPools),
                        workspaceVisibleMounts(sync.workspace.getMeta().isDefault(), sync.after.mountPools),
                        new ArrayList<>(), sync.warnings));
    }

    /**
     * 技能禁用集（permission.disallowedSkills）保存后同步到其它工作区。
     */
    protected void syncSkillsToOtherWorkspaces() {
        syncAssetsToOtherWorkspaces("skills", sync -> {
            if (Objects.equals(sync.before.disallowedSkills, sync.after.disallowedSkills)) {
                return;
            }
            try {
                sync.engine.disallowSkillReset(sync.after.disallowedSkills);
            } catch (Exception e) {
                sync.warnings.add("skills apply failed: " + e.getMessage());
            }
        });
    }

    /**
     * 工作区可见的挂载视图：与 {@link AgentSettings#loadForWorkspace} 的隔离规则保持一致——
     * 非默认工作区不继承全局 {@code scope=user} 的 FILES 数据目录挂载，
     * 否则会把它人项目目录泄漏进本工作区文件树。SKILLS / AGENTS 属于能力注入，保留继承。
     */
    protected static Map<String, MountDo> workspaceVisibleMounts(boolean defaultWorkspace, Map<String, MountDo> mounts) {
        if (defaultWorkspace || mounts.isEmpty()) {
            return mounts;
        }

        Map<String, MountDo> visible = new LinkedHashMap<>();
        for (Map.Entry<String, MountDo> entry : mounts.entrySet()) {
            MountDo mount = entry.getValue();
            if (mount.getType() == MountType.FILES && AgentFlags.SCOPE_LOCAL.equals(mount.getScope()) == false) {
                continue;
            }
            visible.put(entry.getKey(), mount);
        }
        return visible;
    }

    // ==================== 资产差分应用（引擎为参数，支持任意工作区） ====================
    // 模型 / MCP / OpenApi 的差分逻辑在 SettingsSync（命令与设置页共用），这里保留原入口委托

    /**
     * 默认模型应用（仅当目标模型存在时）。
     */
    protected void applyDefaultModel(HarnessEngine engine, String defaultModel, Map<String, ModelDo> models,
                                     List<String> applied, List<String> warnings) {
        SettingsSync.applyDefaultModel(engine, defaultModel, models, applied, warnings);
    }

    /**
     * 模型差分应用。
     */
    protected void applyModelsDiff(HarnessEngine engine, Map<String, ModelDo> oldModels, Map<String, ModelDo> newModels,
                                   List<String> applied, List<String> warnings) {
        SettingsSync.applyModelsDiff(engine, oldModels, newModels, applied, warnings);
    }

    /**
     * 模型“引擎重建”指纹：忽略 enabled/visibled 等仅影响列表展示的字段。
     */
    protected static String modelRuntimeFingerprint(ModelDo m) {
        return SettingsSync.modelRuntimeFingerprint(m);
    }

    /**
     * MCP 服务器差分应用。
     */
    protected void applyMcpDiff(HarnessEngine engine, Map<String, McpServerDo> oldMap, Map<String, McpServerDo> newMap,
                                List<String> applied, List<String> warnings) {
        SettingsSync.applyMcpDiff(engine, oldMap, newMap, applied, warnings);
    }

    /**
     * OpenApi 服务器差分应用（引擎按 docUrl 标识）。
     */
    protected void applyApiDiff(HarnessEngine engine, Map<String, ApiSourceDo> oldMap, Map<String, ApiSourceDo> newMap,
                                List<String> applied, List<String> warnings) {
        SettingsSync.applyApiDiff(engine, oldMap, newMap, applied, warnings);
    }

    /**
     * LSP 服务器差分应用。
     * <p>内置服务器不落 settings.json：覆盖条目的新增/变更新增覆盖，删除覆盖等价于「恢复内置默认」，
     * 因此移除时若存在同名内置服务器需重建内置条目，而不是把该服务器从引擎摘掉。</p>
     */
    protected void applyLspDiff(HarnessEngine engine, Map<String, LspServerDo> oldMap, Map<String, LspServerDo> newMap,
                                List<String> applied, List<String> warnings) {
        try {
            boolean any = false;
            Map<String, LspServerParameters> builtins = LspManager.buildLspServers();

            for (String name : oldMap.keySet()) {
                if (newMap.containsKey(name)) {
                    continue;
                }
                try {
                    LspServerParameters builtin = builtins.get(name);
                    if (builtin == null) {
                        engine.removeLspServer(name);
                    } else {
                        builtin.setEnabled(isLspCommandInstalled(builtin.getCommand()));
                        engine.addLspServer(name, builtin);
                    }
                    any = true;
                } catch (Exception e) {
                    warnings.add("remove lsp " + name + " failed: " + e.getMessage());
                }
            }

            for (Map.Entry<String, LspServerDo> e : newMap.entrySet()) {
                String name = e.getKey();
                LspServerDo params = e.getValue();
                LspServerDo old = oldMap.get(name);
                try {
                    if (old == null) {
                        if (params.isEnabled()) {
                            engine.addLspServer(name, params);
                            any = true;
                        }
                    } else if (!configFingerprint(old).equals(configFingerprint(params))) {
                        engine.removeLspServer(name);
                        if (params.isEnabled()) {
                            engine.addLspServer(name, params);
                        }
                        any = true;
                    }
                } catch (Exception ex) {
                    warnings.add("apply lsp " + name + " failed: " + ex.getMessage());
                }
            }
            if (any) {
                applied.add("lspServers");
            }
        } catch (Exception e) {
            warnings.add("lspServers diff failed: " + e.getMessage());
        }
    }

    /**
     * 挂载池差分应用。变更条目按「先删后加」重建，保证 writeable / description 等字段生效。
     */
    protected void applyMountsDiff(HarnessEngine engine, Map<String, MountDo> oldMap, Map<String, MountDo> newMap,
                                   List<String> applied, List<String> warnings) {
        try {
            boolean any = false;

            for (String alias : oldMap.keySet()) {
                if (newMap.containsKey(alias)) {
                    continue;
                }
                try {
                    Mount current = engine.getMount(alias);
                    if (current != null && current.isPrimary()) {
                        continue; // 系统挂载池不可移除
                    }
                    engine.removeMount(alias);
                    any = true;
                } catch (Exception e) {
                    warnings.add("remove mount " + alias + " failed: " + e.getMessage());
                }
            }

            for (Map.Entry<String, MountDo> e : newMap.entrySet()) {
                String alias = e.getKey();
                MountDo mount = e.getValue();
                MountDo old = oldMap.get(alias);
                try {
                    if (old == null) {
                        engine.addMount(toMount(engine, alias, mount));
                        any = true;
                    } else if (!configFingerprint(old).equals(configFingerprint(mount))) {
                        engine.removeMount(alias);
                        engine.addMount(toMount(engine, alias, mount));
                        any = true;
                    }
                } catch (Exception ex) {
                    warnings.add("apply mount " + alias + " failed: " + ex.getMessage());
                }
            }
            if (any) {
                applied.add("mountPools");
            }
        } catch (Exception e) {
            warnings.add("mountPools diff failed: " + e.getMessage());
        }
    }

    private static Mount toMount(HarnessEngine engine, String alias, MountDo mount) {
        return Mount.builder()
                .alias(alias)
                .description(mount.getDescription())
                .type(mount.getType())
                // 与启动路径、界面添加保持同一策略：挂载池目录允许跟随 Junction/符号链接
                .source(FileMountSource.of(MountPathUtil.resolve(mount.getPath(), engine.getWorkspace()), true))
                .primary(mount.isPrimary())
                .enabled(mount.isEnabled())
                .writable(mount.isWriteable())
                .build();
    }

    private static boolean isLspCommandInstalled(List<String> command) {
        if (command == null || command.isEmpty()) {
            return false;
        }
        return LspManager.isCommandAvailable(command.get(0));
    }

    /**
     * 按内容指纹做 map 差分：+ 新增，- 删除，~ 内容变更。内容相同则不列入。
     */
    protected static <V> List<String> diffConfigMap(Map<String, V> oldMap, Map<String, V> newMap) {
        List<String> changes = new ArrayList<>();
        Set<String> oldKeys = oldMap != null ? oldMap.keySet() : Collections.emptySet();
        Set<String> newKeys = newMap != null ? newMap.keySet() : Collections.emptySet();

        for (String k : oldKeys) {
            if (!newKeys.contains(k)) {
                changes.add("-" + k);
            }
        }
        for (String k : newKeys) {
            if (!oldKeys.contains(k)) {
                changes.add("+" + k);
            } else if (!configFingerprint(oldMap.get(k)).equals(configFingerprint(newMap.get(k)))) {
                changes.add("~" + k);
            }
        }
        return changes;
    }

    protected static String configFingerprint(Object value) {
        return SettingsSync.configFingerprint(value);
    }
}

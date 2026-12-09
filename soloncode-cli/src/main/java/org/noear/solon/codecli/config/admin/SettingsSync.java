/*
 * Copyright 2017-2026 noear.org and authors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.noear.solon.codecli.config.admin;

import org.noear.snack4.ONode;
import org.noear.solon.ai.harness.HarnessEngine;
import org.noear.solon.codecli.config.AgentSettings;
import org.noear.solon.codecli.config.entity.ApiSourceDo;
import org.noear.solon.codecli.config.entity.LspServerDo;
import org.noear.solon.codecli.config.entity.McpServerDo;
import org.noear.solon.codecli.config.entity.ModelDo;
import org.noear.solon.codecli.config.entity.MountDo;
import org.noear.solon.codecli.workspace.WorkspaceContext;
import org.noear.solon.core.util.Assert;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;

/**
 * 多工作区配置同步与资产差分应用（不依赖请求上下文）。
 *
 * <p>模型、MCP、OpenApi 等带 scope 的资产保存后只写一次磁盘，但运行期每个工作区各有独立的
 * {@link AgentSettings} 与 {@link HarnessEngine}。若只更新来源工作区，其它工作区下一次保存会用自己
 * 过期的内存表重写全局 settings.json，把刚加的条目冲掉。因此保存后必须让其它工作区重新读盘并按差分热更新引擎。</p>
 *
 * <p>来源工作区一律由调用方显式给出：设置页取请求上下文，命令与后台线程取各自持有的工作区，
 * 不再隐式回退到默认工作区。</p>
 *
 * @author noear 2026/12/9 created
 */
public final class SettingsSync {
    private static final Logger LOG = LoggerFactory.getLogger(SettingsSync.class);

    private SettingsSync() {
    }

    /**
     * 资产快照：供「重载前 / 重载后」差分使用。
     * <p>Map 均做浅拷贝：{@link AgentSettings#copyFrom} 是原地 clear + putAll，
     * 直接持有原 Map 引用会被重载结果覆盖，差分也就失去意义。</p>
     */
    public static final class AssetSnapshot {
        public final String defaultModel;
        public final Map<String, ModelDo> models;
        public final Map<String, McpServerDo> mcpServers;
        public final Map<String, ApiSourceDo> apiServers;
        public final Map<String, LspServerDo> lspServers;
        public final Map<String, MountDo> mountPools;
        public final List<String> disallowedSkills;

        public AssetSnapshot(AgentSettings settings) {
            this.defaultModel = settings.getDefaultModel();
            this.models = new LinkedHashMap<>(settings.getModels());
            this.mcpServers = new LinkedHashMap<>(settings.getMcpServers());
            this.apiServers = new LinkedHashMap<>(settings.getApiServers());
            this.lspServers = new LinkedHashMap<>(settings.getLspServers());
            this.mountPools = new LinkedHashMap<>(settings.getMountPools());
            this.disallowedSkills = new ArrayList<>(settings.getPermission().getDisallowedSkills());
        }
    }

    /**
     * 单个其它工作区的同步上下文：其引擎 + 重载前/后的资产视图。
     */
    public static final class AssetSyncContext {
        public final WorkspaceContext workspace;
        public final HarnessEngine engine;
        public final AssetSnapshot before;
        public final AssetSnapshot after;
        public final List<String> warnings;

        AssetSyncContext(WorkspaceContext workspace, HarnessEngine engine,
                         AssetSnapshot before, AssetSnapshot after, List<String> warnings) {
            this.workspace = workspace;
            this.engine = engine;
            this.before = before;
            this.after = after;
            this.warnings = warnings;
        }
    }

    // ==================== 同步入口 ====================

    /**
     * 让其它已加载工作区按工作区视角重新读盘（global + 各自 local 覆盖），再用重载前后的差分热更新各自引擎。
     *
     * <p>必须在来源工作区保存之后调用：其它工作区 reload 需读到最新磁盘值。
     * scope=workspace 的条目不会外泄，各工作区的 local 覆盖也不会被破坏。</p>
     *
     * @param all    全部已加载工作区（可能含同一上下文的多个键，这里按实例去重）
     * @param cur    来源工作区（跳过）
     * @param tag    日志标签
     * @param syncer 对每个其它工作区执行的差分应用
     */
    public static void syncToOthers(Iterable<WorkspaceContext> all, WorkspaceContext cur,
                                    String tag, Consumer<AssetSyncContext> syncer) {
        List<String> warnings = new ArrayList<>();

        for (WorkspaceContext ctx : distinctOthers(all, cur)) {
            try {
                AgentSettings ws = ctx.getSettings();
                AssetSnapshot before = new AssetSnapshot(ws);
                ws.reloadInPlace();
                AssetSnapshot after = new AssetSnapshot(ws);
                syncer.accept(new AssetSyncContext(ctx, ctx.getEngine(), before, after, warnings));
            } catch (Exception e) {
                warnings.add(tag + " sync to workspace " + idOf(ctx) + " failed: " + e.getMessage());
            }
        }

        if (warnings.isEmpty() == false) {
            LOG.warn("[Settings] {} broadcast warnings: {}", tag, warnings);
        }
    }

    /**
     * 让其它已加载工作区重新读盘，不改引擎（适用于只影响展示的开关，如模型 enabled）。
     */
    public static void reloadOthers(Iterable<WorkspaceContext> all, WorkspaceContext cur) {
        for (WorkspaceContext ctx : distinctOthers(all, cur)) {
            try {
                ctx.getSettings().reloadInPlace();
            } catch (Exception e) {
                LOG.warn("[Settings] reload workspace {} failed: {}", idOf(ctx), e.getMessage());
            }
        }
    }

    /**
     * 模型（含默认模型）保存后同步到其它工作区。
     */
    public static void syncModels(Iterable<WorkspaceContext> all, WorkspaceContext cur) {
        syncToOthers(all, cur, "models", sync -> {
            applyModelsDiff(sync.engine, sync.before.models, sync.after.models, new ArrayList<>(), sync.warnings);
            if (Objects.equals(sync.before.defaultModel, sync.after.defaultModel) == false) {
                applyDefaultModel(sync.engine, sync.after.defaultModel, sync.after.models, new ArrayList<>(), sync.warnings);
            }
        });
    }

    /**
     * MCP 服务器保存后同步到其它工作区。
     */
    public static void syncMcpServers(Iterable<WorkspaceContext> all, WorkspaceContext cur) {
        syncToOthers(all, cur, "mcpServers", sync ->
                applyMcpDiff(sync.engine, sync.before.mcpServers, sync.after.mcpServers, new ArrayList<>(), sync.warnings));
    }

    /**
     * 按服务名把 MCP 配置应用到其它工作区的引擎（先重载各自内存，再按该工作区可见的配置加上或摘掉这一个服务）。
     *
     * <p>用于后台连接完成之后：此时其它工作区的内存可能已在写锁内重载过，按差分会漏掉这一条。
     * 各工作区读的是自己的视图，scope=workspace 的同名服务不会被别的工作区覆盖。</p>
     */
    public static void applyMcpServer(Iterable<WorkspaceContext> all, WorkspaceContext cur, String name) {
        List<String> warnings = new ArrayList<>();

        for (WorkspaceContext ctx : distinctOthers(all, cur)) {
            try {
                ctx.getSettings().reloadInPlace();
                McpServerDo params = ctx.getSettings().getMcpServers().get(name);
                if (params != null && params.isEnabled()) {
                    ctx.getEngine().addMcpServer(name, params);
                } else {
                    ctx.getEngine().removeMcpServer(name);
                }
            } catch (Exception e) {
                warnings.add("mcp " + name + " apply to workspace " + idOf(ctx) + " failed: " + e.getMessage());
            }
        }

        if (warnings.isEmpty() == false) {
            LOG.warn("[Settings] mcpServers broadcast warnings: {}", warnings);
        }
    }

    /**
     * OpenApi 服务器保存后同步到其它工作区。
     */
    public static void syncApiServers(Iterable<WorkspaceContext> all, WorkspaceContext cur) {
        syncToOthers(all, cur, "apiServers", sync ->
                applyApiDiff(sync.engine, sync.before.apiServers, sync.after.apiServers, new ArrayList<>(), sync.warnings));
    }

    // ==================== 资产差分应用（引擎为参数，支持任意工作区） ====================

    /**
     * 默认模型应用（仅当目标模型存在时）。
     */
    public static void applyDefaultModel(HarnessEngine engine, String defaultModel, Map<String, ModelDo> models,
                                         List<String> applied, List<String> warnings) {
        try {
            if (Assert.isEmpty(defaultModel)) {
                warnings.add("defaultModel cleared in settings; engine default kept (no empty default API)");
                return;
            }
            if (models == null || !models.containsKey(defaultModel)) {
                warnings.add("defaultModel points to missing model: " + defaultModel);
                return;
            }
            engine.setDefaultModel(defaultModel);
            applied.add("defaultModel");
        } catch (Exception e) {
            warnings.add("defaultModel apply failed: " + e.getMessage());
        }
    }

    /**
     * 模型差分应用。
     * <p>仅 enabled/visibled 变化时只改内存标志、不卸引擎模型；
     * 连接参数等实质内容变更才 remove+add；删除/新增按需处理。</p>
     */
    public static void applyModelsDiff(HarnessEngine engine, Map<String, ModelDo> oldModels, Map<String, ModelDo> newModels,
                                       List<String> applied, List<String> warnings) {
        try {
            boolean any = false;

            for (String name : oldModels.keySet()) {
                if (!newModels.containsKey(name)) {
                    try {
                        engine.removeModel(name);
                        any = true;
                    } catch (Exception e) {
                        warnings.add("remove model " + name + " failed: " + e.getMessage());
                    }
                }
            }

            for (Map.Entry<String, ModelDo> e : newModels.entrySet()) {
                String name = e.getKey();
                ModelDo config = e.getValue();
                ModelDo old = oldModels.get(name);
                try {
                    if (old == null) {
                        // 新增：与启动路径一致，始终 add（引擎按 enabled 过滤使用）
                        engine.addModel(config);
                        any = true;
                    } else if (!modelRuntimeFingerprint(old).equals(modelRuntimeFingerprint(config))) {
                        // 连接/身份等实质内容变更：先删后加
                        engine.removeModel(name);
                        engine.addModel(config);
                        any = true;
                    }
                    // 仅 enabled/visibled/scope 等 UI 标志变化：与 toggle 一致，不 rebuild
                } catch (Exception ex) {
                    warnings.add("apply model " + name + " failed: " + ex.getMessage());
                }
            }
            if (any) {
                applied.add("models");
            }
        } catch (Exception e) {
            warnings.add("models diff failed: " + e.getMessage());
        }
    }

    /**
     * 模型“引擎重建”指纹：忽略 enabled/visibled 等仅影响列表展示的字段。
     */
    public static String modelRuntimeFingerprint(ModelDo m) {
        if (m == null) {
            return "";
        }
        ONode n = ONode.ofBean(m);
        if (n.isObject()) {
            n.remove("enabled");
            n.remove("visibled");
            n.remove("scope");
        }
        return n.toJson();
    }

    /**
     * MCP 服务器差分应用。
     */
    public static void applyMcpDiff(HarnessEngine engine, Map<String, McpServerDo> oldMap, Map<String, McpServerDo> newMap,
                                    List<String> applied, List<String> warnings) {
        try {
            boolean any = false;

            for (String name : oldMap.keySet()) {
                if (!newMap.containsKey(name)) {
                    try {
                        engine.removeMcpServer(name);
                        any = true;
                    } catch (Exception e) {
                        warnings.add("remove mcp " + name + " failed: " + e.getMessage());
                    }
                }
            }

            for (Map.Entry<String, McpServerDo> e : newMap.entrySet()) {
                String name = e.getKey();
                McpServerDo params = e.getValue();
                McpServerDo old = oldMap.get(name);
                try {
                    if (old == null) {
                        if (params.isEnabled()) {
                            engine.addMcpServer(name, params);
                            any = true;
                        }
                    } else if (!configFingerprint(old).equals(configFingerprint(params))) {
                        engine.removeMcpServer(name);
                        if (params.isEnabled()) {
                            engine.addMcpServer(name, params);
                        }
                        any = true;
                    }
                } catch (Exception ex) {
                    warnings.add("apply mcp " + name + " failed: " + ex.getMessage());
                }
            }
            if (any) {
                applied.add("mcpServers");
            }
        } catch (Exception e) {
            warnings.add("mcpServers diff failed: " + e.getMessage());
        }
    }

    /**
     * OpenApi 服务器差分应用（引擎按 docUrl 标识）。
     */
    public static void applyApiDiff(HarnessEngine engine, Map<String, ApiSourceDo> oldMap, Map<String, ApiSourceDo> newMap,
                                    List<String> applied, List<String> warnings) {
        try {
            boolean any = false;

            for (Map.Entry<String, ApiSourceDo> e : oldMap.entrySet()) {
                String name = e.getKey();
                if (!newMap.containsKey(name)) {
                    try {
                        ApiSourceDo src = e.getValue();
                        if (src != null && Assert.isNotEmpty(src.getDocUrl())) {
                            engine.removeApiServer(src.getDocUrl());
                            any = true;
                        }
                    } catch (Exception ex) {
                        warnings.add("remove api " + name + " failed: " + ex.getMessage());
                    }
                }
            }

            for (Map.Entry<String, ApiSourceDo> e : newMap.entrySet()) {
                String name = e.getKey();
                ApiSourceDo source = e.getValue();
                ApiSourceDo old = oldMap.get(name);
                try {
                    if (old == null) {
                        if (source != null && source.isEnabled()) {
                            engine.addApiServer(source);
                            any = true;
                        }
                    } else if (!configFingerprint(old).equals(configFingerprint(source))) {
                        if (Assert.isNotEmpty(old.getDocUrl())) {
                            engine.removeApiServer(old.getDocUrl());
                        }
                        if (source != null && source.isEnabled()) {
                            engine.addApiServer(source);
                        }
                        any = true;
                    }
                } catch (Exception ex) {
                    warnings.add("apply api " + name + " failed: " + ex.getMessage());
                }
            }
            if (any) {
                applied.add("apiServers");
            }
        } catch (Exception e) {
            warnings.add("apiServers diff failed: " + e.getMessage());
        }
    }

    /**
     * 配置内容指纹（序列化后的 JSON）。
     */
    public static String configFingerprint(Object value) {
        if (value == null) {
            return "";
        }
        return ONode.ofBean(value).toJson();
    }

    // ==================== 内部 ====================

    /**
     * 其它工作区（按实例去重：同一上下文在注册表里可能同时挂在 ID 与路径两个键下）。
     */
    private static List<WorkspaceContext> distinctOthers(Iterable<WorkspaceContext> all, WorkspaceContext cur) {
        if (all == null) {
            return Collections.emptyList();
        }

        Set<WorkspaceContext> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        List<WorkspaceContext> list = new ArrayList<>();
        for (WorkspaceContext ctx : all) {
            if (ctx == null || ctx == cur || ctx.getEngine() == null || ctx.getSettings() == null) {
                continue;
            }
            if (seen.add(ctx)) {
                list.add(ctx);
            }
        }
        return list;
    }

    private static String idOf(WorkspaceContext ctx) {
        return ctx.getMeta() == null ? "?" : ctx.getMeta().getId();
    }
}

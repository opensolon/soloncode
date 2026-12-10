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
package org.noear.solon.codecli.api.web.settings;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.core.util.FileSize;
import org.noear.snack4.ONode;
import org.noear.solon.ai.agent.history.HistoryMode;
import org.noear.solon.ai.harness.extension.memory.MemoryExtension;
import org.noear.solon.ai.harness.extension.goal.GoalExtension;
import org.noear.solon.ai.harness.extension.loop.LoopExtension;

import org.noear.solon.codecli.workspace.WorkspaceManager;
import org.noear.solon.codecli.workspace.WorkspaceContext;
import org.noear.solon.codecli.workspace.WorkspaceRuntimePort;
import org.noear.solon.core.handle.UploadedFile;

import org.noear.solon.ai.harness.HarnessEngine;
import org.noear.solon.ai.ignore.IgnoreRules;
import org.noear.solon.codecli.workspace.filer.FilerIgnoreRules;
import org.noear.solon.annotation.*;
import org.noear.solon.codecli.config.AgentFlags;
import org.noear.solon.codecli.config.AgentSettings;
import org.noear.solon.codecli.config.ProxyConfig;
import org.noear.solon.codecli.config.entity.GeneralGroupDo;
import org.noear.solon.codecli.config.entity.LoopGroupDo;
import org.noear.solon.codecli.config.entity.PermissionGroupDo;
import org.noear.solon.codecli.config.entity.ApiSourceDo;
import org.noear.solon.codecli.config.entity.LspServerDo;
import org.noear.solon.codecli.config.entity.McpServerDo;
import org.noear.solon.codecli.config.entity.ModelDo;
import org.noear.solon.codecli.config.entity.MountDo;
import org.noear.solon.codecli.util.LogDirUtil;
import org.noear.solon.codecli.util.OsOpenUtil;
import org.noear.solon.codecli.util.ReasoningSupportUtil;
import org.noear.solon.codecli.workspace.WorkspaceLogRouter;
import org.noear.solon.Solon;
import org.noear.solon.codecli.market.skill.SkillMarket;
import org.noear.solon.codecli.api.web.service.SkinService;
import org.noear.solon.core.handle.Context;
import org.noear.solon.core.handle.Result;
import org.noear.solon.core.util.Assert;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;
import java.util.List;

/**
 * Web 设置控制器 —— SolonCode Web UI 的设置管理 HTTP 入口。
 *
 * <p>职责：管理 LLM 模型配置（增删改查、导入导出）、MCP 服务器配置（增删改查、连接检测）和 OpenApi 服务器配置。</p>
 *
 * <h3>主要功能分组</h3>
 * <ul>
 *   <li><b>LLM 模型管理</b>：从远程拉取模型列表、动态添加/移除/更新模型、设置默认模型、导入导出</li>
 *   <li><b>MCP 服务器管理</b>：服务器列表查询、添加/移除/更新、启用停用、连接检测、批量导入</li>
 *   <li><b>OpenApi 服务器管理</b>：服务器列表查询、添加/移除/更新、启用停用、连接检测、批量导入</li>
 *   <li><b>技能市场</b>：通过 {@link SkillMarket} 接口代理技能浏览、搜索和安装（委派给具体适配器）</li>
 * </ul>
 *
 * <p>所有配置统一通过 {@link AgentSettings} 持久化到单一文件 {@code settings.json}。</p>
 *
 * @author oisin 2026-3-13
 * @author noear 2026-4-18
 * @see WorkspaceWebController 等 controller 包领域 Controller（原 WebController 拆分）
 * @see SkillMarket 技能市场接口
 * @see AgentSettings 统一配置管理
 */
public class WebSettingsController extends BaseSettingsController {
    /**
     * 日志记录器
     */
    private static final Logger LOG = LoggerFactory.getLogger(WebSettingsController.class);

    public WebSettingsController(WorkspaceManager workspaceManager) {
        super(workspaceManager);
    }


    // ==================== 配置持久化 ====================


    /**
     * 从磁盘显式重载 settings.json 到当前实例，并差分应用到引擎。
     * <p>用于多实例共享 {@code ~/.soloncode/settings.json} 时，其它实例手动拉齐内存/引擎状态。</p>
     * <p>不会写回磁盘。mountPools / lspServers 仅更新内存，运行时完全生效可能需重启。</p>
     *
     * @param apply 是否应用引擎侧变更（默认 true）；false 时仅刷新内存，便于调试
     */
    @Post
    @Mapping("/web/settings/reload")
    public Result settingsReload(@Param(value = "apply", defaultValue = "true") boolean apply) {
        try {
            // 1) 快照旧状态（供差分；与 settings 同一 monitor，降低并发交错）
            String oldDefaultModel;
            String oldGeneralFp;
            String oldPermissionFp;
            String oldLoopFp;
            String oldProvidersFp;
            Map<String, ModelDo> oldModels;
            Map<String, McpServerDo> oldMcp;
            Map<String, ApiSourceDo> oldApi;
            Map<String, MountDo> oldMounts;
            Map<String, LspServerDo> oldLsp;
            boolean changed;

            // 锁当前工作区的 settings 实例（同一请求内 currentContext 稳定返回同一 WorkspaceContext）
            AgentSettings curSettings = settings();
            synchronized (curSettings) {
                oldDefaultModel = settings().getDefaultModel();
                oldGeneralFp = configFingerprint(settings().getGeneral());
                oldPermissionFp = configFingerprint(settings().getPermission());
                oldLoopFp = configFingerprint(settings().getLoop());
                oldProvidersFp = configFingerprint(settings().getProviders());
                oldModels = new LinkedHashMap<>(settings().getModels());
                oldMcp = new LinkedHashMap<>(settings().getMcpServers());
                oldApi = new LinkedHashMap<>(settings().getApiServers());
                oldMounts = new LinkedHashMap<>(settings().getMountPools());
                oldLsp = new LinkedHashMap<>(settings().getLspServers());

                // 2) 读盘 in-place（parse 成功后才 mutate；含 null→默认回落）
                changed = settings().reloadInPlace();
            }

            Map<String, Object> data = new LinkedHashMap<>();
            data.put("reloaded", changed);
            data.put("source", buildReloadSourceInfo());

            if (!changed) {
                data.put("changed", Collections.emptyMap());
                data.put("applied", Collections.emptyList());
                data.put("warnings", Collections.emptyList());
                return Result.succeed(data);
            }

            // 3) 变更摘要（按内容指纹；group 也按指纹，避免无变仍强制 apply）
            boolean generalChanged = !Objects.equals(oldGeneralFp, configFingerprint(settings().getGeneral()));
            boolean permissionChanged = !Objects.equals(oldPermissionFp, configFingerprint(settings().getPermission()));
            boolean loopChanged = !Objects.equals(oldLoopFp, configFingerprint(settings().getLoop()));
            boolean providersChanged = !Objects.equals(oldProvidersFp, configFingerprint(settings().getProviders()));
            boolean defaultModelChanged = !Objects.equals(oldDefaultModel, settings().getDefaultModel());

            Map<String, Object> changedMap = new LinkedHashMap<>();
            changedMap.put("general", generalChanged);
            changedMap.put("permission", permissionChanged);
            changedMap.put("loop", loopChanged);
            changedMap.put("defaultModel", defaultModelChanged);
            List<String> modelChanges = diffConfigMap(oldModels, settings().getModels());
            List<String> mcpChanges = diffConfigMap(oldMcp, settings().getMcpServers());
            List<String> apiChanges = diffConfigMap(oldApi, settings().getApiServers());
            List<String> mountChanges = diffConfigMap(oldMounts, settings().getMountPools());
            List<String> lspChanges = diffConfigMap(oldLsp, settings().getLspServers());
            changedMap.put("models", modelChanges);
            changedMap.put("mcpServers", mcpChanges);
            changedMap.put("apiServers", apiChanges);
            changedMap.put("mountPools", mountChanges);
            changedMap.put("lspServers", lspChanges);
            changedMap.put("providers", providersChanged); // providers 无 engine 对象，仅内存
            data.put("changed", changedMap);

            List<String> applied = new ArrayList<>();
            List<String> warnings = new ArrayList<>();

            // 4) apply engine（仅对真正变更的分组；general/permission 为全局配置，广播到所有已加载工作区引擎）
            if (apply) {
                if (generalChanged) {
                    applyGeneralToAllEngines(applied, warnings);
                    // 日志配置是进程级的（不分引擎），单独应用一次
                    applyLogSettings(settings().getGeneral(), warnings);
                }
                if (permissionChanged) {
                    // 其他工作区引擎同样需要重建主 Agent 使权限即时生效
                    applyPermissionToAllEngines(applied, warnings);
                }
                if (loopChanged) {
                    applied.add("loop"); // loop 仅内存：loop 插件经 maxErrors 供应器实时读 settings
                }

                if (defaultModelChanged) {
                    applyDefaultModel(engine(), settings().getDefaultModel(), settings().getModels(), applied, warnings);
                }

                applyModelsDiff(engine(), oldModels, settings().getModels(), applied, warnings);
                applyMcpDiff(engine(), oldMcp, settings().getMcpServers(), applied, warnings);
                applyApiDiff(engine(), oldApi, settings().getApiServers(), applied, warnings);

                if (!mountChanges.isEmpty()) {
                    warnings.add("mountPools changed; memory updated, restart recommended for full runtime effect");
                }
                if (!lspChanges.isEmpty()) {
                    warnings.add("lspServers changed; memory updated, restart recommended for full runtime effect");
                }
            }

            data.put("applied", applied);
            data.put("warnings", warnings);

            // 5) 通知前端（广播通道与内容均取当前工作区）
            WorkspaceRuntimePort curPort = runtimePort();
            if (curPort != null) {
                try {
                    ONode evt = new ONode().asObject()
                            .set("type", "settings_reloaded")
                            .set("changed", changedMap);
                    curPort.broadcastRaw(currentContext(), evt.toJson());
                } catch (Exception e) {
                    LOG.debug("[Settings] broadcast settings_reloaded failed: {}", e.getMessage());
                }
            }

            LOG.info("[Settings] Reloaded from disk: applied={}, warnings={}", applied, warnings);
            return Result.succeed(data);
        } catch (Exception e) {
            LOG.warn("[Settings] Reload failed: {}", e.getMessage());
            return Result.failure("reload failed: " + e.getMessage());
        }
    }

    /**
     * 管理台配置备份导入后的热重载入口。保留通用 settings reload，避免改变工作台设置页契约。
     */
    @Post
    @Mapping("/web/admin/backup/reload")
    public Result adminBackupReload() {
        return settingsReload(true);
    }

    private Map<String, Object> buildReloadSourceInfo() {
        Path globalFile = Paths.get(AgentFlags.getUserHome(), ".soloncode", "settings.json").toAbsolutePath();
        // 多工作区隔离：local 取当前工作区目录，而非启动目录
        Path localFile = Paths.get(engine().getWorkspace(), ".soloncode", "settings.json").toAbsolutePath();
        Map<String, Object> source = new LinkedHashMap<>();
        source.put("global", globalFile.toString());
        source.put("local", localFile.toString());
        source.put("globalExists", Files.exists(globalFile));
        source.put("localExists", Files.exists(localFile) && !localFile.toString().equals(globalFile.toString()));
        return source;
    }

    /**
     * 将 general 配置热应用到指定引擎（对齐 generalSave + 启动期可热更新字段）。
     * 调用前 settings 已 fillRuntimeDefaults，关键字段通常非 null。
     * <p>多工作区架构：全局设置保存后需对每个已加载工作区的引擎调用，
     * 引擎对象由调用方传入（默认传 engine() 即当前工作区引擎）。</p>
     */
    private void applyGeneralToEngine(HarnessEngine engine, GeneralGroupDo g, List<String> applied, List<String> warnings) {
        try {
            engine.setCompressionThreshold(g.getCompressionThresholdPercent() / 100.0D);
            engine.setSessionWindowSize(g.getSessionWindowSize());
            // 历史模式：无条件下发（清空即回到 final），下一轮新消息生效；会话自己选过的不受影响
            engine.setHistoryPolicy(WorkspaceManager.resolveHistoryPolicy(g.getHistoryMode()));
            engine.setModelRetries(g.getModelRetries());
            engine.setMcpRetries(g.getMcpRetries());
            engine.setApiRetries(g.getApiRetries());
            engine.setSandboxEnabled(g.isSandboxMode());
            engine.setSandboxAllowUserHome(g.isSandboxAllowUserHome());
            engine.setSandboxSystemRestrict(g.isSandboxSystemRestrict());
            // 目录/名称排除规则（统一来源）：设置页保存后热下发到引擎
            engine.setIgnoreRules(WorkspaceManager.resolveIgnoreRules(g));
            engine.setBashAsyncEnabled(g.isBashAsyncEnabled());
            engine.getExtension(MemoryExtension.class).ifPresent(memory -> {
                memory.setEnabled(g.isMemoryEnabled());
                memory.setExtractEnabled(g.isMemoryExtractEnabled());
                memory.setExtractModel(g.getMemoryExtractModel());
            });
            // Task 子代理任务异步机制：下一轮生效（关闭后只留同步的 task；已在后台的任务照常送达）
            engine.setTaskAsyncEnabled(g.isTaskAsyncEnabled());
            // 技能自动发现：下一轮生效（关闭时只提供会话选中或智能体声明的技能）
            engine.setSkillDiscoveryEnabled(g.isSkillDiscoveryEnabled());
            engine.setHitlEnabled(g.isHitlEnabled());

            // ── 模型默认（上下文长度 / 子代理并发数）──
            // 两者都是「模型自己没配时生效」的兜底值，因此直接下发到引擎，
            // 而不是回写到各模型配置（旧实现新建模型时套用，用户改通用默认对已有模型无效）。
            // 无条件下发：清空输入框（0 = 未设置）时必须回退到缺省 1m，
            // 否则引擎会保留上一次的值，与重启后的行为不一致
            engine.setCompressionDefaultContextLength(
                    WorkspaceManager.resolveCompressionDefaultContextLength(g.getModelDefaultContextLength()));

            // AiConfig.concurrency 的唯一消费方就是子代理并行调度
            //（0 = 未设置，harness 侧会归一到自身缺省值）
            if (g.getModelDefaultConcurrency() >= 0) {
                engine.setSubagentDefaultConcurrency(g.getModelDefaultConcurrency());
            }

            // 后台任务连续自动唤醒上限：无条件下发（0 = 不限），与并发数同样受引擎可变性约束
            applyTaskMaxConsecutiveWakes(engine, g);

            // MCP / LSP 的开关已并入工具权限（见 applyPermissionToEngine）
            if (engine.getOpenApiGatewayTalent() != null) {
                engine.getOpenApiGatewayTalent().setEnabled(g.isOpenApiEnabled());
            }

            // goalsEnabled：热更新 goal 插件开关（与启动装配同一入口：工具、/goal 命令与调度一并开关）
            try {
                boolean goalsEnabled = g.isGoalsEnabled();
                GoalExtension goalExt = engine.getExtension(GoalExtension.class).orElse(null);
                if (goalExt != null) {
                    goalExt.setEnabled(goalsEnabled);
                }
            } catch (Exception e) {
                warnings.add("goalsEnabled apply failed: " + e.getMessage());
            }

            // loopsEnabled：热更新 loop 插件开关（只关模型工具；/loop 命令与已有定时任务不受影响）
            try {
                engine.getExtension(LoopExtension.class).ifPresent(e -> e.setEnabled(g.isLoopsEnabled()));
            } catch (Exception e) {
                warnings.add("loopsEnabled apply failed: " + e.getMessage());
            }

            // 日志配置是进程级的，不在这里按引擎应用：见 applyLogSettings（日志保存与从磁盘重载时调用）

            applied.add("general");
        } catch (Exception e) {
            warnings.add("general apply failed: " + e.getMessage());
        }
    }

    private void applyPermissionToEngine(HarnessEngine engine, PermissionGroupDo p, List<String> applied, List<String> warnings) {
        try {
            // 白名单 + 黑名单一次重置，只重建一次主 Agent（避免双次 createMainAgent）
            try {
                engine.toolPermissionReset(p.getTools(), p.getDisallowedTools());
            } catch (NoSuchMethodError | AbstractMethodError err) {
                // 兼容尚未升级 harness 的运行环境
                engine.allowToolReset(p.getTools());
                engine.disallowToolReset(p.getDisallowedTools());
            }
            // 全局禁用 lsp 时一并关闭语言服务（写入后诊断不走 lsp 工具，只看 LspTalent 开关）
            WorkspaceManager.applyLspSwitch(engine);
            applied.add("permission");
        } catch (Exception e) {
            warnings.add("permission apply failed: " + e.getMessage());
        }
    }

    /**
     * 将 general 配置热广播到所有已加载工作区的引擎。
     * <p>当前工作区直接使用内存 settings（已 bindTo 更新）；
     * 其他工作区先从磁盘 reloadInPlace（global 已写盘，保留各自 local 覆盖语义），
     * 再用各自 settings 的 general 值热更新其引擎。</p>
     */
    private void applyGeneralToAllEngines(List<String> applied, List<String> warnings) {
        WorkspaceContext cur = currentContext();

        // 1) 当前工作区：内存 settings 已是最新，直接应用
        applyGeneralToEngine(engine(), settings().getGeneral(), applied, warnings);
        reloadFilerRules(cur, settings().getGeneral(), warnings);

        // 2) 其他已加载工作区：reload 后按各自配置应用（尊重 local 覆盖）
        for (WorkspaceContext ctx : workspaceManager().getContexts()) {
            if (ctx == cur || ctx == null || ctx.getEngine() == null) {
                continue;
            }
            try {
                AgentSettings ws = ctx.getSettings();
                ws.reloadInPlace();
                applyGeneralToEngine(ctx.getEngine(), ws.getGeneral(), applied, warnings);
                reloadFilerRules(ctx, ws.getGeneral(), warnings);
            } catch (Exception e) {
                warnings.add("general broadcast to workspace " + ctx.getMeta().getId() + " failed: " + e.getMessage());
            }
        }
    }

    /**
     * 文件面板规则热生效：文件树 / 搜索规则直接替换；监听只重建注册，不重启 WatchService（否则重启窗口内的变更会丢）。
     */
    private void reloadFilerRules(WorkspaceContext ctx, GeneralGroupDo g, List<String> warnings) {
        if (ctx == null) {
            return;
        }
        try {
            if (ctx.getFileService() != null) {
                // 文件搜索与 AI 文件工具共用同一套排除规则
                ctx.getFileService().reloadRules(WorkspaceManager.resolveTreeRules(g), WorkspaceManager.resolveIgnoreRules(g));
            }
            if (ctx.getFileWatchService() != null) {
                ctx.getFileWatchService().reloadRules(WorkspaceManager.resolveTreeRules(g));
            }
        } catch (Exception e) {
            warnings.add("filer rules reload failed: " + e.getMessage());
        }
    }

    /**
     * 将工具权限热广播到所有已加载工作区的引擎。
     * <p>当前工作区直接用内存 settings；其他工作区先从磁盘 reloadInPlace 后按各自配置应用，
     * 尊重各自 local 覆盖；重建各自主 Agent 即时生效。</p>
     */
    private void applyPermissionToAllEngines(List<String> applied, List<String> warnings) {
        WorkspaceContext cur = currentContext();
        for (WorkspaceContext ctx : workspaceManager().getContexts()) {
            if (ctx == null || ctx.getEngine() == null) {
                continue;
            }
            try {
                if (ctx != cur) {
                    ctx.getSettings().reloadInPlace();
                }
                applyPermissionToEngine(ctx.getEngine(), ctx.getSettings().getPermission(), applied, warnings);
            } catch (Exception e) {
                warnings.add("permission broadcast to workspace " + ctx.getMeta().getId() + " failed: " + e.getMessage());
            }
        }
    }


    // ==================== 设置：General 通用配置 ====================

    /**
     * 获取通用配置
     */
    @Get
    @Mapping("/web/settings/general")
    public Result<GeneralGroupDo> generalGet() {
        return Result.succeed(settings().getGeneral());
    }

    /**
     * 内置排除清单（供设置页渲染勾选框）：不落盘、不进 settings.json，永远取当前版本应用层的默认值。
     *
     * <p>{@code names} 是全部内置项，{@code locked} 是其中固定排除、页面置灰的项（版本库目录）。</p>
     */
    @Get
    @Mapping("/web/settings/general/filer-builtin")
    public Result<Map<String, List<String>>> filerBuiltinDirs() {
        Map<String, List<String>> data = new LinkedHashMap<>();
        data.put("names", FilerIgnoreRules.builtinNames());
        data.put("locked", FilerIgnoreRules.lockedNames());
        return Result.succeed(data);
    }

    /**
     * 校验文件树排除名：只接受单个目录名的字面值（参照 deepseek-harness：不接受路径、{@code ..}、通配符）。
     *
     * @return 第一个不合法的名字；都合法时返回 null
     */
    static String findInvalidFilerName(ONode node) {
        if (node == null || node.isArray() == false) {
            return null;
        }
        for (ONode item : node.getArray()) {
            String name = item.isNull() ? "" : item.getString().trim();
            if (name.isEmpty()) {
                continue;
            }
            if (IgnoreRules.isValidName(name) == false) {
                return name;
            }
        }
        return null;
    }

    /**
     * 当前请求所属工作区的日志目录（绝对路径，供「日志与诊断」页展示与复制）。
     * <p>只计算路径，不创建目录；与 {@link #logsOpen()} 打开的是同一个目录。</p>
     */
    @Get
    @Mapping("/web/settings/logs/dir")
    public Result<String> logsDir() {
        try {
            return Result.succeed(currentLogDir().getAbsolutePath());
        } catch (Exception e) {
            return Result.failure("获取日志目录失败: " + e.getMessage());
        }
    }

    /**
     * 打开当前请求所属工作区的日志目录（~/.soloncode/workspaces/&lt;工作区标识&gt;/logs/）
     * <p>启用 WorkspaceLogRouter 后，每个工作区的日志分流到各自目录，按当前工作区定位即真实写入位置。</p>
     */
    @Get
    @Mapping("/web/settings/logs/open")
    public Result logsOpen() {
        try {
            File dir = currentLogDir();

            //尚未产生日志文件时目录可能还不存在，直接建出来再打开
            if (dir.isDirectory() == false && dir.mkdirs() == false) {
                return Result.failure("无法创建日志目录: " + dir.getAbsolutePath());
            }

            OsOpenUtil.openDirectory(dir);
            return Result.succeed(dir.getAbsolutePath());
        } catch (Exception e) {
            return Result.failure("打开失败: " + e.getMessage());
        }
    }

    // ==================== 设置：日志与诊断 ====================

    /** 当前请求所属工作区的日志目录（按当前工作区定位：WorkspaceFilter 已解析并注入 WORKSPACE_CTX） */
    protected File currentLogDir() {
        return LogDirUtil.logDir(currentContext().getMeta().getPath());
    }

    /** 日志级别默认值（与 app.yml 的 solon.logging.appender.file.level 一致） */
    static final String DEFAULT_LOG_LEVEL = "INFO";
    /** 单文件大小限制默认值（与 AgentSettings 运行时默认一致） */
    static final String DEFAULT_LOG_FILE_MAX_SIZE = "10MB";
    /** 存档周期默认值（天，与 app.yml 的 solon.logging.appender.file.maxHistory 一致） */
    static final int DEFAULT_LOG_MAX_HISTORY = 7;

    /**
     * 保存日志配置（局部更新）。
     *
     * <p>只改 logLevel / logFileMaxSize / logMaxHistory 三个字段，不碰通用设置的其它字段，也不重新下发引擎。
     * 请求里没有的键保持不变；传 null 或空串表示回到默认值。先校验再写入，任一项不合法都不改动。</p>
     *
     * @return 归一后实际保存的三个值（供页面回填）
     */
    @Post
    @Mapping("/web/settings/logs/save")
    public Result<Map<String, Object>> logsSave(@Body String json) {
        ONode tmp = ONode.ofJson(json);
        if (tmp.isObject() == false) {
            return Result.failure("参数格式不正确");
        }

        GeneralGroupDo g = settings().getGeneral();
        String level = g.getLogLevel();
        String fileMaxSize = g.getLogFileMaxSize();
        Integer maxHistory = g.getLogMaxHistory();

        if (tmp.hasKey("logLevel")) {
            level = normalizeLogLevel(nodeText(tmp.get("logLevel")));
            if (level == null) {
                return Result.failure("日志级别不合法：" + nodeText(tmp.get("logLevel"))
                        + "（可选 TRACE、DEBUG、INFO、WARN、ERROR）");
            }
        }
        if (tmp.hasKey("logFileMaxSize")) {
            fileMaxSize = normalizeLogFileMaxSize(nodeText(tmp.get("logFileMaxSize")));
            if (fileMaxSize == null) {
                return Result.failure("单文件大小限制不合法：" + nodeText(tmp.get("logFileMaxSize"))
                        + "（如 10MB、512KB、1GB）");
            }
        }
        if (tmp.hasKey("logMaxHistory")) {
            maxHistory = normalizeLogMaxHistory(nodeText(tmp.get("logMaxHistory")));
            if (maxHistory == null) {
                return Result.failure("存档周期不合法：" + nodeText(tmp.get("logMaxHistory"))
                        + "（需为正整数天数）");
            }
        }

        g.setLogLevel(level);
        g.setLogFileMaxSize(fileMaxSize);
        g.setLogMaxHistory(maxHistory);

        saveSettings();
        // general 是公用配置：其它工作区要重读磁盘，否则它们内存里的旧日志值会在下次保存时把这次的改动写回去
        reloadOtherWorkspaces();

        applyLogSettings(g, new ArrayList<>());

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("logLevel", g.getLogLevel());
        data.put("logFileMaxSize", g.getLogFileMaxSize());
        data.put("logMaxHistory", g.getLogMaxHistory());
        return Result.succeed(data);
    }

    /** 取节点文本：null 节点返回 null，数字与字符串都按字面取 */
    private static String nodeText(ONode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        return node.getString();
    }

    /** 日志级别归一：空 → 默认 INFO；只接受 TRACE/DEBUG/INFO/WARN/ERROR（大小写不限）；不合法 → null */
    static String normalizeLogLevel(String v) {
        if (v == null || v.trim().isEmpty()) {
            return DEFAULT_LOG_LEVEL;
        }
        String s = v.trim().toUpperCase(Locale.ROOT);
        switch (s) {
            case "TRACE":
            case "DEBUG":
            case "INFO":
            case "WARN":
            case "ERROR":
                return s;
            default:
                return null;
        }
    }

    /**
     * 单文件大小限制归一：空 → 默认 10MB；必须能被 logback 解析且大于 0；不合法 → null。
     * <p>必须在服务端拦住：工作区 appender 懒加载时用 FileSize.valueOf 解析，写入非法值会让日志建不起来。</p>
     */
    static String normalizeLogFileMaxSize(String v) {
        if (v == null || v.trim().isEmpty()) {
            return DEFAULT_LOG_FILE_MAX_SIZE;
        }
        String s = v.trim();
        try {
            return FileSize.valueOf(s).getSize() > 0 ? s : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** 存档周期归一：空 → 默认 7 天；只接受正整数；不合法 → null */
    static Integer normalizeLogMaxHistory(String v) {
        if (v == null || v.trim().isEmpty()) {
            return DEFAULT_LOG_MAX_HISTORY;
        }
        String s = v.trim();
        if (s.matches("\\d{1,5}") == false) {
            return null;
        }
        int n = Integer.parseInt(s);
        return n > 0 ? n : null;
    }

    /**
     * 应用日志配置（进程级，不分工作区）：同步到 Solon.cfg()，设置根日志级别，
     * 再重建工作区 appender（下一条日志按新参数懒加载）。
     */
    private static void applyLogSettings(GeneralGroupDo g, List<String> warnings) {
        try {
            syncLogPropertiesToCfg(g);

            Level level = Level.toLevel(g.getLogLevel(), null);
            if (level != null) {
                LoggerContext ctx = (LoggerContext) LoggerFactory.getILoggerFactory();
                ctx.getLogger(Logger.ROOT_LOGGER_NAME).setLevel(level);
            }

            WorkspaceLogRouter.rebuildAll();
        } catch (Exception e) {
            warnings.add("log settings apply failed: " + e.getMessage());
        }
    }

    /**
     * 将日志配置同步到 Solon.cfg()（与 App.syncLogPropertiesToCfg 对齐，供保存后热更新使用）。
     */
    private static void syncLogPropertiesToCfg(GeneralGroupDo g) {
        try {
            if (g.getLogLevel() != null && !g.getLogLevel().isEmpty()) {
                Solon.cfg().setProperty("solon.logging.appender.file.level", g.getLogLevel());
            }
            if (g.getLogFileMaxSize() != null && !g.getLogFileMaxSize().isEmpty()) {
                Solon.cfg().setProperty("solon.logging.appender.file.maxFileSize", g.getLogFileMaxSize());
            }
            if (g.getLogMaxHistory() != null) {
                Solon.cfg().setProperty("solon.logging.appender.file.maxHistory", String.valueOf(g.getLogMaxHistory()));
            }
        } catch (Exception e) {
            //日志配置同步失败不影响设置保存链路
        }
    }

    /**
     * 保存通用配置
     */
    @Post
    @Mapping("/web/settings/general/save")
    public Result generalSave(@Body String json) throws Exception {
        ONode tmp = ONode.ofJson(json);
        if (tmp.isObject()) {
            // 先校验再绑定：验证失败时内存配置不能被半截改动
            String badName = findInvalidFilerName(tmp.get("filerExtraDirs"));
            if (badName == null) {
                badName = findInvalidFilerName(tmp.get("filerAllowDirs"));
            }
            if (badName != null) {
                return Result.failure("目录名不合法：" + badName
                        + "（只接受单个目录名，不支持路径、.. 与通配符 * ? [ ] { } !）");
            }

            // 日志配置只归「日志与诊断」的 /web/settings/logs/save 管：这里忽略，避免保存通用时把日志一并改掉
            tmp.remove("logLevel");
            tmp.remove("logFileMaxSize");
            tmp.remove("logMaxHistory");

            tmp.bindTo(settings().getGeneral());

            // 处理 proxyHost/proxyPort/noProxy 清空：bindTo 遇到 null 值会跳过，需要手动处理
            if (tmp.get("proxyHost").isNull()) {
                settings().getGeneral().setProxyHost(null);
            }
            if (tmp.get("noProxy").isNull()) {
                settings().getGeneral().setNoProxy(null);
            }
            if (tmp.get("proxyPort").isNull()) {
                settings().getGeneral().setProxyPort(0);
            }

            // 字体设置：字族名过滤（前端已过滤，这里做服务端兜底，防 CSS 注入）
            GeneralGroupDo g = settings().getGeneral();
            g.setUiFontFamily(sanitizeFontFamily(g.getUiFontFamily()));
            g.setUiFontMono(sanitizeFontFamily(g.getUiFontMono()));
            g.setUiFontScale(clampFontScale(g.getUiFontScale()));
            if (tmp.hasKey("uiFontFamily") && tmp.get("uiFontFamily").isNull()) {
                g.setUiFontFamily(null);
            }
            if (tmp.hasKey("uiFontMono") && tmp.get("uiFontMono").isNull()) {
                g.setUiFontMono(null);
            }
            if (tmp.hasKey("uiFontScale") && tmp.get("uiFontScale").isNull()) {
                g.setUiFontScale(null);
            }

            // 新建对话默认思考模式/推理强度：服务端归一（非法值落回 null）+ 清空处理
            g.setDefaultThinkingMode(normalizeDefaultThinkingMode(g.getDefaultThinkingMode()));
            g.setDefaultReasoningEffort(normalizeDefaultEffort(g.getDefaultReasoningEffort()));
            if (tmp.hasKey("defaultThinkingMode") && tmp.get("defaultThinkingMode").isNull()) {
                g.setDefaultThinkingMode(null);
            }
            if (tmp.hasKey("defaultReasoningEffort") && tmp.get("defaultReasoningEffort").isNull()) {
                g.setDefaultReasoningEffort(null);
            }

            // 历史模式：归一为小写模式名（无法识别的按 simple），空或传 null 回到未设置
            g.setHistoryMode(normalizeHistoryMode(g.getHistoryMode()));
            if (tmp.hasKey("historyMode") && tmp.get("historyMode").isNull()) {
                g.setHistoryMode(null);
            }

            // 模型默认（上下文长度/并发数）：负数与非数一律归一为 0（=未设置）
            g.setModelDefaultContextLength(Math.max(0L, g.getModelDefaultContextLength()));
            g.setModelDefaultConcurrency(Math.max(0, g.getModelDefaultConcurrency()));

            // 后台任务连续自动唤醒上限：传 null（不填）与 0 同义 = 不限；负数归 0
            if (tmp.hasKey("taskMaxConsecutiveWakes") && tmp.get("taskMaxConsecutiveWakes").isNull()) {
                g.setTaskMaxConsecutiveWakes(0);
            }
            g.setTaskMaxConsecutiveWakes(normalizeTaskMaxConsecutiveWakes(g.getTaskMaxConsecutiveWakes()));

            // 文件树展示规则：只承载「名字」，去空白、去空串、去重（不合法的名字上面已拒绝）
            g.setFilerAllowDirs(new ArrayList<>(IgnoreRules.normalize(g.getFilerAllowDirs())));
            g.setFilerExtraDirs(new ArrayList<>(IgnoreRules.normalize(g.getFilerExtraDirs())));
        }

        // 更新 HTTP 代理配置（热生效）
        ProxyConfig.update(settings().getGeneral());

        // 先写盘（global settings.json），再广播到所有已加载工作区引擎：
        // 其他工作区 reloadInPlace 需读到最新的磁盘全局值，才能正确叠加各自 local 覆盖
        saveSettings();

        // 热更新到所有已加载工作区的引擎（全局设置广播；含当前引擎 + 其他工作区引擎）
        applyGeneralToAllEngines(new ArrayList<>(), new ArrayList<>());

        return Result.succeed();
    }

    /**
     * 字体名过滤：黑名单式（与前端 app-ui.js sanitizeFontFamily 保持一致）。
     * 原先是 [\w\u4e00-\u9fa5...] 白名单，只放过拉丁与中日韩汉字，日文假名、韩文谚文、
     * 西里尔字母等字族名会被整条丢弃 —— 界面有 22 种语言，白名单在这里站不住。
     * 只拦真正能越出 CSS 声明的字符（; { } ( ) < > \ 与注释起止），其余非法写法交给
     * 浏览器解析器丢弃：自定义属性经 setProperty 走解析器，塞不进第二条声明。
     */
    private static String sanitizeFontFamily(String v) {
        if (v == null) {
            return null;
        }
        String s = v.trim();
        if (s.isEmpty()) {
            return null;
        }
        if (s.matches(".*[;{}()<>\\\\].*") || s.contains("/*") || s.contains("*/")) {
            return null;
        }
        return s.length() > 200 ? s.substring(0, 200) : s;
    }

    /** 字号缩放钳制到 0.85 ~ 1.5；1.0 视为默认（存 null） */
    private static Double clampFontScale(Double v) {
        if (v == null) {
            return null;
        }
        double n = v;
        if (n < 0.85D) {
            n = 0.85D;
        } else if (n > 1.5D) {
            n = 1.5D;
        }
        n = Math.round(n * 100D) / 100D;
        return n == 1.0D ? null : n;
    }

    /** 新建对话默认思考模式归一：仅 on|off 有效；auto/空/非法 → null（不干预） */
    private static String normalizeDefaultThinkingMode(String v) {
        return ReasoningSupportUtil.normalizeThinkingMode(v);
    }

    /**
     * 新建对话默认推理强度归一：仅 low|medium|high|max 有效；auto/空/非法 → null。
     * <p>显式拒绝 "none"：那是旧前端把「关闭思考」编码进 effort 的历史做法，
     * 全局默认不应再承载这个语义 —— 要关思考请用 defaultThinkingMode=off。</p>
     */
    private static String normalizeDefaultEffort(String v) {
        String e = ReasoningSupportUtil.normalizeEffort(v);
        return "none".equals(e) ? null : e;
    }

    /** 历史模式归一：存 simple|digest|full|tiered 小写模式名（无法识别的按 simple）；空 → null（未设置） */
    static String normalizeHistoryMode(String v) {
        return v == null || v.trim().isEmpty() ? null : HistoryMode.of(v).code();
    }

    /** 后台任务连续自动唤醒上限归一：0 = 不限，负数归 0（引擎对负数会抛错） */
    static int normalizeTaskMaxConsecutiveWakes(int v) {
        return Math.max(0, v);
    }

    /**
     * 把「后台任务连续自动唤醒上限」热下发到引擎（下一次判断是否自动开通知轮时生效）。
     * <p>与子代理并发数一样走引擎 setter；不可变引擎会抛 IllegalStateException，
     * 由调用方（applyGeneralToEngine）统一记入 warnings。</p>
     */
    static void applyTaskMaxConsecutiveWakes(HarnessEngine engine, GeneralGroupDo g) {
        engine.setTaskMaxConsecutiveWakes(normalizeTaskMaxConsecutiveWakes(g.getTaskMaxConsecutiveWakes()));
    }

    // ==================== 设置：皮肤 Skin ====================

    /**
     * 皮肤列表：预置 + 本地安装，并返回当前激活皮肤
     */
    @Get
    @Mapping("/web/settings/skins/list")
    public Result skinsList() {
        List<Map<String, Object>> skins = new ArrayList<>();

        // 预置
        String[][] builtins = new String[][]{
                {"default", "默认", "纯净默认外观"},
                {"eyecare", "护眼", "柔和暖绿，长时间阅读更舒适"},
                {"contrast", "高对比", "强化可读性，无装饰背景"}
        };
        String active = normalizeActiveSkin(settings().getGeneral().getActiveSkin());
        for (String[] b : builtins) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", b[0]);
            item.put("displayName", b[1]);
            item.put("description", b[2]);
            item.put("source", "builtin");
            item.put("active", b[0].equals(active));
            item.put("hasPreview", false);
            skins.add(item);
        }

        // 本地
        for (Map<String, Object> local : skinService.listInstalled()) {
            local.put("active", String.valueOf(local.get("name")).equals(active));
            skins.add(local);
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("activeSkin", active);
        data.put("skins", skins);
        return Result.succeed(data);
    }

    /**
     * 安装本地 zip 皮肤。
     *
     * <p>两种方式：</p>
     * <ul>
     *   <li>multipart 上传：表单字段 {@code file}</li>
     *   <li>工作区路径：查询参数 {@code file=xxx.zip}（相对当前 workspace，供聊天一键安装链接）</li>
     * </ul>
     */
    @Post
    @Mapping("/web/settings/skins/install")
    public Result skinsInstall(Context ctx, String file) throws Exception {
        try {
            String name;
            if (!Assert.isEmpty(file)) {
                // 聊天一键安装：从工作区相对路径读取 zip
                name = installSkinFromWorkspaceFile(file);
            } else {
                UploadedFile uploaded = ctx.file("file");
                if (uploaded == null) {
                    return Result.failure("请上传皮肤 zip 文件，或提供 file 工作区路径参数");
                }
                String filename = uploaded.getName();
                if (filename == null || !filename.toLowerCase(Locale.ROOT).endsWith(".zip")) {
                    return Result.failure("仅支持 .zip 皮肤包");
                }
                name = skinService.installZip(uploaded.getContent(), filename);
            }
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("name", name);
            return Result.succeed(data);
        } catch (IllegalArgumentException e) {
            return Result.failure(e.getMessage());
        } catch (Exception e) {
            LOG.warn("Install skin failed: {}", e.getMessage());
            return Result.failure("安装失败: " + e.getMessage());
        }
    }

    /**
     * 从当前 workspace 相对路径安装皮肤 zip（防路径穿越，仅 .zip）。
     */
    private String installSkinFromWorkspaceFile(String relativeFile) throws Exception {
        if (Assert.isEmpty(relativeFile)) {
            throw new IllegalArgumentException("缺少 file 参数");
        }
        String rel = relativeFile.trim().replace('\\', '/');
        while (rel.startsWith("./")) {
            rel = rel.substring(2);
        }
        if (rel.startsWith("/") || rel.contains(":") || rel.contains("..")) {
            throw new IllegalArgumentException("非法文件路径");
        }
        if (!rel.toLowerCase(Locale.ROOT).endsWith(".zip")) {
            throw new IllegalArgumentException("仅支持 .zip 皮肤包");
        }

        Path workspace = Paths.get(engine().getWorkspace()).toAbsolutePath().normalize();
        Path zipPath = workspace.resolve(rel).normalize();
        if (!zipPath.startsWith(workspace)) {
            throw new IllegalArgumentException("非法文件路径");
        }
        if (!Files.isRegularFile(zipPath)) {
            throw new IllegalArgumentException("皮肤 zip 不存在: " + rel);
        }

        return skinService.installZipFile(zipPath);
    }

    /**
     * 激活皮肤（name 为空或 default 表示恢复默认）
     */
    @Post
    @Mapping("/web/settings/skins/activate")
    public Result skinsActivate(@Body String json) {
        ONode root = ONode.ofJson(json == null ? "{}" : json);
        String name = root.get("name").getString();
        name = normalizeActiveSkin(name);

        if (!"default".equals(name) && !SkinService.builtinNames().contains(name) && !skinService.isInstalled(name)) {
            return Result.failure("皮肤不存在: " + name);
        }

        settings().getGeneral().setActiveSkin("default".equals(name) ? null : name);
        saveSettings();
        reloadOtherWorkspaces();

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("activeSkin", name);
        return Result.succeed(data);
    }

    /**
     * 卸载本地皮肤；若卸载的是当前激活皮肤则回退默认
     */
    @Post
    @Mapping("/web/settings/skins/uninstall")
    public Result skinsUninstall(@Body String json) throws Exception {
        ONode root = ONode.ofJson(json == null ? "{}" : json);
        String name = root.get("name").getString();
        if (Assert.isEmpty(name)) {
            return Result.failure("缺少皮肤 name");
        }
        try {
            skinService.uninstall(name);
        } catch (IllegalArgumentException e) {
            return Result.failure(e.getMessage());
        }

        String active = normalizeActiveSkin(settings().getGeneral().getActiveSkin());
        if (name.equals(active)) {
            settings().getGeneral().setActiveSkin(null);
            active = "default";
            saveSettings();
            reloadOtherWorkspaces();
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("activeSkin", active);
        return Result.succeed(data);
    }

    /**
     * 导出本地皮肤为 zip（便于分享给朋友再导入）
     */
    @Get
    @Mapping("/web/settings/skins/export")
    public void skinsExport(Context ctx, String name) throws Exception {
        if (Assert.isEmpty(name)) {
            ctx.status(400);
            ctx.output("missing name");
            return;
        }
        try {
            byte[] zip = skinService.exportZip(name);
            String safeName = name.replaceAll("[^a-zA-Z0-9_-]", "_");
            if (safeName.isEmpty()) {
                safeName = "skin";
            }
            ctx.contentType("application/zip");
            ctx.headerSet("Content-Disposition", "attachment; filename=\"" + safeName + ".zip\"");
            ctx.headerSet("Cache-Control", "no-cache");
            ctx.output(zip);
        } catch (IllegalArgumentException e) {
            ctx.status(400);
            ctx.output(e.getMessage());
        } catch (Exception e) {
            LOG.warn("Export skin failed: {}", e.getMessage());
            ctx.status(500);
            ctx.output("export failed: " + e.getMessage());
        }
    }

    /**
     * 代理读取本地皮肤文件（skin.css / preview / assets/*）
     */
    @Get
    @Mapping("/web/settings/skins/file")
    public void skinsFile(Context ctx, String name, String file) throws Exception {
        if (Assert.isEmpty(name) || Assert.isEmpty(file)) {
            ctx.status(400);
            ctx.output("missing name or file");
            return;
        }
        // CSS 需要改写相对 url
        if ("skin.css".equals(file)) {
            String css = skinService.loadCssWithRewrittenUrls(name);
            if (css == null) {
                ctx.status(404);
                ctx.output("skin css not found");
                return;
            }
            ctx.contentType("text/css; charset=utf-8");
            ctx.headerSet("Cache-Control", "no-cache");
            ctx.output(css);
            return;
        }

        Path path = skinService.resolveSkinFile(name, file);
        if (path == null) {
            ctx.status(404);
            ctx.output("file not found");
            return;
        }
        byte[] bytes = Files.readAllBytes(path);
        ctx.contentType(skinService.guessContentType(file));
        ctx.headerSet("Cache-Control", "private, max-age=3600");
        ctx.output(bytes);
    }

    private String normalizeActiveSkin(String name) {
        if (Assert.isEmpty(name) || "default".equals(name)) {
            return "default";
        }
        if (!skinService.isValidSkinName(name)) {
            return "default";
        }
        if (SkinService.builtinNames().contains(name)) {
            return name;
        }
        if (skinService.isInstalled(name)) {
            return name;
        }
        return "default";
    }

    // ==================== 设置：Loop Goal 配置 ====================

    /**
     * 获取 Loop Goal 配置
     */
    @Get
    @Mapping("/web/settings/loop")
    public Result<LoopGroupDo> loopGet() {
        return Result.succeed(settings().getLoop());
    }

    /**
     * 保存 Loop Goal 配置
     */
    @Post
    @Mapping("/web/settings/loop/save")
    public Result loopSave(@Body String json) throws Exception {
        ONode tmp = ONode.ofJson(json);
        if (tmp.isObject()) {
            tmp.bindTo(settings().getLoop());
        }
        saveSettings();
        // loop 为公用（无 scope）配置：其它工作区的 loop 插件读取各自 settings.loop，
        // 必须重读磁盘才能拿到最新值
        reloadOtherWorkspaces();
        return Result.succeed();
    }

    // ==================== 设置：Permission 工具权限配置 ====================

    /**
     * 获取全局工具权限配置（白名单 tools / 黑名单 disallowedTools）
     */
    @Get
    @Mapping("/web/settings/permission")
    public Result<PermissionGroupDo> permissionGet() {
        return Result.succeed(settings().getPermission());
    }

    /**
     * 保存全局工具权限配置。
     * <p>tools 为可选的允许白名单（支持通配，如 {@code **}、{@code mcp__*}）；
     * 未传时保留现有白名单，传入空数组时按 {@code **} 处理。
     * disallowedTools 为禁用黑名单（包括 {@code mcp}）。保存后通过工具权限重置热更新，
     * 引擎会重建主 Agent 即时生效，无需重启。</p>
     */
    @Post
    @Mapping("/web/settings/permission/save")
    public Result permissionSave(@Body String json) throws Exception {
        ONode root = ONode.ofJson(json);
        if (root.isObject() == false) {
            return Result.failure("invalid body");
        }

        if (root.hasKey("tools") && root.get("tools").isArray() == false) {
            return Result.failure("tools must be an array");
        }
        if (root.hasKey("disallowedTools") && root.get("disallowedTools").isArray() == false) {
            return Result.failure("disallowedTools must be an array");
        }
        List<String> tools = root.hasKey("tools") ? readPermissionTools(root.get("tools")) : null;
        List<String> disallowedTools = root.hasKey("disallowedTools")
                ? readPermissionTools(root.get("disallowedTools")) : null;
        // 未提交的字段保持原值，避免通用页面覆盖高级白名单或技能权限。
        if (tools != null) {
            settings().getPermission().getTools().clear();
            settings().getPermission().getTools().addAll(tools.isEmpty()
                    ? java.util.Collections.singletonList("**") : tools);
        }
        if (disallowedTools != null) {
            settings().getPermission().getDisallowedTools().clear();
            settings().getPermission().getDisallowedTools().addAll(disallowedTools);
        }
        // 先写盘（global settings.json），再广播到所有已加载工作区的引擎（重建各自主 Agent 即时生效）：
        // 其他工作区 reloadInPlace 需读到最新的磁盘全局值，才能正确叠加各自 local 覆盖
        saveSettings();
        applyPermissionToAllEngines(new ArrayList<>(), new ArrayList<>());
        LOG.info("[Settings] Permission updated: tools={}, disallowedTools={}",
                settings().getPermission().getTools(), settings().getPermission().getDisallowedTools());
        return Result.succeed();
    }
    private List<String> readPermissionTools(ONode node) {
        List<String> values = new ArrayList<>();
        for (ONode item : node.getArray()) {
            String raw = item.getString();
            if (Assert.isEmpty(raw)) continue;
            String value = raw.trim();
            if (!value.isEmpty() && !values.contains(value)) values.add(value);
        }
        return values;
    }
}
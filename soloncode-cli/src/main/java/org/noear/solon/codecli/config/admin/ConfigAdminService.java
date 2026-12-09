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

import org.noear.solon.ai.harness.HarnessEngine;
import org.noear.solon.ai.mcp.McpProtocol;
import org.noear.solon.codecli.config.AgentFlags;
import org.noear.solon.codecli.config.AgentSettings;
import org.noear.solon.codecli.config.McpTypeResolver;
import org.noear.solon.codecli.config.entity.ApiSourceDo;
import org.noear.solon.codecli.config.entity.McpServerDo;
import org.noear.solon.codecli.config.entity.ModelDo;
import org.noear.solon.codecli.workspace.WorkspaceContext;
import org.noear.solon.core.util.Assert;
import org.noear.solon.lang.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.InetAddress;
import java.net.MalformedURLException;
import java.net.URL;
import java.net.UnknownHostException;
import java.util.Collections;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;

/**
 * 配置管理服务：模型、MCP 服务、OpenApi 源的增删与启停（设置页与 /llm、/mcp、/openapi 命令共用）。
 *
 * <p>每个写操作的固定流程：校验 → 规范化 → 改引擎 → 改本工作区 settings → 保存（失败即抛出）→ 同步其它工作区。
 * 来源工作区由构造参数显式给出，不依赖请求上下文，可在命令线程与后台线程上使用。</p>
 *
 * <p>失败以 {@link ConfigAdminException} 抛出，消息可直接展示给用户。</p>
 *
 * @author noear 2026/12/9 created
 */
public class ConfigAdminService {
    private static final Logger LOG = LoggerFactory.getLogger(ConfigAdminService.class);

    /**
     * 进程级写锁：各工作区持有各自的 AgentSettings，但保存时都会用自己的内存整表重写同一个全局 settings.json。
     * 两个工作区并发写时，后写的一方会冲掉先写的条目（它的内存里还没有）。这里把「改内存 → 保存 → 同步其它工作区」
     * 串成一个临界区：后一个写入者进来时，前一个写入已经同步到它的内存。
     * MCP 的跨工作区同步在后台连接完成后进行（npx 首次运行可能要几十秒），不在锁内。
     */
    private static final Object WRITE_LOCK = new Object();

    private final WorkspaceContext cur;
    private final Supplier<? extends Iterable<WorkspaceContext>> all;
    private final McpConnectService connectService;

    /**
     * @param cur 来源工作区（本次操作所属工作区）
     * @param all 全部已加载工作区（用于把变更同步到其它工作区；可返回空集合）
     */
    public ConfigAdminService(WorkspaceContext cur, Supplier<? extends Iterable<WorkspaceContext>> all) {
        this(cur, all, McpConnectService.getInstance());
    }

    ConfigAdminService(WorkspaceContext cur, Supplier<? extends Iterable<WorkspaceContext>> all,
                       McpConnectService connectService) {
        if (cur == null) {
            throw new IllegalArgumentException("workspace context is required");
        }
        this.cur = cur;
        this.all = all == null ? Collections::emptyList : all;
        this.connectService = connectService;
    }

    public WorkspaceContext workspace() {
        return cur;
    }

    private AgentSettings settings() {
        return cur.getSettings();
    }

    private HarnessEngine engine() {
        return cur.getEngine();
    }

    private Iterable<WorkspaceContext> others() {
        Iterable<WorkspaceContext> list = all.get();
        return list == null ? Collections.<WorkspaceContext>emptyList() : list;
    }

    // ==================== 作用域 ====================

    /**
     * 作用域只有两种：user（全局，默认）与 workspace（仅本工作区）。空值与其它取值一律按 user 处理。
     */
    public static String normalizeScope(@Nullable String scope) {
        if (AgentFlags.SCOPE_LOCAL.equals(scope)) {
            return AgentFlags.SCOPE_LOCAL;
        }
        return AgentFlags.SCOPE_USER;
    }

    /**
     * 是否为合法的作用域取值（命令参数严格校验用）
     */
    public static boolean isValidScope(@Nullable String scope) {
        return AgentFlags.SCOPE_USER.equals(scope) || AgentFlags.SCOPE_LOCAL.equals(scope);
    }

    // ==================== 模型 ====================

    /**
     * 本工作区可见的模型（只读视图）
     */
    public Map<String, ModelDo> models() {
        return Collections.unmodifiableMap(settings().getModels());
    }

    public @Nullable String defaultModel() {
        return settings().getDefaultModel();
    }

    /**
     * 添加模型。
     *
     * @param config    模型配置（apiUrl、model 必填）
     * @param asDefault 同时设为默认模型
     * @param replace   同名时是否覆盖（设置页沿用覆盖语义；命令不允许覆盖）
     * @return 模型名（name 为空时取 model）
     */
    public String addModel(ModelDo config, boolean asDefault, boolean replace) {
        if (config == null || Assert.isEmpty(config.getApiUrl()) || Assert.isEmpty(config.getModel())) {
            throw new ConfigAdminException("apiUrl and model are required");
        }

        // 模型名带 [1m]/[256k] 后缀时统一剥离并回填上下文长度；接口规范、输入类型同步规范化
        ModelDoNormalizer.normalizeForAdd(config);
        config.setScope(normalizeScope(config.getScope()));

        String name = config.getNameOrModel();
        AgentSettings settings = settings();

        synchronized (WRITE_LOCK) {
            if (replace == false && settings.getModels().containsKey(name)) {
                throw new ConfigAdminException("Model already exists: " + name);
            }

            engine().addModel(config);
            settings.getModels().put(name, config);

            if (asDefault) {
                settings.setDefaultModel(name);
                engine().setDefaultModel(name);
            }

            save(settings);
            SettingsSync.syncModels(others(), cur);
        }

        LOG.info("[Settings] Model added: {}", name);
        return name;
    }

    /**
     * 删除模型。
     *
     * @return 配置中原本是否存在该模型
     */
    public boolean removeModel(String name) {
        requireName(name);
        AgentSettings settings = settings();

        boolean existed;
        synchronized (WRITE_LOCK) {
            engine().removeModel(name);
            existed = settings.getModels().remove(name) != null;
            save(settings);
            SettingsSync.syncModels(others(), cur);
        }

        LOG.info("[Settings] Model removed: {}", name);
        return existed;
    }

    /**
     * 启用 / 停用模型（只改标志，不重建引擎模型；其它工作区重读即可）。
     */
    public void setModelEnabled(String name, boolean enabled) {
        requireName(name);
        AgentSettings settings = settings();

        synchronized (WRITE_LOCK) {
            ModelDo target = findModel(settings, name);
            if (target == null) {
                throw new ConfigAdminException("Model not found: " + name);
            }
            target.setEnabled(enabled);
            save(settings);
            SettingsSync.reloadOthers(others(), cur);
        }

        LOG.info("[Settings] Model {} {}", name, enabled ? "enabled" : "disabled");
    }

    /**
     * 设为默认模型。
     */
    public void setDefaultModel(String name) {
        requireName(name);
        AgentSettings settings = settings();

        synchronized (WRITE_LOCK) {
            if (settings.getModels().containsKey(name) == false) {
                throw new ConfigAdminException("Model not found: " + name);
            }
            settings.setDefaultModel(name);
            engine().setDefaultModel(name);
            save(settings);
            SettingsSync.syncModels(others(), cur);
        }

        LOG.info("[Settings] Default model -> {}", name);
    }

    private static @Nullable ModelDo findModel(AgentSettings settings, String name) {
        ModelDo direct = settings.getModels().get(name);
        if (direct != null) {
            return direct;
        }
        for (ModelDo config : settings.getModels().values()) {
            if (name.equals(config.getNameOrModel())) {
                return config;
            }
        }
        return null;
    }

    // ==================== MCP ====================

    /**
     * 规范化 MCP 协议：不填或 auto 归为 null（自动协商，不写进配置）；legacy / modern 转小写。
     *
     * @param type 标准化后的通道（sse 只支持旧协议）
     * @throws ConfigAdminException 取值无法识别，或 sse 搭配 modern
     */
    public static @Nullable String normalizeProtocol(@Nullable String protocol, @Nullable String type) {
        if (McpProtocol.isValid(protocol) == false) {
            throw new ConfigAdminException("protocol must be auto, legacy or modern: " + protocol);
        }

        if (McpProtocol.isAuto(protocol)) {
            return null;
        }

        String value = protocol.trim().toLowerCase(Locale.ROOT);
        if (McpProtocol.MODERN.equals(value) && McpTypeResolver.TYPE_SSE.equals(McpTypeResolver.standardize(type))) {
            throw new ConfigAdminException("the sse transport only supports the legacy protocol");
        }
        return value;
    }

    /**
     * 本工作区可见的 MCP 服务（只读视图）
     */
    public Map<String, McpServerDo> mcpServers() {
        return Collections.unmodifiableMap(settings().getMcpServers());
    }

    /**
     * 后台连接状态（无记录返回 null：启动时已连接或未纳管）
     */
    public McpConnectService.Status mcpStatus(String name) {
        return connectService.statusOf(cur, name);
    }

    /**
     * 添加 MCP 服务：先落盘、立即返回，真实连接交给后台串行执行（连接完成后再同步到其它工作区）。
     */
    public void addMcpServer(String name, McpServerDo params) {
        requireName(name);
        if (params == null) {
            throw new ConfigAdminException("server params are required");
        }

        String type = McpTypeResolver.standardize(params.getTypeOrTransport());
        if (type == null) {
            throw new ConfigAdminException("type is required");
        }
        if (McpTypeResolver.isValid(type) == false) {
            throw new ConfigAdminException("Unsupported type: " + params.getTypeOrTransport());
        }
        params.setType(type);

        // 传输协议互斥：stdio 只认 command，http 类只认 url
        if (McpTypeResolver.isStdio(type)) {
            if (Assert.isEmpty(params.getCommand())) {
                throw new ConfigAdminException("command is required for stdio server");
            }
            if (Assert.isNotEmpty(params.getUrl())) {
                throw new ConfigAdminException("url is not allowed for stdio server");
            }
        } else {
            if (Assert.isEmpty(params.getUrl())) {
                throw new ConfigAdminException("url is required for " + type + " server");
            }
            if (Assert.isNotEmpty(params.getCommand())) {
                throw new ConfigAdminException("command is not allowed for " + type + " server");
            }
        }

        params.setProtocol(normalizeProtocol(params.getProtocol(), type));
        params.setScope(normalizeScope(params.getScope()));
        AgentSettings settings = settings();

        synchronized (WRITE_LOCK) {
            if (settings.getMcpServers().containsKey(name)) {
                throw new ConfigAdminException("Server name already exists: " + name);
            }
            settings.getMcpServers().put(name, params);
            save(settings);
            // 其它工作区的内存先跟上磁盘（防止它们下次保存时冲掉这一条）；引擎侧等后台连接完成后再按名应用
            SettingsSync.reloadOthers(others(), cur);
        }

        scheduleConnect(name, params);
        LOG.info("[Settings] MCP server added: {}", name);
    }

    /**
     * 删除 MCP 服务（并关闭连接）。
     *
     * @return 配置中原本是否存在该服务
     */
    public boolean removeMcpServer(String name) {
        requireName(name);
        AgentSettings settings = settings();

        boolean existed;
        synchronized (WRITE_LOCK) {
            existed = settings.getMcpServers().remove(name) != null;
            save(settings);
            engine().removeMcpServer(name);
            connectService.clear(cur, name);
            SettingsSync.syncMcpServers(others(), cur);
        }

        LOG.info("[Settings] MCP server removed: {}", name);
        return existed;
    }

    /**
     * 启用 / 停用 MCP 服务。启用：先落盘，连接交给后台；停用：即时断开、标记为 disabled。
     */
    public void setMcpEnabled(String name, boolean enabled) {
        requireName(name);
        AgentSettings settings = settings();

        McpServerDo params;
        synchronized (WRITE_LOCK) {
            params = settings.getMcpServers().get(name);
            if (params == null) {
                throw new ConfigAdminException("Server not found: " + name);
            }
            params.setEnabled(enabled);

            if (enabled) {
                save(settings);
                SettingsSync.reloadOthers(others(), cur);
            } else {
                // 停用：断开是即时的（关进程），其它工作区的同步也很轻，一并放在临界区里
                engine().removeMcpServer(name);
                save(settings);
                connectService.mark(cur, name, McpConnectService.STATE_DISABLED, null);
                SettingsSync.syncMcpServers(others(), cur);
            }
        }

        if (enabled) {
            scheduleConnect(name, params);
        }
        LOG.info("[Settings] MCP server toggled: {} -> {}", name, enabled);
    }

    /**
     * 提交后台连接：连接完成后（无论成败）再按服务名把配置应用到其它已加载工作区的引擎。
     * 其它工作区的引擎也要真实连接，不能留在调用线程上。
     *
     * <p>按名应用而不是重载差分：新增 / 启用时其它工作区的内存已在写锁内重载过，差分为空，引擎会漏掉这一条。</p>
     */
    public void scheduleConnect(String name, McpServerDo params) {
        connectService.connect(cur, name, params, () -> SettingsSync.applyMcpServer(others(), cur, name));
    }

    // ==================== OpenApi ====================

    /**
     * 本工作区可见的 OpenApi 源（只读视图）
     */
    public Map<String, ApiSourceDo> apiServers() {
        return Collections.unmodifiableMap(settings().getApiServers());
    }

    /**
     * 添加 OpenApi 源（docUrl 若给出须通过外部地址校验）。
     */
    public void addApiServer(String name, ApiSourceDo source) {
        requireName(name);
        if (source == null) {
            throw new ConfigAdminException("api source is required");
        }
        if (Assert.isNotEmpty(source.getDocUrl())) {
            String ssrfError = validateExternalUrl(source.getDocUrl());
            if (ssrfError != null) {
                throw new ConfigAdminException("docUrl " + ssrfError);
            }
        }

        source.setScope(normalizeScope(source.getScope()));
        AgentSettings settings = settings();

        synchronized (WRITE_LOCK) {
            if (settings.getApiServers().containsKey(name)) {
                throw new ConfigAdminException("Server name already exists: " + name);
            }
            settings.getApiServers().put(name, source);
            if (source.isEnabled()) {
                engine().addApiServer(source);
            }
            save(settings);
            SettingsSync.syncApiServers(others(), cur);
        }

        LOG.info("[Settings] OpenApi server added: {}", name);
    }

    /**
     * 删除 OpenApi 源。
     *
     * @return 配置中原本是否存在该源
     */
    public boolean removeApiServer(String name) {
        requireName(name);
        AgentSettings settings = settings();

        boolean existed;
        synchronized (WRITE_LOCK) {
            ApiSourceDo source = settings.getApiServers().remove(name);
            existed = source != null;
            if (source != null && Assert.isNotEmpty(source.getDocUrl())) {
                engine().removeApiServer(source.getDocUrl());
            }
            save(settings);
            SettingsSync.syncApiServers(others(), cur);
        }

        LOG.info("[Settings] OpenApi server removed: {}", name);
        return existed;
    }

    /**
     * 启用 / 停用 OpenApi 源。
     */
    public void setApiEnabled(String name, boolean enabled) {
        requireName(name);
        AgentSettings settings = settings();

        synchronized (WRITE_LOCK) {
            ApiSourceDo source = settings.getApiServers().get(name);
            if (source == null) {
                throw new ConfigAdminException("Server not found: " + name);
            }
            source.setEnabled(enabled);

            if (enabled) {
                engine().addApiServer(source);
            } else if (Assert.isNotEmpty(source.getDocUrl())) {
                engine().removeApiServer(source.getDocUrl());
            }
            save(settings);
            SettingsSync.syncApiServers(others(), cur);
        }

        LOG.info("[Settings] OpenApi server toggled: {} -> {}", name, enabled);
    }

    /**
     * SSRF 防护：校验外部 URL 是否合法，防止访问内部网络
     *
     * @param urlStr 待校验的 URL 字符串
     * @return null 表示合法，非 null 为错误描述
     */
    public static @Nullable String validateExternalUrl(String urlStr) {
        if (Assert.isEmpty(urlStr)) {
            return "URL 不能为空";
        }

        try {
            URL url = new URL(urlStr);
            String protocol = url.getProtocol();
            if (!"http".equals(protocol) && !"https".equals(protocol)) {
                return "仅支持 http/https 协议";
            }

            String host = url.getHost();
            if (host == null || host.isEmpty()) {
                return "URL 缺少主机名";
            }

            // 拒绝内部主机名
            String hostLower = host.toLowerCase();
            if (hostLower.equals("localhost") ||
                    hostLower.equals("127.0.0.1") ||
                    hostLower.equals("::1") ||
                    hostLower.equals("[::1]") ||
                    hostLower.endsWith(".local") ||
                    hostLower.endsWith(".localhost")) {
                return "不允许访问内部网络地址";
            }

            // 尝试解析 IP 并拒绝私有地址段
            InetAddress inet = InetAddress.getByName(host);
            if (inet.isLoopbackAddress() ||
                    inet.isSiteLocalAddress() ||
                    inet.isLinkLocalAddress()) {
                return "不允许访问内部网络地址";
            }

            return null;
        } catch (MalformedURLException e) {
            return "URL 格式错误: " + e.getMessage();
        } catch (UnknownHostException e) {
            // 无法解析的主机名不阻止（可能临时不可达），直接放行
            return null;
        }
    }

    // ==================== 内部 ====================

    private static void requireName(String name) {
        if (Assert.isEmpty(name)) {
            throw new ConfigAdminException("name is required");
        }
    }

    /**
     * 保存：失败如实抛出（调用方不能在保存失败时报告成功）
     */
    private static void save(AgentSettings settings) {
        try {
            settings.saveToFileOrThrow();
        } catch (Exception e) {
            throw new ConfigAdminException("Failed to save settings: " + e.getMessage(), e);
        }
    }
}

package org.noear.solon.codecli.api.web.settings;

import org.noear.snack4.ONode;
import org.noear.snack4.codec.TypeRef;
import org.noear.solon.ai.chat.tool.FunctionTool;
import org.noear.solon.ai.talents.cli.CommandResult;
import org.noear.solon.ai.talents.cli.ProcessExecutor;
import org.noear.solon.ai.mcp.client.McpClientProvider;
import org.noear.solon.ai.mcp.client.McpClientProviders;
import org.noear.solon.ai.mcp.client.McpServerParameters;
import org.noear.solon.annotation.*;
import org.noear.solon.codecli.config.AgentFlags;
import org.noear.solon.codecli.config.McpTypeResolver;
import org.noear.solon.ai.mcp.McpProtocol;
import org.noear.solon.codecli.config.admin.ConfigAdminException;
import org.noear.solon.codecli.config.admin.ConfigAdminService;
import org.noear.solon.codecli.config.admin.McpConnectService;
import org.noear.solon.codecli.config.entity.McpServerDo;
import org.noear.solon.codecli.market.mcp.McpMarket;
import org.noear.solon.codecli.market.mcp.McpMarketConfig;
import org.noear.solon.codecli.market.mcp.McpMarketDetail;
import org.noear.solon.codecli.market.mcp.McpMarketPreparation;
import org.noear.solon.codecli.market.mcp.McpMarketItem;
import org.noear.solon.codecli.market.mcp.McpMarketManager;
import org.noear.solon.codecli.market.mcp.McpMarketPage;
import org.noear.solon.codecli.workspace.WorkspaceManager;
import org.noear.solon.codecli.workspace.WorkspaceContext;
import org.noear.solon.core.handle.Context;
import org.noear.solon.core.handle.Result;
import org.noear.solon.core.handle.UploadedFile;
import org.noear.solon.core.util.Assert;
import org.noear.solon.core.util.IoUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.IOException;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.*;

/**
 *
 * @author noear 2026/7/23 created
 *
 */
public class McpSettingsController extends BaseSettingsController{
    /**
     * 日志记录器
     */
    private static final Logger LOG = LoggerFactory.getLogger(McpSettingsController.class);

    /**
     * MCP 后台连接器：配置先落盘并立即返回，真实连接串行在后台执行，状态供列表接口读取。
     */
    private final McpConnectService connectService = McpConnectService.getInstance();

    /**
     * 构造函数：支持自定义所有依赖。
     */
    public McpSettingsController(WorkspaceManager workspaceManager) {
        super(workspaceManager);
    }

    // ==================== 设置：连接器市场 ====================

    /**
     * 连接器市场管理器（与技能市场同构：单例 + 多适配器）
     */
    private final McpMarketManager mcpMarketManager = McpMarketManager.getInstance();

    /**
     * 获取所有可用连接器市场列表
     */
    @Get
    @Mapping("/web/settings/mcp/market/markets")
    public Result mcpMarketMarkets() {
        return Result.succeed(mcpMarketManager.getMarketInfos());
    }

    /**
     * 连接器市场代理接口 — 列表/搜索。
     * <p>所有外部请求均由后端适配器完成，前端不直连外部服务。</p>
     *
     * @param query      搜索关键词（为空表示浏览默认列表）
     * @param limit      每页条数
     * @param cursor     翻页游标（官方注册表为游标分页）
     * @param categoryId 分类标识（可选，仅对有分类维度的市场有效；为空表示全部分类）
     * @param marketName 市场名称（可选，默认使用默认市场）
     */
    @Get
    @Mapping("/web/settings/mcp/market/proxy")
    public Result mcpMarketProxy(@Param(value = "q", defaultValue = "") String query,
                                 @Param(value = "limit", defaultValue = "30") int limit,
                                 @Param(value = "cursor", defaultValue = "") String cursor,
                                 @Param(value = "categoryId", defaultValue = "") String categoryId,
                                 @Param(value = "marketName", defaultValue = "") String marketName) {
        McpMarket market = mcpMarketManager.getMarketByName(marketName);
        Result<McpMarketPage> result = market.list(query, limit, cursor, categoryId);

        if (result.getCode() == 200 && result.getData() != null) {
            markInstalled(result.getData().getItems());
        }

        return result;
    }

    /**
     * 连接器市场分类列表（无分类维度的市场返回空数组）
     *
     * @param marketName 市场名称（可选）
     */
    @Get
    @Mapping("/web/settings/mcp/market/categories")
    public Result mcpMarketCategories(@Param(value = "marketName", defaultValue = "") String marketName) {
        return mcpMarketManager.getMarketByName(marketName).categories();
    }

    /**
     * 连接器详情（含全部可用接入方式）
     *
     * @param id         市场条目 id（必填）
     * @param marketName 市场名称（可选）
     */
    @Get
    @Mapping("/web/settings/mcp/market/detail")
    public Result mcpMarketDetail(@Param("id") String id,
                                  @Param(value = "marketName", defaultValue = "") String marketName) {
        if (Assert.isEmpty(id)) {
            return Result.failure("id is required");
        }

        return mcpMarketManager.getMarketByName(marketName).detail(id);
    }

    /**
     * 将市场条目解析为配置草稿（不落库、不执行）— MCP 版的「安装」等价物。
     *
     * @param id         市场条目 id（必填）
     * @param configId   接入方式 id（可选，默认第一个）
     * @param marketName 市场名称（可选）
     */
    @Post
    @Mapping("/web/settings/mcp/market/resolve")
    public Result mcpMarketResolve(@Param("id") String id,
                                   @Param(value = "configId", defaultValue = "") String configId,
                                   @Param(value = "marketName", defaultValue = "") String marketName) {
        if (Assert.isEmpty(id)) {
            return Result.failure("id is required");
        }

        return mcpMarketManager.getMarketByName(marketName).resolve(id, configId);
    }

    /**
     * 为市场中的 stdio 连接器准备本地运行依赖（npm 缓存或 Docker 镜像），不写 MCP 配置。
     * 安装目标只从服务端市场元数据解析，客户端不能提交任意命令或包名。
     */
    @Post
    @Mapping("/web/settings/mcp/market/install")
    public Result mcpMarketInstall(@Body String json) {
        ONode root = ONode.ofJson(json);
        String id = root.get("id").getString();
        String configId = root.get("configId").getString();
        String marketName = root.get("marketName").getString();
        String mode = root.get("mode").getString();
        String command;
        List<String> args;
        if (Assert.isNotEmpty(id) && Assert.isNotEmpty(configId) && Assert.isNotEmpty(marketName)) {
            // 市场草稿：只信任服务端重新读取到的元数据，不使用请求中的命令/参数。
            Result<McpMarketDetail> detailResult = mcpMarketManager.getMarketByName(marketName).detail(id);
            if (detailResult.getCode() != 200 || detailResult.getData() == null) {
                return Result.failure("Unable to read connector package metadata");
            }
            McpMarketConfig selected = null;
            List<McpMarketConfig> configs = detailResult.getData().getConfigs();
            if (configs != null) {
                for (McpMarketConfig config : configs) {
                    if (configId.equals(config.getConfigId())) { selected = config; break; }
                }
            }
            if (selected == null || !McpTypeResolver.isStdio(selected.getType())) {
                return Result.succeed(Collections.singletonMap("skipped", true));
            }
            command = selected.getCommand();
            args = selected.getArgs();
        } else {
            // 手动添加/已保存配置：仅接收两个固定运行时的严格白名单目标；绝不执行表单中的命令。
            if (!"stdio".equalsIgnoreCase(root.get("type").getString())) {
                return Result.succeed(Collections.singletonMap("skipped", true));
            }
            command = root.get("command").getString();
            args = new ArrayList<>();
            ONode argsNode = root.get("args");
            if (argsNode != null && argsNode.isArray()) {
                for (ONode arg : argsNode.getArray()) args.add(arg.getString());
            }
        }

        // 归一化：去掉目录与后缀、拆掉 Windows 的 cmd /c 包装、uv tool run 视同 uvx（只用于识别，不执行它们）
        McpMarketPreparation.Invocation invocation = McpMarketPreparation.normalize(command, args);
        command = invocation.command;
        args = invocation.args;
        if ("npx".equals(command)) {
            String browserInstall = McpMarketPreparation.puppeteerBrowserInstallTarget(args);
            if (browserInstall != null) {
                return "prepare".equalsIgnoreCase(mode)
                        ? preparePuppeteerBrowser(browserInstall) : checkPuppeteerBrowser(browserInstall);
            }
            String packageName = McpMarketPreparation.packageArgumentOf(args);
            if (packageName == null) return Result.succeed(Collections.singletonMap("skipped", true));
            return "prepare".equalsIgnoreCase(mode) ? prepareNpmPackage(packageName) : checkNpmPackage(packageName);
        }
        if ("docker".equals(command)) {
            String image = McpMarketPreparation.dockerImageOf(args);
            if (image == null) return Result.succeed(Collections.singletonMap("skipped", true));
            return "prepare".equalsIgnoreCase(mode) ? prepareDockerImage(image) : checkDockerImage(image);
        }
        if ("uvx".equals(command)) {
            List<String> prewarm = McpMarketPreparation.uvxPrewarmArgs(args);
            List<String> noop = noopCommand();
            if (prewarm == null || noop == null) return Result.succeed(Collections.singletonMap("skipped", true));
            return "prepare".equalsIgnoreCase(mode) ? prepareUvx(prewarm, noop) : checkUvx(prewarm, noop);
        }
        return Result.succeed(Collections.singletonMap("skipped", true));
    }

    /**
     * uvx 是否已备好环境：{@code uvx --offline <预热参数> <系统空命令>}。
     *
     * <p>只读本地缓存、不联网：缓存齐全时秒级成功，缺任何东西立即失败。</p>
     */
    private boolean isUvxReady(List<String> prewarm, List<String> noop) {
        List<String> check = new ArrayList<>();
        check.add("uvx"); check.add("--offline"); check.addAll(prewarm); check.addAll(noop);
        CommandResult result = runPreparationCommand(check, 15000);
        return result != null && result.isSuccess();
    }

    private Result checkUvx(List<String> prewarm, List<String> noop) {
        return Result.succeed(Collections.singletonMap("alreadyPresent", isUvxReady(prewarm, noop)));
    }

    /**
     * 预热 uvx 环境：用和真实启动一致的参数解析、下载并建好环境，但运行的是系统空命令，
     * 不启动 MCP 服务、不加载包里的 Python 代码。
     *
     * <p>不用 {@code uv tool install}：实测 uvx 不复用它装好的环境；也不加 {@code --no-build}：
     * 构建设置不同会落到另一份缓存，预热就白做了（仅有源码包的依赖，真实启动时本来就会构建）。</p>
     */
    private Result prepareUvx(List<String> prewarm, List<String> noop) {
        if (isUvxReady(prewarm, noop)) {
            return Result.succeed(Collections.singletonMap("alreadyPresent", true));
        }
        List<String> install = new ArrayList<>();
        install.add("uvx"); install.addAll(prewarm); install.addAll(noop);
        // Python 依赖动辄上百 MB（mcp-server-fetch 约 320MB），实测下载 19~200 秒不等，给足 10 分钟
        return finishPreparation("uv", install, 600000);
    }

    /**
     * 绝对路径的系统空命令（立即正常退出）。必须是绝对路径：否则 uvx 会先在包的环境里找同名可执行文件。
     * 找不到时返回 null（跳过准备）。
     */
    private List<String> noopCommand() {
        if (System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win")) {
            String root = System.getenv("SystemRoot");
            File hostname = new File(Assert.isEmpty(root) ? "C:\\Windows" : root, "System32\\hostname.exe");
            return hostname.isFile() ? Collections.singletonList(hostname.getAbsolutePath()) : null;
        }
        for (String path : new String[]{"/usr/bin/true", "/bin/true"}) {
            if (new File(path).canExecute()) {
                return Collections.singletonList(path);
            }
        }
        return null;
    }

    private Result checkPuppeteerBrowser(String target) {
        List<String> list = executableCommand("npx");
        list.add("--yes"); list.add("@puppeteer/browsers"); list.add("list");
        CommandResult result = runPreparationCommand(list, 30000);
        return Result.succeed(Collections.singletonMap("alreadyPresent",
                result != null && result.isSuccess() && result.getText().contains(target)));
    }

    private Result preparePuppeteerBrowser(String target) {
        List<String> install = executableCommand("npx");
        install.add("--yes"); install.add("@puppeteer/browsers"); install.add("install"); install.add(target);
        return finishPreparation("Puppeteer browser", install, 300000);
    }

    private Result checkNpmPackage(String packageName) {
        return Result.succeed(Collections.singletonMap("alreadyPresent", isNpmPackageCached(packageName)));
    }

    /**
     * 用 {@code npm pack <包> --offline --dry-run} 判断包是否已在本地缓存：只读缓存、不联网、不写文件，
     * 元数据与包体都在才成功，否则报 ENOTCACHED。
     *
     * <p>不用 {@code npm cache ls <包>}：它对作用域包（@scope/name）只列出元数据条目、不列包体，
     * 会把刚装好的作用域包误判为未安装。</p>
     */
    private boolean isNpmPackageCached(String packageName) {
        List<String> check = executableCommand("npm");
        check.add("pack"); check.add(packageName); check.add("--offline"); check.add("--dry-run"); check.add("--json");
        CommandResult result = runPreparationCommand(check, 30000);
        return result != null && result.isSuccess();
    }

    private Result checkDockerImage(String image) {
        CommandResult check = runPreparationCommand(Arrays.asList("docker", "image", "inspect", image), 15000);
        return Result.succeed(Collections.singletonMap("alreadyPresent", check != null && check.isSuccess()));
    }

    private Result prepareNpmPackage(String packageName) {
        if (isNpmPackageCached(packageName)) {
            return Result.succeed(Collections.singletonMap("alreadyPresent", true));
        }
        List<String> install = executableCommand("npm");
        install.add("cache"); install.add("add"); install.add(packageName);
        return finishPreparation("npm", install, 180000);
    }

    private Result finishPreparation(String manager, List<String> install, int timeoutMs) {
        CommandResult result = runPreparationCommand(install, timeoutMs);
        if (result == null || !result.isSuccess()) {
            return Result.failure(result == null || Assert.isEmpty(result.getText())
                    ? manager + " package preparation failed" : result.getText());
        }
        return Result.succeed(Collections.singletonMap("alreadyPresent", false));
    }

    private Result prepareDockerImage(String image) {
        CommandResult check = runPreparationCommand(Arrays.asList("docker", "image", "inspect", image), 15000);
        if (check != null && check.isSuccess()) return Result.succeed(Collections.singletonMap("alreadyPresent", true));
        CommandResult pull = runPreparationCommand(Arrays.asList("docker", "pull", image), 300000);
        if (pull == null || !pull.isSuccess()) {
            return Result.failure(pull == null || Assert.isEmpty(pull.getText()) ? "Docker image pull failed" : pull.getText());
        }
        return Result.succeed(Collections.singletonMap("alreadyPresent", false));
    }

    private List<String> executableCommand(String executable) {
        if (System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win")) {
            return new ArrayList<>(Arrays.asList("cmd.exe", "/c", executable));
        }
        return new ArrayList<>(Collections.singletonList(executable));
    }

    private CommandResult runPreparationCommand(List<String> command, int timeoutMs) {
        try {
            return new ProcessExecutor().executeCmdResult(Paths.get(".").toAbsolutePath(), command,
                    null, timeoutMs, 4000, null);
        } catch (Exception e) {
            LOG.warn("MCP market dependency preparation failed: {}", e.getMessage());
            return CommandResult.failed(e.getMessage());
        }
    }

    /**
     * 连接器图标代理 — 由后端拉取市场图标，前端不直连远端域名。
     *
     * <p>域名白名单与拉取实现统一在 {@link MarketIconProxy}（技能市场共用同一个端点口径）。</p>
     *
     * @param ctx 请求上下文（用于输出二进制）
     * @param url 图标地址（市场条目返回的 iconUrl）
     */
    @Get
    @Mapping("/web/settings/mcp/market/icon")
    public void mcpMarketIcon(Context ctx, @Param("url") String url) throws IOException {
        MarketIconProxy.output(ctx, url);
    }

    /**
     * 标注市场条目是否已在本地配置中（按包名/远程地址比对）
     */
    private void markInstalled(List<McpMarketItem> items) {
        if (items == null || items.isEmpty()) {
            return;
        }

        Collection<McpServerDo> servers = settings().getMcpServers().values();
        for (McpMarketItem item : items) {
            List<String> keys = item.getMatchKeys();
            if (keys == null || keys.isEmpty()) {
                continue;
            }

            for (McpServerDo server : servers) {
                if (matchesServer(server, keys)) {
                    item.installed(true);
                    break;
                }
            }
        }
    }

    private boolean matchesServer(McpServerDo server, List<String> keys) {
        String type = McpTypeResolver.standardize(server.getTypeOrTransport());

        if (McpTypeResolver.isStdio(type)) {
            String command = server.getCommand();
            List<String> args = server.getArgs();

            for (String key : keys) {
                if (key.equals(command)) {
                    return true;
                }
                if (args != null && args.contains(key)) {
                    return true;
                }
            }
        } else {
            String url = server.getUrl();
            if (url != null && keys.contains(url)) {
                return true;
            }
        }

        return false;
    }

    // ==================== 设置：MCP 服务器管理 ====================

    /**
     * 获取已配置的 MCP 服务器列表
     */
    @Get
    @Mapping("/web/settings/mcp/servers")
    public Result<List<Map>> mcpServers() throws Exception {
        WorkspaceContext wctx = currentContext();
        List<Map> list = new ArrayList<>();
        for (Map.Entry<String, McpServerDo> entry : settings().getMcpServers().entrySet()) {
            String name = entry.getKey();
            McpServerDo params = entry.getValue();
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", name);
            item.put("type", params.getTypeOrTransport() != null ? params.getTypeOrTransport() : "stdio");
            item.put("enabled", params.isEnabled());
            item.put("scope", params.getScope() != null ? params.getScope() : AgentFlags.SCOPE_USER);
            // 配置的协议（不填为自动协商）
            item.put("protocol", Assert.isEmpty(params.getProtocol()) ? McpProtocol.AUTO : params.getProtocol());
            if (Assert.isNotEmpty(params.getDescription())) {
                item.put("description", params.getDescription());
            }
            if (McpTypeResolver.isStdio(params.getTypeOrTransport())) {
                item.put("command", params.getCommand());
                if (params.getArgs() != null) {
                    item.put("args", params.getArgs());
                }
                if (params.getEnv() != null) {
                    item.put("env", params.getEnv());
                }
            } else {
                item.put("url", params.getUrl());
                if (params.getHeaders() != null) {
                    item.put("headers", params.getHeaders());
                }
                if (params.getTimeout() != null) {
                    item.put("timeout", params.getTimeout().getSeconds() + "s");
                }
            }

            // 后台连接状态：无记录表示启动时已连接或未纳管，前端不展示徽标
            McpConnectService.Status status = connectService.statusOf(wctx, name);
            if (status != null) {
                item.put("state", status.getState());
                item.put("toolCount", status.getToolCount());
                if (Assert.isNotEmpty(status.getProtocol())) {
                    // 实际使用的协议（自动协商的结果）
                    item.put("negotiatedProtocol", status.getProtocol());
                }
                if (Assert.isNotEmpty(status.getMessage())) {
                    item.put("statusMessage", status.getMessage());
                }
            }

            list.add(item);
        }


        sortByName(list, "name");

        return Result.succeed(list);
    }

    /**
     * 添加 MCP 服务器配置
     */
    @Post
    @Mapping("/web/settings/mcp/servers/add")
    public Result mcpServersAdd(@Body String json) throws Exception {
        ONode root = ONode.ofJson(json);
        String name = root.get("name").getString();
        String rawType = root.get("type").getString();
        String type = McpTypeResolver.standardize(rawType);

        if (Assert.isEmpty(name) || type == null) {
            return Result.failure("name and type are required");
        }

        // 校验类型合法性
        if (!McpTypeResolver.isValid(type)) {
            return Result.failure("Unsupported type: " + rawType);
        }

        boolean enabled = root.get("enabled").getBoolean(true);
        String scope = root.hasKey("scope") ? root.get("scope").getString() : AgentFlags.SCOPE_USER;
        if (Assert.isEmpty(scope) || (!AgentFlags.SCOPE_LOCAL.equals(scope))) {
            scope = AgentFlags.SCOPE_USER;
        }

        McpServerDo params = new McpServerDo();
        params.setType(type);
        params.setScope(scope);
        params.setEnabled(enabled);
        params.setDescription(descriptionOf(root));
        params.setProtocol(root.get("protocol").getString());

        if (McpTypeResolver.isStdio(type)) {
            params.setCommand(root.get("command").getString());
            if (root.hasKey("args")) {
                List<String> argsList = new ArrayList<>();
                for (ONode a : root.get("args").getArray()) {
                    argsList.add(a.getString());
                }
                params.setArgs(argsList);
            }
            if (root.hasKey("env")) {
                Map<String, String> envMap = new LinkedHashMap<>();
                for (Map.Entry<String, ONode> entry : root.get("env").getObject().entrySet()) {
                    envMap.put(entry.getKey(), entry.getValue().getString());
                }
                params.setEnv(envMap);
            }
        } else if (McpTypeResolver.isHttpType(type)) {
            params.setUrl(root.get("url").getString());
            if (root.hasKey("headers")) {
                Map<String, String> headersMap = new LinkedHashMap<>();
                for (Map.Entry<String, ONode> entry : root.get("headers").getObject().entrySet()) {
                    headersMap.put(entry.getKey(), entry.getValue().getString());
                }
                params.setHeaders(headersMap);
            }
            if (root.hasKey("timeout")) {
                params.setTimeout(Duration.parse(root.get("timeout").getString()));
            }
        }

        // 重名校验、协议互斥校验、落盘与后台连接统一在配置管理服务里（与 /mcp 命令同一套实现）：
        // 先落盘、立即返回，真实连接（尤其 npx 首次运行需要下载依赖）交给后台单线程串行执行
        try {
            admin().addMcpServer(name, params);
            return Result.succeed();
        } catch (ConfigAdminException e) {
            return Result.failure(e.getMessage());
        }
    }

    /**
     * 移除 MCP 服务器配置
     */
    @Post
    @Mapping("/web/settings/mcp/servers/remove")
    public Result mcpServersRemove(@Body String json) throws Exception {
        ONode root = ONode.ofJson(json);
        String name = root.get("name").getString();

        if (Assert.isEmpty(name)) {
            return Result.failure("name is required");
        }

        try {
            admin().removeMcpServer(name);
            return Result.succeed();
        } catch (ConfigAdminException e) {
            return Result.failure(e.getMessage());
        }
    }

    /**
     * 更新 MCP 服务器配置
     */
    @Post
    @Mapping("/web/settings/mcp/servers/update")
    public Result mcpServersUpdate(@Body String json) throws Exception {
        ONode root = ONode.ofJson(json);
        String name = root.get("name").getString();
        String originalName = root.get("originalName").getString();

        if (Assert.isEmpty(name)) {
            return Result.failure("name is required");
        }

        // 如果 name 变了，使用 originalName 查找旧记录
        String lookupName = (originalName != null && !originalName.isEmpty()) ? originalName : name;

        McpServerDo existing = settings().getMcpServers().get(lookupName);
        if (existing == null) {
            return Result.failure("Server not found: " + lookupName);
        }

        // 协议：请求里有该键就覆盖（auto/空=自动协商），没有就保留原值；先校验，再动引擎与配置
        final String protocol;
        try {
            String typeForCheck = McpTypeResolver.standardize(root.hasKey("type") ? root.get("type").getString() : existing.getTypeOrTransport());
            protocol = ConfigAdminService.normalizeProtocol(
                    root.hasKey("protocol") ? root.get("protocol").getString() : existing.getProtocol(), typeForCheck);
        } catch (ConfigAdminException e) {
            return Result.failure(e.getMessage());
        }

        // 如果名称变更，先从引擎移除旧名称
        if (!lookupName.equals(name)) {
            settings().getMcpServers().remove(lookupName);
            engine().removeMcpServer(lookupName);
            connectService.clear(currentContext(), lookupName);
        } else {
            // 名称没变，仍然先从引擎移除（稍后重新添加）
            engine().removeMcpServer(name);
        }

        // 构建新参数
        String rawType = root.hasKey("type") ? root.get("type").getString() : existing.getTypeOrTransport();
        String type = McpTypeResolver.standardize(rawType);
        if (type == null) {
            type = McpTypeResolver.standardize(existing.getTypeOrTransport());
        }
        boolean enabled = root.hasKey("enabled") ? root.get("enabled").getBoolean(true) : existing.isEnabled();
        String scope = root.hasKey("scope") ? root.get("scope").getString() : (existing.getScope() != null ? existing.getScope() : AgentFlags.SCOPE_USER);
        if (Assert.isEmpty(scope) || (!AgentFlags.SCOPE_LOCAL.equals(scope))) {
            scope = AgentFlags.SCOPE_USER;
        }

        McpServerDo params = new McpServerDo();
        params.setType(type);
        params.setScope(scope);
        params.setEnabled(enabled);
        params.setProtocol(protocol);
        // 描述：请求里有该键就覆盖（空串=清除），没有就保留原值
        params.setDescription(root.hasKey("description") ? descriptionOf(root) : existing.getDescription());
        // 工具白/黑名单由单独的工具管理接口维护，编辑连接信息时原样保留
        params.setAllowedTools(existing.getAllowedTools());
        params.setDisallowedTools(existing.getDisallowedTools());

        if (McpTypeResolver.isStdio(type)) {
            params.setCommand(root.hasKey("command") ? root.get("command").getString() : existing.getCommand());
            if (root.hasKey("args")) {
                List<String> argsList = new ArrayList<>();
                for (ONode a : root.get("args").getArray()) {
                    argsList.add(a.getString());
                }
                params.setArgs(argsList);
            } else {
                params.setArgs(existing.getArgs());
            }
            if (root.hasKey("env")) {
                Map<String, String> envMap = new LinkedHashMap<>();
                for (Map.Entry<String, ONode> entry : root.get("env").getObject().entrySet()) {
                    envMap.put(entry.getKey(), entry.getValue().getString());
                }
                params.setEnv(envMap);
            } else {
                params.setEnv(existing.getEnv());
            }
        } else if (McpTypeResolver.isHttpType(type)) {
            params.setUrl(root.hasKey("url") ? root.get("url").getString() : existing.getUrl());
            if (root.hasKey("headers")) {
                Map<String, String> headersMap = new LinkedHashMap<>();
                for (Map.Entry<String, ONode> entry : root.get("headers").getObject().entrySet()) {
                    headersMap.put(entry.getKey(), entry.getValue().getString());
                }
                params.setHeaders(headersMap);
            } else {
                params.setHeaders(existing.getHeaders());
            }
            if (root.hasKey("timeout")) {
                params.setTimeout(Duration.parse(root.get("timeout").getString()));
            } else {
                params.setTimeout(existing.getTimeout());
            }
        }

        settings().getMcpServers().put(name, params);
        saveSettings();

        // 同新增：配置已落盘，连接在后台串行执行，失败原因会进列表状态
        scheduleConnect(currentContext(), name, params);
        LOG.info("[Settings] MCP server updated: {}", name);
        return Result.succeed();
    }

    /**
     * 读取请求里的描述（去首尾空白；空串或缺失为 null）
     */
    private static String descriptionOf(ONode root) {
        String description = root.get("description").getString();
        if (description == null) {
            return null;
        }

        description = description.trim();
        return description.isEmpty() ? null : description;
    }

    /**
     * 切换 MCP 服务器启用/停用
     */
    @Post
    @Mapping("/web/settings/mcp/servers/toggle")
    public Result mcpServersToggle(@Param("name") String name, @Param("enabled") boolean enabled) throws Exception {
        if (Assert.isEmpty(name)) {
            return Result.failure("name is required");
        }

        // 启用：先落盘，连接交给后台；停用：即时断开并同步其它工作区（见配置管理服务）
        try {
            admin().setMcpEnabled(name, enabled);
            return Result.succeed();
        } catch (ConfigAdminException e) {
            return Result.failure(e.getMessage());
        }
    }

    /**
     * 提交后台连接：连接完成后（无论成败）再把配置同步到其它已加载工作区。
     *
     * <p>多工作区同步内部也会对每个工作区真实连接，绝不能留在请求线程上——那是保存变慢的另一个乘数。</p>
     */
    private void scheduleConnect(WorkspaceContext wctx, String name, McpServerDo params) {
        // 更新（含改名）路径：其它工作区尚未重载，按差分同步才能把旧名字一并摘掉
        connectService.connect(wctx, name, params, () -> syncMcpServersToOtherWorkspaces(wctx));
    }

    /**
     * 检测 MCP 服务器连接（不保存配置，仅测试）
     *
     * <p>与保存后的后台连接走同一个工厂：按 protocol 选择客户端，不填即自动协商（先探测新协议 2026-07-28，
     * 不支持时回退旧协议），成功时报告实际使用的协议。</p>
     */
    @Post
    @Mapping("/web/settings/mcp/servers/check")
    public Result mcpServersCheck(@Body String json) {
        McpClientProvider client = null;
        try {
            ONode root = ONode.ofJson(json);
            String type = McpTypeResolver.standardize(root.get("type").getString());
            if (type == null) type = McpTypeResolver.TYPE_STDIO;

            McpServerParameters params = new McpServerParameters();
            params.setType(type);
            params.setProtocol(ConfigAdminService.normalizeProtocol(root.get("protocol").getString(), type));
            // 显式给超时：npx 冷启动常超过库默认的 30 秒
            params.setTimeout(Duration.ofSeconds(120));

            if (McpTypeResolver.isStdio(type)) {
                String command = root.get("command").getString();
                if (Assert.isEmpty(command)) {
                    return Result.failure("命令不能为空");
                }
                params.setCommand(command);

                List<String> argsList = root.get("args").toBean(TypeRef.listOf(String.class));
                if (Assert.isNotEmpty(argsList)) {
                    params.setArgs(argsList);
                }

                Map<String, String> envMap = root.get("env").toBean(TypeRef.mapOf(String.class, String.class));
                if (Assert.isNotEmpty(envMap)) {
                    params.setEnv(envMap);
                }
            } else if (McpTypeResolver.isHttpType(type)) {
                String url = root.get("url").getString();
                if (Assert.isEmpty(url)) {
                    return Result.failure("URL 不能为空");
                }
                params.setUrl(url);

                Map<String, String> headersMap = root.get("headers").toBean(TypeRef.mapOf(String.class, String.class));
                if (Assert.isNotEmpty(headersMap)) {
                    params.setHeaders(headersMap);
                }
            } else {
                return Result.failure("不支持检测的类型: " + type);
            }

            client = McpClientProviders.fromMcpServer(params);
            int toolCount = client.getTools().size();
            return Result.succeed("连接成功：" + toolCount + " 个工具（" + type + "，" + client.getProtocol() + " 协议）");
        } catch (ConfigAdminException e) {
            return Result.failure(e.getMessage());
        } catch (Throwable e) {
            return Result.failure(checkFailure(e));
        } finally {
            if (client != null) {
                try {
                    client.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    /**
     * 检测失败的说明：常见网络错误给出提示，自动协商两边都失败时保留两边的原因
     */
    private static String checkFailure(Throwable e) {
        for (Throwable cur = e; cur != null; cur = cur.getCause() == cur ? null : cur.getCause()) {
            if (cur instanceof java.net.ConnectException) {
                return "连接被拒绝，请检查地址和端口是否正确";
            }
            if (cur instanceof java.net.SocketTimeoutException) {
                return "连接超时，请检查地址是否可达";
            }
        }
        return "检测失败: " + McpConnectService.errorMessage(e);
    }

    // ==================== 设置：MCP 导入解析（后端解析） ====================

    /**
     * 解析 MCP 导入配置文件
     *
     * <p>接受上传的 JSON 文件，调用共享解析方法 {@link #parseMcpConfigNode(ONode)} 处理。</p>
     *
     * @param ctx Solon 上下文，通过 {@code ctx.file("file")} 获取上传文件
     * @return 包含格式类型与服务器列表的结构化数据
     */
    @Post
    @Mapping("/web/settings/mcp/import/parse")
    public Result mcpImportParse(Context ctx) throws Exception {
        UploadedFile file = ctx.file("file");
        if (file == null) {
            return Result.failure("请上传文件");
        }

        String content = IoUtil.transferToString(file.getContent(), "utf-8");

        ONode root;
        try {
            root = ONode.ofJson(content);
        } catch (Exception e) {
            return Result.failure("文件解析失败: " + e.getMessage());
        }

        return parseMcpConfigNode(root);
    }

    /**
     * 解析 MCP 导入 JSON 字符串
     *
     * <p>接收前端 POST 的 JSON 字符串 body，调用共享解析方法 {@link #parseMcpConfigNode(ONode)} 处理。
     * 与文件导入端点复用同一套解析逻辑，避免前端维护 type 兼容性判断。</p>
     *
     * @param json MCP 配置 JSON 字符串
     * @return 包含格式类型与服务器列表的结构化数据
     */
    @Post
    @Mapping("/web/settings/mcp/import/parse/string")
    public Result mcpImportParseString(@Body String json) {
        if (Assert.isEmpty(json)) {
            return Result.failure("JSON 字符串不能为空");
        }

        ONode root;
        try {
            root = ONode.ofJson(json);
        } catch (Exception e) {
            return Result.failure("JSON 解析失败: " + e.getMessage());
        }

        return parseMcpConfigNode(root);
    }

    /**
     * MCP 配置解析核心逻辑（文件导入与字符串导入共享）
     *
     * <p>检测 OpenCode（{@code $schema} 识别）、通用 {@code mcpServers}、显式 {@code format=mcp} 三种格式，
     * 将每个服务器配置标准化为可直接用于 {@code /mcp/servers/add} 的请求体格式
     *（含 {@code enabled}、{@code scope}、{@code type} 等字段）。</p>
     *
     * <p>type 的别名标准化统一由 {@link McpTypeResolver} 处理，前端无需关心类型兼容性。</p>
     *
     * @param root 已通过 ONode.ofJson 解析的根节点
     * @return 包含格式类型与服务器列表的结构化数据
     */
    private Result parseMcpConfigNode(ONode root) {
        if (root.isObject() == false) {
            return Result.failure("内容不是有效的 JSON 对象");
        }

        // 检测格式
        ONode mcpServersNode = null;
        String format = null;

        // 1. OpenCode 格式（$schema + mcp 字段）
        if (root.hasKey("$schema")
                && root.get("$schema").getString() != null
                && root.get("$schema").getString().contains("opencode.ai/config")
                && root.hasKey("mcp")
                && root.get("mcp").isObject()) {
            mcpServersNode = root.get("mcp");
            format = "OpenCode";
        }
        // 2. 通用 mcpServers 格式（Claude Desktop, Cursor 等）
        else if (root.hasKey("mcpServers") && root.get("mcpServers").isObject()) {
            mcpServersNode = root.get("mcpServers");
            format = "mcpServers";
        }
        // 3. 显式格式声明
        else if ("mcp".equals(root.get("format").getString())
                && root.hasKey("servers")
                && root.get("servers").isObject()) {
            mcpServersNode = root.get("servers");
            format = "explicit";
        }

        if (mcpServersNode == null) {
            return Result.failure("无法识别的配置格式: 期望 OpenCode 或 mcpServers 格式");
        }

        // 转换为统一结构返回（含 enabled、scope，可直接用于 /mcp/servers/add）
        List<Map<String, Object>> servers = new ArrayList<>();
        for (Map.Entry<String, ONode> entry : mcpServersNode.getObject().entrySet()) {
            String name = entry.getKey();
            ONode cfg = entry.getValue();

            if (!cfg.isObject()) {
                continue;
            }

            Map<String, Object> server = new LinkedHashMap<>();
            server.put("name", name);
            server.put("enabled", true);
            server.put("scope", "user");
            String description = descriptionOf(cfg);
            if (description != null) {
                server.put("description", description);
            }

            // 检测服务器类型
            String type = cfg.get("type").getString();
            String serverType;
            if (type == null || type.isEmpty()) {
                // 根据 command/url 推断
                if (cfg.hasKey("command")) {
                    serverType = McpTypeResolver.TYPE_STDIO;
                } else if (cfg.hasKey("url")) {
                    serverType = McpTypeResolver.TYPE_SSE;
                } else {
                    server.put("error", "无法识别服务器类型，缺少 command 或 url");
                    servers.add(server);
                    continue;
                }
            } else {
                serverType = McpTypeResolver.standardize(type);
                if (serverType == null) {
                    serverType = type; // 无法标准化时原样保留
                }
            }
            server.put("type", serverType);

            if (McpTypeResolver.isStdio(serverType)) {
                // 处理 command（可能为字符串或数组）
                ONode cmdNode = cfg.get("command");
                StringBuilder detailBuilder = new StringBuilder();
                if (cmdNode.isArray()) {
                    List<String> cmdParts = new ArrayList<>();
                    for (ONode c : cmdNode.getArray()) {
                        cmdParts.add(c.getString());
                    }
                    if (!cmdParts.isEmpty()) {
                        server.put("command", cmdParts.get(0));
                        detailBuilder.append(cmdParts.get(0));
                        if (cmdParts.size() > 1) {
                            server.put("args", new ArrayList<>(cmdParts.subList(1, cmdParts.size())));
                            for (int i = 1; i < cmdParts.size(); i++) {
                                detailBuilder.append(" ").append(cmdParts.get(i));
                            }
                        }
                    }
                } else {
                    String cmdStr = cmdNode.getString();
                    server.put("command", cmdStr);
                    detailBuilder.append(cmdStr);
                }

                // args（显式声明）
                if (cfg.hasKey("args")) {
                    List<String> args = new ArrayList<>();
                    for (ONode a : cfg.get("args").getArray()) {
                        args.add(a.getString());
                    }
                    server.put("args", args);
                    // 更新 detail 包含完整 command + args
                    detailBuilder.setLength(0);
                    if (server.containsKey("command")) {
                        detailBuilder.append(server.get("command"));
                    }
                    for (String a : args) {
                        detailBuilder.append(" ").append(a);
                    }
                }
                server.put("detail", detailBuilder.toString());

                // 环境变量：兼容多种命名
                Map<String, String> env = null;
                if (cfg.hasKey("env")) {
                    env = oNodeToStringMap(cfg.get("env"));
                } else if (cfg.hasKey("environment")) {
                    env = oNodeToStringMap(cfg.get("environment"));
                } else if (cfg.hasKey("envVars")) {
                    env = oNodeToStringMap(cfg.get("envVars"));
                } else if (cfg.hasKey("environmentVariables")) {
                    env = oNodeToStringMap(cfg.get("environmentVariables"));
                }
                if (env != null && !env.isEmpty()) {
                    server.put("env", env);
                }
            } else if (McpTypeResolver.isHttpType(serverType)) {
                // sse / streamable / streamable_stateless
                String url = cfg.get("url").getString();
                server.put("url", url);
                server.put("detail", url);

                if (cfg.hasKey("headers")) {
                    server.put("headers", oNodeToStringMap(cfg.get("headers")));
                }
                if (cfg.hasKey("timeout")) {
                    ONode timeoutNode = cfg.get("timeout");
                    if (timeoutNode.isNumber()) {
                        server.put("timeout", timeoutNode.getLong());
                    } else {
                        server.put("timeout", timeoutNode.getString());
                    }
                }
            } else {
                // 未知类型
                server.put("error", "不支持的服务器类型: " + serverType);
            }

            servers.add(server);
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("format", format);
        data.put("servers", servers);

        return Result.succeed(data);
    }

    /**
     * 将 ONode 对象转为 Map<String, String>
     */
    private Map<String, String> oNodeToStringMap(ONode node) {
        if (node == null || !node.isObject()) {
            return null;
        }
        Map<String, String> map = new LinkedHashMap<>();
        for (Map.Entry<String, ONode> entry : node.getObject().entrySet()) {
            map.put(entry.getKey(), entry.getValue().getString());
        }
        return map;
    }

    // ==================== 设置：MCP 工具权限管理 ====================

    /**
     * 获取指定 MCP 服务器的工具列表及权限状态
     */
    @Get
    @Mapping("/web/settings/mcp/servers/tools")
    public Result mcpServerTools(String name) throws IOException {
        McpServerParameters serverParameters = settings().getMcpServers().get(name);
        if (serverParameters == null) {
            return Result.failure("Server not found: " + name);
        }

        final Collection<FunctionTool> allTools;
        McpClientProvider provider = engine().getMcpClient(name);
        if (provider == null) {
            // 后台连接未完成/已失败时不再现场重试（那是又一次冷启动，会把请求线程一起堵住）
            McpConnectService.Status status = connectService.statusOf(currentContext(), name);
            if (status != null) {
                if (McpConnectService.STATE_FAILED.equals(status.getState())) {
                    return Result.failure("连接失败: " + (status.getMessage() != null ? status.getMessage() : "unknown"));
                }
                if (McpConnectService.STATE_PENDING.equals(status.getState())
                        || McpConnectService.STATE_CONNECTING.equals(status.getState())) {
                    return Result.failure("连接中，请稍后重试");
                }
            }

            provider = McpClientProviders.fromMcpServer(serverParameters);
            try {
                allTools = provider.getTools();
            } finally {
                provider.close();
            }
        } else {
            allTools = provider.getTools();
        }

        List<Map<String, Object>> toolList = new ArrayList<>();
        for (FunctionTool tool : allTools) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", tool.name());
            item.put("inputSchema", tool.inputSchema());
            item.put("description", tool.description());
            toolList.add(item);
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("serverName", name);
        data.put("connected", true);
        data.put("disallowedTools", serverParameters.getDisallowedTools());
        data.put("tools", toolList);
        return Result.succeed(data);
    }

    /**
     * 更新指定 MCP 服务器的工具权限（disallowedTools）
     * <p>通过 engine().refreshMcpServer 影子交换策略热重载，无需重启。</p>
     */
    @Post
    @Mapping("/web/settings/mcp/servers/tools/save")
    public Result mcpServerToolsSave(@Param("serverName") String serverName,
                                     @Param(value = "disallowedTools", required = false) String[] disallowedTools) throws IOException {
        McpServerDo serverParameters = settings().getMcpServers().get(serverName);
        if (serverParameters == null) {
            return Result.failure("Server not found: " + serverName);
        }

        serverParameters.setDisallowedTools(disallowedTools == null
                ? Collections.emptyList()
                : Arrays.asList(disallowedTools));

        // 同步到引擎 provider 并热重载
        McpClientProvider provider = engine().getMcpClient(serverName);
        if (provider != null) {
            provider.setDisallowedTools(serverParameters.getDisallowedTools());
            engine().refreshMcpServer(serverName);
        }

        saveSettings();
        syncMcpServersToOtherWorkspaces();
        LOG.info("[Settings] MCP server tools permissions updated: {}", serverName);
        return Result.succeed();
    }
}

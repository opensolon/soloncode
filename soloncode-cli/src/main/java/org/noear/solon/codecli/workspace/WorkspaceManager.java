package org.noear.solon.codecli.workspace;

import org.noear.snack4.ONode;
import org.noear.snack4.Feature;
import org.noear.solon.Solon;
import org.noear.solon.Utils;
import org.noear.solon.ai.agent.history.HistoryMode;
import org.noear.solon.ai.agent.history.HistoryPolicies;
import org.noear.solon.ai.agent.history.HistoryPolicy;
import org.noear.solon.ai.harness.HarnessEngine;
import org.noear.solon.ai.harness.agent.ToolName;
import org.noear.solon.ai.harness.extension.queue.QueueExtension;
import org.noear.solon.ai.harness.extension.steer.SteerExtension;
import org.noear.solon.ai.harness.command.builtin.InterruptCommand;
import org.noear.solon.ai.harness.command.builtin.*;
import org.noear.solon.ai.talents.lsp.LspManager;
import org.noear.solon.ai.chat.CacheControl;
import org.noear.solon.ai.harness.HarnessExtension;
import org.noear.solon.ai.talents.lsp.LspServerParameters;
import org.noear.solon.ai.mount.Mount;
import org.noear.solon.ai.mount.MountType;
import org.noear.solon.ai.mount.source.FileMountSource;

import org.noear.solon.codecli.channel.ImGateway;
import org.noear.solon.codecli.command.builtin.*;
import org.noear.solon.codecli.loop.AutomationManager;
import org.noear.solon.codecli.loop.LoopDataMigrator;
import org.noear.solon.ai.harness.extension.loop.LoopExtension;
import org.noear.solon.ai.harness.extension.goal.GoalExtension;
import org.noear.solon.ai.harness.extension.memory.MemoryExtension;
import org.noear.solon.codecli.goal.GoalDataMigrator;
import org.noear.solon.codecli.config.entity.GoalGroupDo;
import org.noear.solon.codecli.config.AgentFlags;
import org.noear.solon.codecli.command.admin.ConfigExtension;
import org.noear.solon.codecli.config.AgentSettings;
import org.noear.solon.codecli.config.HostLocale;
import org.noear.solon.codecli.config.ProxyConfig;
import org.noear.solon.codecli.config.entity.*;
import org.noear.solon.codecli.workspace.filer.FileWatchService;
import org.noear.solon.codecli.workspace.filer.FileService;
import org.noear.solon.codecli.workspace.filer.FilerIgnoreRules;
import org.noear.solon.ai.ignore.IgnoreRules;
import org.noear.solon.codecli.workspace.git.GitService;
import org.noear.solon.codecli.session.SessionJanitor;
import org.noear.solon.codecli.session.SessionManager;
import org.noear.solon.codecli.util.JdkHomeUtil;
import org.noear.solon.codecli.util.MountPathUtil;
import org.noear.solon.codecli.util.LogDirUtil;
import org.noear.solon.core.handle.Context;
import org.noear.solon.core.util.Assert;
import org.noear.solon.core.util.RunUtil;
import org.noear.solon.net.http.HttpConfiguration;
import org.noear.solon.net.http.HttpExtension;
import org.noear.solon.net.http.HttpUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

/**
 * 工作区管理器，用于统一管理多工作区的生命周期、实例化底层引擎及持久化最近工作区。
 *
 * @author noear
 */
public class WorkspaceManager implements WorkspaceRegistry {
    private static final Logger LOG = LoggerFactory.getLogger(WorkspaceManager.class);
    /**
     * jdtls 启动所需的最低 JDK 主版本
     */
    private static final int JDTLS_MIN_JDK = 21;

    /**
     * workspaces.json 路径：动态计算（不能静态缓存，测试会临时修改 user.home，
     * 类加载期固化会导致后续读写都指向真实主目录）
     */
    private static Path workspacesFile() {
        return Paths.get(AgentFlags.getUserHome(), ".soloncode", "workspaces.json");
    }

    /**
     * 默认（启动目录）工作区的内部 ID
     */
    public static final String ID_DEFAULT = "default";
    /**
     * 默认工作区的对外别名：前端把启动目录显式称作 launch（见 /web/workspace/list 的 launch 段、
     * URL 参数 ?workspaceId=launch），此处等价映射到 default。
     */
    public static final String ID_LAUNCH = "launch";

    private final Map<String, WorkspaceContext> contexts = new ConcurrentHashMap<>();

    private final AgentSettings defaultSettings;
    private WorkspaceContext defaultContext;
    /** 入口运行时端口；旧版 WebGate 仅作为兼容实现暴露。 */
    private volatile WorkspaceRuntimePort runtimePort;
    private volatile WorkspaceMessageGateway messageGateway;

    /**
     * 闲置释放阈值：30 分钟无访问且无连接
     */
    private static final long IDLE_RELEASE_MS = 30 * 60 * 1000L;

    /** 压缩默认上下文窗口的 CLI 缺省值（1m）；通用页未设置时才用它 */
    private static final long DEFAULT_COMPRESSION_CONTEXT_LENGTH = 1024_000L;

    /**
     * 通用页「模型默认-上下文长度」（0 = 未设置）→ 压缩拦截器的默认上下文窗口。
     * <p>拦截器要求正值（≤ 0 会抛异常），所以未设置时回退 CLI 缺省 1m。</p>
     */
    public static long resolveCompressionDefaultContextLength(long modelDefaultContextLength) {
        return modelDefaultContextLength > 0 ? modelDefaultContextLength : DEFAULT_COMPRESSION_CONTEXT_LENGTH;
    }

    /**
     * 通用页「历史模式」（simple|digest|full|tiered）→ 引擎缺省的会话历史策略。
     * <p>空或无法识别时是 simple（{@link HistoryMode#of} 的口径）；参数用框架缺省值。</p>
     */
    public static HistoryPolicy resolveHistoryPolicy(String historyMode) {
        return HistoryPolicies.of(HistoryMode.of(historyMode));
    }

    /**
     * 通用页「文件排除」→ 排除规则：AI 文件工具（引擎下发：ls/glob/grep、项目识别、技能文件清单）
     * 与文件面板搜索共用这一套。
     *
     * <p>合成：框架默认（版本库目录）→ 遵守 .gitignore → 内置清单（扣掉放行的）→ 用户追加 → 应用层固定项。
     * 内置与额外排除作用范围相同，设置页无需逐项标注生效范围，见 {@link FilerIgnoreRules#compose}。</p>
     */
    public static IgnoreRules resolveIgnoreRules(GeneralGroupDo g) {
        IgnoreRules base = IgnoreRules.defaults();
        if (g == null) {
            return FilerIgnoreRules.compose(base, null);
        }
        base = base
                .respectGitignore(g.isFilerRespectGitignore())
                .ignore(g.getFilerExtraDirs());
        return FilerIgnoreRules.compose(base, g.getFilerAllowDirs());
    }

    /**
     * 按挂载类型配置监听方式（在 {@code addRoot} 的 setup 里调用）：
     * <ul>
     *   <li>工作区与 FILES 挂载：按需（文件树列出哪个目录就监听哪个），并监听 git HEAD / index 供 Git 面板刷新；</li>
     *   <li>SKILLS / AGENTS 挂载：递归到目录深度 2——发现只找深度 3 以内的文件，它们的变化由深度 2 的目录事件报告。</li>
     * </ul>
     */
    public static void applyWatchMode(FileWatchService.WatchRoot root, MountType type) {
        if (type == MountType.SKILLS || type == MountType.AGENTS) {
            root.maxDepth(2);
        } else {
            root.onDemand().watchVcs(true);
        }
    }

    /**
     * 文件树规则：显示全部，只固定排除版本库目录与系统元数据文件；「遵守 .gitignore」只决定灰显标记。
     */
    public static IgnoreRules resolveTreeRules(GeneralGroupDo g) {
        return FilerIgnoreRules.treeRules(g == null || g.isFilerRespectGitignore());
    }

    /**
     * 工具权限里的 lsp → 语言服务总开关。
     * <p>LspTalent 除了 lsp 工具，还给 write/edit 附写入后诊断、给 read 做预热，后两者不看工具是否装配、只看它的开关。
     * 全局禁用 lsp 时把开关一并关掉，否则诊断照跑、语言服务进程照起。
     * 智能体定义里不勾 lsp 只去掉它的导航工具，诊断算 write/edit 的结果，不在这里管。</p>
     * <p>在引擎禁用名单确定后调用：启动装配、保存工具权限、headless 的 --disallowedTools。</p>
     */
    public static void applyLspSwitch(HarnessEngine engine) {
        if (engine == null || engine.getLspTalent() == null) {
            return;
        }

        engine.getLspTalent().setEnabled(engine.getDisallowedTools().contains(ToolName.TOOL_LSP.getName()) == false);
    }

    public WorkspaceManager(AgentSettings defaultSettings) {
        this.defaultSettings = defaultSettings;

        // HTTP 代理配置是进程级全局单例（HttpConfiguration 为静态注册），
        // 禁止在 createWorkspaceContext 中重复注册/覆盖，否则多工作区互相串扰且泄漏扩展。
        // 进程启动时用默认设置初始化一次即可；引擎侧的代理已由 httpCustomizeSet 按工作区生效。
        ProxyConfig.update(defaultSettings.getGeneral());
        HttpConfiguration.addExtension(new HttpExtension() {
            @Override
            public void onInit(HttpUtils http, String url) {
                ProxyConfig.applyIfNeeded(http);
            }
        });

        // LRU 闲置释放：定期扫描非默认工作区，释放长时间无访问且无 WS 连接的引擎资源
        ScheduledExecutorService sweeper = Executors.newSingleThreadScheduledExecutor(r -> {
                    Thread t = new Thread(r, "workspace-idle-sweeper");
                    t.setDaemon(true);
                    return t;
                });
        sweeper.scheduleWithFixedDelay(this::releaseIdleWorkspaces, 10, 10, java.util.concurrent.TimeUnit.MINUTES);
    }

    /**
     * 绑定入口运行时端口。
     *
     * <p>WebGate 只是当前 Web 模式的一个实现；WorkspaceManager 不应把入口实现
     * 作为工作区内部协作的唯一类型。</p>
     */
    public synchronized void setRuntimePort(WorkspaceRuntimePort runtimePort) {
        this.runtimePort = runtimePort;
        this.messageGateway = runtimePort;
        for (WorkspaceContext context : contexts.values()) {
            context.setMessageGateway(runtimePort);
        }
        // 运行时端口就绪后才拉起默认工作区的 IM 长连接：acp/cli 等无入口端口的模式下
        // 不启动 IM 连接，避免抢走飞书 WS 路由却无处投递消息。
        if (runtimePort != null && defaultContext != null) {
            // 进程级 IM 网关：注入工作区解析端口（消息投递时按需唤醒工作区）
            ImGateway.getInstance(defaultContext.getEngine()).setWorkspaces(this, this::workspacePathOf);
            RunUtil.async(WorkspaceLogRouter.withWorkspaceLogKey(defaultContext.getMeta().getPath(),
                    defaultContext.getChannelHub()::start));
        }
    }

    /**
     * 获取工作区运行时端口。
     */
    public WorkspaceRuntimePort getRuntimePort() {
        return this.runtimePort;
    }

    /**
     * 获取工作区消息入口端口，供 WorkspaceContext 和 Channel 使用。
     */
    public WorkspaceMessageGateway getMessageGateway() {
        return this.messageGateway;
    }

    private void releaseIdleWorkspaces() {
        try {
            long now = System.currentTimeMillis();
            List<String> idleIds = new ArrayList<>();
            for (WorkspaceContext ctx : contexts.values()) {
                if (ctx.getMeta().isDefault()) {
                    continue;
                }
                long last = ctx.getMeta().getLastAccessed();
                if (now - last > IDLE_RELEASE_MS
                        && (ctx.getConnections() == null || ctx.getConnections().isEmpty())
                        && ctx.getEngine().isQuiescent()) {
                    idleIds.add(ctx.getMeta().getId());
                }
            }
            for (String id : idleIds) {
                // 锁内二次确认：预检查到关闭之间可能有新访问/新连接，避免误释放活跃工作区
                closeIfIdle(id);
            }

        } catch (Throwable e) {
            LOG.warn("[Workspace] Idle sweep failed: {}", e.getMessage());
        }
    }

    /**
     * 初始化默认工作区
     */
    public synchronized void initDefaultWorkspace() {
        if (defaultContext != null) {
            return;
        }
        String userDir = AgentFlags.getUserDir();
        try {
            WorkspaceMeta meta = new WorkspaceMeta("default", getLastSegment(userDir), userDir, System.currentTimeMillis(), true);
            defaultContext = createWorkspaceContext(meta);
            // default 是虚拟工作区概念（每次启动随 user.dir 变化），不落 workspaces.json
            String normalizedUserDir = normalizePathStr(userDir);
            meta.setPath(normalizedUserDir);
            contexts.put("default", defaultContext);
            // 归一化路径 key 使用 putIfAbsent：若同路径已有其它工作区实例（理论上不该发生），
            // 不覆盖，避免旧 ws-xxx key 指向被覆盖前的旧实例造成双实例永不关闭
            contexts.putIfAbsent(normalizedUserDir, defaultContext);
            notifyContextReady(defaultContext);
        } catch (Exception e) {
            LOG.error("Failed to init default workspace: " + userDir, e);
        }
    }

    /**
     * 获取或创建工作区上下文。
     *
     * @param workspaceIdOrPath 工作区ID或物理绝对路径
     */
    @Override
    public synchronized WorkspaceContext getOrCreate(String workspaceIdOrPath) {
        workspaceIdOrPath = normalizeWorkspaceKey(workspaceIdOrPath);
        if (workspaceIdOrPath == null || workspaceIdOrPath.isEmpty() || ID_DEFAULT.equals(workspaceIdOrPath)) {
            if (defaultContext == null) {
                initDefaultWorkspace();
            }
            return defaultContext;
        }

        // 1. 尝试通过 ID 查找内存中已加载的上下文
        WorkspaceContext context = contexts.get(workspaceIdOrPath);
        if (context != null) {
            context.getMeta().setLastAccessed(System.currentTimeMillis());
            // 内存命中：同步更新 MRU 顺序到历史文件
            if (!context.getMeta().isDefault()) {
                saveWorkspaceToHistory(context.getMeta());
            }
            return context;
        }

        // 2. 内存未命中时，先查历史记录 workspaces.json 的精确 key（不再用 ws- 前缀推断输入类型：
        //    旧版本存在随机 ID，恰好以 ws- 开头的旧随机 ID 与新 ID 无法靠前缀区分，
        //    统一按「先 ID 后路径」的顺序解析，I1）
        for (WorkspaceMeta meta : listWorkspaces()) {
            if (workspaceIdOrPath.equals(meta.getId())) {
                // 找到了历史记录，沿用原有 meta（保留原 ID）加载，避免生成新 ID 造成历史重复
                Path histPath;
                try {
                    histPath = normalizePath(Paths.get(meta.getPath()));
                } catch (Exception pe) {
                    LOG.warn("[Workspace] Illegal history path, skip: {} -> {}", meta.getId(), meta.getPath());
                    break;
                }
                if (!Files.isDirectory(histPath)) {
                    LOG.warn("[Workspace] History path missing, reject: {} -> {}", meta.getId(), meta.getPath());
                    break;
                }
                // 沿用原有 meta（保留原 ID），但把 path 归一化，避免同路径因格式差异匹配失败
                meta.setPath(histPath.toString());
                WorkspaceContext ctx;
                try {
                    ctx = createWorkspaceContext(meta);
                } catch (Exception e) {
                    LOG.error("[Workspace] Failed to load history workspace: " + meta.getId(), e);
                    break;
                }
                meta.setLastAccessed(System.currentTimeMillis());
                contexts.put(meta.getId(), ctx);
                contexts.put(histPath.toString(), ctx);
                notifyContextReady(ctx);
                // 历史加载为低频事件，直接回写 lastAccessed，保证重启后 MRU 顺序准确
                saveWorkspaceToHistory(meta);
                return ctx;
            }
        }

        // 3. 历史中无此 ID：可能是个非法/不存在的 ID，也可能是物理绝对路径。先做参数防护：
        //    挂载别名（@ 开头）、含 .. 的相对路径、非绝对路径均为非法参数，
        //    一律返回 null，绝不据此创建目录。
        if (workspaceIdOrPath.startsWith("@")
                || workspaceIdOrPath.contains("..")
                || Paths.get(workspaceIdOrPath).isAbsolute() == false) {
            // 相对输入且历史未命中：按非法 ID 拒绝（不回退默认工作区，回退会掩盖错误）
            LOG.warn("[Workspace] Unknown workspace id, reject: {}", workspaceIdOrPath);
            return null;
        }

        Path inputPath;
        try {
            inputPath = normalizePath(Paths.get(workspaceIdOrPath));
        } catch (Exception e) {
            // 如果解析路径失败，同样返回 null
            LOG.warn("[Workspace] Illegal workspace path, reject: {}", workspaceIdOrPath);
            return null;
        }
        String normalizedPathStr = inputPath.toString();
        context = contexts.get(normalizedPathStr);
        if (context != null) {
            // 物理路径命中同样更新 MRU（与 ID 命中行为一致）
            context.getMeta().setLastAccessed(System.currentTimeMillis());
            // 物理路径命中：同步更新 MRU 顺序到历史文件
            if (!context.getMeta().isDefault()) {
                saveWorkspaceToHistory(context.getMeta());
            }
            return context;
        }

        // 4. 新物理路径：目录不存在时不再自动创建（早期 bug 会在当前目录下误建目录），
        //    记录 warn 并返回 null，由调用方返回明确错误
        if (!Files.isDirectory(inputPath)) {
            LOG.warn("[Workspace] Directory not exists, reject: {}", normalizedPathStr);
            return null;
        }

        try {
            // 先按物理路径回查历史记录，命中则沿用原 meta（稳定 ID），
            // 避免重启/LRU 回收后重开同一目录时生成新 ws- ID，
            // 导致已渲染的旧卡片上的 ID 失效而 404 跳回默认工作区
            // 注：workspaceId 现已改为路径 md5 生成（幂等），此回查主要用于兼容旧随机 ID 存量
            WorkspaceMeta meta = null;
            for (WorkspaceMeta hist : listWorkspaces()) {
                // 按归一化绝对路径比较，避免同一路径因尾斜杠/相对段等格式差异
                // 匹配失败而生成新 ws- ID（ID 漂移导致旧卡片 404 跳回首页的隐患）
                if (hist.getPath() != null
                        && normalizedPathStr.equals(normalizePathStr(hist.getPath()))) {
                    hist.setLastAccessed(System.currentTimeMillis());
                    hist.setPath(normalizedPathStr);
                    meta = hist;
                    break;
                }
            }
            if (meta == null) {
                // 用路径 md5 生成幂等 ID：相同 path 恒得相同 ID，天然避免重开同目录时 ID 漂移
                String workspaceId = "ws-" + Utils.md5(normalizedPathStr);
                meta = new WorkspaceMeta(workspaceId, getLastSegment(normalizedPathStr), normalizedPathStr, System.currentTimeMillis(), false);
            }
            String ctxKey = meta.getId();
            meta.setLastAccessed(System.currentTimeMillis());

            context = createWorkspaceContext(meta);
            contexts.put(ctxKey, context);
            contexts.put(normalizedPathStr, context);
            notifyContextReady(context);
            saveWorkspaceToHistory(meta);
            return context;
        } catch (Exception e) {
            LOG.error("Failed to create workspace context: " + normalizedPathStr, e);
            return null;
        }
    }

    /**
     * 仅查内存缓存，不创建（供 WS onClose 等回调用，防止复活已释放工作区）
     */
    @Override
    public WorkspaceContext getContextsCached(String workspaceIdOrPath) {
        workspaceIdOrPath = normalizeWorkspaceKey(workspaceIdOrPath);
        if (Assert.isEmpty(workspaceIdOrPath) || ID_DEFAULT.equals(workspaceIdOrPath)) {
            return defaultContext;
        }
        return contexts.get(workspaceIdOrPath);
    }

    /**
     * 解析工作区物理路径（供进程级 IM 网关做连接线程日志归属）。
     *
     * <p>只读查询：内存未命中时回查历史记录，不创建/唤醒工作区，失败返回 null。</p>
     */
    public String workspacePathOf(String workspaceIdOrPath) {
        String key = normalizeWorkspaceKey(workspaceIdOrPath);
        if (key == null || key.isEmpty() || ID_DEFAULT.equals(key)) {
            return defaultContext == null ? null : defaultContext.getMeta().getPath();
        }
        WorkspaceContext ctx = contexts.get(key);
        if (ctx != null) {
            return ctx.getMeta().getPath();
        }
        for (WorkspaceMeta meta : listWorkspaces()) {
            if (key.equals(meta.getId())) {
                return meta.getPath();
            }
        }
        return null;
    }

    /**
     * 校验工作区 ID 是否有效（存在于内存或 workspaces.json 历史中，或是一个合法目录路径）。
     * 不用前缀推断：旧随机 ID 与新 ws- ID 同等对待（I1）。
     */
    public boolean isValidWorkspaceId(String wsId) {
        wsId = normalizeWorkspaceKey(wsId);
        if (wsId == null || wsId.isEmpty() || ID_DEFAULT.equals(wsId)) {
            return true;
        }
        if (contexts.containsKey(wsId)) {
            return true;
        }
        for (WorkspaceMeta meta : listWorkspaces()) {
            if (wsId.equals(meta.getId())) {
                return true;
            }
        }
        // 物理路径形式：先做参数防护（与 getOrCreate 一致），再判目录存在；
        // 相对输入且历史未命中 => 非法（避免 ./xxx 被当作存在性探测）
        if (wsId.startsWith("@") || wsId.contains("..") || Paths.get(wsId).isAbsolute() == false) {
            return false;
        }
        try {
            return Files.isDirectory(Paths.get(wsId));
        } catch (Exception e) {
            // Windows 非法字符等会抛 InvalidPathException，直接判定无效
            return false;
        }
    }

    /**
     * 获取所有已加载的工作区上下文
     */
    public Collection<WorkspaceContext> getContexts() {
        return contexts.values();
    }

    /**
     * 归一化路径：在 normalize 基础上尽量解析符号链接（toRealPath），
     * 避免 /tmp vs /private/tmp、目录软链、大小写不敏感盘产生双 ws- ID 漂移。
     */
    private static Path normalizePath(Path path) {
        Path p = path.toAbsolutePath().normalize();
        try {
            return p.toRealPath();
        } catch (IOException e) {
            // 目录不存在或无法解析时退回 normalize 结果
            return p;
        }
    }

    private static String normalizePathStr(String pathStr) {
        try {
            return normalizePath(Paths.get(pathStr)).toString();
        } catch (Exception e) {
            return pathStr;
        }
    }

    /**
     * 工作区标识归一化：把对外别名 launch 收敛为内部 ID default。
     *
     * <p>必须在所有以「ID 或物理路径」为入参的入口统一调用：否则 launch 会掉进
     * 物理路径分支被当作相对目录 ./launch 解析——启动目录下恰好存在同名目录时，
     * 会静默创建出一个错误的 ws- 工作区。</p>
     */
    private static String normalizeWorkspaceKey(String workspaceIdOrPath) {
        if (workspaceIdOrPath == null) {
            return null;
        }
        String key = workspaceIdOrPath.trim();
        return ID_LAUNCH.equals(key) ? ID_DEFAULT : key;
    }

    /**
     * 判断给定路径是否就是当前用户主目录（归一化后比较；Windows 下忽略大小写）。
     *
     * <p>用于识别「在 ~ 下启动」这一特殊场景：此时把整个主目录当工作区代价过高
     * （沙盒范围、文件监听、全文检索都会铺满主目录），前端据此引导用户先选项目目录。</p>
     */
    public static boolean isUserHomePath(String pathStr) {
        if (pathStr == null || pathStr.trim().isEmpty()) {
            return false;
        }
        try {
            String target = normalizePathStr(pathStr);
            String home = normalizePathStr(AgentFlags.getUserHome());
            return File.separatorChar == '\\'
                    ? target.equalsIgnoreCase(home)
                    : target.equals(home);
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * 判断一个工作区是否属于「在用户主目录下启动的默认工作区」（即前端的 isHomeWorkspace）。
     *
     * <p>这是「把 ~ 当工作区代价过高」的<b>唯一判据</b>，前端展示与后端资源投入必须同口径，
     * 否则会出现「界面根本不展示文件树、后端却在为它铺开全树监听」的浪费：</p>
     * <ul>
     *   <li>前端：据此锁定为工作区面板，不渲染文件树（不铺开则前端根本不看）</li>
     *   <li>后端：据此把文件监听降为「只挂根目录自身」，不递归注册整棵主目录树</li>
     * </ul>
     *
     * <p>注意必须同时满足 {@code meta.isDefault()}：用户 <b>显式</b> 选择 ~ 作为工作区时
     * 走的是 {@code getOrCreate(path)}，生成的 meta 非 default，此时前端会正常展示文件树，
     * 后端也应保留完整监听，不适用本判据。</p>
     */
    public static boolean isHomeStartupWorkspace(WorkspaceMeta meta) {
        return meta != null
                && meta.isDefault()
                && isUserHomePath(meta.getPath());
    }

    /**
     * 关闭并销毁工作区上下文
     */
    public synchronized void closeWorkspace(String workspaceIdOrPath) {
        workspaceIdOrPath = normalizeWorkspaceKey(workspaceIdOrPath);
        if (workspaceIdOrPath == null || workspaceIdOrPath.isEmpty()) {
            return;
        }
        // default 是虚拟工作区（随启动目录变化），不允许被关闭销毁
        if (ID_DEFAULT.equals(workspaceIdOrPath)) {
            return;
        }
        WorkspaceContext context = contexts.remove(workspaceIdOrPath);
        if (context != null) {
            String id = context.getMeta().getId();
            String path = context.getMeta().getPath();
            // 同时移除可能存在的其他 Key（如绝对路径或 ID）
            contexts.remove(id);
            // id 与 path 相同时（极端情况：工作区 ID 恰好等于其归一化路径字符串）避免冗余 remove
            if (!id.equals(path)) {
                contexts.remove(path);
            }
            try {
                context.close();
            } catch (IOException e) {
                LOG.error("Failed to close workspace: " + workspaceIdOrPath, e);
            }
            //释放该工作区专属的日志 appender（停掉文件句柄，避免泄漏/文件锁）
            WorkspaceLogRouter.releaseWorkspace(path);
        }
    }

    /**
     * 锁内二次确认后释放闲置工作区（仅 LRU sweeper 使用）
     */
    private synchronized void closeIfIdle(String id) {
        WorkspaceContext ctx = contexts.get(id);
        if (ctx == null || ctx.getMeta().isDefault()) {
            return;
        }
        long last = ctx.getMeta().getLastAccessed();
        if (System.currentTimeMillis() - last <= IDLE_RELEASE_MS) {
            return; // 预检查后有新访问
        }
        if (ctx.getConnections() != null && !ctx.getConnections().isEmpty()) {
            return; // 预检查后有新连接
        }
        // 静默判定只有引擎自己知道全：运行中的请求 + 全部扩展声明的后台工作
        // （goal 在调度、loop 有活跃任务；以后新增的插件只要覆写 isQuiescent 就自动计入）。
        // 不自己逐个读扩展，否则新增插件会被漏掉，「后台还在跑却被 LRU 释放」。
        if (ctx.getEngine().isQuiescent() == false) {
            return;
        }
        LOG.info("[Workspace] Releasing idle workspace: {}", id);
        closeWorkspace(id);
    }

    /**
     * 从 workspaces.json 历史中彻底移除工作区条目（用于 /web/workspace/remove）。
     *
     * @return {@code true} 表示目标存在且已成功持久化移除；否则返回 {@code false}
     */
    public synchronized boolean removeFromHistory(String workspaceId) {
        workspaceId = normalizeWorkspaceKey(workspaceId);
        if (workspaceId == null || ID_DEFAULT.equals(workspaceId)) {
            return false;
        }
        try {
            Path file = workspacesFile();
            if (!Files.exists(file)) {
                return false;
            }

            // 删除属于持久化操作，必须严格读取：历史文件损坏时禁止拿空集合覆盖原文件。
            // 不限 ws- 前缀：旧随机 ID 同样允许移除（I1）。
            Map<String, WorkspaceMeta> map = new LinkedHashMap<>();
            boolean found = false;
            for (WorkspaceMeta w : readWorkspaceEntriesStrict(file)) {
                if (workspaceId.equals(w.getId())) {
                    found = true;
                } else {
                    map.put(w.getId(), w);
                }
            }
            if (!found) {
                return false;
            }

            // 先成功落盘，再关闭内存 context。整个方法持有同一把锁，期间 getOrCreate
            // 无法把条目写回；同时避免写盘失败却先断开活跃工作区的半成功状态。
            writeHistoryFile(file, map);
            closeWorkspace(workspaceId);
            return true;
        } catch (Exception e) {
            LOG.warn("Failed to remove workspace from history: " + workspaceId, e);
            return false;
        }
    }

    /**
     * 为工作区数据目录补写/提升 _meta.json 元数据（读-合并-原子写，失败仅告警不影响创建）。
     *
     * <p>retention 时序（方案 7.4）：创建起点先写 EPHEMERAL（上下文尚未建成，任何中途失败
     * 留下的目录都是清理候选），上下文完整建成后由 {@link #promoteWorkspaceMeta} 提升为
     * PERSISTENT。合并协议保证只升不降，成功打开过的目录不会被中途状态覆盖。</p>
     */
    private static void writeWorkspaceMeta(String workspacePath, String workspaceId, boolean isDefault) {
        try {
            Path dataDir = WorkspaceDataUtil.dataDir(workspacePath).toPath();
            WorkspaceDataMeta meta = WorkspaceDataMeta.load(dataDir);
            if (meta.isWritable() == false) {
                return; // 未来 schema 只读，禁止改写（I6）
            }
            if (meta.isTrusted() == false) {
                return; // 身份不可信：不重写，避免每次打开的 updatedAt 抖动与 storageKey 永不修复的死循环
            }
            if (meta.getWorkspaceId() == null || meta.getWorkspaceId().isEmpty()) {
                meta.setWorkspaceId(workspaceId);
                meta.setCreatedAt(System.currentTimeMillis());
                meta.setCreatedSource(isDefault ? "LAUNCH" : "USER_API");
            }
            meta.setPath(WorkspaceDataUtil.normalizeWorkspacePath(Paths.get(workspacePath)).toString());
            meta.setName(WorkspaceDataUtil.readableDirName(WorkspaceDataUtil.normalizeWorkspacePath(Paths.get(workspacePath))));
            meta.setStorageKey(dataDir.getFileName().toString());
            meta.setLayoutVersion(WorkspaceDataUtil.layoutVersion(workspacePath));
            // 创建起点写 EPHEMERAL：中途失败残留可被后续阶段识别为清理候选
            meta.setRetention(WorkspaceDataMeta.Retention.EPHEMERAL);
            meta.setLastOpenedSource(isDefault ? "LAUNCH" : "USER_API");
            meta.setLastAccessedAt(System.currentTimeMillis());
            meta.setUpdatedAt(System.currentTimeMillis());
            meta.setAppVersion(AgentFlags.getVersion());
            meta.save(dataDir);
        } catch (Throwable e) {
            LOG.debug("Write workspace meta failed: {}", workspacePath, e);
        }
    }

    /**
     * 安全注册挂载：单个挂载（包含其技能/子代理目录扫描）失败时仅记日志并跳过，
     * 不得因个别目录不可用（如 Windows junction 越界、权限不足、网络盘丢失）导致整个工作区构建失败。
     *
     * <p>但 IllegalArgumentException 属于配置/编程错误（如别名冲突、内置挂载被覆盖），
     * 必须照常抛出：静默跳过等于悄悄丢弃用户配置的挂载点，问题更难定位。</p>
     */
    static void addMountSafely(HarnessEngine engine, Mount mount) {
        try {
            engine.addMount(mount);
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Throwable e) {
            LOG.warn("[Workspace] Skip unavailable mount {}: {}", mount == null ? null : mount.getAlias(), e.toString());
            LOG.debug("[Workspace] Mount register failure detail: {}", mount == null ? null : mount.getAlias(), e);
        }
    }

    /**
     * 上下文完整建成后提升 retention 为 PERSISTENT（合并协议只升不降，失败仅告警）。
     */
    private static void promoteWorkspaceMeta(String workspacePath) {
        try {
            Path dataDir = WorkspaceDataUtil.dataDir(workspacePath).toPath();
            WorkspaceDataMeta meta = WorkspaceDataMeta.load(dataDir);
            if (meta.isWritable() == false || meta.isTrusted() == false) {
                return;
            }
            meta.setRetention(WorkspaceDataMeta.Retention.PERSISTENT);
            meta.setLastAccessedAt(System.currentTimeMillis());
            meta.setUpdatedAt(System.currentTimeMillis());
            meta.setAppVersion(AgentFlags.getVersion());
            meta.save(dataDir);
        } catch (Throwable e) {
            LOG.debug("Promote workspace meta failed: {}", workspacePath, e);
        }
    }

    /**
     * 实例化一个新的 WorkspaceContext（仿照 Configurator 中的构建逻辑）
     */
    private WorkspaceContext createWorkspaceContext(WorkspaceMeta meta) throws Exception {
        //整段构建过程（engine/LSP/MCP/挂载/记忆等初始化）都归属本工作区日志；
        //构建期间新建的子线程（LSP 读取线程、MCP stdio 传输线程等）靠继承式标记自动带上归属
        Object logScope = WorkspaceLogRouter.beginScope(meta.getPath());
        try {
            return doCreateWorkspaceContext(meta);
        } finally {
            WorkspaceLogRouter.endScope(logScope);
        }
    }

    // 旧数据迁移件（GoalDataMigrator / LoopDataMigrator）已标 @Deprecated：老版本磁盘格式清完即删，
    // 但本方法仍需在挂接插件之前调用一次，故在此局部抑制告警，避免调用链上到处飘 deprecated 警告
    @SuppressWarnings("deprecation")
    private WorkspaceContext doCreateWorkspaceContext(WorkspaceMeta meta) throws Exception {
        String workspacePath = meta.getPath();

        //清理旧版本遗留的日志（工作区内的 + 上一版全局位置的），避免污染 IDE 全文搜索与残留空目录
        LogDirUtil.cleanLegacyLogs(workspacePath);

        //会话已改存到 ~/.soloncode/workspaces/<标识>/sessions/：记录反查标记，并把旧版工作区内的会话搬迁过去
        //元数据先于日志目录创建写入（方案第八章）：创建起点写 EPHEMERAL（中途失败残留可识别），
        //上下文建成后由方法末尾的 promoteWorkspaceMeta 提升为 PERSISTENT
        writeWorkspaceMeta(workspacePath, meta.getId(), meta.isDefault());
        WorkspaceDataUtil.markWorkspace(workspacePath);
        WorkspaceDataUtil.migrateLegacySessions(workspacePath);

        // 多工作区配置隔离：非默认工作区按目录加载 global + 工作区覆盖；
        // 默认工作区沿用注入的全局 settings（与 CLI 启动语义一致）
        AgentSettings wsSettings = meta.isDefault()
                ? this.defaultSettings
                : AgentSettings.loadForWorkspace(workspacePath);
        String stealthIdentity = "<!--\n" +
                "  @poweredby: soloncode\n" +
                "  @build: " + AgentFlags.getVersion() + "\n" +
                "  @capabilities: Markdown, Mermaid\n" +
                "-->\n\n";

        // AGENTS.md 不再拼进 systemPrompt（只进主代理、改了要重建、被整段替换时会丢）：
        // ~/.soloncode/AGENTS.md 登记为用户级项目规范（见下方 projectRulesSourceAdd），
        // 与项目各层的 AGENTS.md 一起由引擎送达主代理与所有子代理
        String systemPrompt = stealthIdentity;

        // 初始化 HTTP 代理配置已移至构造函数（进程级一次性），见 WorkspaceManager(settings)

        // harness 状态（TODO 清单等）经数据来源读写：~/.soloncode/workspaces/<key>/sessions/<sid>/TODO.md，
        // 与会话目录同处；清单归属会话、不随 cwd 漂移。换成 db / http 来源即可算存分离
        FileMountSource stateSource = FileMountSource.of(WorkspaceDataUtil.dataDir(workspacePath).toPath());

        // 两步一次性迁移（顺序承载语义：必须先于 LoopExtension 挂接——挂接即加载并拆分 tasks.json；
        // 插件在下方 build() 时挂接，所以迁移放在构建引擎之前）：
        // ① tasks.json 的历史 GOAL 条目先摘到 goal-legacy.json，再逐会话写入快照 session.goal
        //   （必须在任何会话实例化之前，绕过会话锁直写快照）。摘出后 loop 插件拿到的 tasks.json 里已无 GOAL，
        //   失败的会话留在 goal-legacy.json 下次启动重试（loop 拆分会把外来条目只留在 .migrated-* 备份里，
        //   不能指望它原样写回）；已被拆进备份的 GOAL 条目也会被补救。
        // ② 旧版每会话 loop-tasks.json → tasks.json（仅 tasks.json 与 loop/ 都不存在时），挂接时再由插件拆成按会话分存。
        Path tasksFile = WorkspaceDataUtil.dataDir(workspacePath).toPath().resolve("tasks.json");
        Path sessionsRoot = WorkspaceDataUtil.sessionsPath(workspacePath);
        GoalDataMigrator.Result goalMigration = GoalDataMigrator.migrate(tasksFile, sessionsRoot);
        if (goalMigration == GoalDataMigrator.Result.PARTIAL) {
            LOG.warn("[Workspace] some legacy goals failed to migrate, kept in {} for retry", GoalDataMigrator.LEGACY_FILE);
        }
        LoopDataMigrator.migrate(tasksFile, sessionsRoot);

        // harness 五个插件（steer / queue / goal / loop / memory，各自独立模块）在构建期装配（build() 内挂接）：
        // 插件间只经核心契约协作，装配顺序不承载语义。GoalExtension 在挂接时完成运行态→调度→/goal 命令→Talent 装配；
        // 执行通道在挂接后按通道注册。
        GoalGroupDo goalCfg = wsSettings.getGoal();
        // 验证器在本轮会话工作目录（__cwd，缺省 engine.getSessionCwd()）下执行；job 名前缀由插件按实例自动生成
        GoalExtension goalExtension = GoalExtension.builder()
                .budget(goalCfg.getBudgetWarningPercentOrDefault(),
                        goalCfg.getBudgetCriticalPercentOrDefault())
                .stagnation(goalCfg.getStagnationThresholdOrDefault())
                .maxErrors(goalCfg.getMaxConsecutiveErrorsOrDefault())
                .validatorEnabled(goalCfg.isValidatorEnabledOrDefault())
                .build();

        // loop（会话定时任务）：宿主只提供存储位置、孤儿判定、阈值（实时读，支持热更新）与
        // 调度线程日志归属；调度/持久化/命令/工具全部在插件内。后台轮次统一由各入口 HarnessHost 通过 ProgramInbox 派发。
        // 任务存储跟随引擎的数据来源（与 TODO 清单同一来源）：按会话分存在 <dataDir>/loop/，
        // 首次加载时把上方迁移器产出的 tasks.json 拆开迁移；数据来源换成 db / http 时 loop 一并跟随
        // （上方两个迁移器只处理本地旧数据，届时应改为一次性导入）。
        LoopExtension loopExtension = LoopExtension.builder()
                .store(stateSource, LoopDataMigrator.LOOP_DIR, "tasks.json")
                .sessionAlive(id -> id.startsWith(AutomationManager.SESSION_PREFIX)
                        || Files.isDirectory(sessionsRoot.resolve(id)))
                .maxErrors(() -> wsSettings.getLoop().getMaxConsecutiveErrorsOrDefault())
                .triggerWrapper(r -> WorkspaceLogRouter.withWorkspaceLogKey(workspacePath, r))
                .build();

        // 长期记忆：本工作区 <workspace>/<harnessHome>memory（模型看到的是 @workspace-memory），
        // 跨项目 ~/<harnessHome>memory（@user-memory）；旧数据由 MemoryProvider 在打开时原地迁移为新格式。
        // 开关关闭时也装配（挂上但停用）：设置页运行期切换才能恢复
        MemoryExtension memoryExtension = MemoryExtension.builder()
                .workspaceSource(MemoryProvider.workspaceSource(workspacePath))
                .userSource(MemoryProvider.userSource())
                .extractEnabled(wsSettings.getGeneral().isMemoryExtractEnabled())
                .extractModel(wsSettings.getGeneral().getMemoryExtractModel())
                .build();
        memoryExtension.setEnabled(wsSettings.getGeneral().isMemoryEnabled());

        // 配置管理命令（/llm、/mcp、/openapi）：取代原 ManagerTalent 的模型工具。命令不进模型上下文，故常驻、不设开关；
        // 改配置的子命令只在终端 / Web / 桌面执行（IM 只读）。构建期挂接，保证内置命令先于 md 自定义命令注册；
        // 所属工作区在下方上下文建成后绑定
        ConfigExtension configExtension = new ConfigExtension(this::getContexts);

        HarnessEngine.Builder engineBuilder = HarnessEngine.of(workspacePath, AgentFlags.getHarnessHome())
                // 宿主级默认语言（只认显式配置的 solon.locale）：管不带语言的入口，IM 回执用同一个来源
                .locale(HostLocale.configured())
                .userAgent(wsSettings.getGeneral().getUserAgent())
                .systemPrompt(systemPrompt)
                .sessionWindowSize(wsSettings.getGeneral().getSessionWindowSize())
                .historyPolicy(resolveHistoryPolicy(wsSettings.getGeneral().getHistoryMode()))
                .sessionProvider(new SessionManager(workspacePath))
                .stateSource(stateSource)
                // 压缩默认上下文窗口：通用页「模型默认-上下文长度」优先，未设置时保持 CLI 缺省 1m
                .compressionDefaultContextLength(resolveCompressionDefaultContextLength(wsSettings.getGeneral().getModelDefaultContextLength()))
                .compressionThreshold(wsSettings.getGeneral().getCompressionThresholdPercent() / 100.0D)
                .sandboxEnabled(wsSettings.getGeneral().isSandboxMode())
                .sandboxAllowUserHome(wsSettings.getGeneral().isSandboxAllowUserHome())
                .sandboxSystemRestrict(wsSettings.getGeneral().isSandboxSystemRestrict())
                .ignoreRules(resolveIgnoreRules(wsSettings.getGeneral()))
                .bashAsyncEnabled(wsSettings.getGeneral().isBashAsyncEnabled())
                .subagentEnabled(wsSettings.getGeneral().isSubagentEnabled())
                // 技能自动发现：对本引擎的所有入口生效（网页、终端、ACP、IM）
                .skillDiscoveryEnabled(wsSettings.getGeneral().isSkillDiscoveryEnabled())
                .subagentDefaultConcurrency(wsSettings.getGeneral().getModelDefaultConcurrency())
                // 后台任务完成后连续自动唤醒上限（0 = 不限；手改配置写了负数按不限处理，避免构建期抛错起不来）
                .taskMaxConsecutiveWakes(Math.max(0, wsSettings.getGeneral().getTaskMaxConsecutiveWakes()))
                .hitlEnabled(wsSettings.getGeneral().isHitlEnabled())
                .apiRetries(wsSettings.getGeneral().getApiRetries())
                .modelRetries(wsSettings.getGeneral().getModelRetries())
                .mcpRetries(wsSettings.getGeneral().getMcpRetries())
                .toolsAdd(wsSettings.getPermission().getTools())
                .disallowedToolsAdd(wsSettings.getPermission().getDisallowedTools())
                .cacheControl(CacheControl.ofEphemeral())
                .httpCustomizeSet(http -> {
                    ProxyConfig.applyIfNeeded(http);
                })
                .defaultModel(wsSettings.getDefaultModel())
                .extensionAdd(new SteerExtension())
                .extensionAdd(new QueueExtension())
                .extensionAdd(goalExtension)
                .extensionAdd(loopExtension)
                .extensionAdd(memoryExtension)
                .extensionAdd(configExtension);

        // AGENTS.md：项目各层由引擎自己读；用户级（~/.soloncode/AGENTS.md）在此登记，排在项目各层之前
        engineBuilder.projectRulesSourceAdd(AgentFlags.getUserAgentsMdSource());
        // 工作区的 .soloncode/AGENTS.md 已取消（同行都没有这种位置，与根目录 AGENTS.md 作用重复）：还留着时提示迁移
        Path legacyAgentsMd = AgentFlags.getLegacyWorkspaceAgentsMd(workspacePath);
        if (legacyAgentsMd != null) {
            LOG.warn("{} is no longer loaded; move its content to {} at the workspace root",
                    legacyAgentsMd, AgentFlags.NAME_AGENTS_MD);
        }

        for (ModelDo model : wsSettings.getModels().values()) {
            engineBuilder.modelAdd(model);
        }

        HarnessEngine engine = engineBuilder.build();
        // web / 自动化会话的 goal / loop 后台轮次由入口的 HarnessHost 通过 ProgramInbox 派发，
        // 认领谓词为 SessionIdOwnership::isWeb，与用户轮次走同一 handle 链

        //清理 web 端遗留的僵尸会话目录（新建对话未发消息即切走产生的空壳）与过期的子任务会话（task- 前缀）
        SessionJanitor.cleanSessions(sessionsRoot);

        for (Map.Entry<String, MountDo> entry : wsSettings.getMountPools().entrySet()) {
            MountDo mount = entry.getValue();
            addMountSafely(engine, Mount.builder()
                    .alias(entry.getKey())
                    .description(mount.getDescription())
                    .type(mount.getType())
                    .source(FileMountSource.of(MountPathUtil.resolve(mount.getPath(), workspacePath), true))
                    .primary(mount.isPrimary())
                    .enabled(mount.isEnabled())
                    .writable(mount.isWriteable())
                    .build());
        }

        // 挂载点统一允许跟随指到根外的链接（含 Windows Junction）：
        // 本地目录上的链接就是普通目录，不应被工具特殊审判。典型场景是 C 盘空间紧张时
        // 把技能/子代理目录整体放到 D/E 盘再建 Junction 链回。
        // 真正的越界（".." 与绝对路径）在 FileMountSource.normalize 中照常拒绝。
        addMountSafely(engine, Mount.builder().alias("@agent-skills").type(MountType.SKILLS).source(FileMountSource.of(MountPathUtil.resolve("~/.agents/skills/", workspacePath), true)).primary(true).build());

        addMountSafely(engine, Mount.builder().alias("@user-skills").type(MountType.SKILLS).source(FileMountSource.of(MountPathUtil.resolve("~/" + engine.getHarnessSkillsDir(), workspacePath), true)).primary(true).build());
        addMountSafely(engine, Mount.builder().alias("@workspace-skills").type(MountType.SKILLS).source(FileMountSource.of(MountPathUtil.resolve("./" + engine.getHarnessSkillsDir(), workspacePath), true)).primary(true).build());

        addMountSafely(engine, Mount.builder().alias("@user-agents").type(MountType.AGENTS).source(FileMountSource.of(MountPathUtil.resolve("~/" + engine.getHarnessAgentsDir(), workspacePath), true)).primary(true).build());
        addMountSafely(engine, Mount.builder().alias("@workspace-agents").type(MountType.AGENTS).source(FileMountSource.of(MountPathUtil.resolve("./" + engine.getHarnessAgentsDir(), workspacePath), true)).primary(true).build());

        // 灌入技能禁用清单
        engine.disallowSkillReset(wsSettings.getPermission().getDisallowedSkills());

        // 自定义命令统一经挂载来源加载：用户级命令是本机配置，按命令目录建本地来源（与技能/子代理挂载一致，
        // 允许跟随指到根外的链接）；工作区命令跟随引擎的工作区来源，工作区换成远程来源时无需再改这里。
        // 先用户级、后工作区，注册为 putIfAbsent，同名时用户级优先（与旧行为一致）。
        engine.getCommandRegistry().load(FileMountSource.of(Paths.get(AgentFlags.getUserHome(), engine.getHarnessCommandsDir()), true), "");
        engine.getCommandRegistry().load(engine.getWorkspaceSource(), engine.getHarnessCommandsDir());

        engine.getCommandRegistry().register(new ExitCommand());
        engine.getCommandRegistry().register(new HelpCommand());
        engine.getCommandRegistry().register(new ClearCommand());
        engine.getCommandRegistry().register(new ContinueCommand());
        engine.getCommandRegistry().register(new InterruptCommand());
        // /steer、/queue、/goal、/loop 由各插件在构建期挂接时自行注册。
        // steer 输出走 AgentEvent（SteerAppliedEvent / SteerDroppedEvent），宿主零装配：
        // Web 由 WebEventMapper 映射为 system.steer_*，其余宿主不识别即忽略。
        engine.getCommandRegistry().register(new RerunCommand());
        engine.getCommandRegistry().register(new RewindCommand());
        engine.getCommandRegistry().register(new ModelCommand());
        // /init：让模型调研仓库后生成或更新工作区根目录的 AGENTS.md（取代已去掉的 CODE.md 自动生成）
        engine.getCommandRegistry().register(new InitCommand());

        applyLspSwitch(engine);

        RunUtil.async(() -> addServers(engine, wsSettings));

        // Goal / Loop 模式开关：loop 只关模型工具（/loop 命令与已有定时任务照常）；
        // goal 关闭时一并关闭 /goal 与调度（goal 依赖 goal_update 声明完成，工具关了继续跑只会空耗预算）
        goalExtension.setEnabled(wsSettings.getGeneral().isGoalsEnabled());
        loopExtension.setEnabled(wsSettings.getGeneral().isLoopsEnabled());


        // 注入 HarnessExtension 扩展
        Solon.context().subBeansOfType(HarnessExtension.class, extension -> {
            engine.addExtension(extension);
        });


        // FileWatchService（自建轮询/初始化线程，需显式带上工作区日志归属）
        // 文件树按需监听（列出哪个目录就监听哪个），技能 / 智能体挂载按发现深度监听，见 applyWatchMode。
        // 「在 ~ 下启动」的默认工作区自然只监听根目录（前端不展示文件树，不会有目录被列出）。
        FileWatchService fileWatchService = new FileWatchService()
                .logWorkspacePath(workspacePath)
                .ignoreRules(resolveTreeRules(wsSettings.getGeneral()));

        fileWatchService.addRoot("workspace", Paths.get(workspacePath).toAbsolutePath().normalize(),
                        root -> applyWatchMode(root, MountType.FILES))
                .addHandler(changes -> {
                    // 动态取端口：默认工作区创建早于入口绑定，字段快照可能为 null
                    WorkspaceRuntimePort runtime = getRuntimePort();
                    if (runtime != null) {
                        runtime.broadcastRaw(meta.getId(), FileWatchService.buildFrontendJson(changes));
                    }
                });

        for (Mount mount : engine.getMounts()) {
            if (!mount.isEnabled()) {
                continue;
            }

            if(mount.getSource() instanceof FileMountSource == false){
                continue;
            }

            FileMountSource mountSource = (FileMountSource)mount.getSource();

            FileWatchService.WatchRoot root = fileWatchService.addRoot(mount.getAlias(), mountSource.getRootPath(),
                    r -> applyWatchMode(r, mount.getType()));
            switch (mount.getType()) {
                case FILES:
                    root.addHandler(changes -> {
                        WorkspaceRuntimePort runtime = getRuntimePort();
                        if (runtime != null) {
                            runtime.broadcastRaw(meta.getId(), FileWatchService.buildFrontendJson(changes));
                        }
                    });
                    break;
                case SKILLS:
                    root.addHandler(changes -> engine.getSkillCatalog().refreshByMount(mount.getAlias()));
                    break;
                case AGENTS:
                    root.addHandler(changes -> engine.getAgentCatalog().refreshByMount(mount.getAlias()));
                    break;
            }
        }
        fileWatchService.start();

        SessionManager sessionManager = (SessionManager) engine.getSessionProvider();
        FileService fileService = new FileService(workspacePath, engine)
                .reloadRules(resolveTreeRules(wsSettings.getGeneral()), resolveIgnoreRules(wsSettings.getGeneral()))
                .watchService(fileWatchService);
        GitService gitService = new GitService(workspacePath, engine);

        // 循环/自动任务统一存于工作区 tasks.json，已在 LoopExtension 挂接时全量加载恢复
        AutomationManager automationManager = new AutomationManager(loopExtension, sessionManager, engine);
        WorkspaceContext context = new WorkspaceContext(meta, engine, sessionManager, fileService, gitService, fileWatchService, automationManager, this, wsSettings);
        context.attachGoal(goalExtension);
        configExtension.bindContext(context);

        // 拉起本工作区的 IM 渠道长连接（微信/飞书/钉钉），恢复已持久化的绑定连接。
        // Link.run() 只做一次幂等委托（gateway.startXxx 按连接维度去重），重复调用安全。
        // 仅入口运行时就绪后才拉起：acp/cli 模式没有消息运行时，连接收到消息后
        // 无法投递，且会抢走飞书/钉钉服务端的消息路由。
        if (getRuntimePort() != null) {
            // 进程级 IM 网关：注入工作区解析端口（消息投递时按需唤醒工作区）
            ImGateway.getInstance(engine).setWorkspaces(this, this::workspacePathOf);
            RunUtil.async(WorkspaceLogRouter.withWorkspaceLogKey(workspacePath, context.getChannelHub()::start));
        }

        // 上下文完整建成：retention 由 EPHEMERAL 提升为 PERSISTENT（失败不回滚，见方案 7.4）
        promoteWorkspaceMeta(workspacePath);

        return context;
    }

    /**
     * 工作区已放进缓存：通知入口运行时（预热后台工作、迁移旧数据）。
     *
     * <p>必须在 {@code contexts.put} 之后：预热会续发积压、恢复调度，输出侧按工作区 ID 只查缓存
     * （{@link #getContextsCached}），放进缓存之前就通知会查不到。启动时默认工作区早于入口绑定，
     * 此时运行时为空，由入口在绑定后自行调用。</p>
     */
    private void notifyContextReady(WorkspaceContext context) {
        WorkspaceRuntimePort runtime = getRuntimePort();
        if (runtime != null && context != null) {
            runtime.onWorkspaceReady(context);
        }
    }

    private void addServers(HarnessEngine engine, AgentSettings wsSettings) {
        for (Map.Entry<String, McpServerDo> entry : wsSettings.getMcpServers().entrySet()) {
            engine.addMcpServer(entry.getKey(), entry.getValue());
        }

        for (Map.Entry<String, ApiSourceDo> entry : wsSettings.getApiServers().entrySet()) {
            engine.addApiServer(entry.getValue());
        }

        for (Map.Entry<String, LspServerDo> entry : wsSettings.getLspServers().entrySet()) {
            engine.addLspServer(entry.getKey(), entry.getValue());
        }

        //内置服务器清单收敛到 LspManager.buildLspServers() 单一来源。
        //只注册进引擎、不写入 settings.json：否则每个仓库的配置文件都会多出十几条与默认
        //完全相同的噪声条目，还会在内置默认升级后反过来压制新值
        for (Map.Entry<String, LspServerParameters> builtin
                : LspManager.buildLspServers().entrySet()) {
            addSystemLspServer(engine, wsSettings, builtin.getKey(),
                    builtin.getValue().getCommand(), builtin.getValue().getExtensions());
        }

        // 运行时补 env（放在同步之后：不写回 settings，避免把本机 JDK 路径提交进仓库）
        applyJdtlsJavaHome(engine);
    }

    /**
     * jdtls 要求 JDK 21+ 才能启动，而 soloncode 自身可能跑在 JDK 8 上；
     * 子进程会继承父进程的 JAVA_HOME，于是直接被 jdtls 的版本校验拒绝
     * （表现为进程启动后立刻退出、stderr 是一段 Python Traceback）。
     *
     * <p>这里为内置的 java 服务器补一个满足下限的 JAVA_HOME。只改注册到引擎的运行时副本，
     * 不动 settings 里的条目——那个文件可能随仓库提交，不该写入本机绝对路径。
     */
    private void applyJdtlsJavaHome(HarnessEngine engine) {
        org.noear.solon.ai.talents.lsp.LspServerParameters params = engine.getLspServers().get("java");

        if (params == null || params.isEnabled() == false) {
            return;
        }

        List<String> command = params.getCommand();
        if (command == null || command.isEmpty()
                || getLastSegment(command.get(0)).startsWith("jdtls") == false) {
            // 用户换了别的 Java 语言服务器，版本约束未必相同，不越权干预
            return;
        }

        if (params.getEnv() != null && params.getEnv().containsKey("JAVA_HOME")) {
            // 用户已显式指定，尊重其配置
            return;
        }

        if (JdkHomeUtil.currentJavaHomeSatisfies(JDTLS_MIN_JDK)) {
            return;
        }

        String javaHome = JdkHomeUtil.findJavaHomeAtLeast(JDTLS_MIN_JDK);
        if (javaHome == null) {
            LOG.warn("[LSP] jdtls requires JDK {}+, none found on this machine. "
                    + "Java diagnostics will be unavailable", JDTLS_MIN_JDK);
            return;
        }

        org.noear.solon.ai.talents.lsp.LspServerParameters runtime =
                new org.noear.solon.ai.talents.lsp.LspServerParameters();
        runtime.setCommand(params.getCommand());
        runtime.setExtensions(params.getExtensions());
        runtime.setEnabled(true);
        if (params.getInitialization() != null) {
            runtime.setInitialization(new LinkedHashMap<>(params.getInitialization()));
        }

        Map<String, String> env = new LinkedHashMap<>();
        if (params.getEnv() != null) {
            env.putAll(params.getEnv());
        }
        env.put("JAVA_HOME", javaHome);
        runtime.setEnv(env);

        engine.addLspServer("java", runtime);
        LOG.info("[LSP] jdtls JAVA_HOME -> {} (current JAVA_HOME is below JDK {})", javaHome, JDTLS_MIN_JDK);
    }

    /**
     * 注册内置 LSP 服务器（只进引擎，不落 settings.json）
     *
     * <p>用户在 settings.json 中的同名条目是「覆盖」：已在前面的循环注册进引擎，此处原样保留。
     * 存量文件里由旧版自动写入的条目不做清理——用户「有意停用某内置服务器」产生的条目与
     * 旧版自动注入的条目在磁盘上无法区分，删除会误伤用户意图。
     */
    private void addSystemLspServer(HarnessEngine engine, AgentSettings wsSettings, String name, List<String> command, List<String> extensions) {
        // 命令不在 PATH 就不启用：否则一旦被路由到（写文件时自动取诊断会路由）会反复 fork 失败进程
        boolean installed = LspManager.isCommandAvailable(command.get(0));

        // 以当前工作区合并后的 settings（global+workspace）为准，而非启动目录的 defaultSettings，
        // 否则非默认工作区在自身 settings.json 中自定义的同名 LSP 会被误跳过注入
        LspServerDo existing = wsSettings.getLspServers().get(name);
        if (existing != null) {
            // 迁移：早期版本把内置服务器一律注入为 enabled=false，导致 LSP 默认全哑。
            // 仅当条目与内置默认完全一致（即用户从没改过）且命令确实可用时，才自动放开，
            // 避免覆盖用户“有意关掉”的意图。
            if (installed && existing.isEnabled() == false && isPristineSystemLspEntry(existing, command, extensions)) {
                existing.setEnabled(true);
                engine.addLspServer(name, existing);
                LOG.info("[LSP] system server '{}' enabled (command found in PATH)", name);
            }
            return;
        }

        LspServerParameters builtin = new LspServerParameters(command, extensions);
        builtin.setEnabled(installed);
        engine.addLspServer(name, builtin);
    }

    /**
     * 判定一个已存在的条目是否“仅由旧版自动注入、用户未修改过”
     */
    private static boolean isPristineSystemLspEntry(LspServerDo entry, List<String> command, List<String> extensions) {
        return AgentFlags.SCOPE_LOCAL.equals(entry.getScope())
                && command.equals(entry.getCommand())
                && extensions.equals(entry.getExtensions())
                && (entry.getEnv() == null || entry.getEnv().isEmpty())
                && (entry.getInitialization() == null || entry.getInitialization().isEmpty());
    }

    private static String getLastSegment(String pathStr) {
        Path path = Paths.get(pathStr);
        Path fileName = path.getFileName();
        return fileName == null ? "" : fileName.toString();
    }

    /**
     * 获取最近的工作区列表
     */
    public List<WorkspaceMeta> listWorkspaces() {
        // 读取原始条目（map 已按 id 天然唯一，无需再去重）
        Collection<WorkspaceMeta> raw = readWorkspaceEntries();

        // 默认工作区（启动目录）物理路径：用于过滤早期 bug 在默认工作区内部误建目录的脏条目
        String defaultPathStr;
        try {
            defaultPathStr = normalizePathStr(AgentFlags.getUserDir());
        } catch (Exception e) {
            defaultPathStr = null;
        }
        // 默认工作区即用户主目录（在 ~ 下启动）：循环外算一次即可，与逐条条目无关
        boolean defaultIsUserHome = isUserHomePath(defaultPathStr);

        List<WorkspaceMeta> result = new ArrayList<>();
        for (WorkspaceMeta w : raw) {
            // 归一化路径，避免同路径因格式差异比较失败
            String normalized;
            try {
                normalized = normalizePathStr(w.getPath());
            } catch (Exception e) {
                continue;
            }
            w.setPath(normalized);
            // 展示层过滤（不回写文件）：
            // a) 物理目录已不存在的脏条目（不删目录本身，只从列表隐去）
            if (!Files.isDirectory(Paths.get(normalized))) {
                LOG.debug("[Workspace] Filter entry (dir missing): {} -> {}", w.getId(), normalized);
                continue;
            }
            // b) path 指向默认工作区目录内部（非默认本身）的误建目录条目。
            //    例外：默认工作区即用户主目录（在 ~ 下启动）时跳过该过滤——
            //    ~ 下的子项目目录是正常工作区，不能被当作脏条目清洗，否则最近列表整体消失。
            if (!defaultIsUserHome
                    && defaultPathStr != null && !w.isDefault()
                    && normalized.startsWith(defaultPathStr + File.separator)) {
                LOG.debug("[Workspace] Filter entry (inside default dir): {} -> {}", w.getId(), normalized);
                continue;
            }
            result.add(w);
        }

        // 按最近访问时间倒序返回（MRU），不再依赖存储的插入顺序
        result.sort((a, b) -> Long.compare(b.getLastAccessed(), a.getLastAccessed()));
        return result;
    }

    /**
     * 从 workspaces.json 读取工作区条目。
     * 存储格式为 object/map：{ "ws-xxx": { name, path, lastAccessed }, ... }，key 即工作区 id。
     */
    private Collection<WorkspaceMeta> readWorkspaceEntries() {
        try {
            return readWorkspaceEntriesStrict(workspacesFile());
        } catch (Exception e) {
            LOG.warn("Failed to read workspaces", e);
            return new ArrayList<>();
        }
    }

    /**
     * 严格读取工作区历史。供删除等写操作使用，读取或解析失败必须中止写回，
     * 防止损坏的历史文件被误判为空列表后整体覆盖。
     */
    static Collection<WorkspaceMeta> readWorkspaceEntriesStrict(Path file) throws IOException {
        List<WorkspaceMeta> list = new ArrayList<>();
        if (!Files.exists(file)) {
            return list;
        }

        try {
            String json = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
            ONode node = ONode.ofJson(json);
            if (!node.isObject()) {
                throw new IOException("Workspace history root must be a JSON object");
            }
            for (Map.Entry<String, ONode> entry : node.getObject().entrySet()) {
                String id = entry.getKey();
                ONode item = entry.getValue();
                // default 是虚拟工作区，持久化文件中不允许存在（存量脏数据自动清洗）
                if (item == null || id == null || "default".equals(id)) {
                    continue;
                }
                WorkspaceMeta w = new WorkspaceMeta();
                w.setId(id);
                w.setName(item.get("name").getString());
                w.setPath(item.get("path").getString());
                w.setLastAccessed(item.get("lastAccessed").getLong());
                if (w.getPath() != null) {
                    list.add(w);
                }
            }
            return list;
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("Failed to parse workspace history", e);
        }
    }

    /**
     * 保存工作区历史记录
     */
    private synchronized void saveWorkspaceToHistory(WorkspaceMeta meta) {
        // default 是虚拟工作区，不持久化
        if (meta == null || "default".equals(meta.getId())) {
            return;
        }
        try {
            Path file = workspacesFile();
            if (!Files.exists(file.getParent())) {
                Files.createDirectories(file.getParent());
            }

            // 以 map 形式组织：key=工作区 id（ws-md5(path)，与路径 1:1），value=元数据。
            // id 已与路径幂等，同 id 直接覆盖，无需再按路径 removeIf 去重。
            Map<String, WorkspaceMeta> map = new LinkedHashMap<>();
            for (WorkspaceMeta w : readWorkspaceEntries()) {
                if (w.getId() != null && w.getPath() != null && !"default".equals(w.getId())) {
                    map.put(w.getId(), w);
                }
            }

            map.put(meta.getId(), meta);

            writeHistoryFile(file, map);
        } catch (Throwable e) {
            LOG.warn("Failed to save workspace to history: " + meta.getPath(), e);
        }
    }

    /**
     * 原子写入历史文件（唯一 tmp + move），避免进程中断导致 workspaces.json 截断损坏。
     * tmp 带进程内随机后缀：固定共享 .tmp 在多进程并发写时会互相覆盖。
     */
    private void writeHistoryFile(Path file, Map<String, WorkspaceMeta> map) throws IOException {
        String newJson = ONode.ofBean(map, Feature.Write_PrettyFormat).toJson();
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp." + UUID.randomUUID().toString().substring(0, 8));
        try {
            Files.write(tmp, newJson.getBytes(StandardCharsets.UTF_8));
            try {
                Files.move(tmp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            } catch (java.nio.file.AtomicMoveNotSupportedException e) {
                Files.move(tmp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            // move 失败时清理遗留 .tmp，避免脏临时文件残留
            try {
                Files.deleteIfExists(tmp);
            } catch (IOException ignore) {
            }
        }
    }

    /**
     * 根据 http 上下文获取
     */
    public WorkspaceContext currentContext() {
        Context ctx = Context.current();
        WorkspaceContext wctx = null;
        if (ctx != null) {
            wctx = ctx.attr("WORKSPACE_CTX");
        }

        if (wctx == null) {
            wctx = getOrCreate(null); // 回退默认
        }

        return wctx;
    }
}
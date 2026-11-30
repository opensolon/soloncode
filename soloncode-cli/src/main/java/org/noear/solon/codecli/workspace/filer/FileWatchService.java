package org.noear.solon.codecli.workspace.filer;

import org.noear.snack4.ONode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import org.noear.solon.codecli.workspace.WorkspaceLogRouter;
import org.noear.solon.ai.ignore.IgnoreRules;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import static java.nio.file.StandardWatchEventKinds.*;

/**
 * 通用文件变化监听服务
 *
 * <p>基于 JDK {@link WatchService} 监控多个根目录（工作区 + 挂载点）的新增、删除、修改事件，
 * 经去重防抖后，按根目录分发到注册的处理器，实现文件树的实时同步及资源刷新。</p>
 *
 * <h3>核心流程</h3>
 * <pre>
 *   磁盘文件变化 → WatchService 捕获 → changedPaths 汇聚（含工作区标识）
 *       → flushChanges() 去重防抖 → 按 WatchRoot 分组 → 各根的手处理器分发
 * </pre>
 *
 * <h3>按根分发机制</h3>
 * <p>每个 {@link WatchRoot} 拥有独立的处理器列表。例如：</p>
 * <ul>
 *   <li><b>FILES 挂载</b> → JSON 广播到前端 WebSocket，更新文件面板</li>
 *   <li><b>SKILLS 挂载</b> → 调用技能刷新</li>
 *   <li><b>AGENTS 挂载</b> → 调用代理刷新</li>
 * </ul>
 *
 * <h3>三种监听方式</h3>
 * <p>JDK 的 WatchService 只能一个目录一个目录地注册（macOS 上每个目录都要轮询、Linux 上每个目录占一个
 * inotify 名额），成本随目录数线性增长，所以不做「递归整棵树 + 排除表」，而是按用途选择：</p>
 * <ul>
 *   <li><b>按需</b>（{@link WatchRoot#onDemand()}，文件树用）：只监听根目录，以及文件树列出过的目录
 *   （{@link #watchDir}，每个目录只监听它这一层）；用有上限的最近使用表淘汰。参照 deepseek-harness 文件树。</li>
 *   <li><b>限深</b>（{@link WatchRoot#maxDepth(int)}，技能 / 智能体挂载用）：递归到指定目录深度，与发现深度对齐。</li>
 *   <li><b>递归</b>（默认）：递归整棵树。</li>
 * </ul>
 * <p>后两种递归注册时跳过规则排除的目录和 {@link FilerIgnoreRules#isHeavyDir(String) 常见重目录}
 * （后者不看用户放行：放行只关乎可见性，递归监听依赖目录的成本不变）。</p>
 *
 * <h3>版本库状态</h3>
 * <p>按需监听后，收起目录里的改动不再产生事件。{@link WatchRoot#watchVcs(boolean)} 另外监听 git 目录的
 * {@code HEAD} 与 {@code index}（参照 opencode），变化时推一条 {@code kind=vcs} 的变更，供前端刷新 Git 状态。</p>
 *
 * <h3>动态挂载管理</h3>
 * <ul>
 *   <li>{@link #addRoot(String, Path)} 在 {@link #start()} 前后均可调用，自动判断是否需要立即注册</li>
 *   <li>{@link #removeRoot(String)} 动态移除监听根，取消所有关联的 WatchKey</li>
 *   <li>使用守护线程，随主进程退出</li>
 * </ul>
 */
public class FileWatchService {
    private static final Logger LOG = LoggerFactory.getLogger(FileWatchService.class);

    /**
     * 所属工作区目录（仅用于日志分流）：本服务自建的轮询/初始化线程不在任何请求上下文里，
     * 靠它在线程入口打标，否则日志全部回退到启动工作区文件。
     */
    private String logWorkspacePath;

    /**
     * 设置日志归属的工作区目录（需在 {@link #start()} 之前调用才能生效）
     */
    public FileWatchService logWorkspacePath(String workspacePath) {
        this.logWorkspacePath = workspacePath;
        return this;
    }

    /** 监听的事件类型 */
    private static final WatchEvent.Kind<?>[] WATCH_KINDS = {ENTRY_CREATE, ENTRY_DELETE, ENTRY_MODIFY};

    /**
     * 高灵敏度修饰符（若当前 JDK 提供）。
     *
     * <p>macOS 上 JDK 的 WatchService 是轮询实现（PollingWatchService），默认灵敏度 10 秒，
     * 用 HIGH 可降到 2 秒；inotify 等原生实现不接受该修饰符，届时按 {@link #watchModifierSupported}
     * 回退为无修饰符注册。</p>
     */
    private static final WatchEvent.Modifier[] WATCH_MODIFIERS = resolveHighSensitivity();

    /** 平台是否接受 {@link #WATCH_MODIFIERS}；首次注册被拒后置 false，后续不再尝试 */
    private static volatile boolean watchModifierSupported = WATCH_MODIFIERS.length > 0;

    /** 变更推送防抖窗口（毫秒）：把一轮密集变更合并为一次推送 */
    private static final long FLUSH_DEBOUNCE_MS = 250;

    /** 新建目录补扫的条目上限：超过则改推一条整树对账，避免海量事件打爆前端 */
    private static final int SCAN_LIMIT = 500;

    /** 按需监听的目录上限（每个根，不含根目录自身）：超出时淘汰最久没列出过的 */
    static final int MAX_DEMANDED_DIRS = 512;

    /** 监听根映射表（按 id 索引，支持动态增删） */
    private final Map<String, WatchRoot> watchRoots = new ConcurrentHashMap<>();
    private volatile WatchService watchService;
    /** 防抖调度器（不能与轮询共用：轮询是永不返回的死循环，会独占单线程池） */
    private volatile ScheduledExecutorService scheduler;
    /** 事件轮询线程（start 在 init 线程赋值、stop 在调用方线程读取，须 volatile） */
    private volatile Thread pollThread;

    /** 标记 start() 是否已执行，决定 addRoot 时是否需要立即注册目录树 */
    private volatile boolean started = false;

    /**
     * 排除规则（与文件树同一份，见 {@link FilerIgnoreRules#treeRules}）：过滤事件，并在递归注册时剪枝。
     *
     * <p>由 {@link #reloadRules(IgnoreRules)} 热替换，不重启 WatchService。</p>
     */
    private volatile IgnoreRules ignoreRules = FilerIgnoreRules.treeRules(true);

    /**
     * 设置排除规则（需在 {@link #start()} 之前调用才能影响首次注册）。
     *
     * @param rules {@code WorkspaceManager.resolveTreeRules} 的结果；null 时用文件树默认规则
     */
    public FileWatchService ignoreRules(IgnoreRules rules) {
        this.ignoreRules = rules == null ? FilerIgnoreRules.treeRules(true) : rules;
        return this;
    }

    /**
     * 热替换排除规则：重算已注册的监听目录，不关闭 WatchService、不重启轮询线程。
     *
     * <p>不用 stop()+start()：stop 会关闭 WatchService 并清空待推送变更，重启窗口内的
     * 文件变更会永久丢失，且会重建线程池。</p>
     */
    public void reloadRules(IgnoreRules rules) {
        this.ignoreRules = rules == null ? FilerIgnoreRules.treeRules(true) : rules;

        if (!started) {
            return;
        }

        Thread reloadThread = new Thread(WorkspaceLogRouter.withWorkspaceLogKey(logWorkspacePath, () -> {
            for (WatchRoot root : watchRoots.values()) {
                if (root.onDemand) {
                    // 按需根注册哪些目录与规则无关（由文件树列出决定），规则只影响事件过滤
                    putResync(root);
                    continue;
                }
                try {
                    // 与 removeRoot / registerTree 共用同一把锁（watchKeys 的监视器）：
                    // 否则并发的 registerTree 会在 clear 之后把旧规则的 key 又加回来，留下失效残留
                    // 锁顺序与 removeRoot 一致：先收集其他根的 key（内部会锁其他根），再进本根的同步块，避免交叉等待死锁
                    Set<WatchKey> stillUsed = collectKeysOfOtherRoots(root);
                    synchronized (root.watchKeys) {
                        List<WatchKey> old = new ArrayList<>(root.watchKeys);
                        root.watchKeys.clear();
                        for (WatchKey key : old) {
                            // 同一目录对同一 WatchService 只会得到同一个 WatchKey，若该目录同时落在另一个根内
                            // （如 FILES 挂载指向工作区子目录），直接 cancel 会连带掐掉那个根的监听
                            if (stillUsed.contains(key)) {
                                continue;
                            }
                            try {
                                key.cancel();
                            } catch (Exception ignored) {
                            }
                        }
                        if (Files.exists(root.path)) {
                            registerRoot(root);
                        }
                    }
                    putResync(root);
                } catch (Exception e) {
                    LOG.warn("[FileWatchService] reload rules failed for root '{}': {}", root.id, e.getMessage());
                    putResync(root);
                }
            }
            LOG.info("[FileWatchService] ignore rules reloaded for {} roots", watchRoots.size());
        }), "file-watch-reload");
        reloadThread.setDaemon(true);
        reloadThread.start();
    }

    /** 待推送的变更（按 wsId+path 去重合并，线程安全） */
    private final ConcurrentHashMap<String, ChangeEntry> changedPaths = new ConcurrentHashMap<>();

    /** 防抖任务在飞标记：同一窗口内只排一个 flush */
    private final AtomicBoolean flushScheduled = new AtomicBoolean(false);

    private static WatchEvent.Modifier[] resolveHighSensitivity() {
        try {
            Class<?> clazz = Class.forName("com.sun.nio.file.SensitivityWatchEventModifier");
            Object[] constants = clazz.getEnumConstants();
            if (constants != null) {
                for (Object c : constants) {
                    if (c instanceof Enum && "HIGH".equals(((Enum<?>) c).name())) {
                        return new WatchEvent.Modifier[]{(WatchEvent.Modifier) c};
                    }
                }
            }
        } catch (Throwable ignored) {
            // JDK 内部 API，取不到就按默认灵敏度走
        }
        return new WatchEvent.Modifier[0];
    }

    /**
     * 监听根节点 —— 包含工作区标识、真实路径、独立的处理器列表及关联的 WatchKey 列表
     */
    public static class WatchRoot {
        final String id;   // "workspace" 或 "@mount-alias"
        final Path path;   // 真实文件系统绝对路径
        final List<Consumer<List<ChangeEntry>>> handlers = new ArrayList<>();
        /** 该根注册的所有 WatchKey，用于 removeRoot 时批量取消（Set 去重，避免重复注册时膨胀） */
        final Set<WatchKey> watchKeys = Collections.synchronizedSet(new LinkedHashSet<>());

        /** 按需监听：只注册根目录与 {@link FileWatchService#watchDir} 登记的目录 */
        volatile boolean onDemand = false;
        /** 递归注册的最大目录深度（根为 0）；仅非按需模式有效 */
        volatile int maxDepth = Integer.MAX_VALUE;
        /** 是否监听版本库（git HEAD / index）变化 */
        volatile boolean watchVcs = false;
        /** 已解析的 git 目录（启用 watchVcs 且找到仓库时） */
        volatile Path vcsDir;
        /** 按需登记的目录（访问顺序，最久未用在前）；由 watchKeys 的监视器保护 */
        final LinkedHashMap<Path, WatchKey> demanded = new LinkedHashMap<>(16, 0.75f, true);

        WatchRoot(String id, Path path) {
            this.id = id;
            this.path = path.toAbsolutePath().normalize();
        }

        /**
         * 按需监听（需在注册前调用，即 {@code addRoot} 链上）：只监听根目录，
         * 其余目录由 {@link FileWatchService#watchDir} 在文件树列出时登记。用于文件树。
         */
        public WatchRoot onDemand() {
            this.onDemand = true;
            return this;
        }

        /**
         * 限制递归注册的目录深度（根为 0；需在注册前调用）。用于技能 / 智能体挂载。
         *
         * @param depth 最大目录深度，小于 0 按 0 处理
         */
        public WatchRoot maxDepth(int depth) {
            this.maxDepth = Math.max(0, depth);
            return this;
        }

        /**
         * 另外监听所在 git 仓库的 {@code HEAD} 与 {@code index}（需在注册前调用）。
         */
        public WatchRoot watchVcs(boolean enabled) {
            this.watchVcs = enabled;
            return this;
        }

        /** 目录相对本根的深度（根为 0） */
        int depthOf(Path dir) {
            Path normalized = dir.toAbsolutePath().normalize();
            return normalized.equals(path) ? 0 : path.relativize(normalized).getNameCount();
        }

        String mode() {
            if (onDemand) return " (on-demand)";
            return maxDepth == Integer.MAX_VALUE ? "" : " (depth " + maxDepth + ")";
        }

        /**
         * 添加一个处理器，监听此根下的文件变更
         *
         * @param handler 接收该根下所有的变更条目列表
         * @return 自身，支持链式调用
         */
        public WatchRoot addHandler(Consumer<List<ChangeEntry>> handler) {
            this.handlers.add(handler);
            return this;
        }
    }

    /**
     * 变更条目 —— 包含工作区标识、相对路径、事件类型与节点类型
     */
    public static class ChangeEntry {
        public final String wsId;
        public final String path;
        /**
         * create / delete / modify / resync
         *
         * <p>{@code resync} 是无法枚举具体路径时的兜底信号（事件溢出、补扫超限等），
         * path 为空串，前端收到后对该根做一次整树对账。</p>
         */
        public final String kind;
        /** file / directory；delete 时可能为 null */
        public final String type;

        public ChangeEntry(String wsId, String path) {
            this(wsId, path, "modify", null);
        }

        public ChangeEntry(String wsId, String path, String kind, String type) {
            this.wsId = wsId;
            this.path = path;
            this.kind = kind != null ? kind : "modify";
            this.type = type;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof ChangeEntry)) return false;
            ChangeEntry that = (ChangeEntry) o;
            return wsId.equals(that.wsId)
                    && path.equals(that.path)
                    && kind.equals(that.kind)
                    && Objects.equals(type, that.type);
        }

        @Override
        public int hashCode() {
            return Objects.hash(wsId, path, kind, type);
        }
    }

    /**
     * 添加一个监听根目录
     *
     * <p>在 {@link #start()} 之前调用：仅记录，待 start() 时统一注册目录树。<br>
     * 在 {@link #start()} 之后调用：立即注册目录树，实现动态挂载监听。</p>
     *
     * <p>若 id 已存在，先移除旧根（等价于替换场景），再创建新根。</p>
     *
     * @param id   工作区标识（如 "workspace" 或 "@solon-ai-source"）
     * @param path 真实文件系统路径
     * @return 创建的 {@link WatchRoot} 实例，可链式调用 {@link WatchRoot#addHandler}
     */
    public WatchRoot addRoot(String id, Path path) {
        return addRoot(id, path, null);
    }

    /**
     * 添加一个监听根目录，并在注册前配置监听方式。
     *
     * <p>{@link #start()} 之后调用时会立即注册；监听方式（{@link WatchRoot#onDemand()}、
     * {@link WatchRoot#maxDepth(int)}、{@link WatchRoot#watchVcs(boolean)}）必须在 setup 里设置，
     * 链在返回值上就晚了。</p>
     *
     * @param setup 注册前的配置；可为 null
     */
    public WatchRoot addRoot(String id, Path path, Consumer<WatchRoot> setup) {
        // 若已存在同 id 的根，先清理（防止重复注册）
        removeRoot(id);

        WatchRoot root = new WatchRoot(id, path);
        if (setup != null) {
            setup.accept(root);
        }
        watchRoots.put(id, root);

        // start() 之后动态添加：立即注册目录树
        if (started && watchService != null) {
            try {
                if (Files.exists(root.path)) {
                    registerRoot(root);
                    LOG.info("[FileWatchService] dynamically registered root: {}{} -> {}",
                            id, root.mode(), root.path);
                } else {
                    LOG.warn("[FileWatchService] root path not exists, skip: {} -> {}", id, root.path);
                }
            } catch (Exception e) {
                LOG.error("[FileWatchService] dynamic registerTree failed for root '{}': {}", id, e.getMessage(), e);
            }
        }

        return root;
    }

    /**
     * 移除一个监听根目录，取消其所有 WatchKey
     *
     * <p>用于挂载禁用、删除等场景。移除后，该根目录下的文件变更不再被捕获和分发。</p>
     *
     * @param id 工作区标识
     */
    public void removeRoot(String id) {
        WatchRoot root = watchRoots.remove(id);
        if (root == null) return;

        // 同一目录对同一 WatchService 只会得到同一个 WatchKey，若该目录同时落在另一个根内
        // （如 FILES 挂载指向工作区子目录），直接 cancel 会连带掐掉那个根的监听。
        Set<WatchKey> stillUsed = collectKeysOfOtherRoots(null);

        synchronized (root.watchKeys) {
            for (WatchKey key : root.watchKeys) {
                if (stillUsed.contains(key)) continue;
                try {
                    key.cancel();
                } catch (Exception ignored) {
                }
            }
            root.watchKeys.clear();
        }

        LOG.info("[FileWatchService] removed root: {}", id);
    }

    /**
     * 汇总除 exclude 以外所有存活根持有的 WatchKey
     *
     * @param exclude 需排除的根（可为 null；调用时已从 watchRoots 移除的根天然不在列中）
     */
    private Set<WatchKey> collectKeysOfOtherRoots(WatchRoot exclude) {
        Set<WatchKey> keys = new LinkedHashSet<>();
        for (WatchRoot other : watchRoots.values()) {
            if (other == exclude) continue;
            synchronized (other.watchKeys) {
                keys.addAll(other.watchKeys);
            }
        }
        return keys;
    }

    /** WatchKey 已失效（reset 返回 false）：从所有根的引用中清除 */
    private void forgetKey(WatchKey key) {
        for (WatchRoot root : watchRoots.values()) {
            synchronized (root.watchKeys) {
                root.watchKeys.remove(key);
                root.demanded.values().remove(key);
            }
        }
    }

    /**
     * 按根的监听方式注册：按需根只挂根目录（及已登记仍存在的目录），其余递归；再按需挂版本库目录。
     */
    private void registerRoot(WatchRoot root) throws Exception {
        if (root.onDemand) {
            synchronized (root.watchKeys) {
                root.watchKeys.add(registerDir(root.path));
                for (Map.Entry<Path, WatchKey> e : new ArrayList<>(root.demanded.entrySet())) {
                    if (!Files.isDirectory(e.getKey())) {
                        root.demanded.remove(e.getKey());
                        continue;
                    }
                    WatchKey key = registerDir(e.getKey());
                    e.setValue(key);
                    root.watchKeys.add(key);
                }
            }
        } else {
            registerTree(root.path, root);
        }
        registerVcs(root);
    }

    /**
     * 登记一个按需监听的目录（文件树列出它时调用）：只监听这一层。
     *
     * <p>只对按需根生效；目录必须在根内。超过 {@link #MAX_DEMANDED_DIRS} 时淘汰最久没列出过的目录
     * （若另一个根仍在用同一个 WatchKey 则不取消）。未启动、根不存在或注册失败时静默忽略。</p>
     *
     * @param rootId 根标识（"workspace" 或挂载别名）
     * @param dir    目录绝对路径
     */
    public void watchDir(String rootId, Path dir) {
        WatchRoot root = rootId == null ? null : watchRoots.get(rootId);
        if (root == null || !root.onDemand || dir == null || !started || watchService == null) {
            return;
        }
        Path target = dir.toAbsolutePath().normalize();
        if (target.equals(root.path) || !target.startsWith(root.path) || !Files.isDirectory(target)) {
            return;
        }

        List<WatchKey> evicted = null;
        synchronized (root.watchKeys) {
            WatchKey existing = root.demanded.get(target); // 访问顺序：顺便把它挂到队尾
            if (existing != null && existing.isValid()) {
                return;
            }
            try {
                WatchKey key = registerDir(target);
                root.demanded.put(target, key);
                root.watchKeys.add(key);
            } catch (Exception e) {
                if (LOG.isDebugEnabled()) {
                    LOG.debug("[FileWatchService] watch dir failed: {} ({})", target, e.getMessage());
                }
                return;
            }
            while (root.demanded.size() > MAX_DEMANDED_DIRS) {
                Iterator<Map.Entry<Path, WatchKey>> it = root.demanded.entrySet().iterator();
                WatchKey old = it.next().getValue();
                it.remove();
                root.watchKeys.remove(old);
                if (evicted == null) evicted = new ArrayList<>();
                evicted.add(old);
            }
        }

        if (evicted != null) {
            // 锁外汇总其他根的 key（其内部会锁其他根），避免交叉等待
            Set<WatchKey> stillUsed = collectKeysOfOtherRoots(null);
            for (WatchKey key : evicted) {
                if (stillUsed.contains(key)) continue;
                try {
                    key.cancel();
                } catch (Exception ignored) {
                }
            }
        }
    }

    /** 当前按需登记的目录数（测试与诊断用） */
    int demandedCount(String rootId) {
        WatchRoot root = watchRoots.get(rootId);
        if (root == null) return 0;
        synchronized (root.watchKeys) {
            return root.demanded.size();
        }
    }

    /**
     * 启用 watchVcs 时，找到根所在的 git 目录并监听它这一层（只关心 HEAD 与 index）。
     */
    private void registerVcs(WatchRoot root) {
        if (!root.watchVcs) {
            return;
        }
        Path gitDir = findGitDir(root.path);
        root.vcsDir = gitDir;
        if (gitDir == null) {
            return;
        }
        try {
            WatchKey key = registerDir(gitDir);
            synchronized (root.watchKeys) {
                root.watchKeys.add(key);
            }
        } catch (Exception e) {
            LOG.debug("[FileWatchService] watch git dir failed: {} ({})", gitDir, e.getMessage());
        }
    }

    /**
     * 自下而上找 git 目录：{@code .git} 是目录就用它；是文件（worktree / 子模块）就读其中的 {@code gitdir:}。
     */
    static Path findGitDir(Path start) {
        for (Path dir = start.toAbsolutePath().normalize(); dir != null; dir = dir.getParent()) {
            Path dotGit = dir.resolve(".git");
            if (Files.isDirectory(dotGit)) {
                return dotGit;
            }
            if (Files.isRegularFile(dotGit)) {
                try {
                    for (String line : Files.readAllLines(dotGit)) {
                        if (line.startsWith("gitdir:")) {
                            Path p = dir.resolve(line.substring(7).trim()).normalize();
                            return Files.isDirectory(p) ? p : null;
                        }
                    }
                } catch (Exception ignored) {
                }
                return null;
            }
        }
        return null;
    }

    /** 版本库状态文件：分支切换写 HEAD，暂存 / 提交 / 检出写 index */
    private static boolean isVcsStateFile(Path name) {
        String n = name.toString();
        return "HEAD".equals(n) || "index".equals(n);
    }

    private void putVcs(WatchRoot root) {
        changedPaths.put(root.id + "\0\0vcs", new ChangeEntry(root.id, "", "vcs", null));
    }

    /**
     * 启动文件监听：初始化 WatchService、异步注册所有根目录树、开启轮询线程
     *
     * <p>目录树注册（{@link #registerTree}）可能在大工作区下耗时较长，
     * 因此放在独立守护线程中执行，避免阻塞主线程。</p>
     */
    public void start() {
        try {
            watchService = FileSystems.getDefault().newWatchService();
            scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
                //轮询线程入口打工作区日志标记（单线程池专属于本工作区，不会串用）
                Thread t = new Thread(WorkspaceLogRouter.withWorkspaceLogKey(logWorkspacePath, r), "file-watch-service");
                t.setDaemon(true);
                return t;
            });

            started = true;

            // 异步执行所有根目录的目录树注册，避免阻塞主线程
            Thread initThread = new Thread(WorkspaceLogRouter.withWorkspaceLogKey(logWorkspacePath, () -> {
                for (WatchRoot root : watchRoots.values()) {
                    try {
                        if (Files.exists(root.path)) {
                            registerRoot(root);
                            LOG.info("[FileWatchService] registered root: {}{} -> {}",
                                    root.id, root.mode(), root.path);
                        } else {
                            LOG.warn("[FileWatchService] root path not exists, skip: {} -> {}", root.id, root.path);
                        }
                    } catch (Exception e) {
                        // 单个根注册失败不影响其他根和后续轮询启动
                        LOG.error("[FileWatchService] registerTree failed for root '{}': {}", root.id, e.getMessage(), e);
                    }
                }

                // 无论是否有根注册失败，都启动事件轮询
                pollThread = new Thread(WorkspaceLogRouter.withWorkspaceLogKey(logWorkspacePath, this::pollEvents),
                        "file-watch-poll");
                pollThread.setDaemon(true);
                pollThread.start();
                LOG.info("[FileWatchService] started for {} roots", watchRoots.size());
            }), "file-watch-service-init");
            initThread.setDaemon(true);
            initThread.start();

        } catch (Exception e) {
            LOG.error("[FileWatchService] start failed: {}", e.getMessage(), e);
        }
    }

    /**
     * 停止监听：关闭轮询线程、调度器和 WatchService
     */
    public void stop() {
        try {
            started = false;
            Thread poll = pollThread;
            if (poll != null) {
                poll.interrupt();
                pollThread = null;
            }
            ScheduledExecutorService executor = scheduler;
            if (executor != null) executor.shutdownNow();
            if (watchService != null) watchService.close();
        } catch (Exception e) {
            LOG.warn("[FileWatchService] stop error: {}", e.getMessage());
        } finally {
            // shutdownNow 会取消挂起的防抖任务，而复位标记正是该任务负责的；
            // 不在此处复位，实例一旦被复用（stop 后再 start）CAS 将永久失败 —— 变更只堆积不推送。
            flushScheduled.set(false);
            changedPaths.clear();
        }
    }

    /**
     * 递归注册目录树到 WatchService（排除无关目录），将 WatchKey 存入 root 便于后续清理
     *
     * @param dir  要注册的起始目录
     * @param root 所属的监听根，用于关联 WatchKey
     */
    private void registerTree(Path dir, WatchRoot root) throws Exception {
        // 本次注册失败的目录数：单点失败会被忽略（权限不足等属正常），但成片失败通常是
        // 触及系统 watch 配额（Linux inotify max_user_watches），必须让人看得见，
        // 否则表现为「某些目录永远不刷新」却毫无日志线索
        final int[] failures = {0};

        Files.walkFileTree(dir, new SimpleFileVisitor<Path>() {
            @Override
            public FileVisitResult preVisitDirectory(Path d, BasicFileAttributes attrs) {
                // 起始目录不做名称过滤：根自身就可能叫 .xxx（如挂载到某个隐藏目录）
                if (!d.equals(dir) && isSkippedDir(d)) {
                    return FileVisitResult.SKIP_SUBTREE;
                }
                if (root.depthOf(d) > root.maxDepth) {
                    return FileVisitResult.SKIP_SUBTREE;
                }
                try {
                    root.watchKeys.add(registerDir(d));
                } catch (Exception e) {
                    failures[0]++;
                    if (LOG.isDebugEnabled()) {
                        LOG.debug("[FileWatchService] register dir failed: {} ({})", d, e.getMessage());
                    }
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path file, IOException exc) {
                // 某个文件/目录无访问权限时跳过，不让异常中断整个注册流程
                return FileVisitResult.CONTINUE;
            }
        });

        if (failures[0] > 0) {
            LOG.warn("[FileWatchService] registerTree for root '{}' finished with {} failed director{} "
                            + "(possibly hit the system watch limit, e.g. fs.inotify.max_user_watches): {}",
                    root.id, failures[0], failures[0] > 1 ? "ies" : "y", dir);
        }
    }

    /**
     * 注册单个目录：优先带高灵敏度修饰符（macOS 轮询实现下把 10s 降到 2s），
     * 平台不接受时回退为无修饰符注册——不能让修饰符不兼容变成整个目录漏监听。
     */
    private WatchKey registerDir(Path dir) throws IOException {
        if (watchModifierSupported) {
            try {
                return dir.register(watchService, WATCH_KINDS, WATCH_MODIFIERS);
            } catch (UnsupportedOperationException | IllegalArgumentException e) {
                watchModifierSupported = false;
                LOG.debug("[FileWatchService] sensitivity modifier unsupported, fallback to default");
            }
        }
        return dir.register(watchService, WATCH_KINDS);
    }

    /**
     * 新建目录的补扫：「目录创建」到「注册监听完成」之间存在窗口，窗口内落盘的子项
     * 不会产生任何事件（工具带 mkdirs 写文件时几乎必然命中）。注册完成后立即枚举一次，
     * 把已存在的子项补成 create 事件。
     *
     * @return true 补扫完整；false 条目过多或枚举失败，调用方应改为整树对账
     */
    private boolean scanNewDir(Path dir, WatchRoot root) {
        final int[] count = {0};
        try {
            Files.walkFileTree(dir, new SimpleFileVisitor<Path>() {
                @Override
                public FileVisitResult preVisitDirectory(Path d, BasicFileAttributes attrs) {
                    if (d.equals(dir)) return FileVisitResult.CONTINUE; // 自身已由 ENTRY_CREATE 推送
                    if (isSkippedDir(d)) return FileVisitResult.SKIP_SUBTREE;
                    // maxDepth 缺省是 Integer.MAX_VALUE，不能写成 maxDepth + 1（溢出成负数会跳过一切）
                    if (root.depthOf(d) - 1 > root.maxDepth) return FileVisitResult.SKIP_SUBTREE;
                    if (++count[0] > SCAN_LIMIT) return FileVisitResult.TERMINATE;
                    putChange(new ChangeEntry(root.id, relativize(root, d), "create", "directory"));
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path f, BasicFileAttributes attrs) {
                    if (ignoreRules.isIgnored(nameOf(f), false)) return FileVisitResult.CONTINUE;
                    if (++count[0] > SCAN_LIMIT) return FileVisitResult.TERMINATE;
                    putChange(new ChangeEntry(root.id, relativize(root, f), "create", "file"));
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path f, IOException exc) {
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (Exception e) {
            return false;
        }
        return count[0] <= SCAN_LIMIT;
    }

    /** 递归注册 / 补扫时跳过的目录：规则排除的，以及常见重目录 */
    private boolean isSkippedDir(Path d) {
        String name = nameOf(d);
        return ignoreRules.isIgnored(name, true) || FilerIgnoreRules.isHeavyDir(name);
    }

    private static String nameOf(Path path) {
        Path name = path.getFileName();
        return name != null ? name.toString() : "";
    }

    /** 相对于根的路径（统一用 / 分隔，与前端一致） */
    private static String relativize(WatchRoot root, Path fullPath) {
        return root.path.relativize(fullPath).toString().replace('\\', '/');
    }

    /**
     * 查找覆盖给定目录的所有 WatchRoot
     *
     * <p>一个目录可能同时落在多个根内（例如某个 FILES 挂载正好指向工作区的子目录），
     * 只认第一个会让其余根静默丢事件，故逐根分发。</p>
     */
    private List<WatchRoot> findRoots(Path dir) {
        List<WatchRoot> hits = null;
        for (WatchRoot root : watchRoots.values()) {
            if (dir.startsWith(root.path)) {
                if (hits == null) hits = new ArrayList<>(2);
                hits.add(root);
            }
        }
        return hits != null ? hits : Collections.<WatchRoot>emptyList();
    }

    /**
     * 轮询 WatchService 事件，捕获文件变更并触发防抖推送
     */
    private void pollEvents() {
        while (!Thread.currentThread().isInterrupted()) {
            WatchKey key;
            try {
                key = watchService.take();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (ClosedWatchServiceException e) {
                break; // stop() 已关闭服务，正常退出
            }

            try {
                handleWatchKey(key);
            } catch (Exception e) {
                // 单个 key 处理异常不杀掉整个轮询线程
                LOG.error("[FileWatchService] poll error: {}", e.getMessage(), e);
            } finally {
                // reset 必须无条件执行：漏掉一次（例如上面抛了异常），
                // 按 WatchKey 契约该目录此后永远不再产生任何事件。
                if (!key.reset()) {
                    forgetKey(key);
                }
            }
            scheduleFlush();
        }
    }

    /** 处理单个就绪的 WatchKey */
    private void handleWatchKey(WatchKey key) {
        Path dir = (Path) key.watchable();

        // git 目录：可能在根外（工作区是仓库子目录、worktree），先于 findRoots 处理，否则会被当作孤儿 key 取消
        List<WatchRoot> vcsRoots = findVcsRoots(dir);
        if (!vcsRoots.isEmpty()) {
            List<WatchEvent<?>> events = key.pollEvents();
            for (WatchEvent<?> event : events) {
                Object context = event.context();
                if (event.kind() == OVERFLOW || (context instanceof Path && isVcsStateFile((Path) context))) {
                    for (WatchRoot root : vcsRoots) {
                        putVcs(root);
                    }
                    break;
                }
            }
            return; // git 目录内部的其它变化对文件树无意义（且 .git 本就被规则排除）
        }

        List<WatchRoot> roots = findRoots(dir);
        if (roots.isEmpty()) {
            // 根已被移除，取消此 key 避免空转
            key.cancel();
            return;
        }

        for (WatchEvent<?> event : key.pollEvents()) {
            if (event.kind() == OVERFLOW) {
                // 事件溢出：丢了哪些无从枚举（context 在各平台实现里也不是路径），只能让前端整树对账。
                // OVERFLOW 恰好出现在批量变更时（npm install / mvn package / 批量改文件），
                // 也就是用户最需要看到刷新的时刻。
                LOG.warn("[FileWatchService] event overflow at {}, request resync", dir);
                for (WatchRoot root : roots) {
                    putResync(root);
                }
                continue;
            }

            Object context = event.context();
            if (!(context instanceof Path)) continue;
            Path fullPath = dir.resolve((Path) context);

            String kind = toChangeKind(event.kind());
            String nodeType = resolveNodeType(fullPath, kind);
            boolean newDir = "create".equals(kind) && "directory".equals(nodeType);

            for (WatchRoot root : roots) {
                if (shouldIgnore(fullPath, root.path)) continue;

                // 记录结构化变更条目（同路径合并为净效果）
                putChange(new ChangeEntry(root.id, relativize(root, fullPath), kind, nodeType));

                if (newDir && !root.onDemand && root.depthOf(fullPath) <= root.maxDepth) {
                    // 新增目录：递归注册子目录监听，并补扫注册窗口内已落盘的子项
                    try {
                        registerTree(fullPath, root);
                        if (!scanNewDir(fullPath, root)) {
                            putResync(root);
                        }
                    } catch (Exception e) {
                        LOG.warn("[FileWatchService] register new dir failed: {} ({})", fullPath, e.getMessage());
                        putResync(root);
                    }
                }
            }
        }
    }

    /** 把给定目录当作版本库目录监听的根 */
    private List<WatchRoot> findVcsRoots(Path dir) {
        List<WatchRoot> hits = null;
        for (WatchRoot root : watchRoots.values()) {
            if (root.vcsDir != null && root.vcsDir.equals(dir)) {
                if (hits == null) hits = new ArrayList<>(2);
                hits.add(root);
            }
        }
        return hits != null ? hits : Collections.<WatchRoot>emptyList();
    }

    /**
     * 判断路径是否应忽略（版本库目录、系统元数据文件等）
     */
    private boolean shouldIgnore(Path fullPath, Path rootPath) {
        return ignoreRules.isIgnoredPath(rootPath.relativize(fullPath));
    }

    /**
     * 标记某个根需要整树对账（无法枚举具体路径时的兜底）
     */
    private void putResync(WatchRoot root) {
        // 整树对账会覆盖一切增量，先清掉该根已累积的条目，避免重复工作
        final String prefix = root.id + "\0";
        changedPaths.keySet().removeIf(k -> k.startsWith(prefix));
        changedPaths.put(changeKey(root.id, ""), new ChangeEntry(root.id, "", "resync", null));
    }

    /**
     * 安排一次防抖推送：把窗口内的密集变更合并成一次广播
     *
     * <p>调度器不可用（未 start / 已 stop）时直接同步推送，保证不丢事件。</p>
     */
    private void scheduleFlush() {
        if (changedPaths.isEmpty()) return;

        ScheduledExecutorService executor = scheduler;
        if (executor == null || executor.isShutdown()) {
            flushChanges();
            return;
        }
        if (!flushScheduled.compareAndSet(false, true)) return;
        try {
            executor.schedule(() -> {
                flushScheduled.set(false);
                flushChanges();
            }, FLUSH_DEBOUNCE_MS, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException e) {
            flushScheduled.set(false);
            flushChanges();
        }
    }

    /**
     * 将累积的变更路径按根目录分组，分发到各根注册的处理器
     *
     * <p>每个根目录的处理器仅收到属于该根的变更条目列表。
     * 处理器可自行决定如何处理，例如构建 JSON 广播到前端、触发技能刷新等。</p>
     */
    private void flushChanges() {
        if (changedPaths.isEmpty()) return;

        List<ChangeEntry> batch = new ArrayList<>(changedPaths.values());
        changedPaths.clear();

        // 按 wsId 分组
        Map<String, List<ChangeEntry>> grouped = batch.stream()
                .collect(Collectors.groupingBy(e -> e.wsId));

        // 逐根分发
        for (WatchRoot root : watchRoots.values()) {
            List<ChangeEntry> rootChanges = grouped.get(root.id);
            if (rootChanges != null && !rootChanges.isEmpty()) {
                for (Consumer<List<ChangeEntry>> handler : root.handlers) {
                    try {
                        handler.accept(rootChanges);
                    } catch (Exception e) {
                        LOG.warn("[FileWatchService] handler error for root '{}': {}", root.id, e.getMessage());
                    }
                }
            }
        }

        if (LOG.isDebugEnabled()) {
            LOG.debug("[FileWatchService] pushed {} changes across {} roots", batch.size(), grouped.size());
        }
    }

    /**
     * 工具方法：将 {@link ChangeEntry} 列表构建为前端 {@code filer_change} 事件 JSON
     *
     * @param changes 变更条目列表
     * @return JSON 字符串，格式如下：
     * <pre>{
     *   "type": "filer_change",
     *   "changes": [
     *     {"wsId": "workspace", "path": "src/Foo.java", "kind": "create", "type": "file"},
     *     {"wsId": "@solon-ai", "path": "src/main/java/Bar.java", "kind": "delete", "type": "file"}
     *   ],
     *   "createdAt": 1716153600000
     * }</pre>
     */
    public static String buildFrontendJson(List<ChangeEntry> changes) {
        ONode changesNode = new ONode().asArray();
        for (ChangeEntry entry : changes) {
            ONode item = new ONode()
                    .set("wsId", entry.wsId)
                    .set("path", entry.path)
                    .set("kind", entry.kind);
            if (entry.type != null) {
                item.set("type", entry.type);
            }
            changesNode.add(item);
        }

        // SAEP 2.0 信封：前端 AgentEventDispatcher.toWebEvent 依赖 event 字段，
        // 缺失时会被判为 null 直接丢弃（文件树将不再自动刷新）。changes 放入 payload。
        long now = System.currentTimeMillis();
        ONode payload = new ONode()
                .set("changes", changesNode)
                .set("createdAt", now);
        return new ONode()
                .set("event", "system.filer_change")
                .set("timestamp", now)
                .set("payload", payload)
                .toJson();
    }

    private static String changeKey(String wsId, String path) {
        return wsId + "\0" + path;
    }

    private static String toChangeKind(WatchEvent.Kind<?> kind) {
        if (kind == ENTRY_CREATE) return "create";
        if (kind == ENTRY_DELETE) return "delete";
        return "modify";
    }

    private static String resolveNodeType(Path fullPath, String kind) {
        if ("delete".equals(kind)) {
            return null;
        }
        try {
            return Files.isDirectory(fullPath) ? "directory" : "file";
        } catch (Exception e) {
            return "file";
        }
    }

    /**
     * 合并同路径变更，保留对树结构有意义的净效果：
     * create+modify=create，create+delete=取消，delete+create=create。
     */
    private void putChange(ChangeEntry entry) {
        String key = changeKey(entry.wsId, entry.path);
        for (;;) {
            ChangeEntry existing = changedPaths.get(key);
            if (existing == null) {
                if (changedPaths.putIfAbsent(key, entry) == null) {
                    return;
                }
                continue;
            }
            ChangeEntry merged = mergeChange(existing, entry);
            if (merged == null) {
                if (changedPaths.remove(key, existing)) {
                    return;
                }
                continue;
            }
            if (changedPaths.replace(key, existing, merged)) {
                return;
            }
        }
    }

    static ChangeEntry mergeChange(ChangeEntry oldEntry, ChangeEntry newEntry) {
        if (oldEntry == null) return newEntry;
        if (newEntry == null) return oldEntry;

        String oldKind = oldEntry.kind;
        String newKind = newEntry.kind;

        if ("create".equals(oldKind) && "delete".equals(newKind)) {
            return null;
        }
        if ("delete".equals(oldKind) && "create".equals(newKind)) {
            return newEntry;
        }
        if ("delete".equals(newKind)) {
            return new ChangeEntry(newEntry.wsId, newEntry.path, "delete",
                    newEntry.type != null ? newEntry.type : oldEntry.type);
        }
        if ("create".equals(newKind)) {
            return newEntry;
        }
        // newKind == modify
        if ("create".equals(oldKind) || "delete".equals(oldKind)) {
            return oldEntry;
        }
        return newEntry;
    }
}

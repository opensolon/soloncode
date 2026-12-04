package org.noear.solon.codecli.session;

import org.noear.solon.ai.agent.AgentSession;
import org.noear.solon.ai.agent.AgentSessionProvider;
import org.noear.solon.ai.agent.session.FileAgentSession;
import org.noear.solon.codecli.config.AgentFlags;
import org.noear.solon.codecli.workspace.WorkspaceDataUtil;
import org.noear.solon.lang.NonNull;
import org.noear.solon.lang.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 会话管理器，所有会话存储在传统路径 ~/.soloncode/workspaces/&lt;工作区标识&gt;/sessions/&lt;sessionId&gt;/ 下。
 * 用户隔离通过会话元数据（_meta.json 中的 ownerUserId）实现，由 API 层过滤。
 *
 * <p>获取方法一览（按副作用由大到小）：</p>
 * <ul>
 *   <li>{@link #getSession(String)}：不存在则新建（建目录、常驻内存）</li>
 *   <li>{@link #getOwnedSession(String, String)}：同上，并校验/认领归属用户</li>
 *   <li>{@link #getSessionOrNull(String)}：只取已存在的（内存或磁盘），磁盘有则加载进内存，不新建</li>
 *   <li>{@link #getLoadedSession(String)}：只取已加载进内存的，不读磁盘、不加载</li>
 * </ul>
 * <p>{@link #evictSession(String)} 与 {@link #getLoadedSession(String)} 对应：把已加载的会话移出内存。</p>
 *
 * <p>子代理任务会话（{@link SessionIdOwnership#isSubtask}）存在父会话目录之下：
 * {@code sessions/<父会话>/subtasks/<taskId>/}（引擎经 {@link #getSession(String, String, boolean)} 带父会话标识来取），
 * 删父会话目录即连带删除。它们不放进内存缓存（每次按需从磁盘打开；同一任务同一时刻只有一个写入方，
 * 由 TaskTalent 的运行锁保证）。清空会话（{@code /clear} → {@link AgentSession#clear()}）时连带删除整个 {@code subtasks/}，
 * 其余目录由 {@link SessionJanitor#cleanSessions(Path)} 按过期兜底清理。
 * 旧版本平铺在 {@code sessions/<taskId>/} 的子会话只读兼容（不迁移，到期后由清理器删除）。</p>
 *
 * <p>会话 ID 必须非空，且解析后是 sessions 目录的直接子目录（防 {@code ../} 越界）；子任务会话的父会话 ID 同样校验，
 * 子任务 ID 本身由 {@link SessionIdOwnership#isSubtask} 的完整格式保证是单段名。
 * 新建类方法遇到非法 ID 抛 {@link IllegalArgumentException}；只取类方法返回 null。</p>
 *
 * @author noear 2026/7/12 created
 */
public class SessionManager implements AgentSessionProvider {
    /** 子代理任务会话在父会话目录下的子目录名 */
    public static final String SUBTASKS_DIR = "subtasks";

    private static final Logger LOG = LoggerFactory.getLogger(SessionManager.class);

    private final String workspace;
    private final Map<String, AgentSession> sessionMap = new ConcurrentHashMap<>();

    public SessionManager() {
        this.workspace = AgentFlags.getUserDir();
    }

    public SessionManager(String workspace) {
        this.workspace = workspace;
    }

    /**
     * 获取会话。
     *
     * <p>{@code createIfAbsent=true}：不存在则新建（{@link FileAgentSession} 构造即建目录），非法 ID 抛
     * {@link IllegalArgumentException}。{@code createIfAbsent=false}：只取已存在的——内存命中直接返回，
     * 否则仅当会话目录已存在时加载并缓存，目录不存在或 ID 非法返回 null（不建目录、不放缓存）。
     * 判存与加载在同一个 {@code computeIfAbsent} 内，是原子的。</p>
     *
     * <p>子任务会话 ID：只读旧版本平铺在 {@code sessions/<taskId>/} 的数据；新建抛 {@link IllegalArgumentException}
     * （必须经 {@link #getSession(String, String, boolean)} 带父会话标识，建在父会话之下）。</p>
     */
    public @Nullable AgentSession getSession(String sessionId, boolean createIfAbsent) {
        if (SessionIdOwnership.isSubtask(sessionId)) {
            // 不带父会话标识：只读旧版本平铺的子会话，绝不新建（新子会话只能建在父会话之下）。
            // 子任务会话不常驻内存；FileAgentSession 构造即建目录，必须先判存在
            if (createIfAbsent) {
                throw new IllegalArgumentException("Subtask session requires parentSessionId: " + sessionId);
            }
            Path dir = sessionPathOrNull(sessionId);
            return dir != null && Files.isDirectory(dir) ? new FileAgentSession(sessionId, dir.toString()) : null;
        }

        if (createIfAbsent) {
            Path dir = resolveSessionPath(sessionId);
            return sessionMap.computeIfAbsent(sessionId, key -> new HostSession(key, dir));
        }

        Path dir = sessionPathOrNull(sessionId);
        if (dir == null) {
            return null;
        }
        return sessionMap.computeIfAbsent(sessionId, key ->
                Files.isDirectory(dir) ? new HostSession(key, dir) : null); // 返回 null 时不写入
    }

    /**
     * 获取会话（{@link AgentSessionProvider} 唯一方法）：{@code parentSessionId} 为 null 时等同 {@link #getSession(String, boolean)}；
     * 子代理任务会话存在 {@code sessions/<父会话>/subtasks/<taskId>/}，其它 ID 忽略父会话标识。
     *
     * <p>查找顺序：父会话下的嵌套目录 → 旧版本的平铺目录（只读兼容）。都没有时：只取返回 null、不建目录；
     * 新建只建在嵌套目录，且要求父会话目录已存在（不为已删除的父会话建空壳），否则抛 {@link IllegalStateException}。
     * 父会话 ID 非法（含子任务 ID：不嵌套两层）时，新建抛 {@link IllegalArgumentException}、只取返回 null。</p>
     */
    @Override
    public @Nullable AgentSession getSession(String sessionId, @Nullable String parentSessionId, boolean createIfAbsent) {
        if (parentSessionId == null || SessionIdOwnership.isSubtask(sessionId) == false) {
            return getSession(sessionId, createIfAbsent);
        }

        Path parentDir = SessionIdOwnership.isSubtask(parentSessionId) ? null : sessionPathOrNull(parentSessionId);
        if (parentDir == null) {
            if (createIfAbsent) {
                throw new IllegalArgumentException("Invalid parentSessionId: " + parentSessionId);
            }
            return null;
        }

        // 子任务 ID 已按完整格式校验（task- 加 32 位十六进制），是合法的单段名
        Path nested = subtaskPath(parentDir, sessionId);
        if (Files.isDirectory(nested)) {
            return new FileAgentSession(sessionId, nested.toString());
        }

        // 旧数据兼容：升级前平铺在 sessions 下的子会话（归属仍由 TaskTalent 比对元数据里的 parentSessionId）
        Path legacy = sessionPathOrNull(sessionId);
        if (legacy != null && Files.isDirectory(legacy)) {
            return new FileAgentSession(sessionId, legacy.toString());
        }

        if (createIfAbsent == false) {
            return null;
        }
        if (Files.isDirectory(parentDir) == false) {
            throw new IllegalStateException("Parent session not found: " + parentSessionId);
        }
        return new FileAgentSession(sessionId, nested.toString());
    }


    /** 子任务会话在父会话目录下的存储路径 */
    static Path subtaskPath(Path parentDir, String taskId) {
        return parentDir.resolve(SUBTASKS_DIR).resolve(taskId);
    }

    /** 获取会话，不存在则新建（= {@code getSession(sessionId, true)}）。 */
    public @NonNull AgentSession getSession(String sessionId) {
        return getSession(sessionId, true);
    }

    /** 只取已存在的会话（内存或磁盘），不存在返回 null、不新建（= {@code getSession(sessionId, false)}）。 */
    public @Nullable AgentSession getSessionOrNull(String sessionId) {
        return getSession(sessionId, false);
    }

    /**
     * 获取会话（不存在则新建），并做用户隔离：已有 owner 且不匹配时拒绝；尚无 owner 时认领为 userId，认领失败抛异常。
     * userId 为空时等同 {@link #getSession(String)}。
     */
    public @NonNull AgentSession getOwnedSession(String sessionId, @Nullable String userId) {
        AgentSession session = getSession(sessionId);
        if (userId != null && !userId.isEmpty()) {
            updateMeta(session, sessionId, meta -> {
                String owner = meta.getOwnerUserId();
                if (owner != null && !owner.isEmpty() && !userId.equals(owner)) {
                    throw new IllegalStateException("Session not found");
                }
                if (owner == null || owner.isEmpty()) {
                    meta.setOwnerUserId(userId);
                    return true;
                }
                return false;
            }, "Cannot save session owner");
        }
        return session;
    }

    /**
     * 只取「已加载进内存」的会话，未加载返回 null（不读磁盘、不加载、不新建）。
     *
     * <p>与 {@link #getSessionOrNull(String)} 的区别：后者磁盘有就加载进内存（含快照反序列化 + 全量历史消息），
     * 加载后常驻。批量扫描全部会话目录的场景（如启动时探测队列、恢复目标）必须用本方法，
     * 否则每个会话都会被加载并钉在内存里；未命中时由调用方自行读磁盘投影。</p>
     */
    public @Nullable AgentSession getLoadedSession(String sessionId) {
        return sessionId == null ? null : sessionMap.get(sessionId);
    }

    /** 标记自动任务专用会话（不存在则新建）。专用会话保留在 sessions 下，但不再依赖名称前缀判断用途。 */
    public void markAutomationSession(String sessionId, String automationId) {
        updateMeta(getSession(sessionId), sessionId, meta -> {
            meta.setSessionType("AUTOMATION");
            meta.setOwnerAutomationId(automationId);
            meta.setArchived(false);
            return true;
        }, "Cannot save automation session metadata");
    }

    /** 删除任务时归档专用会话，保留历史消息，避免误删上下文。会话已不存在时什么也不做（不把它建出来）。 */
    public void archiveAutomationSession(String sessionId, String automationId) {
        AgentSession session = getSessionOrNull(sessionId);
        if (session == null) return;
        updateMeta(session, sessionId, meta -> {
            meta.setSessionType("AUTOMATION");
            meta.setOwnerAutomationId(automationId);
            meta.setArchived(true);
            return true;
        }, "Cannot archive automation session");
    }

    /**
     * 把会话移出内存（不删磁盘、不通知扩展；下次获取时从磁盘重建）。
     *
     * <p>永久删除会话须先调 {@code engine.removeSession(id)}（撤掉定时任务），再调本方法，最后删目录。</p>
     */
    public @Nullable AgentSession evictSession(String sessionId) {
        return sessionId == null ? null : sessionMap.remove(sessionId);
    }

    // ==================== 内部工具 ====================

    /** 元数据修改器：返回 true 表示有改动需要保存。 */
    private interface MetaUpdater {
        boolean apply(SessionMeta meta);
    }

    /** 在会话锁内读-改-存 _meta.json；保存失败包成 {@link IllegalStateException}。 */
    private void updateMeta(AgentSession session, String sessionId, MetaUpdater updater, String errMsg) {
        Path sessionDir = resolveSessionPath(sessionId);
        synchronized (session.attrs()) {
            SessionMeta meta = SessionMeta.load(sessionDir);
            if (updater.apply(meta)) {
                try {
                    meta.save(sessionDir);
                } catch (IOException e) {
                    throw new IllegalStateException(errMsg, e);
                }
            }
        }
    }

    /** 解析会话存储路径；ID 为空或越界抛 {@link IllegalArgumentException}。 */
    private Path resolveSessionPath(String sessionId) {
        Path dir = sessionPathOrNull(sessionId);
        if (dir == null) {
            throw new IllegalArgumentException("Invalid sessionId: " + sessionId);
        }
        return dir;
    }

    /** 解析会话存储路径；ID 为空、含非法字符或不是 sessions 的直接子目录（防 "../" 越界）时返回 null。 */
    private @Nullable Path sessionPathOrNull(String sessionId) {
        if (sessionId == null || sessionId.isEmpty()) {
            return null;
        }
        Path root = WorkspaceDataUtil.sessionsPath(workspace).normalize();
        Path dir;
        try {
            dir = root.resolve(sessionId).normalize();
        } catch (InvalidPathException e) {
            return null;
        }
        return root.equals(dir.getParent()) ? dir : null;
    }

    /**
     * 普通会话（非子任务）：清空时连带删除本会话目录下的 {@code subtasks/}（子任务会话存放位置属宿主约定）。
     *
     * <p>不判断是否还有子任务在跑：会话忙时 {@code /clear} 本就进不来；跨轮存活的后台子任务由 {@code ClearCommand}
     * 在清空前停下并等它退出（最多 10 秒）。等不到（卡在不可中断的操作上）的极端情况下，它结束时会把自己的目录写回来，由过期清理兜底。删除失败同样留给过期清理，不影响清空本身。
     * 软链接只删链接本身。子任务会话与旧版平铺的子会话仍是普通 {@link FileAgentSession}，不走这里。</p>
     */
    private static final class HostSession extends FileAgentSession {
        private final Path dir;

        HostSession(String sessionId, Path dir) {
            super(sessionId, dir.toString());
            this.dir = dir;
        }

        @Override
        public void clear() {
            super.clear();

            Path subtasks = dir.resolve(SUBTASKS_DIR);
            if (Files.exists(subtasks, LinkOption.NOFOLLOW_LINKS)
                    && SessionJanitor.deleteRecursively(subtasks.toFile()) == false) {
                LOG.warn("[Clear] Failed to remove subtask sessions of {}, left to expiry cleanup", getSessionId());
            }
        }
    }
}

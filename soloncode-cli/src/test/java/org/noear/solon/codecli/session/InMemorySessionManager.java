package org.noear.solon.codecli.session;

import org.noear.solon.ai.agent.AgentSession;
import org.noear.solon.ai.agent.AgentSessionProvider;
import org.noear.solon.ai.agent.session.InMemoryAgentSession;
import org.noear.solon.ai.chat.message.ChatMessage;
import org.noear.solon.lang.NonNull;
import org.noear.solon.lang.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 测试用内存会话提供者：对外契约与 {@link SessionManager} 对齐，但不触碰任何磁盘目录。
 *
 * <p>用途：替代测试里的 {@code new SessionManager(tempDir)}。后者按工作区真实路径算出
 * {@code ~/.soloncode/workspaces/<标识>/sessions/<id>/} 并落盘，而测试通常只把 @TempDir
 * 当作工作区、并不改 user.home，于是每跑一轮就在用户目录下留一批 {@code ...-junit-*} 目录。
 * 本实现把会话数据放在内存里（{@link InMemoryAgentSession}），从根上不产生目录。</p>
 *
 * <p>为保持与磁盘实现同构，内部区分两层：</p>
 * <ul>
 *   <li>{@code store}：相当于"磁盘"，会话数据在这里长期驻留；</li>
 *   <li>{@code loaded}：相当于"内存缓存"，{@link #getLoadedSession(String)} 只看这一层，
 *       {@link #evictSession(String)} 只清这一层——清完仍可从 store 重新取回，与磁盘语义一致。</li>
 * </ul>
 *
 * <p>与 {@link SessionManager} 一致的语义：</p>
 * <ul>
 *   <li>ID 必须非空且是单段名（含 {@code /}、{@code ..} 视为非法）：新建类抛 {@link IllegalArgumentException}，只取类返回 null；</li>
 *   <li>子任务会话（{@link SessionIdOwnership#isSubtask}）不带父会话标识时不得新建；</li>
 *   <li>子任务会话要求父会话已存在，否则新建抛 {@link IllegalStateException}（不为已删父会话建空壳）；</li>
 *   <li>子任务会话不常驻 loaded 缓存（与磁盘版一致）。</li>
 * </ul>
 *
 * @author noear
 */
public class InMemorySessionManager implements AgentSessionProvider {
    /** 相当于"磁盘"：会话数据的真实存放处，不随 evict 消失；取出的实例总是干净的新实例。 */
    private final Map<String, SessionData> store = new ConcurrentHashMap<>();
    /** 相当于"内存缓存"：{@link #getLoadedSession(String)} 可见的部分。 */
    private final Map<String, AgentSession> loaded = new ConcurrentHashMap<>();

    /**
     * 获取会话（{@link AgentSessionProvider} 唯一方法）。
     */
    @Override
    public @Nullable AgentSession getSession(String sessionId, @Nullable String parentSessionId, boolean createIfAbsent) {
        if (isValidId(sessionId) == false) {
            if (createIfAbsent) {
                throw new IllegalArgumentException("Invalid sessionId: " + sessionId);
            }
            return null;
        }

        if (SessionIdOwnership.isSubtask(sessionId)) {
            // 子任务必须带合法父会话标识才能新建（与 SessionManager 同口径）
            if (parentSessionId == null || isValidId(parentSessionId) == false
                    || SessionIdOwnership.isSubtask(parentSessionId)) {
                if (createIfAbsent) {
                    throw new IllegalArgumentException("Invalid parentSessionId: " + parentSessionId);
                }
                return null;
            }
            if (createIfAbsent && store.containsKey(parentSessionId) == false) {
                throw new IllegalStateException("Parent session not found: " + parentSessionId);
            }
            // 子任务会话按父会话隔离（对应磁盘版的 sessions/<父>/subtasks/<taskId>），不常驻缓存
            String nestedKey = subtaskKey(parentSessionId, sessionId);
            return open(nestedKey, false, createIfAbsent);
        }

        return open(sessionId, true, createIfAbsent);
    }

    /**
     * 打开（或新建）会话：有缓存直接返回；没有则按 store 里的数据重建一个**新实例**。
     *
     * <p>与磁盘版同构：evict 后再次取回会得到新对象（相当于从文件重新加载），
     * 而消息与上下文状态从 store 的快照恢复，数据不丢。</p>
     */
    private @Nullable AgentSession open(String key, boolean cacheable, boolean createIfAbsent) {
        if (cacheable) {
            AgentSession cached = loaded.get(key);
            if (cached != null) {
                return cached;
            }
        }

        SessionData data = store.get(key);
        if (data == null) {
            if (createIfAbsent == false) {
                return null;
            }
            data = new SessionData();
            store.put(key, data);
        }

        AgentSession session = data.rebuild(key);
        if (cacheable) {
            loaded.put(key, session);
        }
        return session;
    }

    /** 获取会话，不存在则新建（= {@code getSession(sessionId, true)}）。 */
    public @NonNull AgentSession getSession(String sessionId) {
        return getSession(sessionId, null, true);
    }

    /** 只取已存在的会话，不存在返回 null、不新建（= {@code getSession(sessionId, false)}）。 */
    public @Nullable AgentSession getSessionOrNull(String sessionId) {
        return getSession(sessionId, null, false);
    }

    /** 获取会话并对 owner 做隔离：已有 owner 且不匹配时拒绝；尚无 owner 时认领。 */
    public @NonNull AgentSession getOwnedSession(String sessionId, @Nullable String userId) {
        AgentSession session = getSession(sessionId);
        if (userId == null || userId.isEmpty()) {
            return session;
        }

        synchronized (session.attrs()) {
            SessionMeta meta = SessionMeta.ofAttrs(session);
            String owner = meta.getOwnerUserId();
            if (owner != null && owner.isEmpty() == false && userId.equals(owner) == false) {
                throw new IllegalStateException("Session not found");
            }
            if (owner == null || owner.isEmpty()) {
                meta.setOwnerUserId(userId);
                meta.saveToAttrs(session);
            }
        }
        return session;
    }

    /** 只取「已加载」的会话（不看 store、不加载、不新建）。 */
    public @Nullable AgentSession getLoadedSession(String sessionId) {
        return sessionId == null ? null : loaded.get(sessionId);
    }

    /** 标记自动任务专用会话（不存在则新建）。 */
    public void markAutomationSession(String sessionId, String automationId) {
        updateMeta(getSession(sessionId), meta -> {
            meta.setSessionType("AUTOMATION");
            meta.setOwnerAutomationId(automationId);
            meta.setArchived(false);
        });
    }

    /** 归档自动任务专用会话；会话不存在时什么也不做。 */
    public void archiveAutomationSession(String sessionId, String automationId) {
        AgentSession session = getSessionOrNull(sessionId);
        if (session == null) {
            return;
        }
        updateMeta(session, meta -> {
            meta.setSessionType("AUTOMATION");
            meta.setOwnerAutomationId(automationId);
            meta.setArchived(true);
        });
    }

    /** 把会话移出内存缓存（相当于磁盘版的 evict：数据先沉淀到 store，再清缓存，可重新取回）。 */
    public @Nullable AgentSession evictSession(String sessionId) {
        if (sessionId == null) {
            return null;
        }
        AgentSession session = loaded.remove(sessionId);
        if (session != null) {
            captureToStore(sessionId, session);
        }
        return session;
    }

    /** 彻底删除会话数据（相当于删会话目录，连带其子任务；测试清理辅助）。 */
    public void removeSession(String sessionId) {
        if (sessionId == null) {
            return;
        }
        loaded.remove(sessionId);
        store.remove(sessionId);
        // 连带删除名下的子任务会话（对应磁盘版删父会话目录即连带 subtasks/）
        String prefix = sessionId + "/" + SessionManager.SUBTASKS_DIR + "/";
        store.keySet().removeIf(key -> key.startsWith(prefix));
    }

    /**
     * 会话数据快照（相当于磁盘上的消息文件 + 快照文件）。
     *
     * <p>{@link #rebuild(String)} 总是构造全新的 {@link InMemoryAgentSession} 并灌回数据，
     * 所以 evict 后重新取回得到的是新实例，而消息与上下文不丢。</p>
     */
    private static final class SessionData {
        private List<ChatMessage> messages = new ArrayList<>();
        private Map<String, Object> contextData = new HashMap<>();

        /** 把当前会话的内容沉淀下来（相当于落盘）。 */
        void capture(AgentSession session) {
            messages = new ArrayList<>(session.getMessages());
            contextData = new HashMap<>(session.getContext().data());
        }

        /** 基于快照重建一个全新会话实例。 */
        AgentSession rebuild(String sessionId) {
            InMemoryAgentSession session = InMemoryAgentSession.of(sessionId);
            if (messages.isEmpty() == false) {
                session.addMessage(messages);
            }
            if (contextData.isEmpty() == false) {
                session.getContext().data().putAll(contextData);
            }
            return session;
        }
    }

    /** 把会话内容同步回 store（写穿，保证 evict 后数据不丢）。调用方需在会话锁内。 */
    private void captureToStore(String key, AgentSession session) {
        SessionData data = store.get(key);
        if (data != null) {
            data.capture(session);
        }
    }

    /** store 中的会话数（测试断言辅助）。 */
    public int size() {
        return store.size();
    }

    private static void updateMeta(AgentSession session, MetaUpdater updater) {
        synchronized (session.attrs()) {
            SessionMeta meta = SessionMeta.ofAttrs(session);
            updater.apply(meta);
            meta.saveToAttrs(session);
        }
    }

    private interface MetaUpdater {
        void apply(SessionMeta meta);
    }

    /** 子任务会话的存储键：按父会话隔离，与磁盘版的嵌套目录同构（父会话 ID 已校验为单段名）。 */
    private static String subtaskKey(String parentSessionId, String taskId) {
        return parentSessionId + "/" + SessionManager.SUBTASKS_DIR + "/" + taskId;
    }

    /** ID 必须是单段名：非空、不含路径分隔符、不是 . / ..（对齐 SessionManager 的防越界校验）。 */
    private static boolean isValidId(String sessionId) {
        if (sessionId == null || sessionId.isEmpty()) {
            return false;
        }
        if (".".equals(sessionId) || "..".equals(sessionId)) {
            return false;
        }
        return sessionId.indexOf('/') < 0 && sessionId.indexOf('\\') < 0;
    }
}

package org.noear.solon.codecli.session;

import org.junit.jupiter.api.Test;
import org.noear.solon.ai.agent.AgentSession;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link InMemorySessionManager} 契约：与 {@link SessionManager} 对齐的那些语义。
 *
 * <p>重点覆盖测试替换后端时容易被打破的点：ID 校验、子任务父子关系、缓存与存储的区分
 * （evict 后仍可取回）、owner 隔离、不产生任何磁盘副作用。</p>
 */
class InMemorySessionManagerTest {
    private static final String TASK_ID = "task-0123456789abcdef0123456789abcdef";

    @Test
    void getSessionOrNullReturnsNullAndCreatesNothingWhenAbsent() {
        InMemorySessionManager manager = new InMemorySessionManager();

        assertNull(manager.getSessionOrNull("absent"));
        assertNull(manager.getSession("absent", null, false));
        assertNull(manager.getLoadedSession("absent"), "不得放入缓存");
        assertEquals(0, manager.size(), "不得存出会话");
    }

    @Test
    void createdSessionIsLoadedAndStable() {
        InMemorySessionManager manager = new InMemorySessionManager();

        AgentSession created = manager.getSession("s1");
        assertSame(created, manager.getLoadedSession("s1"), "新建后应已加载");
        assertSame(created, manager.getSession("s1"), "已在内存时返回同一实例");
        assertSame(created, manager.getSessionOrNull("s1"));
    }

    @Test
    void evictOnlyDropsCacheButDataRemains() {
        InMemorySessionManager manager = new InMemorySessionManager();
        AgentSession created = manager.getSession("s3");

        assertSame(created, manager.evictSession("s3"));
        assertNull(manager.getLoadedSession("s3"), "evict 后不在缓存");
        assertEquals(1, manager.size(), "evict 不删存储");

        AgentSession reloaded = manager.getSessionOrNull("s3");
        assertNotNull(reloaded, "存储仍在，可重新取回");
        assertSame(reloaded, manager.getLoadedSession("s3"), "重新取回后回到缓存");
    }

    @Test
    void subtaskSessionsAreNeverLoadedIntoCache() {
        InMemorySessionManager manager = new InMemorySessionManager();
        manager.getSession("web-p1");

        assertNull(manager.getSession(TASK_ID, "web-p1", false), "不存在时只取返回 null");

        AgentSession created = manager.getSession(TASK_ID, "web-p1", true);
        assertNotNull(created);
        assertNull(manager.getLoadedSession(TASK_ID), "子任务会话不常驻内存");
        assertNotNull(manager.getSession(TASK_ID, "web-p1", false), "同一父会话可取回");

        assertNull(manager.getSession(TASK_ID, "web-p2", false), "别的父会话取不到");
    }

    @Test
    void subtaskRequiresExistingParent() {
        InMemorySessionManager manager = new InMemorySessionManager();

        assertNull(manager.getSession(TASK_ID, "web-p1", false));
        assertThrows(IllegalStateException.class, () -> manager.getSession(TASK_ID, "web-p1", true),
                "不得为不存在的父会话建空壳");
    }

    @Test
    void subtaskCannotBeCreatedWithoutParent() {
        InMemorySessionManager manager = new InMemorySessionManager();

        assertThrows(IllegalArgumentException.class, () -> manager.getSession(TASK_ID));
        assertThrows(IllegalArgumentException.class, () -> manager.getSession(TASK_ID, null, true));
        assertNull(manager.getSession(TASK_ID, null, false));
    }

    @Test
    void blankAndTraversalIdsAreRejected() {
        InMemorySessionManager manager = new InMemorySessionManager();

        for (String bad : new String[]{"", "..", "a/b", "../outside"}) {
            assertNull(manager.getSession(bad, null, false), bad);
            assertThrows(IllegalArgumentException.class, () -> manager.getSession(bad), bad);
            assertThrows(IllegalArgumentException.class, () -> manager.getOwnedSession(bad, "u1"), bad);
            assertThrows(IllegalArgumentException.class, () -> manager.markAutomationSession(bad, "a1"), bad);
        }
        assertNull(manager.getSession(null, null, false));
        assertThrows(IllegalArgumentException.class, () -> manager.getSession((String) null));

        assertNull(manager.getSessionOrNull(null));
        assertNull(manager.getLoadedSession(null));
        assertNull(manager.evictSession(null));
        assertEquals(0, manager.size(), "非法 ID 不得存出任何会话");
    }

    @Test
    void getOwnedSessionClaimsOwnerAndRejectsOtherUsers() {
        InMemorySessionManager manager = new InMemorySessionManager();

        AgentSession session = manager.getOwnedSession("s4", "u1");
        assertEquals("u1", SessionMeta.ofAttrs(session).getOwnerUserId(), "首次访问认领归属");
        assertSame(session, manager.getOwnedSession("s4", "u1"));
        assertSame(session, manager.getOwnedSession("s4", null), "userId 为空时不做隔离");
        assertThrows(IllegalStateException.class, () -> manager.getOwnedSession("s4", "u2"));
    }

    @Test
    void automationMarkAndArchiveUpdateMeta() {
        InMemorySessionManager manager = new InMemorySessionManager();

        manager.markAutomationSession("auto-s5", "a1");
        SessionMeta meta = SessionMeta.ofAttrs(manager.getSession("auto-s5"));
        assertEquals("AUTOMATION", meta.getSessionType());
        assertEquals("a1", meta.getOwnerAutomationId());
        assertFalse(meta.isArchived());

        manager.archiveAutomationSession("auto-s5", "a1");
        assertTrue(SessionMeta.ofAttrs(manager.getSession("auto-s5")).isArchived());

        int before = manager.size();
        manager.archiveAutomationSession("absent", "a1");
        assertEquals(before, manager.size(), "归档不存在的会话不得把它建出来");
    }

    @Test
    void removeSessionDropsDataEntirely() {
        InMemorySessionManager manager = new InMemorySessionManager();
        manager.getSession("s6");

        manager.removeSession("s6");
        assertEquals(0, manager.size());
        assertNull(manager.getSessionOrNull("s6"));
        assertNull(manager.getLoadedSession("s6"));
    }
}

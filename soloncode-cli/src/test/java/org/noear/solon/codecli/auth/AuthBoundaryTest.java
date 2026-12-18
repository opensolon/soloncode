package org.noear.solon.codecli.auth;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.noear.solon.core.handle.Context;
import org.noear.solon.core.handle.Result;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 管理台登录与认证配置失败保护的边界测试。 */
class AuthBoundaryTest {
    @TempDir
    Path tempDir;

    @Test
    void unifiedLoginAcceptsUsersAndLeavesAdminAuthorizationToTheAdminPage() {
        UserAuthConfig config = new UserAuthConfig();
        config.setEnabled(true);
        MutableStore store = new MutableStore();
        UserEntity ordinary = user("u1", "user", "user");
        store.users.put(ordinary.getId(), ordinary);

        UserSessionManager sessions = new UserSessionManager();
        sessions.init(config);
        UserLoginController controller = new UserLoginController(store, sessions, config);

        Result<Map<String, Object>> missing = controller.login("missing", "password");
        Result<Map<String, Object>> ordinaryResult = controller.login("user", "password");

        assertFalse(missing.getCode() == 200, "不存在用户时统一登录必须失败");
        assertEquals(200, ordinaryResult.getCode(), "普通用户应能通过统一登录入口建立会话");
        assertTrue(ordinaryResult.getData().get("token") != null,
                "统一登录成功后应返回会话凭证，管理台权限由页面门禁校验");
    }

    @Test
    void adminLoginWorksWhenWorkspaceAuthenticationIsDisabledAndRejectsOrdinaryUsers() {
        UserAuthConfig config = new UserAuthConfig();
        config.setEnabled(false);
        MutableStore store = new MutableStore();
        store.users.put("a1", user("a1", "admin", "admin"));
        store.users.put("u1", user("u1", "user", "user"));
        UserSessionManager sessions = new UserSessionManager(tempDir);
        sessions.init(config);
        UserLoginController controller = new UserLoginController(store, sessions, config);

        Context adminRequest = mock(Context.class);
        when(adminRequest.param("scope")).thenReturn("admin");
        when(adminRequest.remoteIp()).thenReturn("127.0.0.1");
        Result<Map<String, Object>> adminResult = controller.login(adminRequest, "admin", "password");
        assertEquals(200, adminResult.getCode(), "工作台认证关闭时，管理员仍应能登录管理后台: " + adminResult.getDescription());
        assertEquals("admin", adminResult.getData().get("role"));

        Context ordinaryRequest = mock(Context.class);
        when(ordinaryRequest.param("scope")).thenReturn("admin");
        when(ordinaryRequest.remoteIp()).thenReturn("127.0.0.1");
        Result<Map<String, Object>> ordinaryResult = controller.login(ordinaryRequest, "user", "password");
        assertFalse(ordinaryResult.getCode() == 200, "普通用户不能通过管理后台登录入口");
        assertFalse(controller.login("admin", "password").getCode() == 200,
                "工作台认证关闭时，普通工作台登录仍应关闭");
    }

    @Test
    void adminLoginLimiterAllowsFiveFailuresThenTemporarilyRejects() {
        UserLoginController.AdminLoginLimiter limiter = new UserLoginController.AdminLoginLimiter();
        for (int i = 0; i < 5; i++) {
            assertTrue(limiter.allow("admin", "127.0.0.1"));
            limiter.failure("admin", "127.0.0.1");
        }
        assertFalse(limiter.allow("admin", "127.0.0.1"), "同一用户名和 IP 的连续失败应触发保守限流");
        assertTrue(limiter.allow("other", "127.0.0.2"), "限流不能锁死其他用户名/IP 组合");
        limiter.success("admin", "127.0.0.1");
        assertTrue(limiter.allow("admin", "127.0.0.1"), "成功登录应清理失败窗口");
    }

    @Test
    void unifiedLoginSourceUsesHttpOnlySameSiteCookieAndKeepsClientTokenCompatibility() throws Exception {
        java.nio.file.Path sourcePath = java.nio.file.Paths.get("..", "soloncode-plugins", "soloncode-plugin-auth", "src", "main", "java",
                "org", "noear", "solon", "codecli", "auth", "UserLoginController.java");
        String source = new String(java.nio.file.Files.readAllBytes(sourcePath),
                java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(source.contains("HttpOnly; SameSite=Lax"));
        assertTrue(source.contains("if (ctx.isSecure()) value.append(\"; Secure\")"));
        assertTrue(source.contains("data.put(\"token\", session.getToken())"));
    }

    @Test
    void failedAuthConfigSaveKeepsPreviousConfiguration() {
        UserAuthConfig config = new UserAuthConfig();
        config.setEnabled(true);
        config.setMode("file");
        MutableStore store = new MutableStore();
        store.users.put("a1", user("a1", "admin", "admin"));

        UserAuthController controller = new UserAuthController(store, new UserSessionManager(), config);
        Result<Map<String, Object>> result = controller.saveConfig("{\"mode\":\"unsupported\"}");

        assertFalse(result.getCode() == 200, "非法认证模式必须保存失败");
        assertTrue(config.isEnabled(), "保存失败不能改变认证开关");
        assertEquals("file", config.getMode(), "保存失败不能改变认证模式");
    }

    @Test
    void adminLoginPagePassesAdminScopeOnlyForAnAdminReturnTarget() throws Exception {
        Path pagePath = Paths.get("src", "main", "resources", "static", "login-page.html");
        String page = new String(Files.readAllBytes(pagePath), StandardCharsets.UTF_8);
        assertTrue(page.contains("query.get('scope') === 'admin' && safeTarget.indexOf('/web/admin') === 0"));
        assertTrue(page.contains("(adminLogin ? '&scope=admin' : '')"));
    }

    private static UserEntity user(String id, String username, String role) {
        UserEntity user = new UserEntity(id, username, username);
        user.setRole(role);
        user.setEnabled(true);
        user.setPasswordHash("hash");
        return user;
    }

    private static final class MutableStore implements UserStore {
        private final Map<String, UserEntity> users = new LinkedHashMap<>();
        private int createdSessions;

        @Override public void init(UserAuthConfig config) { }

        @Override public UserEntity authenticate(String username, String password) {
            UserEntity user = findByUsername(username);
            return user == null ? null : user;
        }

        @Override public UserEntity findByUsername(String username) {
            for (UserEntity user : users.values()) {
                if (user.getUsername().equals(username)) return user;
            }
            return null;
        }

        @Override public UserEntity findById(String id) { return users.get(id); }
        @Override public List<UserEntity> listUsers() { return new ArrayList<>(users.values()); }
        @Override public UserEntity createUser(UserEntity user) { users.put(user.getId(), user); return user; }
        @Override public UserEntity updateUser(UserEntity user) { users.put(user.getId(), user); return user; }
        @Override public void deleteUser(String id) { users.remove(id); }
        @Override public String getType() { return "file"; }
    }
}

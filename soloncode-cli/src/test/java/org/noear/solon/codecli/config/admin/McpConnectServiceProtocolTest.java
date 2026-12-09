package org.noear.solon.codecli.config.admin;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.noear.solon.ai.mcp.McpProtocol;
import org.noear.solon.ai.mcp.client.LegacyMcpClientProvider;
import org.noear.solon.ai.mcp.client.McpClientProvider;
import org.noear.solon.ai.mcp.client.McpProtocolProbeException;
import org.noear.solon.ai.mcp.client.ModernMcpClientProvider;
import org.noear.solon.codecli.config.entity.McpServerDo;

import java.time.Duration;
import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;

/**
 * MCP 后台连接的协议处理：探测客户端按 protocol 选择（缺省自动协商），注册引擎时钉住协商结果。
 */
class McpConnectServiceProtocolTest {

    private static McpServerDo remote(String protocol) {
        McpServerDo p = new McpServerDo();
        p.setType("streamable");
        p.setUrl("http://127.0.0.1:1/mcp");
        p.setProtocol(protocol);
        p.setDisallowedTools(Collections.singletonList("x"));
        return p;
    }

    @Test
    @DisplayName("探测客户端：不填即自动协商，显式协议直接创建；未配置超时补 120 秒，原配置不被改动")
    void buildProviderByProtocol() throws Exception {
        McpServerDo auto = remote(null);
        McpClientProvider p1 = McpConnectService.buildProvider(auto);
        McpClientProvider p2 = McpConnectService.buildProvider(remote(McpProtocol.LEGACY));
        McpClientProvider p3 = McpConnectService.buildProvider(remote(McpProtocol.MODERN));
        try {
            assertEquals(McpProtocol.AUTO, p1.getProtocolMode());
            assertNull(p1.getDelegate(), "自动协商：构建时不连接");
            assertTrue(p2.getDelegate() instanceof LegacyMcpClientProvider);
            assertTrue(p3.getDelegate() instanceof ModernMcpClientProvider);
            assertTrue(p1.getDisallowedTools().isEmpty(), "探测按全集计数，不受黑名单影响");

            assertNull(auto.getTimeout(), "原配置不被改动");
            assertEquals(Arrays.asList("x"), auto.getDisallowedTools());
        } finally {
            p1.close();
            p2.close();
            p3.close();
        }
    }

    @Test
    @DisplayName("注册引擎：自动协商的服务钉住协商结果（拷贝），显式协议与未协商时原样")
    void pinProtocol() {
        McpServerDo auto = remote(null);
        auto.setScope("workspace");
        auto.setTimeout(Duration.ofSeconds(9));

        McpServerDo pinned = (McpServerDo) McpConnectService.pinProtocol(auto, McpProtocol.LEGACY);
        assertNotSame(auto, pinned);
        assertEquals(McpProtocol.LEGACY, pinned.getProtocol());
        assertNull(auto.getProtocol(), "settings 里的原配置保持自动协商");
        assertEquals("workspace", pinned.getScope());
        assertEquals(Duration.ofSeconds(9), pinned.getTimeout());
        assertEquals(auto.getUrl(), pinned.getUrl());
        assertEquals(auto.getDisallowedTools(), pinned.getDisallowedTools());

        McpServerDo explicit = remote(McpProtocol.MODERN);
        assertSame(explicit, McpConnectService.pinProtocol(explicit, McpProtocol.MODERN));
        assertSame(auto, McpConnectService.pinProtocol(auto, null));
    }

    @Test
    @DisplayName("失败原因：取根因；自动协商两边都失败时附上新协议探测的原因（挂在 suppressed 上）")
    void errorMessageIncludesProbeReason() {
        RuntimeException legacy = new RuntimeException("outer", new java.net.ConnectException("refused"));
        assertEquals("ConnectException: refused", McpConnectService.errorMessage(legacy));

        legacy.addSuppressed(new IllegalStateException("#block terminated with an error"));
        legacy.addSuppressed(new McpProtocolProbeException("modern probe failed",
                new java.util.concurrent.TimeoutException("server/discover timed out after 5000ms")));
        assertEquals("ConnectException: refused (modern probe: TimeoutException: server/discover timed out after 5000ms)",
                McpConnectService.errorMessage(legacy));
    }

    @Test
    @DisplayName("协议规范化：auto/空归为 null，大小写归一，非法值与 sse+modern 报错")
    void normalizeProtocol() {
        assertNull(ConfigAdminService.normalizeProtocol(null, "stdio"));
        assertNull(ConfigAdminService.normalizeProtocol(" AUTO ", "stdio"));
        assertEquals("modern", ConfigAdminService.normalizeProtocol("Modern", "streamable"));
        assertEquals("legacy", ConfigAdminService.normalizeProtocol("legacy", "sse"));
        assertThrows(ConfigAdminException.class, () -> ConfigAdminService.normalizeProtocol("v2", "stdio"));
        assertThrows(ConfigAdminException.class, () -> ConfigAdminService.normalizeProtocol("modern", "sse"));
    }
}

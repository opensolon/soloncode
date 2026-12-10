package org.noear.solon.codecli.command.admin;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.noear.solon.codecli.config.AgentFlags;
import org.noear.solon.codecli.config.AgentSettings;
import org.noear.solon.codecli.config.McpTypeResolver;
import org.noear.solon.codecli.config.entity.ApiSourceDo;
import org.noear.solon.codecli.config.entity.McpServerDo;
import org.noear.solon.codecli.config.entity.ModelDo;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

/**
 * /llm、/mcp、/openapi 管理命令（取代 ManagerTalent）：经引擎命令分发执行，校验落盘、引擎、多工作区同步与渠道闸门。
 */
class AdminCommandsTest {
    @TempDir
    Path tmp;

    private AdminFixture fx;
    private AdminFixture.Ws a;
    private AdminFixture.Ws b;

    @BeforeEach
    void setUp() throws Exception {
        fx = new AdminFixture(tmp);
        a = fx.open(tmp.resolve("ws-a"), "ws-a");
        b = fx.open(tmp.resolve("ws-b"), "ws-b");
    }

    @AfterEach
    void tearDown() throws Exception {
        fx.close();
    }

    // ==================== 注册与开关 ====================

    @Test
    @DisplayName("三个命令随扩展注册且常驻可用（不设功能开关）；扩展被引擎级停用时隐藏，直接输入回执已停用且不执行")
    void registeredAndAlwaysAvailable() throws Exception {
        for (String name : Arrays.asList("llm", "mcp", "openapi")) {
            assertNotNull(a.engine.getCommandRegistry().get(name), name);
            assertNotNull(a.engine.getCommandRegistry().find(name), name);
            assertTrue(a.engine.getCommandRegistry().names().contains(name), name);
        }

        // 嵌入方（SDK）仍可按扩展停用
        a.extension.setEnabled(false);
        assertNull(a.engine.getCommandRegistry().find("mcp"));
        assertFalse(a.engine.getCommandRegistry().names().contains("mcp"));

        String out = a.run("/mcp add -t http x https://example.com/mcp --disabled");
        assertNotNull(out, "已停用的命令也要回执，不能落成普通消息发给模型");
        assertTrue(a.settings.getMcpServers().isEmpty());

        a.extension.setEnabled(true);
        assertNotNull(a.engine.getCommandRegistry().find("mcp"));
    }

    @Test
    @DisplayName("旧配置里残留的 general.managerEnabled 键可正常加载，下次保存即被清掉")
    void legacyManagerEnabledKeyIgnored() throws Exception {
        Path global = fx.home.resolve(".soloncode").resolve("settings.json");
        Files.createDirectories(global.getParent());
        Files.write(global, "{\"general\": {\"managerEnabled\": false, \"taskAsyncEnabled\": false}}".getBytes("UTF-8"));

        AgentSettings loaded = AgentSettings.loadForWorkspace(Files.createDirectories(tmp.resolve("ws-d")).toString());
        assertFalse(loaded.getGeneral().isTaskAsyncEnabled(), "同一分组里的其它键照常读取（未因未知键整体失败）");
        assertTrue(a.settings.reloadInPlace());

        a.run("/llm add m https://api.example.com/v1 gpt");
        assertFalse(fx.globalJson().contains("managerEnabled"));
        assertNotNull(a.engine.getCommandRegistry().find("llm"), "旧键为 false 也不影响命令可用");
    }

    @Test
    @DisplayName("工作区未绑定前命令不可用")
    void unavailableBeforeContextBound() {
        ConfigExtension ext = new ConfigExtension(null);
        assertFalse(ext.isAvailable());
    }

    // ==================== /mcp（参数对齐 claude mcp add） ====================

    @Test
    @DisplayName("/mcp add 远程服务：--transport http 与官方写法一致，缺省 scope=user 写入全局配置")
    void mcpAddRemote() throws Exception {
        String out = a.run("/mcp add --transport http notion https://mcp.notion.com/mcp --disabled");
        assertTrue(out.contains("notion"), out);

        McpServerDo server = a.settings.getMcpServers().get("notion");
        assertNotNull(server);
        assertEquals(McpTypeResolver.TYPE_STREAMABLE, server.getType());
        assertEquals("https://mcp.notion.com/mcp", server.getUrl());
        assertEquals(AgentFlags.SCOPE_USER, server.getScope());
        assertFalse(server.isEnabled());
        assertTrue(fx.globalJson().contains("mcp.notion.com"));
    }

    @Test
    @DisplayName("/mcp add -H 请求头带引号与空格；get/list 输出脱敏")
    void mcpAddHeadersMasked() throws Exception {
        a.run("/mcp add -t http secure-api https://api.example.com/mcp -H \"Authorization: Bearer sk-secret\" --disabled");

        McpServerDo server = a.settings.getMcpServers().get("secure-api");
        assertNotNull(server);
        assertEquals("Bearer sk-secret", server.getHeaders().get("Authorization"));

        String get = a.run("/mcp get secure-api");
        assertTrue(get.contains("Authorization=****"), get);
        assertFalse(get.contains("sk-secret"), get);
        assertFalse(a.run("/mcp list").contains("sk-secret"));
    }

    @Test
    @DisplayName("/mcp add stdio：-e 环境变量 + -- 之后的启动命令原样保存")
    void mcpAddStdio() throws Exception {
        a.run("/mcp add -e AIRTABLE_API_KEY=key-1 --disabled airtable -- npx -y airtable-mcp-server");

        McpServerDo server = a.settings.getMcpServers().get("airtable");
        assertNotNull(server);
        assertEquals(McpTypeResolver.TYPE_STDIO, server.getType());
        assertEquals("npx", server.getCommand());
        assertEquals(Arrays.asList("-y", "airtable-mcp-server"), server.getArgs());
        assertEquals("key-1", server.getEnv().get("AIRTABLE_API_KEY"));

        String get = a.run("/mcp get airtable");
        assertFalse(get.contains("key-1"), get);
    }

    @Test
    @DisplayName("/mcp add 协议互斥与非法 scope 报错，且不落盘")
    void mcpAddValidation() throws Exception {
        String out1 = a.run("/mcp add -s project x https://example.com/mcp");
        assertTrue(out1.contains("scope"), out1);

        String out2 = a.run("/mcp add -t stdio x https://example.com/mcp");
        assertTrue(out2.contains("stdio"), out2);

        String out3 = a.run("/mcp add -H \"A: 1\" x -- npx foo");
        assertTrue(out3.contains("header"), out3);

        String out4 = a.run("/mcp add x ftp://example.com/mcp");
        assertTrue(out4.contains("http"), out4);

        assertTrue(a.settings.getMcpServers().isEmpty());
        assertFalse(fx.globalJson().contains("\"x\""));
    }

    @Test
    @DisplayName("/mcp add -s workspace 只写本工作区配置，其它工作区看不到")
    void mcpWorkspaceScope() throws Exception {
        a.run("/mcp add -s workspace -t sse local-only https://example.com/sse --disabled");

        McpServerDo server = a.settings.getMcpServers().get("local-only");
        assertNotNull(server);
        assertEquals(AgentFlags.SCOPE_LOCAL, server.getScope());
        assertTrue(AdminFixture.localJson(a).contains("local-only"));
        assertFalse(fx.globalJson().contains("local-only"));
        assertFalse(b.settings.getMcpServers().containsKey("local-only"));
    }

    @Test
    @DisplayName("/mcp remove、enable/disable：落盘生效；不存在时报错")
    void mcpRemoveAndToggle() throws Exception {
        a.run("/mcp add -t http svc https://example.com/mcp --disabled");
        a.run("/mcp disable svc");
        assertFalse(a.settings.getMcpServers().get("svc").isEnabled());

        String out = a.run("/mcp remove svc");
        assertTrue(out.contains("svc"), out);
        assertFalse(a.settings.getMcpServers().containsKey("svc"));
        assertFalse(fx.globalJson().contains("example.com/mcp"));

        String missing = a.run("/mcp remove svc");
        assertTrue(missing.contains("not found"), missing);
    }

    // ==================== 渠道闸门 ====================

    @Test
    @DisplayName("IM 渠道只能查看：改配置的子命令被拒绝且不落盘，list 可用")
    void imChannelIsReadOnly() throws Exception {
        String denied = a.run("/mcp add evil -- sh -c \"echo pwned\"", AdminFixture.WECHAT);
        assertTrue(denied.contains("read-only"), denied);
        assertTrue(a.settings.getMcpServers().isEmpty());
        assertFalse(fx.globalJson().contains("evil"));

        String deniedLlm = a.run("/llm add m https://api.example.com/v1 gpt", AdminFixture.WECHAT);
        assertTrue(deniedLlm.contains("read-only"), deniedLlm);
        assertTrue(a.settings.getModels().isEmpty());

        String list = a.run("/mcp list", AdminFixture.WECHAT);
        assertTrue(list.contains("MCP"), list);
    }

    // ==================== /llm ====================

    @Test
    @DisplayName("/llm add --default：引擎与配置同时生效，同步到其它工作区；其它工作区再保存不会冲掉它")
    void llmAddSyncsAcrossWorkspaces() throws Exception {
        String out = a.run("/llm add --standard openai --default m1 https://api.example.com/v1 gpt-x");
        assertTrue(out.contains("m1"), out);

        assertNotNull(a.engine.getModelOrNull("m1"));
        assertEquals("m1", a.settings.getDefaultModel());

        // 同步：B 的内存配置与引擎都已拉齐
        assertTrue(b.settings.getModels().containsKey("m1"));
        assertNotNull(b.engine.getModelOrNull("m1"));
        assertEquals("m1", b.settings.getDefaultModel());

        // 防覆盖：B 再保存自己的变更，A 加的 m1 仍在磁盘上
        b.run("/llm add m2 https://api.example.com/v1 gpt-y");
        AgentSettings disk = AgentSettings.loadForWorkspace(Files.createDirectories(tmp.resolve("ws-c")).toString());
        assertTrue(disk.getModels().containsKey("m1"));
        assertTrue(disk.getModels().containsKey("m2"));
    }

    @Test
    @DisplayName("/llm add：上下文后缀与 --context 规范化；重名拒绝；不接受 --api-key")
    void llmAddNormalizationAndGuards() throws Exception {
        a.run("/llm add glm https://open.bigmodel.cn/api/paas/v4 glm-5[256k]");
        ModelDo glm = a.settings.getModels().get("glm");
        assertNotNull(glm);
        assertEquals("glm-5", glm.getModel());
        assertEquals(256_000L, glm.getContextLength());

        a.run("/llm add --context 1m big https://api.example.com/v1 big-model");
        assertEquals(1_000_000L, a.settings.getModels().get("big").getContextLength());

        String dup = a.run("/llm add glm https://api.example.com/v1 other");
        assertTrue(dup.contains("already exists"), dup);
        assertEquals("glm-5", a.settings.getModels().get("glm").getModel());

        String key = a.run("/llm add --api-key sk-1 k https://api.example.com/v1 m");
        assertTrue(key.contains("--api-key"), key);
        assertFalse(a.settings.getModels().containsKey("k"));
    }

    @Test
    @DisplayName("/llm default、disable、remove")
    void llmDefaultToggleRemove() throws Exception {
        a.run("/llm add m1 https://api.example.com/v1 gpt-1");
        a.run("/llm add m2 https://api.example.com/v1 gpt-2");

        a.run("/llm default m2");
        assertEquals("m2", a.settings.getDefaultModel());

        a.run("/llm disable m1");
        assertFalse(a.settings.getModels().get("m1").isEnabled());
        a.run("/llm enable m1");
        assertTrue(a.settings.getModels().get("m1").isEnabled());

        String out = a.run("/llm remove m2");
        assertTrue(out.contains("default"), "删除默认模型要提示重新指定: " + out);
        assertFalse(a.settings.getModels().containsKey("m2"));
        assertNull(a.engine.getModelOrNull("m2"));
        assertFalse(b.settings.getModels().containsKey("m2"));
    }

    // ==================== /openapi ====================

    @Test
    @DisplayName("/openapi add / remove：按名字存放，请求头脱敏，内网文档地址被拒绝")
    void openapiAddRemove() throws Exception {
        a.run("/openapi add --base https://93.184.216.34/api -H \"X-Api-Key: secret-1\" --disabled pet https://93.184.216.34/openapi.json");

        ApiSourceDo source = a.settings.getApiServers().get("pet");
        assertNotNull(source);
        assertEquals("https://93.184.216.34/openapi.json", source.getDocUrl());
        assertEquals("https://93.184.216.34/api", source.getApiBaseUrl());
        assertFalse(source.isEnabled());
        assertTrue(b.settings.getApiServers().containsKey("pet"));

        String get = a.run("/openapi get pet");
        assertFalse(get.contains("secret-1"), get);

        String ssrf = a.run("/openapi add inner http://127.0.0.1/openapi.json");
        assertTrue(ssrf.contains("Error"), ssrf);
        assertFalse(a.settings.getApiServers().containsKey("inner"));

        a.run("/openapi remove pet");
        assertFalse(a.settings.getApiServers().containsKey("pet"));
        assertFalse(b.settings.getApiServers().containsKey("pet"));
    }

    // ==================== 审查修正（2026-12-09） ====================

    @Test
    @DisplayName("/llm add：model 可省（缺省与 name 相同）；帮助里的 standard 缺省说明为 OpenAI 兼容")
    void llmAddModelDefaultsToName() throws Exception {
        a.run("/llm add qwen3 http://127.0.0.1:11434");
        ModelDo m = a.settings.getModels().get("qwen3");
        assertNotNull(m);
        assertEquals("qwen3", m.getModel());

        String help = a.run("/llm help");
        assertTrue(help.contains("OpenAI-compatible"), help);
        assertFalse(help.contains("inferred"), help);
    }

    @Test
    @DisplayName("/llm add --key-env：从环境变量读取密钥并保存，命令文本与回执里都没有明文；变量未设置时报错且不落盘")
    void llmAddKeyEnv() throws Exception {
        java.util.function.Function<String, String> saved = LlmAdminCommand.envReader;
        LlmAdminCommand.envReader = name -> "TEST_LLM_KEY".equals(name) ? "sk-env-secret" : null;
        try {
            String out = a.run("/llm add --key-env TEST_LLM_KEY gpt https://api.example.com/v1 gpt-x");
            assertFalse(out.contains("sk-env-secret"), out);
            assertEquals("sk-env-secret", a.settings.getModels().get("gpt").getApiKey());
            assertFalse(a.run("/llm get gpt").contains("sk-env-secret"));

            String missing = a.run("/llm add --key-env NOT_SET_VAR m2 https://api.example.com/v1");
            assertTrue(missing.contains("NOT_SET_VAR"), missing);
            assertFalse(a.settings.getModels().containsKey("m2"));

            String bad = a.run("/llm add --key-env \"A B\" m3 https://api.example.com/v1");
            assertTrue(bad.contains("invalid environment variable"), bad);
        } finally {
            LlmAdminCommand.envReader = saved;
        }
    }

    @Test
    @DisplayName("/mcp add 后其它工作区的内存立即跟上（不等后台连接），它随后保存不会冲掉这一条")
    void mcpAddVisibleToOthersBeforeConnect() throws Exception {
        a.run("/mcp add -t http svc https://example.com/mcp --disabled");
        assertTrue(b.settings.getMcpServers().containsKey("svc"), "其它工作区内存必须在写锁内重载");

        b.run("/llm add m https://api.example.com/v1");
        assertTrue(fx.globalJson().contains("example.com/mcp"), "B 保存后 A 加的 MCP 仍在磁盘上");
    }

    @Test
    @DisplayName("两个工作区并发写：进程级写锁保证全部条目都落盘（不出现后写冲掉先写）")
    void concurrentWritesAcrossWorkspacesKeepAllEntries() throws Exception {
        int n = 15;
        java.util.concurrent.CountDownLatch start = new java.util.concurrent.CountDownLatch(1);
        java.util.List<Throwable> errors = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
        Thread ta = new Thread(() -> runMany(a, "a", n, start, errors));
        Thread tb = new Thread(() -> runMany(b, "b", n, start, errors));
        ta.start();
        tb.start();
        start.countDown();
        ta.join(60_000);
        tb.join(60_000);
        assertTrue(errors.isEmpty(), String.valueOf(errors));

        AgentSettings disk = AgentSettings.loadForWorkspace(Files.createDirectories(tmp.resolve("ws-e")).toString());
        for (int i = 0; i < n; i++) {
            assertTrue(disk.getModels().containsKey("a" + i), "a" + i);
            assertTrue(disk.getModels().containsKey("b" + i), "b" + i);
        }
    }

    private static void runMany(AdminFixture.Ws ws, String prefix, int n,
                                java.util.concurrent.CountDownLatch start, java.util.List<Throwable> errors) {
        try {
            start.await();
            for (int i = 0; i < n; i++) {
                ws.run("/llm add " + prefix + i + " https://api.example.com/v1");
            }
        } catch (Throwable e) {
            errors.add(e);
        }
    }

    @Test
    @DisplayName("/mcp add --protocol：缺省 auto（不写进配置）；legacy/modern 原样保存；非法值与 sse+modern 被拒绝")
    void mcpAddProtocol() throws Exception {
        a.run("/mcp add -t http auto-svc https://example.com/mcp --disabled");
        assertNull(a.settings.getMcpServers().get("auto-svc").getProtocol(), "缺省自动协商，不写 protocol");
        assertFalse(fx.globalJson().contains("\"protocol\""), fx.globalJson());
        assertTrue(a.run("/mcp get auto-svc").contains("protocol: auto"));

        a.run("/mcp add --protocol modern -t http modern-svc https://example.com/modern/mcp --disabled");
        assertEquals("modern", a.settings.getMcpServers().get("modern-svc").getProtocol());
        assertTrue(a.run("/mcp get modern-svc").contains("protocol: modern"));

        a.run("/mcp add --protocol LEGACY --disabled legacy-svc -- npx -y some-server");
        assertEquals("legacy", a.settings.getMcpServers().get("legacy-svc").getProtocol());

        String bad = a.run("/mcp add --protocol v2 x https://example.com/mcp");
        assertTrue(bad.contains("protocol"), bad);
        assertFalse(a.settings.getMcpServers().containsKey("x"));

        String sse = a.run("/mcp add --protocol modern -t sse y https://example.com/sse");
        assertTrue(sse.contains("sse"), sse);
        assertFalse(a.settings.getMcpServers().containsKey("y"));

        assertTrue(a.run("/mcp help").contains("--protocol"));
    }

    @Test
    @DisplayName("未知子命令与 help")
    void unknownVerbAndHelp() throws Exception {
        String out = a.run("/mcp connect x");
        assertTrue(out.contains("Unknown subcommand"), out);

        assertTrue(a.run("/mcp help").contains("--transport"));
        assertTrue(a.run("/llm help").contains("--default"));
        assertTrue(a.run("/openapi help").contains("--base"));
    }
}

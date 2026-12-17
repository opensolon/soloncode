package org.noear.solon.codecli.market.mcp.impl;

import org.junit.jupiter.api.Test;
import org.noear.snack4.ONode;
import org.noear.solon.codecli.config.McpTypeResolver;
import org.noear.solon.codecli.market.mcp.McpMarketCategory;
import org.noear.solon.codecli.market.mcp.McpMarketConfig;
import org.noear.solon.codecli.market.mcp.McpMarketManager;
import org.noear.solon.codecli.market.mcp.McpMarketParam;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 魔搭 server_config 解析 — 样本均取自 2026-12-17 实际接口返回（离线，不联网）。
 */
public class ModelScopeMcpMarketParseTest {

    private static List<McpMarketConfig> parse(String serverConfigJson) {
        return ModelScopeMcpMarket.parseConfigs(ONode.ofJson(serverConfigJson));
    }

    private static McpMarketParam param(McpMarketConfig config, String name) {
        return config.getParams().stream().filter(p -> name.equals(p.getName())).findFirst().orElse(null);
    }

    @Test
    void stdioWithRequiredEnvFromParameters() {
        // @amap/amap-maps
        List<McpMarketConfig> configs = parse("[{\"mcpServers\":{\"amap-maps\":{\"args\":[\"-y\",\"@amap/amap-maps-mcp-server\"],"
                + "\"command\":\"npx\",\"env\":{\"AMAP_MAPS_API_KEY\":\"\"}}},\"parameters\":{\"env_AMAP_MAPS_API_KEY\":{"
                + "\"description\":\"您在高德官网上申请的key\",\"in\":\"env\",\"name\":\"AMAP_MAPS_API_KEY\",\"required\":true}},\"transport\":\"stdio\"}]");

        assertEquals(1, configs.size());
        McpMarketConfig c = configs.get(0);
        assertEquals(McpTypeResolver.TYPE_STDIO, c.getType());
        assertEquals("npx", c.getCommand());
        assertEquals(Arrays.asList("-y", "@amap/amap-maps-mcp-server"), c.getArgs());
        assertEquals("amap-maps", c.getServerKey());

        McpMarketParam key = param(c, "AMAP_MAPS_API_KEY");
        assertNotNull(key);
        assertTrue(key.isRequired());
        assertTrue(key.isSecret());
        assertEquals(McpMarketParam.IN_ENV, key.getIn());
        assertNull(key.getDefaultValue());
        assertEquals("您在高德官网上申请的key", key.getDescription());
    }

    @Test
    void placeholderEnvValueIsNotPrefilled() {
        // @modelcontextprotocol/github：env 里写的是 <YOUR_TOKEN>
        List<McpMarketConfig> configs = parse("[{\"mcpServers\":{\"github\":{\"args\":[\"-y\",\"@modelcontextprotocol/server-github\"],"
                + "\"command\":\"npx\",\"env\":{\"GITHUB_PERSONAL_ACCESS_TOKEN\":\"<YOUR_TOKEN>\"}}},\"parameters\":{}," + "\"transport\":\"stdio\"}]");

        McpMarketParam token = param(configs.get(0), "GITHUB_PERSONAL_ACCESS_TOKEN");
        assertNotNull(token, "片段 env 里出现但 parameters 没列的键也要补上");
        assertNull(token.getDefaultValue());
    }

    @Test
    void nonSecretDefaultIsPrefilledAndExampleValuesAreNot() {
        // AgentBay：IMAGEID 有真实默认值，APIKEY 是 YOUR_API_KEY
        List<McpMarketConfig> configs = parse("[{\"mcpServers\":{\"wuying\":{\"args\":[\"-y\",\"wuying-agentbay-mcp-server\"],\"command\":\"npx\","
                + "\"env\":{\"APIKEY\":\"YOUR_API_KEY\",\"IMAGEID\":\"linux_latest\"}}},\"parameters\":{},\"transport\":\"stdio\"}]");
        McpMarketConfig c = configs.get(0);
        assertNull(param(c, "APIKEY").getDefaultValue());
        assertEquals("linux_latest", param(c, "IMAGEID").getDefaultValue());
    }

    @Test
    void remoteHeaderAuthorizationGetsBearerPrefix() {
        // bailian/BailianAutoMcp
        List<McpMarketConfig> configs = parse("[{\"mcpServers\":{\"BailianAutoMcp\":{\"headers\":{\"X-Dashscope-Service\":\"test\"},"
                + "\"type\":\"streamable_http\",\"url\":\"https://dashscope.aliyuncs.com/api/v1/mcps/BailianAutoMcp/mcp\"}},"
                + "\"parameters\":{\"header_Authorization\":{\"description\":\"百炼平台 API Key，格式：Bearer sk-xxx\",\"in\":\"header\","
                + "\"name\":\"Authorization\",\"required\":true}},\"transport\":\"streamable_http\"}]");

        McpMarketConfig c = configs.get(0);
        assertEquals(McpTypeResolver.TYPE_STREAMABLE, c.getType());
        assertEquals("https://dashscope.aliyuncs.com/api/v1/mcps/BailianAutoMcp/mcp", c.getUrl());

        McpMarketParam auth = param(c, "Authorization");
        assertEquals(McpMarketParam.IN_HEADER, auth.getIn());
        assertTrue(auth.isRequired());
        assertEquals("Bearer ", auth.getValuePrefix());
        assertEquals("test", param(c, "X-Dashscope-Service").getDefaultValue(), "片段里的非机密请求头照常预填");
    }

    @Test
    void transportSpellingsAreNormalized() {
        assertEquals(McpTypeResolver.TYPE_STREAMABLE, ModelScopeMcpMarket.httpTypeOf("Streamable HTTP", "streamable_http", "https://a/mcp"));
        assertEquals(McpTypeResolver.TYPE_STREAMABLE, ModelScopeMcpMarket.httpTypeOf("streamableHttp", null, "https://a/mcp"));
        assertEquals(McpTypeResolver.TYPE_STREAMABLE, ModelScopeMcpMarket.httpTypeOf("http", "stdio", "https://a/mcp"));
        assertEquals(McpTypeResolver.TYPE_SSE, ModelScopeMcpMarket.httpTypeOf(null, "stdio", "https://a/api/web_search/sse?Authorization=x"));
        assertEquals(McpTypeResolver.TYPE_STREAMABLE, ModelScopeMcpMarket.httpTypeOf(null, "stdio", "https://a/mcp"));
    }

    @Test
    void stdioLabeledEntryWithOnlyUrlIsRemote() {
        // @supabase-community/supabase-mcp：transport=stdio，实际只有 url
        List<McpMarketConfig> configs = parse("[{\"mcpServers\":{\"supabase\":{\"type\":\"http\",\"url\":\"https://mcp.supabase.com/mcp\"}},"
                + "\"parameters\":{},\"transport\":\"stdio\"}]");
        assertEquals(McpTypeResolver.TYPE_STREAMABLE, configs.get(0).getType());
        assertEquals("https://mcp.supabase.com/mcp", configs.get(0).getUrl());
    }

    @Test
    void queryParamsStayInUrlAndAreListed() {
        List<McpMarketConfig> configs = parse("[{\"mcpServers\":{\"wuying\":{\"type\":\"Streamable HTTP\","
                + "\"url\":\"https://agentbay.wuying.aliyuncs.com/v2/mcp?APIKEY=<YOUR_API_KEY>&IMAGEID=<YOUR_IMAGEID>\"}},"
                + "\"parameters\":{\"query_APIKEY\":{\"description\":\"您在AgentBay官网申请的APIKEY\",\"in\":\"query\",\"name\":\"APIKEY\",\"required\":true}},"
                + "\"transport\":\"streamable_http\"}]");
        McpMarketConfig c = configs.get(0);
        assertTrue(c.getUrl().contains("APIKEY=<YOUR_API_KEY>"), "url 原样保留，由用户替换占位");
        assertEquals(McpMarketParam.IN_QUERY, param(c, "APIKEY").getIn());
    }

    @Test
    void duplicatesAndExamplePlaceholdersAreDropped() {
        // slcatwujian/bing-cn-mcp-server：三段配置，第三段重复第一段并混入 "..." 示例服务
        List<McpMarketConfig> configs = parse("["
                + "{\"mcpServers\":{\"bing-search\":{\"args\":[\"-y\",\"bing-cn-mcp\"],\"command\":\"npx\"}},\"parameters\":{},\"transport\":\"stdio\"},"
                + "{\"mcpServers\":{\"bing-search\":{\"args\":[\"/c\",\"npx\",\"-y\",\"bing-cn-mcp\"],\"command\":\"cmd\"}},\"parameters\":{},\"transport\":\"stdio\"},"
                + "{\"mcpServers\":{\"bing-search\":{\"args\":[\"-y\",\"bing-cn-mcp\"],\"command\":\"npx\"},"
                + "\"existing-server\":{\"args\":[\"...\"],\"command\":\"...\"}},\"parameters\":{},\"transport\":\"stdio\"}]");

        assertEquals(2, configs.size(), "去掉重复项与 ... 示例后只剩 npx 与 cmd 两种");
        assertEquals("npx", configs.get(0).getCommand());
        assertEquals("cmd", configs.get(1).getCommand());
        assertNotEquals(configs.get(0).getConfigId(), configs.get(1).getConfigId());
    }

    @Test
    void emptyOrMissingConfigYieldsNoConfigs() {
        assertTrue(parse("[]").isEmpty());
        assertTrue(ModelScopeMcpMarket.parseConfigs(null).isEmpty());
        assertTrue(parse("[{\"mcpServers\":{\"x\":{}},\"transport\":\"stdio\"}]").isEmpty());
    }

    @Test
    void paginationRespectsAnonymousQuota() {
        assertEquals("2", ModelScopeMcpMarket.nextCursorOf(1, 13434));
        assertEquals("4", ModelScopeMcpMarket.nextCursorOf(3, 13434));
        assertNull(ModelScopeMcpMarket.nextCursorOf(4, 13434), "4 × 25 = 100，已到匿名配额上限");
        assertNull(ModelScopeMcpMarket.nextCursorOf(1, 19), "不足一页");
        assertEquals("2", ModelScopeMcpMarket.nextCursorOf(1, 26));
        assertEquals(0, ModelScopeMcpMarket.QUOTA_MAX % ModelScopeMcpMarket.PAGE_SIZE, "页长须为配额的约数，最后一页才不会越界");
    }

    @Test
    void idIsValidatedBeforeBuildingUrl() {
        assertTrue(ModelScopeMcpMarket.isValidId("@amap/amap-maps"));
        assertTrue(ModelScopeMcpMarket.isValidId("bailian/BailianAutoMcp"));
        assertFalse(ModelScopeMcpMarket.isValidId("../../etc/passwd"));
        assertFalse(ModelScopeMcpMarket.isValidId("a/b?x=1"));
        assertFalse(ModelScopeMcpMarket.isValidId("a b"));
        assertFalse(ModelScopeMcpMarket.isValidId(""));
        assertFalse(ModelScopeMcpMarket.isValidId(null));
    }

    @Test
    void configNameFallsBackSensibly() {
        assertEquals("amap-maps", ModelScopeMcpMarket.pickName("amap-maps", "amap-maps", "@amap/amap-maps"));
        assertEquals("fetch", ModelScopeMcpMarket.pickName(null, "fetch", "@modelcontextprotocol/fetch"));
        assertEquals("gaode", ModelScopeMcpMarket.pickName("高德", null, "Altq377/gaode"));
    }

    @Test
    void categoriesComeFromBundledSnapshot() {
        List<McpMarketCategory> categories = new ModelScopeMcpMarket().categories().getData();
        assertEquals(14, categories.size());
        assertEquals("browser-automation", categories.get(0).getId());
        assertEquals("浏览器自动化", categories.get(0).getName());
        assertEquals("other", categories.get(categories.size() - 1).getId());
    }

    @Test
    void modelScopeIsDefaultAndAllFourMarketsAreRegistered() {
        McpMarketManager manager = McpMarketManager.getInstance();
        assertEquals("modelscope.cn", manager.getMarketByName("").name());
        assertEquals(Arrays.asList("modelscope.cn", "cloud.tencent.com", "smithery.ai", "modelcontextprotocol.io"),
                manager.getMarketInfos().stream().map(McpMarketManager.MarketInfo::getName).collect(Collectors.toList()));
    }
}

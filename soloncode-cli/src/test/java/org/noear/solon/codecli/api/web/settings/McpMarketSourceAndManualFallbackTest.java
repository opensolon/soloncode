package org.noear.solon.codecli.api.web.settings;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 连接器市场：源地址按钮、无启动配置时转手动表单、腾讯市场不伪造接入方式。
 */
class McpMarketSourceAndManualFallbackTest {
    private static final String[] LOCALES = {"ar", "bn", "br", "bs", "da", "de", "en", "es", "fr", "gr", "it", "ja",
            "ko", "no", "pl", "ru", "th", "tr", "uk", "vi", "zh-CN", "zh-TW"};

    @Test
    void everyMarketItemHasAnOpenSourceButtonInTheActionArea() throws IOException {
        String js = resource("/static/js/management/management-mcp-market.js");
        int actions = js.indexOf("settings-list-actions management-card-actions");
        int sourceBtn = js.indexOf("mcp-market-source-btn\" data-url=");
        int useBtn = js.indexOf("mcp-market-use-btn\" data-id=");
        assertTrue(actions > 0 && sourceBtn > actions && useBtn > sourceBtn,
                "源地址按钮放在操作区、位于「添加」按钮左侧");
        assertTrue(js.contains("var candidates = [item.repositoryUrl, item.homepageUrl, item.pageUrl];"),
                "源地址依次取仓库、主页、市场详情页");
        assertFalse(js.contains("skill-item-detail-link"), "不再使用描述行里的小 ↗ 链接");
    }

    @Test
    void externalLinksOnlyOpenHttpUrls() throws IOException {
        String market = resource("/static/js/management/management-mcp-market.js");
        String form = resource("/static/js/management/management-mcp.js");
        assertTrue(market.contains("/^https?:\\/\\//i.test(String(url).trim())"), "源地址只接受 http(s)");
        assertTrue(market.contains("if (url && /^https?:\\/\\//i.test(url)) window.open(url, '_blank', 'noopener');"));
        assertTrue(form.contains("if (url && /^https?:\\/\\//i.test(url)) window.open(url, '_blank', 'noopener');"),
                "表单里的「查看文档」链接同样只打开 http(s)");
    }

    @Test
    void entryWithoutStartupConfigOpensManualFormInsteadOfError() throws IOException {
        String js = resource("/static/js/management/management-mcp-market.js");
        assertFalse(js.contains("mcp.marketNoConfig'"), "不再只弹「未提供可用的接入方式」错误");
        int noConfig = js.indexOf("if (!configs.length) {");
        assertTrue(noConfig > 0);
        String branch = js.substring(noConfig, js.indexOf("return;", noConfig));
        assertTrue(branch.contains("window._settingsMcp.showDraft({"), "直接打开手动添加表单");
        assertTrue(branch.contains("note: { key: 'mcp.marketNoConfigManual' }"), "给出说明");
        assertTrue(branch.contains("docUrl: sourceUrlOf(detail)"), "附带文档入口");
        assertFalse(branch.contains("configId:"), "不带 configId，依赖检查走手动表单白名单规则");
        assertFalse(branch.contains("sourceId:"), "不带市场条目 id，避免被当作市场草稿去读空配置");
    }

    @Test
    void tencentListDoesNotFakeTransports() throws IOException {
        String src = new String(Files.readAllBytes(Paths.get(
                "src/main/java/org/noear/solon/codecli/market/mcp/impl/TencentMcpMarket.java")), StandardCharsets.UTF_8);
        int toItem = src.indexOf("private McpMarketItem toItem(ONode serverNode)");
        String itemBody = src.substring(toItem, src.indexOf("private McpMarketDetail toDetail", toItem));
        assertFalse(itemBody.contains(".transports("), "列表无法确定接入方式，不能写死 stdio / HTTP");
        assertTrue(itemBody.contains(".pageUrl(DETAIL_PAGE_URL + id)"), "补上市场详情页作为源地址兜底");
        assertTrue(src.contains("detail.transports(transports);"), "详情按实际解析出的接入方式给出传输类型");
    }

    @Test
    void manualFallbackMessageExistsInEveryLocale() throws IOException {
        for (String locale : LOCALES) {
            String json = resource("/static/i18n/" + locale + ".json");
            assertTrue(json.contains("\"mcp.marketNoConfigManual\""), locale + " 缺少 mcp.marketNoConfigManual");
            assertFalse(json.contains("\"mcp.marketNoConfig\""), locale + " 仍残留已废弃的 mcp.marketNoConfig");
        }
    }

    private static String resource(String path) throws IOException {
        try (InputStream in = McpMarketSourceAndManualFallbackTest.class.getResourceAsStream(path)) {
            assertNotNull(in, path);
            return new String(readAll(in), StandardCharsets.UTF_8);
        }
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        return out.toByteArray();
    }
}

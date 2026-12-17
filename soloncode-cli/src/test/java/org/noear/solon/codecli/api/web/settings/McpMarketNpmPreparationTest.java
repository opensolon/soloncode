package org.noear.solon.codecli.api.web.settings;

import org.junit.jupiter.api.Test;
import org.noear.solon.codecli.market.mcp.McpMarketPreparation;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;

class McpMarketNpmPreparationTest {
    @Test
    void selectsPackageEvenWhenServerArgumentsFollowIt() {
        assertEquals("@modelcontextprotocol/server-filesystem", McpMarketPreparation.packageArgumentOf(
                Arrays.asList("--yes", "@modelcontextprotocol/server-filesystem", "/workspace/files", "--allow-write")));
        assertEquals("@acme/mcp-server@1.2.3", McpMarketPreparation.packageArgumentOf(
                Arrays.asList("--yes", "--package", "@acme/mcp-server@1.2.3", "--port", "3000")));
        assertEquals("@scope/pkg", McpMarketPreparation.packageArgumentOf(Arrays.asList("-p", "@scope/pkg", "--flag")));
    }

    @Test
    void parsesDockerImageFromMarketRunArguments() {
        assertEquals("ghcr.io/example/server:1.2", McpMarketPreparation.dockerImageOf(
                Arrays.asList("run", "-i", "--rm", "ghcr.io/example/server:1.2")));
        assertNull(McpMarketPreparation.dockerImageOf(Arrays.asList("run", "--rm", "--privileged")));
    }

    @Test
    void onlyTarballCacheEntriesCountAsInstalled() {
        String metadataOnly = "make-fetch-happen:request-cache:https://registry.npmjs.org/left-pad\n"
                + "make-fetch-happen:request-cache:https://registry.npmjs.com/@puppeteer%2fbrowsers";
        assertFalse(McpMarketPreparation.hasNpmTarball(metadataOnly, "left-pad"));
        assertFalse(McpMarketPreparation.hasNpmTarball(metadataOnly, "@puppeteer/browsers"));
        assertTrue(McpMarketPreparation.hasNpmTarball(
                "make-fetch-happen:request-cache:https://registry.npmjs.org/left-pad/-/left-pad-1.3.0.tgz", "left-pad"));
        assertTrue(McpMarketPreparation.hasNpmTarball(
                "make-fetch-happen:request-cache:https://registry.npmjs.org/@scope/pkg/-/pkg-2.0.0.tgz", "@scope/pkg@2.0.0"));
        assertFalse(McpMarketPreparation.hasNpmTarball(
                "make-fetch-happen:request-cache:https://registry.npmjs.org/left-pad-extra/-/left-pad-extra-1.0.0.tgz", "left-pad"));
    }

    @Test
    void marketPublicApiKeepsThePreparerAfterItsFinalAssignment() throws IOException {
        String marketJs = resource("/static/js/app-settings-mcp-market.js");
        int first = marketJs.indexOf("window._settingsMcpMarket =");
        assertEquals(first, marketJs.lastIndexOf("window._settingsMcpMarket ="),
                "对外接口只能赋值一次，否则后赋值会覆盖 prepareBeforeAction");
        int end = marketJs.indexOf("\n    };", first);
        assertTrue(marketJs.substring(first, end).contains("prepareBeforeAction: prepareBeforeAction"),
                "表单依赖 window._settingsMcpMarket.prepareBeforeAction 弹出安装提示");
    }

    @Test
    void recognizesOnlyTheAllowlistedPuppeteerBrowserInstallCommand() {
        assertEquals("chromedriver@134.0.6998.166", McpMarketPreparation.puppeteerBrowserInstallTarget(
                Arrays.asList("@puppeteer/browsers", "install", "chromedriver@134.0.6998.166")));
        assertNull(McpMarketPreparation.puppeteerBrowserInstallTarget(
                Arrays.asList("@puppeteer/browsers", "install", "chromedriver@134.0.6998.166;touch")));
        assertNull(McpMarketPreparation.puppeteerBrowserInstallTarget(
                Arrays.asList("evil-package", "install", "chromedriver@134.0.6998.166")));
        assertNull(McpMarketPreparation.puppeteerBrowserInstallTarget(
                Arrays.asList("@puppeteer/browsers", "install", "chromedriver@134.0.6998.166", "--path", "/tmp")));
    }

    @Test
    void rejectsMaliciousOrAmbiguousPackageAndImageArguments() {
        assertNull(McpMarketPreparation.packageArgumentOf(Collections.singletonList("../../evil;touch")));
        assertNull(McpMarketPreparation.packageArgumentOf(Arrays.asList("--package", "https://evil.test/pkg")));
        assertNull(McpMarketPreparation.packageArgumentOf(Collections.<String>emptyList()));
        assertNull(McpMarketPreparation.dockerImageOf(Arrays.asList("run", "evil/image", "--privileged")));
        assertNull(McpMarketPreparation.dockerImageOf(Collections.singletonList("https://evil.test/image")));
    }

    @Test
    void preparationRunsOnlyWhenSavingOrCheckingMarketDraft() throws IOException {
        String marketJs = resource("/static/js/app-settings-mcp-market.js");
        String formJs = resource("/static/js/app-settings-mcp.js");
        assertTrue(marketJs.contains("function resolveDraft(id, configId) {\n        resolveDraftNow(id, configId);"), "选择市场条目时只填充草稿，不下载");
        assertTrue(marketJs.contains("function prepareBeforeAction(origin, config, callback)"));
        assertTrue(marketJs.contains("prepareLocalDependency(origin, config, 'check'"), "用户操作时先检测依赖");
        assertTrue(marketJs.contains("prepareLocalDependency(origin, config, 'prepare'"), "缺少依赖并确认后才下载");
        assertTrue(marketJs.contains("mcp.marketInstallDownloading"), "下载时提示连接器名称");
        assertTrue(formJs.contains("withMcpPreparation(bodyObj, function ()"), "保存和检测都要先经过准备检查");
        assertTrue(formJs.contains("$mcpCheckResult.hide().empty().removeClass('success error')"), "打开编辑表单前清除上次检测结果");
        assertTrue(formJs.contains("window._settingsMcpMarket.prepareBeforeAction(mcpMarketOrigin, bodyObj, finish)"));
        assertFalse(formJs.contains("if (mcpMarketOrigin && window._settingsMcpMarket"), "手动表单不能因缺少市场来源而跳过依赖检测");
        assertTrue(marketJs.contains("command: config && config.command || ''"), "手动/编辑表单也能检测固定支持的运行时");
        assertTrue(marketJs.contains("marketName: origin && origin.source || ''"), "市场来源优先采用服务端元数据解析");
        assertFalse(marketJs.contains("['npx', 'uvx', 'docker']"), "uvx 安装可能执行构建脚本，不自动准备");
    }

    @Test
    void installMessagesExistInEveryLocale() throws IOException {
        String[] locales = {"ar", "bn", "br", "bs", "da", "de", "en", "es", "fr", "gr", "it", "ja", "ko", "no", "pl", "ru", "th", "tr", "uk", "vi", "zh-CN", "zh-TW"};
        String[] keys = {"mcp.marketInstallConfirm", "mcp.marketInstallPreparing", "mcp.marketInstallReady", "mcp.marketInstallDetected", "mcp.marketInstallFailed", "mcp.marketInstallSkipped", "mcp.marketInstallDownloading"};
        for (String locale : locales) {
            String json = resource("/static/i18n/" + locale + ".json");
            for (String key : keys) assertTrue(json.contains("\"" + key + "\""), locale + " missing " + key);
        }
    }

    private String resource(String path) throws IOException {
        try (InputStream in = getClass().getResourceAsStream(path)) {
            assertNotNull(in, "missing test resource: " + path);
            byte[] bytes = new byte[in.available()];
            int length = in.read(bytes);
            return new String(bytes, 0, length, StandardCharsets.UTF_8);
        }
    }
}

package org.noear.solon.codecli.api.web.settings;

import org.junit.jupiter.api.Test;
import org.noear.solon.codecli.market.mcp.McpMarketPreparation;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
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
    void marketPublicApiKeepsThePreparerAfterItsFinalAssignment() throws IOException {
        String marketJs = resource("/static/js/management/management-mcp-market.js");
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
        // docker run 镜像之后的参数属于容器：这里镜像就是 evil/image（拉取不运行容器，真实启动也会拉同一个），
        // 而不是旧规则里「最后一个参数」--privileged
        assertEquals("evil/image", McpMarketPreparation.dockerImageOf(Arrays.asList("run", "evil/image", "--privileged")));
        assertNull(McpMarketPreparation.dockerImageOf(Collections.singletonList("https://evil.test/image")));
        assertNull(McpMarketPreparation.dockerImageOf(Arrays.asList("run", "-i", "--rm", "https://evil.test/image")));
        assertNull(McpMarketPreparation.dockerImageOf(Arrays.asList("run", "-i", "../evil")));
    }

    @Test
    void preparationRunsOnlyWhenSavingOrCheckingMarketDraft() throws IOException {
        String marketJs = resource("/static/js/management/management-mcp-market.js");
        String formJs = resource("/static/js/management/management-mcp.js");
        assertTrue(marketJs.contains("function resolveDraft(id, configId) {\n        resolveDraftNow(id, configId);"), "选择市场条目时只填充草稿，不下载");
        assertTrue(marketJs.contains("function prepareBeforeAction(origin, config, callback)"));
        assertTrue(marketJs.contains("prepareLocalDependency(origin, config, 'check'"), "用户操作时先检测依赖");
        assertTrue(marketJs.contains("prepareLocalDependency(origin, config, 'prepare'"), "缺少依赖时才下载");
        assertTrue(marketJs.contains("mcp.marketInstallDownloading"), "下载时提示连接器名称");
        assertFalse(marketJs.contains("layer.confirm"), "未安装时直接进入安装进度，不再弹确认框");
        assertTrue(formJs.contains("withMcpPreparation(bodyObj, function ()"), "保存和检测都要先经过准备检查");
        assertTrue(formJs.contains("if (key === mcpPreparedKey) { next(); return; }"), "同一表单已就绪的配置再保存时不重复检查");
        String controller = new String(Files.readAllBytes(Paths.get(
                "src/main/java/org/noear/solon/codecli/api/web/settings/McpSettingsController.java")), StandardCharsets.UTF_8);
        assertTrue(controller.contains("check.add(\"pack\"); check.add(packageName); check.add(\"--offline\"); check.add(\"--dry-run\")"),
                "npm 包是否已缓存用 npm pack --offline --dry-run 判断（npm cache ls 对作用域包不列包体）");
        assertFalse(controller.contains("check.add(\"cache\"); check.add(\"ls\")"), "不再用 npm cache ls 判断是否安装");
        assertTrue(formJs.contains("$mcpCheckResult.hide().empty().removeClass('success error')"), "打开编辑表单前清除上次检测结果");
        assertTrue(formJs.contains("window._settingsMcpMarket.prepareBeforeAction(mcpMarketOrigin, bodyObj, finish)"));
        assertFalse(formJs.contains("if (mcpMarketOrigin && window._settingsMcpMarket"), "手动表单不能因缺少市场来源而跳过依赖检测");
        assertTrue(marketJs.contains("command: config && config.command || ''"), "手动/编辑表单也能检测固定支持的运行时");
        assertTrue(marketJs.contains("marketName: origin && origin.source || ''"), "市场来源优先采用服务端元数据解析");
        assertFalse(marketJs.contains("['npx', 'uvx', 'docker']"), "前端不自己判断运行时，由后端严格识别");
        assertTrue(controller.contains("check.add(\"uvx\"); check.add(\"--offline\"); check.addAll(prewarm); check.addAll(noop);"),
                "uvx 是否已备好用离线预热判断，不联网");
        assertTrue(controller.contains("install.add(\"uvx\"); install.addAll(prewarm); install.addAll(noop);"),
                "uvx 预热只跑系统空命令，不启动 MCP 服务");
        assertFalse(controller.contains("\"--no-build\""), "预热参数必须与真实启动一致，带 --no-build 会落到另一份缓存");
        assertTrue(controller.contains("\"/usr/bin/true\", \"/bin/true\"") && controller.contains("System32\\\\hostname.exe"),
                "空命令必须是绝对路径，避免被包里的同名可执行文件劫持");
    }

    @Test
    void installMessagesExistInEveryLocale() throws IOException {
        String[] locales = {"ar", "bn", "br", "bs", "da", "de", "en", "es", "fr", "gr", "it", "ja", "ko", "no", "pl", "ru", "th", "tr", "uk", "vi", "zh-CN", "zh-TW"};
        String[] keys = {"mcp.marketInstallFailed", "mcp.marketInstallDownloading"};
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

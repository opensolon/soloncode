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
    void rejectsMaliciousOrAmbiguousPackageAndImageArguments() {
        assertNull(McpMarketPreparation.packageArgumentOf(Collections.singletonList("../../evil;touch")));
        assertNull(McpMarketPreparation.packageArgumentOf(Arrays.asList("--package", "https://evil.test/pkg")));
        assertNull(McpMarketPreparation.packageArgumentOf(Arrays.asList("--package", "https://evil.test/pkg")));
        assertNull(McpMarketPreparation.packageArgumentOf(Collections.<String>emptyList()));
        assertNull(McpMarketPreparation.dockerImageOf(Arrays.asList("run", "evil/image", "--privileged")));
        assertNull(McpMarketPreparation.dockerImageOf(Collections.singletonList("https://evil.test/image")));
    }

    @Test
    void installUiPromptsAndReportsProgressBeforeResolvingTheDraft() throws IOException {
        String js = resource("/static/js/app-settings-mcp-market.js");
        assertTrue(js.contains("layer.confirm(I18n.t('mcp.marketInstallConfirm')"));
        assertTrue(js.contains("url: '/web/settings/mcp/market/install'"));
        int prepare = js.indexOf("function prepareLocalDependency(id, configId)");
        int installRequest = js.indexOf("url: '/web/settings/mcp/market/install'", prepare);
        int resolveAfterInstall = js.indexOf("resolveDraftNow(id, configId)", installRequest);
        assertTrue(prepare >= 0 && installRequest > prepare && resolveAfterInstall > installRequest,
                "安装/检测接口成功后才解析并打开配置草稿");
        assertTrue(js.contains("mcp.marketInstallDetected"), "已准备的本地依赖也要明确提示");
        assertTrue(js.contains("mcp.marketInstallSkipped"), "无法安全识别目标时应跳过准备并继续配置");
        assertTrue(js.contains("['npx', 'docker']"), "仅对不会执行第三方安装脚本的准备方式显示流程");
        assertTrue(js.contains("JSON.stringify({ id: id, configId: configId, marketName: _marketName || '' })"), "请求只携带市场条目标识，不传命令或用户提供的包/镜像参数");
        assertFalse(js.contains("['npx', 'uvx', 'docker']"), "uvx 安装可能执行构建脚本，不自动准备");
    }

    @Test
    void installMessagesExistInEveryLocale() throws IOException {
        String[] locales = {"ar", "bn", "br", "bs", "da", "de", "en", "es", "fr", "gr", "it", "ja", "ko", "no", "pl", "ru", "th", "tr", "uk", "vi", "zh-CN", "zh-TW"};
        String[] keys = {"mcp.marketInstallConfirm", "mcp.marketInstallPreparing", "mcp.marketInstallReady", "mcp.marketInstallDetected", "mcp.marketInstallFailed", "mcp.marketInstallSkipped"};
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

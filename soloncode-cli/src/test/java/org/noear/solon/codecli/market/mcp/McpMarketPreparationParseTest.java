package org.noear.solon.codecli.market.mcp;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 依赖准备的识别规则：uvx 预热参数、docker run 镜像、命令归一化。
 * 正例取自魔搭 / 官方 Registry 的真实启动配置（2026-12-17 采样）。
 */
class McpMarketPreparationParseTest {

    private static List<String> uvx(String... args) {
        return McpMarketPreparation.uvxPrewarmArgs(Arrays.asList(args));
    }

    // ==================== uvx ====================

    @Test
    void uvxPlainPackageBecomesFromRequirement() {
        // @modelcontextprotocol/fetch、@ahujasid/blender-mcp
        assertEquals(Arrays.asList("--from", "mcp-server-fetch"), uvx("mcp-server-fetch"));
        assertEquals(Arrays.asList("--from", "blender-mcp"), uvx("blender-mcp"));
    }

    @Test
    void uvxServerArgumentsAfterCommandAreIgnored() {
        // @Geeksfino/kb-mcp-server：kb-mcp-server@0.2.6 --embeddings /path/to/knowledge_base --host ...
        assertEquals(Arrays.asList("--from", "kb-mcp-server==0.2.6"),
                uvx("kb-mcp-server@0.2.6", "--embeddings", "/path/to/knowledge_base", "--host", "0.0.0.0"));
        // @blazickjp/arxiv-mcp-server（uv tool run 归一化后）：arxiv-mcp-server --storage-path /x
        assertEquals(Arrays.asList("--from", "arxiv-mcp-server"), uvx("arxiv-mcp-server", "--storage-path", "/tmp/papers"));
    }

    @Test
    void uvxKeepsEnvironmentShapingOptionsSoTheCacheMatches() {
        assertEquals(Arrays.asList("--python", "3.12", "--with", "six", "--from", "cowsay"),
                uvx("--python", "3.12", "--with", "six", "cowsay"));
        assertEquals(Arrays.asList("--from", "mcp-server-git"), uvx("--from", "mcp-server-git", "mcp-server-git", "--repository", "/r"));
        assertEquals(Arrays.asList("--from", "pkg[cli]==1.0"), uvx("--from=pkg[cli]==1.0", "pkg-cli"));
        assertEquals(Arrays.asList("--quiet", "--from", "pkg@latest"), uvx("--quiet", "pkg@latest"), "@latest 原样保留");
    }

    @Test
    void uvxRejectsAnythingItCannotPinDown() {
        assertNull(uvx("--index-url", "https://evil.test/simple", "pkg"), "自定义索引不在白名单");
        assertNull(uvx("--with-editable", "/local/path", "pkg"));
        assertNull(uvx("--from", "git+https://github.com/x/y", "y"), "git 源会克隆并构建");
        assertNull(uvx("--from", "/local/project", "y"), "本地路径");
        assertNull(uvx("--python", "/usr/bin/python3", "pkg"), "解释器路径");
        assertNull(uvx("pkg;touch /tmp/x"));
        assertNull(uvx("../evil"));
        assertNull(uvx("--from"));
        assertNull(uvx("--isolated", "pkg"));
        assertNull(McpMarketPreparation.uvxPrewarmArgs(Collections.<String>emptyList()));
        assertNull(McpMarketPreparation.uvxPrewarmArgs(null));
    }

    // ==================== docker ====================

    @Test
    void dockerImageFollowsRunOptions() {
        // @microsoft/MarkItDown：run --rm -i markitdown-mcp:latest
        assertEquals("markitdown-mcp:latest", McpMarketPreparation.dockerImageOf(Arrays.asList("run", "--rm", "-i", "markitdown-mcp:latest")));
        // 带值选项与容器参数
        assertEquals("mcp/github", McpMarketPreparation.dockerImageOf(Arrays.asList(
                "run", "-i", "--rm", "-e", "GITHUB_PERSONAL_ACCESS_TOKEN", "-v", "/data:/data", "mcp/github", "--toolsets", "all")));
        assertEquals("ghcr.io/a/b:1", McpMarketPreparation.dockerImageOf(Arrays.asList("run", "-it", "--env=K=V", "ghcr.io/a/b:1")));
    }

    @Test
    void dockerOtherSubcommandsAndUnknownOptionsAreSkipped() {
        // @getfounded/mcp-tool-kit：exec -i mcp-server python —— 进已有容器，python 不是镜像
        assertNull(McpMarketPreparation.dockerImageOf(Arrays.asList("exec", "-i", "mcp-server", "python")));
        assertNull(McpMarketPreparation.dockerImageOf(Arrays.asList("run", "--some-new-flag", "x", "image")), "未知选项无法判断是否带值");
        assertNull(McpMarketPreparation.dockerImageOf(Arrays.asList("run", "-i", "--rm")));
    }

    // ==================== 归一化 ====================

    @Test
    void windowsCmdWrapperIsUnwrapped() {
        // antvis/mcp-server-chart：cmd /c npx -y @antv/mcp-server-chart
        McpMarketPreparation.Invocation inv = McpMarketPreparation.normalize("cmd",
                Arrays.asList("/c", "npx", "-y", "@antv/mcp-server-chart"));
        assertEquals("npx", inv.command);
        assertEquals(Arrays.asList("-y", "@antv/mcp-server-chart"), inv.args);

        inv = McpMarketPreparation.normalize("C:\\Windows\\System32\\cmd.exe", Arrays.asList("/d", "/c", "uvx.exe", "mcp-server-fetch"));
        assertEquals("uvx", inv.command);
        assertEquals(Collections.singletonList("mcp-server-fetch"), inv.args);
    }

    @Test
    void uvToolRunIsUvx() {
        McpMarketPreparation.Invocation inv = McpMarketPreparation.normalize("uv",
                Arrays.asList("tool", "run", "arxiv-mcp-server", "--storage-path", "/x"));
        assertEquals("uvx", inv.command);
        assertEquals(Arrays.asList("arxiv-mcp-server", "--storage-path", "/x"), inv.args);

        // uv run（本地项目）不是 uvx
        inv = McpMarketPreparation.normalize("uv", Arrays.asList("--directory", "/app/", "run", "arxiv-mcp-server"));
        assertEquals("uv", inv.command);
    }

    @Test
    void commandPathsAndSuffixesAreStripped() {
        assertEquals("npx", McpMarketPreparation.normalize("/usr/local/bin/npx", null).command);
        assertEquals("npx", McpMarketPreparation.normalize("C:\\Program Files\\nodejs\\npx.cmd", null).command);
        assertEquals("", McpMarketPreparation.normalize(null, null).command);
        // cmd /c 后面没有命令时不拆
        assertEquals("cmd", McpMarketPreparation.normalize("cmd", Collections.singletonList("/c")).command);
    }
}

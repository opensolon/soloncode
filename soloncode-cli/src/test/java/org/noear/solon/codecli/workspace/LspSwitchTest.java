package org.noear.solon.codecli.workspace;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.noear.solon.ai.harness.HarnessEngine;
import org.noear.solon.codecli.session.SessionManager;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 「LSP 代码智能」开关并入工具权限后：全局禁用 lsp 必须连带关闭语言服务。
 *
 * <p>写入后诊断与读取预热只看 LspTalent 的开关、不看 lsp 工具是否装配；
 * 只去掉工具而不关开关，诊断会照跑、语言服务器进程照起，用户再也关不掉。</p>
 */
public class LspSwitchTest {
    @TempDir
    Path tempDir;

    private HarnessEngine newEngine() throws Exception {
        Path workspace = Files.createDirectories(tempDir.resolve("ws"));
        return HarnessEngine.of(workspace.toString(), ".soloncode/")
                .sessionProvider(new SessionManager(workspace.toString()))
                .build();
    }

    @Test
    public void disallowedLspTurnsOffLanguageService() throws Exception {
        HarnessEngine engine = newEngine();

        engine.disallowToolReset(Arrays.asList("bash", "lsp"));
        WorkspaceManager.applyLspSwitch(engine);
        assertFalse(engine.getLspTalent().isEnabled());

        // 重新勾上 lsp：保存权限后立即恢复
        engine.disallowToolReset(Collections.singletonList("bash"));
        WorkspaceManager.applyLspSwitch(engine);
        assertTrue(engine.getLspTalent().isEnabled());
    }

    @Test
    public void otherDisallowedToolsKeepLanguageServiceOn() throws Exception {
        HarnessEngine engine = newEngine();

        // 只禁 mcp 不影响 LSP
        engine.disallowToolReset(Collections.singletonList("mcp"));
        WorkspaceManager.applyLspSwitch(engine);
        assertTrue(engine.getLspTalent().isEnabled());
    }

    @Test
    public void nullEngineIsIgnored() {
        assertDoesNotThrow(() -> WorkspaceManager.applyLspSwitch(null));
    }
}

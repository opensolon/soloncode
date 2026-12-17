package org.noear.solon.codecli.api.web.settings;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.noear.snack4.ONode;
import org.noear.solon.ai.agent.history.HistoryMode;
import org.noear.solon.ai.agent.history.HistoryPolicies;
import org.noear.solon.ai.agent.session.FileAgentSession;
import org.noear.solon.ai.chat.message.ChatMessage;
import org.noear.solon.codecli.workspace.WorkspaceManager;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.Comparator;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 会话历史模式的宿主接入契约：全局配置归一、引擎策略映射、分叉复制旁路日志、界面与语言包。
 */
public class HistoryModeSettingsTest {
    private static final Path STATIC_DIR = Paths.get("src/main/resources/static");

    private static final String[] I18N_KEYS = {
            "general.conversation.historyMode",
            "general.conversation.historyModeFinal",
            "general.conversation.historyModeDigest",
            "general.conversation.historyModeFull",
            "general.conversation.historyModeTiered",
            "general.conversation.historyModeFinalDesc",
            "general.conversation.historyModeDigestDesc",
            "general.conversation.historyModeFullDesc",
            "general.conversation.historyModeTieredDesc",
            "general.conversation.descNonFinal"
    };

    @Test
    @DisplayName("保存时归一：存小写模式名，无法识别的（含旧名 final）按 simple；空回到未设置")
    void normalizeHistoryMode() {
        assertNull(WebSettingsController.normalizeHistoryMode(null));
        assertNull(WebSettingsController.normalizeHistoryMode(""));
        assertNull(WebSettingsController.normalizeHistoryMode("  "));
        assertEquals("simple", WebSettingsController.normalizeHistoryMode("bogus"));
        assertEquals("simple", WebSettingsController.normalizeHistoryMode("final"));
        assertEquals("simple", WebSettingsController.normalizeHistoryMode(" Simple "));
        assertEquals("tiered", WebSettingsController.normalizeHistoryMode(" TIERED "));
        assertEquals("full", WebSettingsController.normalizeHistoryMode("full"));
        assertEquals("digest", WebSettingsController.normalizeHistoryMode("Digest"));
    }

    @Test
    @DisplayName("引擎缺省策略：未设置或无法识别（含旧名 final）是 simple，其余按模式取框架缺省参数")
    void resolveHistoryPolicy() {
        assertEquals(HistoryMode.SIMPLE, HistoryPolicies.modeOf(WorkspaceManager.resolveHistoryPolicy(null)));
        assertEquals(HistoryMode.SIMPLE, HistoryPolicies.modeOf(WorkspaceManager.resolveHistoryPolicy("")));
        assertEquals(HistoryMode.SIMPLE, HistoryPolicies.modeOf(WorkspaceManager.resolveHistoryPolicy("bogus")));
        assertEquals(HistoryMode.SIMPLE, HistoryPolicies.modeOf(WorkspaceManager.resolveHistoryPolicy("final")));

        for (HistoryMode mode : HistoryMode.values()) {
            assertEquals(mode, HistoryPolicies.modeOf(WorkspaceManager.resolveHistoryPolicy(mode.code())));
            assertEquals(HistoryPolicies.of(mode), WorkspaceManager.resolveHistoryPolicy(mode.code()));
        }
    }

    @Test
    @DisplayName("分叉复制旁路日志：按宿主的会话目录布局（每会话一个目录）复制后，新会话能读到往轮工具过程")
    void forkCopiesRunJournal() throws IOException {
        Path root = Files.createTempDirectory("soloncode-history-fork-");
        try {
            File srcDir = root.resolve("web-src").toFile();
            File dstDir = root.resolve("web-dst").toFile();
            assertTrue(srcDir.mkdirs());
            assertTrue(dstDir.mkdirs());

            FileAgentSession src = new FileAgentSession("web-src", srcDir.getPath());
            src.getRunJournal().append("run-1", Collections.singletonList(ChatMessage.ofUser("tool step")));

            FileAgentSession.copyRunJournal(srcDir.getPath(), "web-src", dstDir.getPath(), "web-dst");

            FileAgentSession dst = new FileAgentSession("web-dst", dstDir.getPath());
            assertEquals(1, dst.getRunJournal().load("run-1").size());
            assertEquals("tool step", dst.getRunJournal().load("run-1").get(0).getContent());

            // 源会话没有日志时什么都不做
            FileAgentSession.copyRunJournal(dstDir.getPath(), "none", srcDir.getPath(), "none2");
            assertFalse(new File(srcDir, "none2.journal").exists());
        } finally {
            try (Stream<Path> paths = Files.walk(root)) {
                paths.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
    }

    @Test
    @DisplayName("界面接线：只有设置页的全局下拉（无会话级选择），说明随模式切换，非精简模式置灰历史窗口")
    void frontendWiring() throws IOException {
        String html = read(STATIC_DIR.resolve("web.html"));
        assertTrue(html.contains("id=\"generalHistoryMode\""));
        assertTrue(html.contains("id=\"generalHistoryModeHint\""));
        assertTrue(html.contains("id=\"generalConversationDesc\""));
        assertEquals(0, count(html, "model-history-row"), "对话区不提供会话级历史模式");
        assertTrue(html.contains("placeholder=\"12（默认）\""), "历史窗口占位提示应为实际缺省 12");
        assertFalse(html.contains("general.conversation.historyModeDesc"), "不再有不随模式变化的通用说明");
        int simpleAt = html.indexOf("<option value=\"\" data-i18n=\"general.conversation.historyModeFinal\"");
        int digestAt = html.indexOf("<option value=\"digest\"");
        int tieredAt = html.indexOf("<option value=\"tiered\"");
        int fullAt = html.indexOf("<option value=\"full\"");
        assertTrue(simpleAt >= 0 && simpleAt < digestAt && digestAt < tieredAt && tieredAt < fullAt,
                "下拉按从简到繁排列：精简 → 摘要 → 分层 → 完整（与 HistoryMode 常量顺序一致）");

        String general = read(STATIC_DIR.resolve("js/settings/settings-general.js"));
        assertTrue(general.contains("historyMode: $('#generalHistoryMode').val() || null"));
        assertTrue(general.contains("$('#generalHistoryMode').val("));
        assertTrue(general.contains("Object.prototype.hasOwnProperty.call(HISTORY_MODE_HINT_KEYS, historyMode) ? historyMode : ''"),
                "读到不在选项里的值（simple、旧的 final）显示为精简，不能显示空白");
        assertFalse(general.contains("'final'"), "前端不再特判旧名 final");
        assertTrue(general.contains("$('#generalSessionWindowSize').prop('disabled', !finalMode)"));
        for (String key : I18N_KEYS) {
            if (key.endsWith("Desc")) {
                assertTrue(general.contains("'" + key + "'"), "联动脚本应引用 " + key);
            }
        }

        String history = read(STATIC_DIR.resolve("js/chat/chat-history.js"));
        assertFalse(history.contains("historyMode"), "对话区不再读写会话级历史模式");
    }

    @Test
    @DisplayName("语言包完整：22 个语言包都有历史模式的全部文案，历史窗口占位提示为 12")
    void i18nComplete() throws IOException {
        File[] files = STATIC_DIR.resolve("i18n").toFile().listFiles((d, n) -> n.endsWith(".json"));
        assertNotNull(files);
        assertEquals(22, files.length);
        for (File f : files) {
            ONode node = ONode.ofJson(read(f.toPath()));
            for (String key : I18N_KEYS) {
                assertTrue(node.hasKey(key) && node.get(key).getString().trim().isEmpty() == false,
                        f.getName() + " 缺少 " + key);
            }
            assertTrue(node.get("general.conversation.historyWindowSizePlaceholder").getString().startsWith("12"),
                    f.getName());
            if ("en.json".equals(f.getName())) {
                //模式名跟代码名 simple 对应，不再照 final 直译
                assertTrue(node.get("general.conversation.historyModeFinal").getString().startsWith("Simple"));
                assertFalse(node.get("general.conversation.historyModeDigestDesc").getString().contains("than final"));
                assertFalse(node.get("general.conversation.descNonFinal").getString().contains("final mode"));
            }
            assertFalse(node.hasKey("general.conversation.historyModeDesc"), f.getName() + " 残留通用说明");
            assertFalse(node.hasKey("toolbar.historyMode"), f.getName() + " 残留会话级文案");
            assertFalse(node.hasKey("toolbar.history.auto"), f.getName() + " 残留会话级文案");
        }
    }

    private static String read(Path path) throws IOException {
        return new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
    }

    private static int count(String text, String part) {
        int n = 0;
        for (int i = text.indexOf(part); i >= 0; i = text.indexOf(part, i + part.length())) {
            n++;
        }
        return n;
    }
}

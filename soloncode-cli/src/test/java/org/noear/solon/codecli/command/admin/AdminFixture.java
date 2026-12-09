package org.noear.solon.codecli.command.admin;

import org.noear.solon.ai.harness.HarnessEngine;
import org.noear.solon.ai.harness.command.CommandDispatcher;
import org.noear.solon.ai.harness.command.ParsedCommand;
import org.noear.solon.ai.harness.input.HarnessInput;
import org.noear.solon.ai.harness.input.InputOrigin;
import org.noear.solon.ai.harness.input.InputOutcome;
import org.noear.solon.codecli.config.AgentSettings;
import org.noear.solon.codecli.session.SessionManager;
import org.noear.solon.codecli.workspace.WorkspaceContext;
import org.noear.solon.codecli.workspace.WorkspaceMeta;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * 管理命令测试夹具：临时用户目录 + 多个真实引擎/工作区（不启动 Solon 容器）。
 */
class AdminFixture implements AutoCloseable {
    static final InputOrigin WEB = InputOrigin.channel("web");
    static final InputOrigin WECHAT = InputOrigin.of("WeChat", "u-1", null, null);

    final Path home;
    private final String oldHome;
    private final String oldDir;
    final List<WorkspaceContext> all = new ArrayList<>();
    private final List<Ws> opened = new ArrayList<>();

    static final class Ws {
        final Path dir;
        final AgentSettings settings;
        final HarnessEngine engine;
        final ConfigExtension extension;
        final WorkspaceContext context;

        Ws(Path dir, AgentSettings settings, HarnessEngine engine, ConfigExtension extension, WorkspaceContext context) {
            this.dir = dir;
            this.settings = settings;
            this.engine = engine;
            this.extension = extension;
            this.context = context;
        }

        /**
         * 走引擎的命令分发（与真实入口同一条路径：停用拦截、会话拦截、执行、回执）
         */
        String run(String text, InputOrigin origin) throws Exception {
            HarnessInput input = HarnessInput.of(null, text).origin(origin).locale(Locale.ENGLISH);
            InputOutcome outcome = CommandDispatcher.dispatch(engine, input, ParsedCommand.parse(text));
            if (outcome == null) {
                return null;
            }
            String out = outcome.getCommandOutput();
            return out == null ? "" : out;
        }

        String run(String text) throws Exception {
            return run(text, WEB);
        }
    }

    AdminFixture(Path tmp) throws Exception {
        this.home = Files.createDirectories(tmp.resolve("home"));
        this.oldHome = System.getProperty("user.home");
        this.oldDir = System.getProperty("user.dir");
        System.setProperty("user.home", home.toString());
        System.setProperty("user.dir", Files.createDirectories(tmp.resolve("launch")).toString());
    }

    Ws open(Path dir, String id) throws Exception {
        Files.createDirectories(dir);
        String path = dir.toString();

        AgentSettings settings = AgentSettings.loadForWorkspace(path);

        ConfigExtension extension = new ConfigExtension(() -> all);
        HarnessEngine engine = HarnessEngine.of(path, ".soloncode/")
                .sessionProvider(new SessionManager(path))
                .extensionAdd(extension)
                .build();

        WorkspaceContext context = new WorkspaceContext(
                new WorkspaceMeta(id, id, path, System.currentTimeMillis(), false),
                engine, null, null, null, null, null, settings);
        extension.bindContext(context);
        all.add(context);

        Ws ws = new Ws(dir, settings, engine, extension, context);
        opened.add(ws);
        return ws;
    }

    String globalJson() throws Exception {
        Path file = home.resolve(".soloncode").resolve("settings.json");
        return Files.exists(file) ? new String(Files.readAllBytes(file), "UTF-8") : "";
    }

    static String localJson(Ws ws) throws Exception {
        Path file = ws.dir.resolve(".soloncode").resolve("settings.json");
        return Files.exists(file) ? new String(Files.readAllBytes(file), "UTF-8") : "";
    }

    @Override
    public void close() throws Exception {
        for (Ws ws : opened) {
            try {
                ws.engine.shutdown();
            } catch (Throwable ignored) {
            }
        }
        if (oldHome != null) {
            System.setProperty("user.home", oldHome);
        }
        if (oldDir != null) {
            System.setProperty("user.dir", oldDir);
        }
    }

    static void deleteRecursively(Path root) {
        if (root == null || Files.exists(root) == false) {
            return;
        }
        try {
            Files.walk(root).sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (Exception ignored) {
                }
            });
        } catch (Exception ignored) {
        }
    }
}

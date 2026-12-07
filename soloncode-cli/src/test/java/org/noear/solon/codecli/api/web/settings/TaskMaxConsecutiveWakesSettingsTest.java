package org.noear.solon.codecli.api.web.settings;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.noear.snack4.ONode;
import org.noear.solon.ai.harness.HarnessEngine;
import org.noear.solon.codecli.config.entity.GeneralGroupDo;
import org.noear.solon.codecli.session.SessionManager;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 「通用 - 功能开关 - 后台任务连续自动唤醒上限」（general.taskMaxConsecutiveWakes）全链路测试。
 *
 * <p>语义：后台子任务完成后会话空闲时，引擎会自动开「任务通知轮」；连续自动开轮达到上限后
 * 不再自动开，结果留到用户下一次输入时送达；用户输入清零计数。默认 3，0 或不填 = 不限。</p>
 *
 * <p>链路：实体默认值 → 构建期 {@code Builder#taskMaxConsecutiveWakes} → 保存时归一 →
 * 运行期 {@code engine.setTaskMaxConsecutiveWakes} 热下发（不可变引擎与并发数同样抛错，
 * 由 applyGeneralToEngine 记入 warnings）→ 前端读写 → 22 个语言包。</p>
 */
public class TaskMaxConsecutiveWakesSettingsTest {

    private static final String[] I18N_KEYS = {
            "general.features.taskMaxWakes",
            "general.features.taskMaxWakesPlaceholder",
            "general.features.taskMaxWakesDesc",
            "general.features.taskMaxWakesInvalid"
    };

    @TempDir
    Path tempDir;

    private HarnessEngine newEngine(boolean runtimeMutable, int wakes) throws Exception {
        Path workspace = Files.createDirectories(tempDir.resolve("ws"));
        return HarnessEngine.of(workspace.toString(), ".soloncode/")
                .sessionProvider(new SessionManager(workspace.toString()))
                .runtimeMutable(runtimeMutable)
                .taskMaxConsecutiveWakes(wakes)
                .build();
    }

    @Test
    @DisplayName("实体：默认 3；旧配置里没有该键时绑定后仍为 3")
    void entityDefaultsToThree() {
        assertEquals(3, new GeneralGroupDo().getTaskMaxConsecutiveWakes());

        GeneralGroupDo legacy = new GeneralGroupDo();
        ONode.ofJson("{\"subagentEnabled\":true}").bindTo(legacy);
        assertEquals(3, legacy.getTaskMaxConsecutiveWakes(), "缺键时保持默认 3");

        GeneralGroupDo unlimited = new GeneralGroupDo();
        ONode.ofJson("{\"taskMaxConsecutiveWakes\":0}").bindTo(unlimited);
        assertEquals(0, unlimited.getTaskMaxConsecutiveWakes(), "显式 0 = 不限，必须能保存下来");
    }

    @Test
    @DisplayName("归一：0 保持不限，负数归 0（不限），正数原样")
    void normalize() {
        assertEquals(0, WebSettingsController.normalizeTaskMaxConsecutiveWakes(0));
        assertEquals(0, WebSettingsController.normalizeTaskMaxConsecutiveWakes(-1));
        assertEquals(0, WebSettingsController.normalizeTaskMaxConsecutiveWakes(Integer.MIN_VALUE));
        assertEquals(3, WebSettingsController.normalizeTaskMaxConsecutiveWakes(3));
        assertEquals(10, WebSettingsController.normalizeTaskMaxConsecutiveWakes(10));
    }

    @Test
    @DisplayName("运行期：保存后热下发到引擎（3 → 0 不限 → 5；负数按不限下发）")
    void applyToEngineAtRuntime() throws Exception {
        HarnessEngine engine = newEngine(true, 3);
        assertEquals(3, engine.getTaskTalent().getMaxConsecutiveWakes(), "构建期传入的默认 3");

        GeneralGroupDo g = new GeneralGroupDo();
        g.setTaskMaxConsecutiveWakes(0);
        WebSettingsController.applyTaskMaxConsecutiveWakes(engine, g);
        assertEquals(0, engine.getTaskTalent().getMaxConsecutiveWakes(), "留空/0 → 不限");

        g.setTaskMaxConsecutiveWakes(5);
        WebSettingsController.applyTaskMaxConsecutiveWakes(engine, g);
        assertEquals(5, engine.getTaskTalent().getMaxConsecutiveWakes());

        g.setTaskMaxConsecutiveWakes(-2);
        WebSettingsController.applyTaskMaxConsecutiveWakes(engine, g);
        assertEquals(0, engine.getTaskTalent().getMaxConsecutiveWakes(), "负数（手改配置）按不限下发，不抛错");
    }

    @Test
    @DisplayName("不可变引擎（SERVER）：与并发数同样被 assertMutable 拒绝，值保持构建期")
    void immutableEngineRejectsLikeConcurrency() throws Exception {
        HarnessEngine engine = newEngine(false, 3);

        GeneralGroupDo g = new GeneralGroupDo();
        g.setTaskMaxConsecutiveWakes(0);
        assertThrows(IllegalStateException.class, () -> WebSettingsController.applyTaskMaxConsecutiveWakes(engine, g));
        assertThrows(IllegalStateException.class, () -> engine.setSubagentDefaultConcurrency(1),
                "参照项并发数的行为一致");
        assertEquals(3, engine.getTaskTalent().getMaxConsecutiveWakes());
    }

    @Test
    @DisplayName("接线：构建期带上、保存时归一并热下发到所有工作区引擎")
    void wiring() throws IOException {
        String manager = javaSource("workspace/WorkspaceManager.java");
        assertTrue(manager.contains(".taskMaxConsecutiveWakes(Math.max(0, wsSettings.getGeneral().getTaskMaxConsecutiveWakes()))"),
                "启动构建引擎时必须带上该值，否则重启后回落为不限");

        String controller = javaSource("api/web/settings/WebSettingsController.java");
        int applyStart = controller.indexOf("private void applyGeneralToEngine(");
        int applyEnd = controller.indexOf("private void applyPermissionToEngine(");
        assertTrue(applyStart > 0 && applyEnd > applyStart);
        String applyBody = controller.substring(applyStart, applyEnd);
        assertTrue(applyBody.contains("applyTaskMaxConsecutiveWakes(engine, g);"),
                "applyGeneralToEngine 必须热下发（它被 applyGeneralToAllEngines 用于所有已加载工作区）");
        assertTrue(applyBody.indexOf("applyTaskMaxConsecutiveWakes(engine, g);")
                        > applyBody.indexOf("engine.setSubagentDefaultConcurrency("),
                "与并发数放在同一 try 块，不可变引擎抛错时统一记入 warnings");
        assertTrue(controller.contains("g.setTaskMaxConsecutiveWakes(normalizeTaskMaxConsecutiveWakes(g.getTaskMaxConsecutiveWakes()));"),
                "保存时必须归一（负数 → 0）");
        assertTrue(controller.contains("tmp.get(\"taskMaxConsecutiveWakes\").isNull()"),
                "接口传 null（不填）也要按 0 = 不限处理");

        String settings = javaSource("config/AgentSettings.java");
        assertTrue(settings.contains("target.setTaskMaxConsecutiveWakes(source.getTaskMaxConsecutiveWakes());"),
                "copyGeneral 必须带上，否则其它工作区 reloadInPlace 后拿不到新值");
    }

    @Test
    @DisplayName("前端：放在「功能开关」卡 Subagent 开关下方；留空提交 0，非法输入拒绝保存；0 照实回显")
    void frontend() throws IOException {
        String html = resourceText("/static/web.html");
        int features = html.indexOf("data-i18n=\"general.features.title\"");
        int subagent = html.indexOf("id=\"generalSubagentEnabled\"");
        int input = html.indexOf("id=\"generalTaskMaxConsecutiveWakes\"");
        int manager = html.indexOf("id=\"generalManagerEnabled\"");
        assertTrue(features > 0 && subagent > features && input > subagent && manager > input,
                "输入框必须在「功能开关」卡内、Subagent 开关与 Manage 开关之间");
        assertTrue(html.contains("data-i18n-placeholder=\"general.features.taskMaxWakesPlaceholder\""));
        assertTrue(html.contains("data-i18n=\"general.features.taskMaxWakesDesc\""));

        String js = resourceText("/static/js/app-settings-general.js");
        assertTrue(js.contains("taskMaxConsecutiveWakes: wakesRaw ? parseInt(wakesRaw, 10) : 0"),
                "留空必须提交 0（不限）");
        assertTrue(js.contains("if (wakesRaw && !/^\\d+$/.test(wakesRaw))"),
                "与并发数同样：非法（负数/非数字）拒绝保存");
        assertTrue(js.contains("I18n.t('general.features.taskMaxWakesInvalid')"));
        assertTrue(js.contains("d.taskMaxConsecutiveWakes != null ? String(d.taskMaxConsecutiveWakes) : ''"),
                "0 照实回显为 0，不与「留空 = 默认 3」的占位符混淆");
    }

    @Test
    @DisplayName("i18n：22 个语言包都有 4 个新键")
    void i18nComplete() throws IOException {
        File dir = new File("src/main/resources/static/i18n");
        File[] files = dir.listFiles((d, n) -> n.endsWith(".json"));
        assertTrue(files != null && files.length == 22, "i18n 语言包数量应为 22");
        for (File f : files) {
            String txt = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            ONode.ofJson(txt);
            for (String key : I18N_KEYS) {
                assertTrue(txt.contains("\"" + key + "\""), f.getName() + " 缺少键: " + key);
            }
        }

        String zh = resourceText("/static/i18n/zh-CN.json");
        assertTrue(zh.contains("\"general.features.taskMaxWakesPlaceholder\": \"3（默认），0 或留空为不限制\""));
    }

    /** 读主源码（java 文件不在 classpath，按 user.dir 相对定位） */
    private String javaSource(String relative) throws IOException {
        Path p = Paths.get("src/main/java/org/noear/solon/codecli", relative);
        if (!Files.exists(p)) {
            throw new IOException("source not found: " + p.toAbsolutePath());
        }
        return new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
    }

    private String resourceText(String path) throws IOException {
        try (InputStream in = TaskMaxConsecutiveWakesSettingsTest.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new IOException("resource not found: " + path);
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}

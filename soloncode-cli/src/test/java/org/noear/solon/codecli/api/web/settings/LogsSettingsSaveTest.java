package org.noear.solon.codecli.api.web.settings;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.LoggerContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.noear.solon.codecli.config.AgentSettings;
import org.noear.solon.codecli.config.entity.GeneralGroupDo;
import org.noear.solon.core.handle.Result;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 「日志与诊断」保存接口 /web/settings/logs/save 的局部更新语义。
 *
 * <p>只改 logLevel / logFileMaxSize / logMaxHistory；请求里没有的键不动；null 或空串回到默认；
 * 任一项不合法整单拒绝、不写盘。通用设置的其它字段一律不碰。</p>
 */
public class LogsSettingsSaveTest {

    @TempDir
    Path tempDir;

    private AgentSettings settings;
    private WebSettingsController controller;
    private int saveCount;
    private int reloadOthersCount;
    private Level oldRootLevel;

    @BeforeEach
    void setUp() {
        oldRootLevel = rootLevel();

        settings = new AgentSettings();
        GeneralGroupDo g = settings.getGeneral();
        g.setLogLevel("INFO");
        // 初始值故意取非默认：没传的键若被错误地重置为默认，断言才能看出来
        g.setLogFileMaxSize("20MB");
        g.setLogMaxHistory(14);
        // 通用里的其它字段：保存日志后必须原样保留
        g.setSandboxMode(true);
        g.setSessionWindowSize(20);
        g.setProxyHost("127.0.0.1");
        g.setTaskMaxConsecutiveWakes(5);

        // 只用到当前工作区的 settings；不写真实 settings.json、不碰其它工作区：只计数
        controller = new WebSettingsController(null) {
            @Override
            protected AgentSettings settings() {
                return settings;
            }

            @Override
            protected File currentLogDir() {
                return tempDir.resolve("ws-logs").toFile();
            }

            @Override
            protected void saveSettings() {
                saveCount++;
            }

            @Override
            protected void reloadOtherWorkspaces() {
                reloadOthersCount++;
            }
        };
    }

    @AfterEach
    void tearDown() {
        loggerContext().getLogger(Logger.ROOT_LOGGER_NAME).setLevel(oldRootLevel);
    }

    @Test
    @DisplayName("只传日志级别：只改级别，另两项与通用的其它字段都不动；写盘并通知其它工作区")
    void partialUpdateOnlyTouchesGivenKey() {
        Result<Map<String, Object>> r = controller.logsSave("{\"logLevel\":\"warn\"}");
        assertEquals(200, r.getCode(), r.getDescription());

        GeneralGroupDo g = settings.getGeneral();
        assertEquals("WARN", g.getLogLevel(), "归一为大写");
        assertEquals("20MB", g.getLogFileMaxSize());
        assertEquals(14, g.getLogMaxHistory());

        assertTrue(g.isSandboxMode());
        assertEquals(20, g.getSessionWindowSize());
        assertEquals("127.0.0.1", g.getProxyHost());
        assertEquals(5, g.getTaskMaxConsecutiveWakes());

        assertEquals(1, saveCount);
        assertEquals(1, reloadOthersCount, "general 是公用配置，其它工作区要重读，否则旧值会被它们写回");

        assertEquals("WARN", r.getData().get("logLevel"));
        assertEquals("20MB", r.getData().get("logFileMaxSize"));
        assertEquals(14, r.getData().get("logMaxHistory"));

        assertEquals(Level.WARN, rootLevel(), "日志级别立即生效");
    }

    @Test
    @DisplayName("三项都传：按值保存；null 与空串回到默认 INFO / 10MB / 7")
    void fullUpdateAndResetToDefaults() {
        Result<Map<String, Object>> r = controller.logsSave(
                "{\"logLevel\":\"DEBUG\",\"logFileMaxSize\":\" 20 MB \",\"logMaxHistory\":\"30\"}");
        assertEquals(200, r.getCode(), r.getDescription());
        assertEquals("DEBUG", settings.getGeneral().getLogLevel());
        assertEquals("20 MB", settings.getGeneral().getLogFileMaxSize(), "去掉首尾空白");
        assertEquals(30, settings.getGeneral().getLogMaxHistory());

        r = controller.logsSave("{\"logLevel\":null,\"logFileMaxSize\":\"\",\"logMaxHistory\":null}");
        assertEquals(200, r.getCode(), r.getDescription());
        assertEquals(WebSettingsController.DEFAULT_LOG_LEVEL, settings.getGeneral().getLogLevel());
        assertEquals(WebSettingsController.DEFAULT_LOG_FILE_MAX_SIZE, settings.getGeneral().getLogFileMaxSize());
        assertEquals(WebSettingsController.DEFAULT_LOG_MAX_HISTORY, settings.getGeneral().getLogMaxHistory());

        // 天数传数字也可以
        r = controller.logsSave("{\"logMaxHistory\":21}");
        assertEquals(200, r.getCode(), r.getDescription());
        assertEquals(21, settings.getGeneral().getLogMaxHistory());
    }

    @Test
    @DisplayName("任一项不合法：整单拒绝，内存不改、不写盘")
    void invalidRejectsWholeRequest() {
        String[] bad = {
                "{\"logLevel\":\"VERBOSE\"}",
                "{\"logLevel\":\"WARN\",\"logFileMaxSize\":\"10.5MB\"}",
                "{\"logLevel\":\"WARN\",\"logFileMaxSize\":\"abc\"}",
                "{\"logLevel\":\"WARN\",\"logFileMaxSize\":\"0MB\"}",
                "{\"logLevel\":\"WARN\",\"logMaxHistory\":\"0\"}",
                "{\"logLevel\":\"WARN\",\"logMaxHistory\":\"-3\"}",
                "{\"logLevel\":\"WARN\",\"logMaxHistory\":\"7d\"}",
                "[]"
        };
        for (String body : bad) {
            Result<Map<String, Object>> r = controller.logsSave(body);
            assertFalse(r.getCode() == 200, "应拒绝: " + body);
            assertEquals("INFO", settings.getGeneral().getLogLevel(), "拒绝时级别不能被半截改动: " + body);
            assertEquals("20MB", settings.getGeneral().getLogFileMaxSize(), body);
            assertEquals(14, settings.getGeneral().getLogMaxHistory(), body);
        }
        assertEquals(0, saveCount);
        assertEquals(0, reloadOthersCount);
    }

    @Test
    @DisplayName("归一：级别大小写不限；大小须能被 logback 解析且大于 0；天数须为正整数")
    void normalize() {
        assertEquals("TRACE", WebSettingsController.normalizeLogLevel("trace"));
        assertEquals("ERROR", WebSettingsController.normalizeLogLevel(" Error "));
        assertEquals("INFO", WebSettingsController.normalizeLogLevel(""));
        assertNull(WebSettingsController.normalizeLogLevel("OFF"), "OFF/ALL 不在下拉选项里，不接受");

        assertEquals("512KB", WebSettingsController.normalizeLogFileMaxSize("512KB"));
        assertEquals("1gb", WebSettingsController.normalizeLogFileMaxSize("1gb"));
        assertEquals("10MB", WebSettingsController.normalizeLogFileMaxSize(null));
        assertNull(WebSettingsController.normalizeLogFileMaxSize("10 TB"));

        assertEquals(1, WebSettingsController.normalizeLogMaxHistory("1"));
        assertEquals(7, WebSettingsController.normalizeLogMaxHistory(" "));
        assertNull(WebSettingsController.normalizeLogMaxHistory("1.5"));
        assertNull(WebSettingsController.normalizeLogMaxHistory("123456"), "超长数字不接受，避免溢出");
    }

    @Test
    @DisplayName("日志目录接口：返回绝对路径，只计算不创建；与「打开日志目录」用同一个目录")
    void logsDir() throws IOException {
        File expected = tempDir.resolve("ws-logs").toFile();
        Result<String> r = controller.logsDir();
        assertEquals(200, r.getCode(), r.getDescription());
        assertEquals(expected.getAbsolutePath(), r.getData());
        assertFalse(expected.exists(), "取路径不应创建目录");

        String src = javaSource("api/web/settings/WebSettingsController.java");
        int open = src.indexOf("public Result logsOpen()");
        int openEnd = src.indexOf("public Result<Map<String, Object>> logsSave(");
        assertTrue(open > 0 && openEnd > open);
        assertTrue(src.substring(open, openEnd).contains("File dir = currentLogDir();"), "打开与展示必须是同一个目录");
    }

    @Test
    @DisplayName("通用保存不再改日志：入参里的日志键在绑定前移除，也不再在通用保存里重建日志")
    void generalSaveIgnoresLogKeys() throws IOException {
        String src = javaSource("api/web/settings/WebSettingsController.java");
        int start = src.indexOf("public Result generalSave(");
        int end = src.indexOf("private static String sanitizeFontFamily(");
        assertTrue(start > 0 && end > start);
        String body = src.substring(start, end);

        int removeLevel = body.indexOf("tmp.remove(\"logLevel\");");
        int bind = body.indexOf("tmp.bindTo(settings().getGeneral());");
        assertTrue(removeLevel > 0 && bind > removeLevel, "必须在 bindTo 之前移除");
        assertTrue(body.contains("tmp.remove(\"logFileMaxSize\");"));
        assertTrue(body.contains("tmp.remove(\"logMaxHistory\");"));
        assertFalse(body.contains("syncLogPropertiesToCfg("), "通用保存不再同步日志配置");
        assertFalse(body.contains("WorkspaceLogRouter.rebuildAll()"), "通用保存不再重建日志 appender");

        int applyStart = src.indexOf("private void applyGeneralToEngine(");
        int applyEnd = src.indexOf("private void applyPermissionToEngine(");
        assertFalse(src.substring(applyStart, applyEnd).contains("setLevel("), "日志级别是进程级的，不按引擎应用");

        assertTrue(src.contains("applyLogSettings(settings().getGeneral(), warnings);"),
                "从磁盘重新加载且 general 有变化时，日志配置要单独应用一次");
    }

    private static LoggerContext loggerContext() {
        return (LoggerContext) LoggerFactory.getILoggerFactory();
    }

    private static Level rootLevel() {
        return loggerContext().getLogger(Logger.ROOT_LOGGER_NAME).getLevel();
    }

    private String javaSource(String relative) throws IOException {
        Path p = Paths.get("src/main/java/org/noear/solon/codecli", relative);
        return new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
    }
}

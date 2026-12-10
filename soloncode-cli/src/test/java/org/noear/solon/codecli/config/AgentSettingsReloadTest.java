package org.noear.solon.codecli.config;

import org.junit.jupiter.api.*;
import org.noear.solon.codecli.config.entity.GeneralGroupDo;
import org.noear.solon.codecli.config.entity.ModelDo;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * AgentSettings.reloadInPlace / copyFrom 单元测试。
 */
public class AgentSettingsReloadTest {

    private Path tempHome;
    private Path tempDir;
    private String originalUserHome;
    private String originalUserDir;

    @BeforeEach
    void setUp() throws Exception {
        tempHome = Files.createTempDirectory("soloncode-settings-home-");
        tempDir = Files.createTempDirectory("soloncode-settings-dir-");
        originalUserHome = System.getProperty("user.home");
        originalUserDir = System.getProperty("user.dir");
        System.setProperty("user.home", tempHome.toString());
        System.setProperty("user.dir", tempDir.toString());
    }

    @AfterEach
    void tearDown() throws Exception {
        if (originalUserHome != null) {
            System.setProperty("user.home", originalUserHome);
        }
        if (originalUserDir != null) {
            System.setProperty("user.dir", originalUserDir);
        }
        deleteRecursively(tempHome);
        deleteRecursively(tempDir);
    }

    @Test
    @DisplayName("reloadInPlace 从全局 settings.json 更新现有实例")
    void reloadInPlace_updatesExistingInstance() throws Exception {
        Path settingsDir = tempHome.resolve(".soloncode");
        Files.createDirectories(settingsDir);
        Files.write(settingsDir.resolve("settings.json"), (
                "{\n" +
                        "  \"defaultModel\": \"m1\",\n" +
                        "  \"general\": { \"sandboxMode\": true, \"logLevel\": \"DEBUG\" },\n" +
                        "  \"models\": {\n" +
                        "    \"m1\": { \"name\": \"m1\", \"model\": \"gpt-x\", \"apiUrl\": \"http://localhost\", \"enabled\": true }\n" +
                        "  }\n" +
                        "}"
        ).getBytes(StandardCharsets.UTF_8));

        AgentSettings settings = new AgentSettings();
        settings.getGeneral().setSandboxMode(false);
        settings.setDefaultModel("old");

        boolean changed = settings.reloadInPlace();
        assertTrue(changed);
        assertEquals("m1", settings.getDefaultModel());
        assertEquals(Boolean.TRUE, settings.getGeneral().isSandboxMode());
        assertEquals("DEBUG", settings.getGeneral().getLogLevel());
        assertTrue(settings.getModels().containsKey("m1"));
        assertEquals("gpt-x", settings.getModels().get("m1").getModel());

        // 二次 reload 无变化
        assertFalse(settings.reloadInPlace());
    }

    @Test
    @DisplayName("reloadInPlace 带上历史模式（手改 settings.json 后重载生效，删掉后回到未设置）")
    void reloadInPlace_copiesHistoryMode() throws Exception {
        Path settingsDir = tempHome.resolve(".soloncode");
        Files.createDirectories(settingsDir);
        Path file = settingsDir.resolve("settings.json");
        Files.write(file, "{ \"general\": { \"historyMode\": \"tiered\" } }".getBytes(StandardCharsets.UTF_8));

        AgentSettings settings = new AgentSettings();
        settings.reloadInPlace();
        assertEquals("tiered", settings.getGeneral().getHistoryMode());

        Files.write(file, "{ \"general\": { } }".getBytes(StandardCharsets.UTF_8));
        settings.reloadInPlace();
        assertNull(settings.getGeneral().getHistoryMode());
    }

    @Test
    @DisplayName("reloadInPlace 带上文件排除规则（放行/追加/.gitignore）；旧字段 filerShowHidden 照常加载")
    void reloadInPlace_copiesFilerSettings() throws Exception {
        Path settingsDir = tempHome.resolve(".soloncode");
        Files.createDirectories(settingsDir);
        Path file = settingsDir.resolve("settings.json");
        Files.write(file, ("{ \"general\": { \"filerAllowDirs\": [\"venv\"], \"filerExtraDirs\": [\"out\"],"
                + " \"filerShowHidden\": true, \"filerRespectGitignore\": false } }").getBytes(StandardCharsets.UTF_8));

        AgentSettings settings = new AgentSettings();
        assertTrue(settings.reloadInPlace());
        assertEquals(Collections.singletonList("venv"), settings.getGeneral().getFilerAllowDirs());
        assertEquals(Collections.singletonList("out"), settings.getGeneral().getFilerExtraDirs());
        assertFalse(settings.getGeneral().isFilerRespectGitignore(), "copyGeneral 漏字段时重启后会变回默认");

        Files.write(file, "{ \"general\": { } }".getBytes(StandardCharsets.UTF_8));
        settings.reloadInPlace();
        assertTrue(settings.getGeneral().isFilerRespectGitignore(), "缺省遵守 .gitignore");
        assertTrue(settings.getGeneral().getFilerAllowDirs().isEmpty());
    }

    @Test
    @DisplayName("reloadInPlace 带上后台任务连续自动唤醒上限（0 = 不限能保留；删掉键后回到默认 3）")
    void reloadInPlace_copiesTaskMaxConsecutiveWakes() throws Exception {
        Path settingsDir = tempHome.resolve(".soloncode");
        Files.createDirectories(settingsDir);
        Path file = settingsDir.resolve("settings.json");
        Files.write(file, "{ \"general\": { \"taskMaxConsecutiveWakes\": 0 } }".getBytes(StandardCharsets.UTF_8));

        AgentSettings settings = new AgentSettings();
        assertEquals(3, settings.getGeneral().getTaskMaxConsecutiveWakes(), "新装默认 3");
        assertTrue(settings.reloadInPlace());
        assertEquals(0, settings.getGeneral().getTaskMaxConsecutiveWakes(), "copyGeneral 漏字段时其它工作区拿不到新值");

        Files.write(file, "{ \"general\": { } }".getBytes(StandardCharsets.UTF_8));
        settings.reloadInPlace();
        assertEquals(3, settings.getGeneral().getTaskMaxConsecutiveWakes(), "旧配置没有该键时为 3");
    }

    @Test
    @DisplayName("reloadInPlace 保持 final 字段对象引用不变")
    void reloadInPlace_keepsFinalGroupIdentity() throws Exception {
        Path settingsDir = tempHome.resolve(".soloncode");
        Files.createDirectories(settingsDir);
        Files.write(settingsDir.resolve("settings.json"), (
                "{ \"general\": { \"sessionWindowSize\": 30 }, \"permission\": { \"disallowedTools\": [\"bash\"] } }"
        ).getBytes(StandardCharsets.UTF_8));

        AgentSettings settings = new AgentSettings();
        Object generalRef = settings.getGeneral();
        Object permissionRef = settings.getPermission();
        Object loopRef = settings.getLoop();

        assertTrue(settings.reloadInPlace());
        assertSame(generalRef, settings.getGeneral());
        assertSame(permissionRef, settings.getPermission());
        assertSame(loopRef, settings.getLoop());
        assertEquals(30, settings.getGeneral().getSessionWindowSize());
        assertTrue(settings.getPermission().getDisallowedTools().contains("bash"));
    }

    @Test
    @DisplayName("copyFrom 替换 Map 并保留目标 Map 实例")
    void copyFrom_replacesMapsInPlace() {
        AgentSettings target = new AgentSettings();
        AgentSettings source = new AgentSettings();
        ModelDo model = new ModelDo();
        model.setName("n1");
        model.setModel("m-a");
        source.getModels().put("n1", model);
        source.setDefaultModel("n1");

        Object modelsRef = target.getModels();
        target.copyFrom(source);

        assertSame(modelsRef, target.getModels());
        assertEquals(1, target.getModels().size());
        assertEquals("n1", target.getDefaultModel());
    }

    @Test
    @DisplayName("reloadInPlace 读盘/解析失败时不覆盖内存")
    void reloadInPlace_corruptJson_doesNotMutate() throws Exception {
        Path settingsDir = tempHome.resolve(".soloncode");
        Files.createDirectories(settingsDir);
        Files.write(settingsDir.resolve("settings.json"),
                "{ not-valid-json".getBytes(StandardCharsets.UTF_8));

        AgentSettings settings = new AgentSettings();
        settings.setDefaultModel("keep-me");
        settings.getGeneral().setLogLevel("INFO");
        settings.getGeneral().setSandboxMode(true);
        ModelDo model = new ModelDo();
        model.setName("alive");
        model.setModel("alive-model");
        settings.getModels().put("alive", model);

        IllegalStateException ex = assertThrows(IllegalStateException.class, settings::reloadInPlace);
        assertTrue(ex.getMessage().contains("Failed to load settings from disk"));

        // 内存保持不变
        assertEquals("keep-me", settings.getDefaultModel());
        assertEquals("INFO", settings.getGeneral().getLogLevel());
        assertEquals(Boolean.TRUE, settings.getGeneral().isSandboxMode());
        assertTrue(settings.getModels().containsKey("alive"));
        assertEquals(1, settings.getModels().size());
    }

    @Test
    @DisplayName("copyFrom 复制 general 的全部字段（新增字段忘了复制会失败）")
    void copyFrom_copiesEveryGeneralField() throws Exception {
        AgentSettings source = new AgentSettings();
        GeneralGroupDo general = source.getGeneral();
        List<Field> fields = new ArrayList<>();
        for (Field f : GeneralGroupDo.class.getDeclaredFields()) {
            if (Modifier.isStatic(f.getModifiers())) {
                continue;
            }
            f.setAccessible(true);
            f.set(general, nonDefaultValue(f, f.get(general)));
            fields.add(f);
        }
        assertFalse(fields.isEmpty());

        AgentSettings target = new AgentSettings();
        target.copyFrom(source);

        for (Field f : fields) {
            assertEquals(f.get(general), f.get(target.getGeneral()), "copyGeneral 漏了字段: " + f.getName());
        }
    }

    private static Object nonDefaultValue(Field f, Object current) {
        Class<?> t = f.getType();
        if (t == boolean.class || t == Boolean.class) {
            return current == null || !((Boolean) current);
        }
        if (t == int.class || t == Integer.class) {
            return current == null ? 7 : ((Integer) current) + 7;
        }
        if (t == long.class || t == Long.class) {
            return current == null ? 7L : ((Long) current) + 7L;
        }
        if (t == double.class || t == Double.class) {
            return current == null ? 1.25d : ((Double) current) + 0.25d;
        }
        if (t == String.class) {
            return "x-" + f.getName();
        }
        if (List.class.isAssignableFrom(t)) {
            List<String> list = new ArrayList<>();
            list.add("x-" + f.getName());
            return list;
        }
        throw new AssertionError("请为新类型字段补充测试取值: " + f.getName() + " " + t);
    }

    @Test
    @DisplayName("copyFrom 能把 general/loop 的 null 字段真正清空")
    void copyFrom_clearsNullableFields() {
        AgentSettings target = new AgentSettings();
        target.getGeneral().setWebAuthUser("user");
        target.getGeneral().setWebAuthPass("pass");
        target.getGeneral().setLogLevel("DEBUG");
        target.getGeneral().setSessionWindowSize(50);
        target.getGeneral().setActiveSkin("eyecare");
        target.getLoop().setBudgetWarningPercent(80);
        target.getLoop().setValidatorEnabled(false);
        target.setDefaultModel("old");

        AgentSettings source = new AgentSettings();
        // source 全部保持 null / 默认空
        source.setDefaultModel(null);

        target.copyFrom(source);

        assertNull(target.getGeneral().getWebAuthUser());
        assertNull(target.getGeneral().getWebAuthPass());
        assertNull(target.getGeneral().getLogLevel());
        assertEquals(12, target.getGeneral().getSessionWindowSize());
        assertNull(target.getGeneral().getActiveSkin());
        assertNull(target.getLoop().getBudgetWarningPercent());
        assertNull(target.getLoop().getValidatorEnabled());
        assertNull(target.getDefaultModel());
    }

    @Test
    @DisplayName("reloadInPlace 本地 settings 覆盖全局")
    void reloadInPlace_localOverridesGlobal() throws Exception {
        Path globalDir = tempHome.resolve(".soloncode");
        Path localDir = tempDir.resolve(".soloncode");
        Files.createDirectories(globalDir);
        Files.createDirectories(localDir);

        Files.write(globalDir.resolve("settings.json"), (
                "{\n" +
                        "  \"defaultModel\": \"global-m\",\n" +
                        "  \"general\": { \"logLevel\": \"INFO\", \"sessionWindowSize\": 10 },\n" +
                        "  \"models\": {\n" +
                        "    \"global-m\": { \"name\": \"global-m\", \"model\": \"g\", \"apiUrl\": \"http://g\" },\n" +
                        "    \"shared\": { \"name\": \"shared\", \"model\": \"from-global\", \"apiUrl\": \"http://g\" }\n" +
                        "  }\n" +
                        "}"
        ).getBytes(StandardCharsets.UTF_8));

        Files.write(localDir.resolve("settings.json"), (
                "{\n" +
                        "  \"defaultModel\": \"local-m\",\n" +
                        "  \"general\": { \"logLevel\": \"ERROR\" },\n" +
                        "  \"models\": {\n" +
                        "    \"local-m\": { \"name\": \"local-m\", \"model\": \"l\", \"apiUrl\": \"http://l\" },\n" +
                        "    \"shared\": { \"name\": \"shared\", \"model\": \"from-local\", \"apiUrl\": \"http://l\" }\n" +
                        "  }\n" +
                        "}"
        ).getBytes(StandardCharsets.UTF_8));

        AgentSettings settings = new AgentSettings();
        assertTrue(settings.reloadInPlace());

        assertEquals("local-m", settings.getDefaultModel());
        assertEquals("ERROR", settings.getGeneral().getLogLevel());
        // local 未写 sessionWindowSize 时，bindTo 不会清掉 global 已绑定值（load 路径仍是叠加 bind）
        assertEquals(10, settings.getGeneral().getSessionWindowSize());
        assertTrue(settings.getModels().containsKey("global-m"));
        assertTrue(settings.getModels().containsKey("local-m"));
        assertEquals("from-local", settings.getModels().get("shared").getModel());
    }

    @Test
    @DisplayName("旧版 general.maxTurns / autoRethink / compressionThresholdMessages 照常加载、被忽略，保存时不再写回")
    void legacyMaxTurnsFieldsIgnored() throws Exception {
        Path globalDir = tempHome.resolve(".soloncode");
        Files.createDirectories(globalDir);
        Files.write(globalDir.resolve("settings.json"),
                ("{ \"general\": { \"maxTurns\": 20, \"autoRethink\": true, \"compressionThresholdMessages\": 100, "
                        + "\"sessionWindowSize\": 9 } }").getBytes(StandardCharsets.UTF_8));

        AgentSettings settings = new AgentSettings();
        assertTrue(settings.reloadInPlace());
        assertEquals(9, settings.getGeneral().getSessionWindowSize(), "其它字段不受影响");

        String saved = settings.getGlobalJson(true);
        assertFalse(saved.contains("maxTurns"), saved);
        assertFalse(saved.contains("autoRethink"), saved);
        assertFalse(saved.contains("compressionThresholdMessages"), saved);
    }

    @Test
    @DisplayName("loadFromFile 失败时仍宽松返回空对象（启动路径）")
    void loadFromFile_corruptJson_returnsEmpty() throws Exception {
        Path settingsDir = tempHome.resolve(".soloncode");
        Files.createDirectories(settingsDir);
        Files.write(settingsDir.resolve("settings.json"),
                "{ broken".getBytes(StandardCharsets.UTF_8));

        AgentSettings loaded = AgentSettings.loadFromFile();
        assertNotNull(loaded);
        assertNull(loaded.getDefaultModel());
        assertTrue(loaded.getModels().isEmpty());
    }
    
    @Test
    @DisplayName("fillRuntimeDefaults 只填充 null，不覆盖已有值")
    void fillRuntimeDefaults_fillsNullOnly() {
        AgentSettings settings = new AgentSettings();
        settings.getGeneral().setSandboxMode(false);
        settings.getGeneral().setSessionWindowSize(10);
    
        settings.fillRuntimeDefaults();
    
        assertEquals(Boolean.FALSE, settings.getGeneral().isSandboxMode());
        assertEquals(10, settings.getGeneral().getSessionWindowSize());
        assertNotNull(settings.getGeneral().isMemoryEnabled());
        assertNotNull(settings.getGoal().getBudgetWarningPercent());
    }
    
    @Test
    @DisplayName("reloadInPlace 对磁盘缺省字段回落默认，且不因仅缺省字段误报变更")
    void reloadInPlace_fillsDefaults_andStableFingerprint() throws Exception {
        Path settingsDir = tempHome.resolve(".soloncode");
        Files.createDirectories(settingsDir);
        Files.write(settingsDir.resolve("settings.json"), (
                "{ \"defaultModel\": \"m1\", \"models\": { \"m1\": { \"name\": \"m1\", \"model\": \"x\", \"apiUrl\": \"http://x\" } } }"
        ).getBytes(StandardCharsets.UTF_8));
    
        AgentSettings settings = new AgentSettings();
        assertTrue(settings.reloadInPlace());
        assertEquals("m1", settings.getDefaultModel());
        // 磁盘未写 sessionWindowSize → 回落默认
        assertEquals(12, settings.getGeneral().getSessionWindowSize());
        assertNotNull(settings.getGeneral().isSandboxMode());
    
        // 内存已是“磁盘 + 默认”，再次 reload 应无变化
        assertFalse(settings.reloadInPlace());
    }

    @Test
    @DisplayName("旧版 mcpEnabled=false 迁成禁用 mcp（只加不减、不重复）；lspEnabled 已去掉，不再迁移")
    void legacyFeatureSwitches_migrateToDisallowedTools() throws Exception {
        Path settingsDir = tempHome.resolve(".soloncode");
        Files.createDirectories(settingsDir);
        Files.write(settingsDir.resolve("settings.json"), (
                "{ \"general\": { \"mcpEnabled\": false, \"lspEnabled\": false },"
                        + " \"permission\": { \"disallowedTools\": [\"bash\", \"mcp\"] } }"
        ).getBytes(StandardCharsets.UTF_8));

        AgentSettings settings = new AgentSettings();
        assertTrue(settings.reloadInPlace());

        List<String> disallowed = settings.getPermission().getDisallowedTools();
        assertTrue(disallowed.contains("bash"));
        assertEquals(1, disallowed.stream().filter("mcp"::equals).count());
        assertFalse(disallowed.contains("lsp"));
        assertEquals(2, disallowed.size());
    }

    @Test
    @DisplayName("旧版开关为 true 或没写时不迁移")
    void legacyFeatureSwitches_onOrMissing_noMigration() throws Exception {
        Path settingsDir = tempHome.resolve(".soloncode");
        Files.createDirectories(settingsDir);
        Files.write(settingsDir.resolve("settings.json"),
                "{ \"general\": { \"mcpEnabled\": true } }".getBytes(StandardCharsets.UTF_8));

        AgentSettings settings = new AgentSettings();
        settings.reloadInPlace();
        assertTrue(settings.getPermission().getDisallowedTools().isEmpty());
    }

    @Test
    @DisplayName("迁移后保存不再写回旧开关，禁用项留在工具权限里；旧的 lspEnabled / lspServers 一并丢弃")
    void legacyFeatureSwitches_notWrittenBack() throws Exception {
        Path settingsDir = tempHome.resolve(".soloncode");
        Files.createDirectories(settingsDir);
        Path file = settingsDir.resolve("settings.json");
        Files.write(file, ("{ \"general\": { \"mcpEnabled\": false, \"lspEnabled\": false },"
                + " \"lspServers\": { \"java\": { \"command\": [\"jdtls\"], \"extensions\": [\".java\"] } } }")
                .getBytes(StandardCharsets.UTF_8));

        AgentSettings settings = new AgentSettings();
        settings.reloadInPlace();
        settings.saveToFile();

        String saved = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        assertFalse(saved.contains("lspEnabled"));
        assertFalse(saved.contains("mcpEnabled"));
        assertFalse(saved.contains("lspServers"));
        assertFalse(saved.contains("jdtls"));

        AgentSettings reloaded = new AgentSettings();
        reloaded.reloadInPlace();
        assertTrue(reloaded.getPermission().getDisallowedTools().contains("mcp"));
        assertFalse(reloaded.getPermission().getDisallowedTools().contains("lsp"));
    }

    private static void deleteRecursively(Path root) throws Exception {
        if (root == null || !Files.exists(root)) {
            return;
        }
        Files.walk(root)
                .sorted(Comparator.reverseOrder())
                .forEach(p -> {
                    try {
                        Files.deleteIfExists(p);
                    } catch (Exception ignored) {
                    }
                });
    }
}

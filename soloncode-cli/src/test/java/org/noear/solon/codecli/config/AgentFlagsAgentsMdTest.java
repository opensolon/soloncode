package org.noear.solon.codecli.config;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.noear.solon.ai.chat.prompt.Prompt;
import org.noear.solon.ai.harness.agent.ProjectRulesSource;
import org.noear.solon.ai.harness.agent.ProjectRulesTalent;
import org.noear.solon.ai.mount.source.FileMountSource;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Comparator;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.*;

/**
 * soloncode 的 AGENTS.md 契约：
 *
 * <ul>
 *   <li>用户级 {@code ~/.soloncode/AGENTS.md}（{@link AgentFlags#getUserAgentsMdSource()}）登记给引擎，
 *   排在项目各层（工作区根 {@code AGENTS.md} 等）之前；</li>
 *   <li>工作区的 {@code .soloncode/AGENTS.md} 已取消：不再加载，只在存在时供启动告警
 *   （{@link AgentFlags#getLegacyWorkspaceAgentsMd(String)}）；</li>
 *   <li>工作区部分跟随引擎的工作区来源，不受进程启动目录（user.dir）影响；用户目录下没有 .soloncode 时不报错。</li>
 * </ul>
 */
public class AgentFlagsAgentsMdTest {

    private Path tempHome;
    private Path workspaceA;
    private Path workspaceB;
    private Path startupDir;
    private String originalUserHome;
    private String originalUserDir;

    @BeforeEach
    void setUp() throws Exception {
        tempHome = Files.createTempDirectory("soloncode-agents-home-");
        workspaceA = Files.createTempDirectory("soloncode-agents-ws-a-");
        workspaceB = Files.createTempDirectory("soloncode-agents-ws-b-");
        startupDir = Files.createTempDirectory("soloncode-agents-startup-");
        originalUserHome = System.getProperty("user.home");
        originalUserDir = System.getProperty("user.dir");
        System.setProperty("user.home", tempHome.toString());
        // 进程启动目录指向一个无关目录，用于验证工作区解析不依赖 user.dir
        System.setProperty("user.dir", startupDir.toString());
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
        deleteRecursively(workspaceA);
        deleteRecursively(workspaceB);
        deleteRecursively(startupDir);
    }

    @Test
    void expandsLiteralHomePath() {
        assertEquals(tempHome.toString(), AgentFlags.expandHomePath("~"));
        assertEquals(tempHome.resolve("project").toString(), AgentFlags.expandHomePath("~/project"));
        assertEquals("/tmp/project", AgentFlags.expandHomePath("/tmp/project"));
    }

    @Test
    void userSourceIsUnderUserHarnessHome() {
        ProjectRulesSource source = AgentFlags.getUserAgentsMdSource();

        assertEquals("~/" + AgentFlags.getHarnessHome() + AgentFlags.NAME_AGENTS_MD, source.getPath());
    }

    @Test
    void userLevelComesBeforeWorkspaceRoot() throws Exception {
        writeHarnessAgentsMd(tempHome, "# user home agents");
        write(workspaceA.resolve(AgentFlags.NAME_AGENTS_MD), "# workspace A root agents");

        String ins = instructionOf(workspaceA);

        int user = ins.indexOf("# user home agents");
        int root = ins.indexOf("# workspace A root agents");
        assertTrue(user >= 0 && root > user, "用户级 → 工作区根: " + ins);
    }

    @Test
    void workspaceHarnessHomeAgentsMdIsNoLongerLoaded() throws Exception {
        writeHarnessAgentsMd(workspaceA, "# workspace A tool agents");
        write(workspaceA.resolve(AgentFlags.NAME_AGENTS_MD), "# workspace A root agents");

        String ins = instructionOf(workspaceA);
        assertTrue(ins.contains("# workspace A root agents"), ins);
        assertFalse(ins.contains("# workspace A tool agents"), "工作区 .soloncode/AGENTS.md 已取消: " + ins);

        assertEquals(workspaceA.resolve(AgentFlags.getHarnessHome()).resolve(AgentFlags.NAME_AGENTS_MD),
                AgentFlags.getLegacyWorkspaceAgentsMd(workspaceA.toString()), "存在时供启动告警");
        assertNull(AgentFlags.getLegacyWorkspaceAgentsMd(workspaceB.toString()));
        assertNull(AgentFlags.getLegacyWorkspaceAgentsMd(""));
    }

    @Test
    void userLevelAppliesWhenWorkspaceHasNone() throws Exception {
        writeHarnessAgentsMd(tempHome, "# user home agents");

        assertTrue(instructionOf(workspaceA).contains("# user home agents"));
    }

    @Test
    void nothingWhenNeitherExistsAndMissingUserDirIsFine() throws Exception {
        // 用户目录下连 .soloncode 都没有
        assertFalse(Files.exists(tempHome.resolve(AgentFlags.getHarnessHome())));

        assertNull(instructionOf(workspaceA));
    }

    @Test
    void ignoresStartupDir() throws Exception {
        write(startupDir.resolve(AgentFlags.NAME_AGENTS_MD), "# startup agents");

        assertNull(instructionOf(workspaceB), "工作区来源跟随引擎，不读启动目录");
    }

    @Test
    void differentWorkspacesLoadTheirOwn() throws Exception {
        write(workspaceA.resolve(AgentFlags.NAME_AGENTS_MD), "# workspace A agents");
        write(workspaceB.resolve(AgentFlags.NAME_AGENTS_MD), "# workspace B agents");

        String a = instructionOf(workspaceA);
        String b = instructionOf(workspaceB);
        assertTrue(a.contains("# workspace A agents") && a.contains("# workspace B agents") == false, a);
        assertTrue(b.contains("# workspace B agents") && b.contains("# workspace A agents") == false, b);
    }

    /** 按 soloncode 的登记方式构建项目规范才能，取本轮注入的规范段 */
    private static String instructionOf(Path workspace) {
        ProjectRulesTalent talent = new ProjectRulesTalent(FileMountSource.of(workspace), workspace.toString(),
                Collections.singletonList(AgentFlags.getUserAgentsMdSource()), ProjectRulesTalent.DEFAULT_MAX_BYTES);
        Prompt prompt = Prompt.of("x");
        prompt.locale(Locale.ENGLISH);
        return talent.getInstruction(prompt);
    }

    private static void writeHarnessAgentsMd(Path baseDir, String content) throws Exception {
        write(baseDir.resolve(AgentFlags.getHarnessHome()).resolve(AgentFlags.NAME_AGENTS_MD), content);
    }

    private static void write(Path file, String content) throws Exception {
        Files.createDirectories(file.getParent());
        Files.write(file, content.getBytes(StandardCharsets.UTF_8));
    }

    private static void deleteRecursively(Path root) throws Exception {
        if (root == null || !Files.exists(root)) {
            return;
        }
        Files.walk(root)
                .sorted(Comparator.reverseOrder())
                .forEach(p -> {
                    try {
                        Files.delete(p);
                    } catch (Exception ignore) {
                        // 清理失败不影响断言
                    }
                });
    }
}

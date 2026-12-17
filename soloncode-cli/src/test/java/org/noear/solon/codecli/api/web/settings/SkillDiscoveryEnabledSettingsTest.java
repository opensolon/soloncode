package org.noear.solon.codecli.api.web.settings;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.noear.snack4.ONode;
import org.noear.solon.ai.chat.prompt.Prompt;
import org.noear.solon.ai.harness.HarnessEngine;
import org.noear.solon.ai.mount.Mount;
import org.noear.solon.ai.mount.MountType;
import org.noear.solon.ai.mount.source.FileMountSource;
import org.noear.solon.ai.talents.cli.SkillTalent;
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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 「通用 - 功能开关 - 技能自动发现」（general.skillDiscoveryEnabled）全链路测试。
 *
 * <p>语义：开启（默认）时未选择技能 = 全部可用技能都提供给模型；关闭后只有会话选中或智能体声明的技能才提供，
 * 未选择时不加载技能清单与技能工具。</p>
 *
 * <p>链路：实体默认值 → copyGeneral → 构建期与保存时下发到 {@code SkillTalent#discoveryEnabled}
 * → 前端读写与选择器文案 → 22 个语言包。</p>
 */
public class SkillDiscoveryEnabledSettingsTest {

    private static final String[] I18N_KEYS = {
            "general.features.skillAutoName",
            "general.features.skillAutoDesc",
            "chatcap.clearSelection"
    };

    @TempDir
    Path tempDir;

    @Test
    @DisplayName("实体：默认开启；旧配置里没有该键时绑定后仍开启；显式 false 能保存下来")
    void entityDefaultsToOn() {
        assertTrue(new GeneralGroupDo().isSkillDiscoveryEnabled());

        GeneralGroupDo legacy = new GeneralGroupDo();
        ONode.ofJson("{\"hitlEnabled\":false}").bindTo(legacy);
        assertTrue(legacy.isSkillDiscoveryEnabled(), "缺键时保持默认开启（升级不改变行为）");

        GeneralGroupDo off = new GeneralGroupDo();
        ONode.ofJson("{\"skillDiscoveryEnabled\":false}").bindTo(off);
        assertFalse(off.isSkillDiscoveryEnabled());
    }

    @Test
    @DisplayName("引擎：关闭后未选择时不列清单（技能工具仍在，用户点名的技能能加载），再打开恢复（热切换）")
    void engineSwitch() throws Exception {
        Path workspace = Files.createDirectories(tempDir.resolve("ws"));
        Path skills = Files.createDirectories(tempDir.resolve("skills"));
        Path skillDir = Files.createDirectories(skills.resolve("demo-skill"));
        Files.write(skillDir.resolve("SKILL.md"),
                "---\nname: demo-skill\ndescription: demo\n---\nbody\n".getBytes(StandardCharsets.UTF_8));

        HarnessEngine engine = HarnessEngine.of(workspace.toString(), ".soloncode/")
                .sessionProvider(new SessionManager(workspace.toString()))
                .skillDiscoveryEnabled(true)
                .build();
        engine.addMount(Mount.builder().alias("@test-skills").type(MountType.SKILLS)
                .source(FileMountSource.of(skills.toString(), true)).build());
        engine.getSkillCatalog().refresh();

        SkillTalent talent = engine.getSkillTalent();
        assertTrue(talent.isDiscoveryEnabled(), "引擎缺省开启");

        Prompt prompt = Prompt.of("hi");
        String on = talent.getInstruction(prompt);
        assertNotNull(on, "开启时未选择 = 全部可用技能");
        assertTrue(on.contains("demo-skill"));

        engine.setSkillDiscoveryEnabled(false);
        assertNull(talent.getInstruction(prompt), "关闭后未选择时不出现技能清单");
        assertNotNull(talent.getTools(prompt), "关闭的是发现：技能工具仍在，用户点名的技能能加载");
        assertNull(talent.getInstruction(Prompt.of("用 $demo-skill 处理")), "$ 只是普通文字，不另出指令");
        assertFalse(talent.skill("demo-skill", null, null).isError(), "用户点名的技能照样能加载");

        engine.setSkillDiscoveryEnabled(true);
        assertNotNull(talent.getInstruction(prompt), "重新打开后恢复");
    }

    @Test
    @DisplayName("后端：copyGeneral、构建期与保存时都下发")
    void backendWiring() throws IOException {
        String settings = javaSource("config/AgentSettings.java");
        assertTrue(settings.contains("target.setSkillDiscoveryEnabled(source.isSkillDiscoveryEnabled());"),
                "copyGeneral 必须带上，否则其它工作区 reloadInPlace 后拿不到新值");

        // 走引擎的 Builder / setter（受 runtimeMutable 锁约束），不要绕过引擎直接改 SkillTalent
        String manager = javaSource("workspace/WorkspaceManager.java");
        assertTrue(manager.contains(".skillDiscoveryEnabled(wsSettings.getGeneral().isSkillDiscoveryEnabled())"),
                "构建引擎时必须下发");
        assertFalse(manager.contains("getSkillTalent().discoveryEnabled("), "不得绕过引擎直接改 SkillTalent");

        String controller = javaSource("api/web/settings/WebSettingsController.java");
        assertTrue(controller.contains("engine.setSkillDiscoveryEnabled(g.isSkillDiscoveryEnabled());"),
                "保存通用设置时必须热下发");
        assertFalse(controller.contains("getSkillTalent().discoveryEnabled("), "不得绕过引擎直接改 SkillTalent");
    }

    @Test
    @DisplayName("前端：功能开关卡里的开关、读写、启动时同步，以及选择器清空按钮文案")
    void frontend() throws IOException {
        String html = resourceText("/static/web.html");
        String bootstrap = resourceText("/static/js/core/web-bootstrap.js");
        int features = html.indexOf("data-i18n=\"general.features.title\"");
        int toggle = html.indexOf("id=\"generalSkillDiscoveryEnabled\"");
        int loop = html.indexOf("id=\"generalLoopEnabled\"");
        assertTrue(features > 0 && toggle > features && loop > toggle, "开关必须在「功能开关」卡内、Loop 开关之前");
        assertTrue(html.contains("data-i18n=\"general.features.skillAutoName\""));
        assertTrue(html.contains("data-i18n=\"general.features.skillAutoDesc\""));
        assertTrue(bootstrap.contains("window.skillDiscoveryEnabled = resp.data.skillDiscoveryEnabled !== false;"),
                "页面启动时必须同步开关状态，否则未打开过设置页时选择器文案不对");

        String js = resourceText("/static/js/settings/settings-general.js");
        assertTrue(js.contains("$('#generalSkillDiscoveryEnabled').prop('checked', d.skillDiscoveryEnabled !== false);"),
                "缺键按开启回显");
        assertTrue(js.contains("skillDiscoveryEnabled: $('#generalSkillDiscoveryEnabled').is(':checked'),"));
        assertTrue(js.contains("window.skillDiscoveryEnabled = bodyObj.skillDiscoveryEnabled;"), "保存后同步给选择器");

        String cap = resourceText("/static/js/chat/chat-capabilities.js");
        assertTrue(cap.contains("field === 'skills' && window.skillDiscoveryEnabled === false"),
                "只有技能、且关闭自动发现时才改成「清空选择」");
        assertTrue(cap.contains("document.addEventListener('soloncode:skill-auto-discovery', renderAll);"),
                "切换开关后选择器文案要跟着重绘");
    }

    @Test
    @DisplayName("i18n：22 个语言包都有 3 个新键")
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
        assertTrue(zh.contains("\"general.features.skillAutoName\": \"Skill 技能自动发现\""));
        assertTrue(zh.contains("\"chatcap.clearSelection\": \"清空选择\""));
        assertEquals(1, count(zh, "\"general.features.skillAutoName\""), "键不能重复");
    }

    private static int count(String text, String needle) {
        int n = 0;
        for (int i = text.indexOf(needle); i >= 0; i = text.indexOf(needle, i + 1)) {
            n++;
        }
        return n;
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
        try (InputStream in = SkillDiscoveryEnabledSettingsTest.class.getResourceAsStream(path)) {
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

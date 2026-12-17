package org.noear.solon.codecli.api.web.settings;

import org.junit.jupiter.api.Test;
import org.noear.snack4.ONode;
import org.noear.solon.codecli.config.AgentSettings;
import org.noear.solon.codecli.config.entity.ModelDo;
import org.noear.solon.codecli.config.entity.ProviderDo;
import org.noear.solon.codecli.model.discovery.ModelInfo;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 大模型设置页纯逻辑：密钥只写、供应商模型继承连接字段、同步不覆盖用户值、总览分组
 */
public class LlmSettingsSupportTest {
    private static final String SECRET = "sk-abcdefghijklmnop1234";

    @Test
    void maskSecretHidesMiddle() {
        assertEquals("", LlmSettingsSupport.maskSecret(null));
        assertEquals("", LlmSettingsSupport.maskSecret(""));
        assertEquals("****", LlmSettingsSupport.maskSecret("12345678"));
        assertEquals("sk-a****1234", LlmSettingsSupport.maskSecret(SECRET));
    }

    @Test
    void blankOrPreviewKeepsStoredKey() {
        assertEquals(SECRET, LlmSettingsSupport.keepSecret(null, SECRET));
        assertEquals(SECRET, LlmSettingsSupport.keepSecret("  ", SECRET));
        assertEquals(SECRET, LlmSettingsSupport.keepSecret("sk-a****1234", SECRET));
        assertEquals("sk-new", LlmSettingsSupport.keepSecret("sk-new", SECRET));
        assertNull(LlmSettingsSupport.keepSecret("", null));
    }

    @Test
    void onlySensitiveHeadersAreMaskedAndRestored() {
        Map<String, String> stored = new LinkedHashMap<>();
        stored.put("Authorization", "Bearer " + SECRET);
        stored.put("x-opencode-session", "session-1");

        Map<String, String> masked = LlmSettingsSupport.maskHeaders(stored);
        assertNotEquals(stored.get("Authorization"), masked.get("Authorization"));
        assertFalse(masked.get("Authorization").contains("abcdefghijklmnop"));
        assertEquals("session-1", masked.get("x-opencode-session"));

        // 原样提交脱敏值 -> 还原为原值；被删掉的头就是删除
        Map<String, String> submitted = new LinkedHashMap<>(masked);
        submitted.remove("x-opencode-session");
        Map<String, String> kept = LlmSettingsSupport.keepHeaders(submitted, stored);
        assertEquals("Bearer " + SECRET, kept.get("Authorization"));
        assertFalse(kept.containsKey("x-opencode-session"));

        // 改了值 -> 用新值
        submitted.put("Authorization", "Bearer other");
        assertEquals("Bearer other", LlmSettingsSupport.keepHeaders(submitted, stored).get("Authorization"));
    }

    @Test
    void syncDoesNotOverrideUserContextLength() {
        // 用户在模型编辑页设过 64k，供应商目录给 128k：保持不变
        assertEquals(0, LlmSettingsSupport.syncedContextLength(64000, 128000, null));
        // 未设置时补上目录值
        assertEquals(128000, LlmSettingsSupport.syncedContextLength(0, 128000, null));
        // 用户本次在供应商表单里显式改过：采用
        assertEquals(256000, LlmSettingsSupport.syncedContextLength(64000, 128000, 256000L));
        assertEquals(0, LlmSettingsSupport.syncedContextLength(256000, 128000, 256000L));
    }

    @Test
    void providerModelsInheritConnection() {
        ProviderDo p = provider("ds", true);
        ModelDo m = new ModelDo();
        m.setApiUrl("http://changed");
        m.setApiKey("changed");
        LlmSettingsSupport.inheritConnection(m, p);
        assertEquals(p.getApiUrl(), m.getApiUrl());
        assertEquals(SECRET, m.getApiKey());
        assertEquals("anthropic", m.getStandard());
    }

    @Test
    void overviewGroupsByProviderAndHidesKeys() {
        AgentSettings settings = new AgentSettings();
        settings.getProviders().put("ds", provider("ds", true));
        settings.getProviders().put("off", provider("off", false));

        settings.getModels().put("ds-a", model("ds-a", "a", "ds", true));
        settings.getModels().put("ds-b", model("ds-b", "b", "ds", false)); // 未勾选：不显示但计入关联数
        ModelDo offModel = model("off-c", "c", "off", true);
        offModel.setVisibled(false); // 供应商停用时同步会把其下模型 visibled 置 false
        settings.getModels().put("off-c", offModel);
        settings.getModels().put("local", model("local", "qwen", null, true));
        settings.getModels().put("orphan", model("orphan", "x", "gone", true)); // 供应商已不存在：归入直连
        ModelDo switchedOff = model("local-off", "q", null, true);
        switchedOff.setEnabled(false);
        settings.getModels().put("local-off", switchedOff);
        settings.setDefaultModel("ds-a");

        Map<String, Object> data = LlmSettingsSupport.buildOverview(settings);
        assertEquals("ds-a", data.get("defaultModel"));

        List<Map<String, Object>> providers = cast(data.get("providers"));
        assertEquals(Arrays.asList("ds", "off"), Arrays.asList(providers.get(0).get("name"), providers.get(1).get("name")));

        Map<String, Object> ds = providers.get(0);
        assertEquals(true, ds.get("keyConfigured"));
        assertEquals(2, ds.get("linkedCount"));
        List<Map<String, Object>> dsModels = cast(ds.get("models"));
        assertEquals(1, dsModels.size());
        assertEquals(true, dsModels.get(0).get("isDefault"));

        Map<String, Object> off = providers.get(1);
        assertEquals(false, off.get("enabled"));
        assertEquals(1, ((List<?>) off.get("models")).size(), "停用供应商的模型仍在总览里，只是折叠显示");

        List<Map<String, Object>> direct = cast(data.get("direct"));
        assertEquals(Arrays.asList("local", "local-off", "orphan"),
                Arrays.asList(direct.get(0).get("name"), direct.get(1).get("name"), direct.get(2).get("name")));

        // 停用供应商下的模型：自身开关仍是开，但不可用
        Map<String, Object> offC = cast(providers.get(1).get("models")).get(0);
        assertEquals(true, offC.get("enabled"));
        assertEquals(false, offC.get("providerEnabled"));
        assertEquals(false, offC.get("active"));
        assertEquals(false, direct.get(1).get("active"), "模型开关关闭即不可用");

        // 计数只算已加入的模型（未勾选的 ds-b 不算）
        @SuppressWarnings("unchecked")
        Map<String, Object> counts = (Map<String, Object>) data.get("counts");
        assertEquals(5, counts.get("all"));
        assertEquals(3, counts.get("enabled"));
        assertEquals(2, counts.get("disabled"));
        assertEquals(true, data.get("defaultActive"));

        // 默认模型不可用时给出信号
        settings.setDefaultModel("off-c");
        assertEquals(false, LlmSettingsSupport.buildOverview(settings).get("defaultActive"));

        String json = ONode.serialize(data);
        assertFalse(json.contains(SECRET), "总览不得包含明文密钥");
        assertFalse(json.contains("abcdefghijklmnop"));
    }

    @Test
    void presetsAreLoaded() {
        List<Map<String, Object>> presets = LlmProviderPresets.load();
        assertTrue(presets.size() >= 6);
        for (Map<String, Object> p : presets) {
            assertNotNull(p.get("name"));
            assertTrue(String.valueOf(p.get("apiUrl")).startsWith("http"), String.valueOf(p));
        }
    }

    private static ProviderDo provider(String name, boolean enabled) {
        ProviderDo p = new ProviderDo();
        p.setName(name);
        p.setStandard("anthropic");
        p.setApiUrl("https://api.example.com/" + name);
        p.setApiKey(SECRET);
        p.setEnabled(enabled);
        ModelInfo mi = new ModelInfo();
        mi.setId("a");
        mi.setSelected(true);
        p.getModels().add(mi);
        return p;
    }

    private static ModelDo model(String name, String id, String provider, boolean selected) {
        ModelDo m = new ModelDo();
        m.setName(name);
        m.setModel(id);
        m.setApiUrl("https://api.example.com");
        m.setApiKey(SECRET);
        m.setProvider(provider);
        m.setSelected(selected);
        return m;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> cast(Object o) {
        return (List<Map<String, Object>>) o;
    }
}

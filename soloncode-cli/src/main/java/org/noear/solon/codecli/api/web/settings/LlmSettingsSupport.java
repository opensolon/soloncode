package org.noear.solon.codecli.api.web.settings;

import org.noear.solon.codecli.config.AgentSettings;
import org.noear.solon.codecli.config.entity.ModelDo;
import org.noear.solon.codecli.config.entity.ProviderDo;
import org.noear.solon.codecli.model.discovery.ModelInfo;
import org.noear.solon.core.util.Assert;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 大模型设置页的纯逻辑：密钥只写（脱敏与回填）、供应商模型继承连接字段、模型页总览数据。
 *
 * <p>与请求上下文无关，便于单测；控制器只负责取设置、落盘与多工作区同步。</p>
 *
 * <p>密钥只写：读接口一律不返回明文 API 密钥，也不返回敏感请求头的明文值；
 * 写接口收到空值或脱敏预览值时沿用已保存的原值（编辑页不改密钥直接保存，不会把密钥清掉或写成预览串）。</p>
 */
final class LlmSettingsSupport {
    static final String MASK = "****";

    /**
     * 请求头名里出现这些片段视为敏感（如 Authorization、x-api-key、Cookie），读接口只给脱敏值
     */
    private static final String[] SENSITIVE_HEADER_PARTS = {"auth", "key", "token", "secret", "cookie", "password"};

    private LlmSettingsSupport() {
    }

    /**
     * 脱敏预览：空值返回空串；不超过 8 个字符全部隐藏；否则保留前 4 后 4。
     */
    static String maskSecret(String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        if (value.length() <= 8) {
            return MASK;
        }
        return value.substring(0, 4) + MASK + value.substring(value.length() - 4);
    }

    static boolean isSensitiveHeader(String name) {
        if (name == null) {
            return false;
        }
        String lower = name.toLowerCase(Locale.ROOT);
        for (String part : SENSITIVE_HEADER_PARTS) {
            if (lower.contains(part)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 请求头脱敏：敏感头只给预览值，其它原样（如 x-opencode-session 便于用户核对与编辑）。
     */
    static Map<String, String> maskHeaders(Map<String, String> headers) {
        Map<String, String> result = new LinkedHashMap<>();
        if (headers == null) {
            return result;
        }
        for (Map.Entry<String, String> e : headers.entrySet()) {
            result.put(e.getKey(), isSensitiveHeader(e.getKey()) ? maskSecret(e.getValue()) : e.getValue());
        }
        return result;
    }

    /**
     * 提交的密钥为空或等于已存密钥的预览值时，沿用已存密钥。
     */
    static String keepSecret(String submitted, String existing) {
        if (submitted == null || submitted.trim().isEmpty()) {
            return existing;
        }
        if (existing != null && submitted.equals(maskSecret(existing))) {
            return existing;
        }
        return submitted;
    }

    /**
     * 提交的请求头里，值等于已存同名头预览值的条目还原为原值；其它按提交为准（删掉的头即删除）。
     */
    static Map<String, String> keepHeaders(Map<String, String> submitted, Map<String, String> existing) {
        Map<String, String> result = new LinkedHashMap<>();
        if (submitted == null) {
            return result;
        }
        for (Map.Entry<String, String> e : submitted.entrySet()) {
            String value = e.getValue();
            String old = existing == null ? null : existing.get(e.getKey());
            if (old != null && value != null && value.equals(maskSecret(old)) && !value.equals(old)) {
                value = old;
            }
            result.put(e.getKey(), value);
        }
        return result;
    }

    /**
     * 供应商生成的模型：连接字段（接口规范、地址、密钥、请求头、作用域）一律以供应商为准。
     */
    static void inheritConnection(ModelDo target, ProviderDo provider) {
        target.setStandard(provider.getStandard());
        target.setApiUrl(provider.getApiUrl());
        target.setApiKey(provider.getApiKey());
        target.setHeaders(provider.getHeaders());
        target.setScope(provider.getScope());
    }

    /**
     * 已有模型同步时的上下文长度：用户在供应商表单里本次改过的（override）优先；
     * 否则只在模型尚未设置时补上，不覆盖用户在模型编辑页设置的值。
     *
     * @return 应写入的值；返回 0 表示保持不变
     */
    static long syncedContextLength(long current, long discovered, Long override) {
        if (override != null && override > 0) {
            return override == current ? 0 : override;
        }
        if (current <= 0 && discovered > 0) {
            return discovered;
        }
        return 0;
    }

    /**
     * 模型页总览：按供应商分组（含停用的供应商），不属于任何现存供应商的模型归入直连模型。
     * 不返回任何明文密钥。
     *
     * <p>只列出已加入（目录里勾选）的模型；未勾选的目录模型不计入任何数量，经「管理模型」进供应商表单勾选。
     * 每个模型给两个状态：{@code enabled} 是模型自己的开关，{@code active} 是最终是否可用
     * （模型开关开、且所属供应商启用），即是否出现在对话的模型选择器里。
     * {@code counts} 按 active 统计：enabled = 可用数，disabled = 不可用数，all = 总数。</p>
     */
    static Map<String, Object> buildOverview(AgentSettings settings) {
        String defaultModel = settings.getDefaultModel();
        Map<String, ProviderDo> providers = settings.getProviders();

        Map<String, List<Map<String, Object>>> grouped = new LinkedHashMap<>();
        Map<String, Integer> linkedCount = new LinkedHashMap<>();
        List<Map<String, Object>> direct = new ArrayList<>();
        int activeCount = 0;
        int allCount = 0;
        boolean defaultActive = false;

        for (Map.Entry<String, ModelDo> e : settings.getModels().entrySet()) {
            ModelDo m = e.getValue();
            String providerName = m.getProvider();
            boolean linked = Assert.isNotEmpty(providerName) && providers.containsKey(providerName);
            if (linked) {
                linkedCount.merge(providerName, 1, Integer::sum);
            }
            if (m.isSelected() == false) {
                continue;
            }
            boolean providerEnabled = linked == false || providers.get(providerName).isEnabled();
            Map<String, Object> item = modelItem(m, defaultModel, providerEnabled);
            allCount++;
            if (Boolean.TRUE.equals(item.get("active"))) {
                activeCount++;
                if (Boolean.TRUE.equals(item.get("isDefault"))) {
                    defaultActive = true;
                }
            }
            if (linked) {
                grouped.computeIfAbsent(providerName, k -> new ArrayList<>()).add(item);
            } else {
                direct.add(item);
            }
        }

        List<Map<String, Object>> providerList = new ArrayList<>();
        for (Map.Entry<String, ProviderDo> e : providers.entrySet()) {
            String name = e.getKey();
            ProviderDo p = e.getValue();
            List<Map<String, Object>> models = grouped.getOrDefault(name, new ArrayList<>());
            sortByName(models);

            int catalog = p.getModels() == null ? 0 : p.getModels().size();
            int selected = 0;
            if (p.getModels() != null) {
                for (ModelInfo mi : p.getModels()) {
                    if (mi.isSelected()) {
                        selected++;
                    }
                }
            }

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", name);
            item.put("standard", p.getStandard());
            item.put("apiUrl", p.getApiUrl());
            item.put("enabled", p.isEnabled());
            item.put("keyConfigured", Assert.isNotEmpty(p.getApiKey()));
            item.put("keyPreview", maskSecret(p.getApiKey()));
            item.put("catalogCount", catalog);
            item.put("selectedCount", selected);
            item.put("linkedCount", linkedCount.getOrDefault(name, 0));
            item.put("models", models);
            providerList.add(item);
        }
        sortByName(providerList);
        sortByName(direct);

        Map<String, Object> counts = new LinkedHashMap<>();
        counts.put("enabled", activeCount);
        counts.put("disabled", allCount - activeCount);
        counts.put("all", allCount);

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("defaultModel", defaultModel);
        // 默认模型已设置但当前不可用（被停用、所属供应商停用或已不在列表里）
        data.put("defaultActive", Assert.isEmpty(defaultModel) || defaultActive);
        data.put("counts", counts);
        data.put("providers", providerList);
        data.put("direct", direct);
        return data;
    }

    private static Map<String, Object> modelItem(ModelDo m, String defaultModel, boolean providerEnabled) {
        String name = m.getNameOrModel();
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("name", name);
        item.put("model", m.getModel());
        item.put("standard", m.getStandardOrProvider());
        item.put("apiUrl", m.getApiUrl());
        item.put("provider", m.getProvider());
        item.put("keyConfigured", Assert.isNotEmpty(m.getApiKey()));
        // 模型自身开关；active 为最终是否可用（visibled 由供应商启停同步，直连模型恒为 true）
        item.put("enabled", m.selfEnabled());
        item.put("providerEnabled", providerEnabled);
        item.put("active", m.isEnabled() && providerEnabled);
        item.put("contextLength", m.getContextLength());
        item.put("inputModalities", m.getInputModalities());
        item.put("isDefault", name != null && name.equals(defaultModel));
        return item;
    }

    private static void sortByName(List<Map<String, Object>> list) {
        list.sort(Comparator.comparing(m -> String.valueOf(m.get("name")), String.CASE_INSENSITIVE_ORDER));
    }
}

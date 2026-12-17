package org.noear.solon.codecli.api.web.settings;

import org.noear.snack4.ONode;
import org.noear.solon.ai.chat.ChatConfig;
import org.noear.solon.ai.chat.ChatModel;
import org.noear.solon.ai.harness.HarnessEngine;
import org.noear.solon.annotation.*;
import org.noear.solon.codecli.config.AgentFlags;
import org.noear.solon.codecli.config.AgentSettings;
import org.noear.solon.codecli.config.admin.ConfigAdminException;
import org.noear.solon.codecli.config.admin.ModelDoNormalizer;
import org.noear.solon.codecli.config.entity.ModelDo;
import org.noear.solon.codecli.config.entity.ProviderDo;
import org.noear.solon.codecli.model.discovery.ModelInfo;
import org.noear.solon.codecli.model.discovery.ModelModalities;
import org.noear.solon.codecli.model.discovery.ModelsAdapter;
import org.noear.solon.codecli.model.discovery.ModelsFetchException;
import org.noear.solon.codecli.model.discovery.ModelsFetchReason;
import org.noear.solon.codecli.model.discovery.ModelsHttp;
import org.noear.solon.codecli.workspace.WorkspaceManager;
import org.noear.solon.core.handle.Result;
import org.noear.solon.core.util.Assert;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;

/**
 *
 * @author noear 2026/7/23 created
 *
 */
public class LlmSettingController extends BaseSettingsController {
    /**
     * 日志记录器
     */
    private static final Logger LOG = LoggerFactory.getLogger(LlmSettingController.class);


    /**
     * 构造函数：支持自定义所有依赖。
     */
    public LlmSettingController(WorkspaceManager workspaceManager) {
        super(workspaceManager);
    }

    // ==================== 设置：LLM 模型管理 ====================

    /**
     * 获取所有模型配置列表（含启用状态，专供设置面板使用）
     */
    @Get
    @Mapping("/web/settings/llm/models")
    public Result<Map<String, Object>> llmModelsList() {
        Map<String, Object> data = new LinkedHashMap<>();

        List<Map> list = new ArrayList<>();
        for (ModelDo config : settings().getModels().values()) {
            if (config.isVisibled() && config.isSelected()) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("name", config.getNameOrModel());
                item.put("model", config.getModel());
                item.put("standard", config.getStandardOrProvider());
                item.put("apiUrl", config.getApiUrl());
                // 密钥只写：列表只告诉前端是否已配置，不返回明文
                item.put("keyConfigured", Assert.isNotEmpty(config.getApiKey()));
                item.put("contextLength", config.getContextLength());
                item.put("concurrency", config.getConcurrency());
                item.put("enabled", config.isEnabled());
                item.put("scope", config.getScope() != null ? config.getScope() : AgentFlags.SCOPE_USER);
                item.put("provider", config.getProvider());  // 所属供应商
                list.add(item);
            }
        }

        sortByName(list, "name");

        data.put("list", list);
        data.put("default", settings().getDefaultModel());

        return Result.succeed(data);
    }

    /**
     * 获取单个模型配置详情（用于编辑/复制时填充表单）
     */
    @Get
    @Mapping("/web/settings/llm/models/get")
    public Result<Map> llmModelsGet(@Param("name") String name) throws Exception {
        if (Assert.isEmpty(name)) {
            return Result.failure("name is required");
        }

        ModelDo config = null;
        for (ModelDo c : settings().getModels().values()) {
            if (name.equals(c.getNameOrModel())) {
                config = c;
                break;
            }
        }

        if (config == null) {
            return Result.failure("Model not found: " + name);
        }

        Map<String, Object> item = new LinkedHashMap<>();
        item.put("apiUrl", config.getApiUrl());
        item.put("model", config.getModel());
        item.put("name", config.getNameOrModel());
        // 密钥只写：只给是否已配置与脱敏预览；编辑时留空即沿用原密钥
        item.put("keyConfigured", Assert.isNotEmpty(config.getApiKey()));
        item.put("keyPreview", LlmSettingsSupport.maskSecret(config.getApiKey()));
        item.put("headers", LlmSettingsSupport.maskHeaders(config.getHeaders()));
        item.put("standard", config.getStandardOrProvider());
        item.put("scope", config.getScope() != null ? config.getScope() : AgentFlags.SCOPE_USER);
        item.put("provider", config.getProvider());  // 所属供应商
        // 供应商仍存在时，连接字段由供应商管理（编辑页只读，提交也不生效）
        item.put("providerManaged", config.getProvider() != null && settings().getProviders().containsKey(config.getProvider()));
        if (config.getTimeout() != null) {
            item.put("timeout", config.getTimeout().getSeconds() + "s");
        }
        if (config.getUserAgent() != null) {
            item.put("userAgent", config.getUserAgent());
        }
        if (config.getContextLength() > 0) {
            item.put("contextLength", String.valueOf(config.getContextLength()));
        }
        if (config.getConcurrency() > 0) {
            item.put("concurrency", config.getConcurrency());
        }
        if (config.getInputModalities() != null) {
            item.put("inputModalities", config.getInputModalities());
        }
        item.put("isDefault", settings().getDefaultModel() != null && settings().getDefaultModel().equals(config.getNameOrModel()));

        return Result.succeed(item);
    }

    /**
     * 测试模型连接 — 通过 ChatModel 发送一次真实请求，验证连接可用性。
     *
     * <p>编辑已有模型时表单不回显密钥：传 originalName 时，密钥留空（或为预览值）与脱敏请求头沿用该模型已存的值。</p>
     */
    @Post
    @Mapping("/web/settings/llm/models/fetch")
    public Result llmModelsFetch(String apiUrl, String apiKey, String standard, String model, @Param(value = "headers", required = false) String headersJson,
                                 @Param(value = "originalName", required = false) String originalName) {
        if (Assert.isEmpty(apiUrl)) {
            return Result.failure("apiUrl is required");
        }

        ModelDo stored = Assert.isEmpty(originalName) ? null : settings().getModels().get(originalName);
        Map<String, String> headers = Assert.isNotEmpty(headersJson) ? parseHeaders(ONode.ofJson(headersJson)) : new LinkedHashMap<>();
        if (stored != null) {
            apiKey = LlmSettingsSupport.keepSecret(apiKey, stored.getApiKey());
            headers = LlmSettingsSupport.keepHeaders(headers, stored.getHeaders());
        }

        try {
            long latency = testChat(apiUrl, apiKey, standard, model, headers);
            return Result.succeed("连接成功：模型服务可用（" + latency + " ms）");
        } catch (Exception e) {
            LOG.warn("[Settings] LLM test connection failed: {}", e.getMessage());
            return Result.failure("连接失败: " + e.getMessage());
        }
    }

    /**
     * 发一次真实对话请求，返回耗时（毫秒）；失败抛出原异常。
     */
    private long testChat(String apiUrl, String apiKey, String standard, String model, Map<String, String> headers) throws Exception {
        ChatModel.Builder builder = ChatModel.of(apiUrl)
                .apiKey(apiKey)
                .standard(standard)
                .model(model)
                .userAgent(settings().getGeneral().getUserAgent());
        if (headers != null && headers.isEmpty() == false) {
            builder.headerSet(headers);
        }
        ChatModel chatModel = builder.build();

        long start = System.currentTimeMillis();
        chatModel.prompt("hi").call();
        return System.currentTimeMillis() - start;
    }

    /**
     * 模型页总览：按供应商分组的模型、直连模型与默认模型（不含明文密钥）
     */
    @Get
    @Mapping("/web/settings/llm/overview")
    public Result<Map<String, Object>> llmOverview() {
        return Result.succeed(LlmSettingsSupport.buildOverview(settings()));
    }

    /**
     * 设为默认模型（列表行内操作，不必进入编辑表单）
     */
    @Post
    @Mapping("/web/settings/llm/models/default")
    public Result llmModelsDefault(@Param("name") String name) {
        if (Assert.isEmpty(name)) {
            return Result.failure("name is required");
        }
        try {
            admin().setDefaultModel(name);
            return Result.succeed();
        } catch (ConfigAdminException e) {
            return Result.failure(e.getMessage());
        }
    }

    /**
     * 动态添加模型配置
     */
    @Post
    @Mapping("/web/settings/llm/models/add")
    public Result llmModelsAdd(@Body ModelDo config, boolean isDefaultModel) throws Exception {
        if (Assert.isEmpty(config.getApiUrl()) || Assert.isEmpty(config.getModel())) {
            return Result.failure("apiUrl and model are required");
        }

        // 规范化（上下文长度后缀、接口规范、输入类型）、落盘与多工作区同步统一在配置管理服务里，与 /llm 命令同一套实现；
        // 设置页沿用「同名覆盖」语义
        try {
            return Result.succeed(admin().addModel(config, isDefaultModel, true));
        } catch (ConfigAdminException e) {
            return Result.failure(e.getMessage());
        }
    }

    /**
     * 动态移除模型配置
     */
    @Post
    @Mapping("/web/settings/llm/models/remove")
    public Result llmModelsRemove(@Param("name") String name) throws Exception {
        if (Assert.isEmpty(name)) {
            return Result.failure("name is required");
        }

        try {
            admin().removeModel(name);
            return Result.succeed();
        } catch (ConfigAdminException e) {
            return Result.failure(e.getMessage());
        }
    }

    /**
     * 更新模型配置（先删后加）
     */
    @Post
    @Mapping("/web/settings/llm/models/update")
    public Result llmModelsUpdate(@Param("originalName") String originalName, @Body ModelDo config, boolean isDefaultModel) throws Exception {
        if (Assert.isEmpty(originalName)) {
            return Result.failure("originalName is required");
        }

        // 模型名带 [1m]/[256k] 后缀时，服务端统一剥离并回填上下文长度
        applyModelContextSuffix(config);

        // 编辑时保持 provider 关联（防止前端遗漏 provider 字段）
        ModelDo oldConfig = settings().getModels().get(originalName);
        if (config.getProvider() == null) {
            if (oldConfig != null && oldConfig.getProvider() != null) {
                config.setProvider(oldConfig.getProvider());
            }
        }

        // 密钥只写：留空或提交预览值时沿用原密钥；脱敏的请求头值还原为原值
        if (oldConfig != null) {
            config.setApiKey(LlmSettingsSupport.keepSecret(config.getApiKey(), oldConfig.getApiKey()));
            config.setHeaders(LlmSettingsSupport.keepHeaders(config.getHeaders(), oldConfig.getHeaders()));
            // 同步维护的标志不随编辑表单丢失
            config.setVisibled(oldConfig.isVisibled());
            config.setSelected(oldConfig.isSelected());
        }

        // 供应商生成的模型：连接字段由供应商统一管理，编辑表单提交的值不生效，
        // 否则下次保存供应商时会被静默覆盖
        ProviderDo ownerProvider = config.getProvider() == null ? null : settings().getProviders().get(config.getProvider());
        if (ownerProvider != null) {
            LlmSettingsSupport.inheritConnection(config, ownerProvider);
        }

        // 编辑表单未改动「子代理并发数」时（提交恒为 0 = 未设置），继承旧值，
        // 避免用户改个超时再保存就把模型上单独配过的并发数静默抹掉。
        // 注：「通用 - 模型默认」不再在新建模型时回写模型配置，这里的旧值只可能来自用户显式设置。
        if (config.getConcurrency() <= 0 && oldConfig != null && oldConfig.getConcurrency() > 0) {
            config.setConcurrency(oldConfig.getConcurrency());
        }

        // 输入类型：请求里没带（null）表示未改动，继承旧值；带了空列表表示清掉改回不限制
        if (config.getInputModalities() == null && oldConfig != null) {
            config.setInputModalities(oldConfig.getInputModalities());
        }
        normalizeInputModalities(config);

        // 先移除旧配置
        engine().removeModel(originalName);
        engine().addModel(config);

        // 编辑表单不再带「设为默认」：改名时默认模型跟着新名字走，不能因改名丢掉默认
        boolean wasDefault = originalName.equals(settings().getDefaultModel());
        settings().getModels().remove(originalName);
        settings().getModels().put(config.getNameOrModel(), config);
        if (isDefaultModel || wasDefault) {
            settings().setDefaultModel(config.getNameOrModel());
            engine().setDefaultModel(config.getNameOrModel());
        }
        saveSettings();
        syncModelsToOtherWorkspaces();

        LOG.info("[Settings] Model updated: {} -> {}", originalName, config.getNameOrModel());
        return Result.succeed(config.getNameOrModel());
    }

    /**
     * 切换模型启用/禁用状态
     */
    @Post
    @Mapping("/web/settings/llm/models/toggle")
    public Result llmModelsToggle(@Param("name") String name, @Param("enabled") Boolean enabled) throws Exception {
        if (Assert.isEmpty(name) || enabled == null) {
            return Result.failure("name and enabled are required");
        }
        // enabled 属于公用模型配置：其它工作区重读以避免设置面板显示过期（见配置管理服务）
        try {
            admin().setModelEnabled(name, enabled);
            return Result.succeed();
        } catch (ConfigAdminException e) {
            return Result.failure(e.getMessage());
        }
    }

    /**
     * 规范化输入类型：空列表（或只有空白项）归为 null，不写进 settings.json。
     * 空白与大小写由 {@link ChatConfig#acceptsInput} 比较时处理，这里不改写。
     */
    static void normalizeInputModalities(ChatConfig config) {
        ModelDoNormalizer.normalizeInputModalities(config);
    }

    // ==================== 设置：供应商管理 ====================

    /**
     * 获取所有供应商列表
     */
    @Get
    @Mapping("/web/settings/llm/providers")
    public Result<List<Map>> providersList() {
        List<Map> list = new ArrayList<>();
        for (Map.Entry<String, ProviderDo> entry : settings().getProviders().entrySet()) {
            String name = entry.getKey();
            ProviderDo provider = entry.getValue();
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", name);
            item.put("standard", provider.getStandard());
            item.put("apiUrl", provider.getApiUrl());
            item.put("keyConfigured", Assert.isNotEmpty(provider.getApiKey()));
            item.put("keyPreview", LlmSettingsSupport.maskSecret(provider.getApiKey()));
            item.put("headers", LlmSettingsSupport.maskHeaders(provider.getHeaders()));
            item.put("enabled", provider.isEnabled());
            item.put("scope", provider.getScope() != null ? provider.getScope() : AgentFlags.SCOPE_USER);
            item.put("models", provider.getModels());
            list.add(item);
        }

        sortByName(list, "name");
        return Result.succeed(list);
    }

    /**
     * 获取单个供应商详情
     */
    @Get
    @Mapping("/web/settings/llm/providers/get")
    public Result<Map> providersGet(@Param("name") String name) {
        if (Assert.isEmpty(name)) {
            return Result.failure("name is required");
        }

        ProviderDo provider = settings().getProviders().get(name);
        if (provider == null) {
            return Result.failure("Provider not found: " + name);
        }

        Map<String, Object> item = new LinkedHashMap<>();
        item.put("name", name);
        item.put("standard", provider.getStandard());
        item.put("apiUrl", provider.getApiUrl());
        // 密钥只写：编辑页留空即沿用原密钥
        item.put("keyConfigured", Assert.isNotEmpty(provider.getApiKey()));
        item.put("keyPreview", LlmSettingsSupport.maskSecret(provider.getApiKey()));
        item.put("headers", LlmSettingsSupport.maskHeaders(provider.getHeaders()));
        item.put("enabled", provider.isEnabled());
        item.put("scope", provider.getScope() != null ? provider.getScope() : AgentFlags.SCOPE_USER);
        item.put("models", provider.getModels());
        return Result.succeed(item);
    }

    /**
     * 添加供应商
     */
    @Post
    @Mapping("/web/settings/llm/providers/add")
    public Result providersAdd(@Body String json) throws Exception {
        ONode root = ONode.ofJson(json);
        String name = root.get("name").getString();

        if (Assert.isEmpty(name)) {
            return Result.failure("name is required");
        }

        // 检查重名
        if (settings().getProviders().containsKey(name)) {
            return Result.failure("Provider name already exists: " + name);
        }

        ProviderDo provider = new ProviderDo();
        provider.setName(name);
        provider.setStandard(root.get("standard").getString("openai"));
        provider.setApiUrl(root.get("apiUrl").getString());
        provider.setApiKey(root.get("apiKey").getString());
        provider.setHeaders(parseHeaders(root));
        provider.setEnabled(root.get("enabled").getBoolean(true));
        provider.setScope(root.hasKey("scope") ? root.get("scope").getString() : AgentFlags.SCOPE_USER);
        provider.setModels(parseProviderModels(root));

        // 解析模型列表（直接存储 ModelInfo）
        settings().getProviders().put(name, provider);
        saveSettings();
        reloadOtherWorkspaces();
        LOG.info("[Settings] Provider added: {}", name);
        return Result.succeed();
    }

    /**
     * 更新供应商
     */
    @Post
    @Mapping("/web/settings/llm/providers/update")
    public Result providersUpdate(@Body String json) throws Exception {
        ONode root = ONode.ofJson(json);
        String name = root.get("name").getString();
        String originalName = root.get("originalName").getString();

        if (Assert.isEmpty(name)) {
            return Result.failure("name is required");
        }

        String lookupName = (originalName != null && !originalName.isEmpty()) ? originalName : name;
        ProviderDo existing = settings().getProviders().get(lookupName);
        if (existing == null) {
            return Result.failure("Provider not found: " + lookupName);
        }

        // 如果名称变更，移除旧 key
        if (!lookupName.equals(name)) {
            settings().getProviders().remove(lookupName);
        }

        ProviderDo provider = new ProviderDo();
        provider.setName(name);
        provider.setStandard(root.hasKey("standard") ? root.get("standard").getString() : existing.getStandard());
        provider.setApiUrl(root.hasKey("apiUrl") ? root.get("apiUrl").getString() : existing.getApiUrl());
        // 密钥只写：留空或提交预览值时沿用原密钥；脱敏的请求头值还原为原值
        provider.setApiKey(LlmSettingsSupport.keepSecret(root.get("apiKey").getString(), existing.getApiKey()));
        provider.setHeaders(root.hasKey("headers") ? LlmSettingsSupport.keepHeaders(parseHeaders(root), existing.getHeaders()) : existing.getHeaders());
        provider.setEnabled(root.hasKey("enabled") ? root.get("enabled").getBoolean(true) : existing.isEnabled());
        provider.setScope(root.hasKey("scope") ? root.get("scope").getString() : (existing.getScope() != null ? existing.getScope() : AgentFlags.SCOPE_USER));

        // 解析模型列表（直接存储 ModelInfo）
        if (root.hasKey("models") && root.get("models").isArray()) {
            List<ModelInfo> models = parseProviderModels(root);
            // 防御性：补回前端可能遗漏的手动模型
            if (existing.getModels() != null) {
                Set<String> newModelIds = new HashSet<>();
                for (ModelInfo mi : models) {
                    newModelIds.add(mi.getId());
                }
                for (ModelInfo oldModel : existing.getModels()) {
                    if (oldModel.isManual() && !newModelIds.contains(oldModel.getId())) {
                        models.add(oldModel);
                    }
                }
            }
            provider.setModels(models);
        } else {
            provider.setModels(existing.getModels());
        }

        settings().getProviders().put(name, provider);
        saveSettings();
        reloadOtherWorkspaces();
        LOG.info("[Settings] Provider updated: {}", name);
        return Result.succeed();
    }

    /**
     * 删除供应商（并级联删除所有关联模型）
     */
    @Post
    @Mapping("/web/settings/llm/providers/remove")
    public Result providersRemove(@Param("name") String name) throws Exception {
        if (Assert.isEmpty(name)) {
            return Result.failure("name is required");
        }

        // 级联删除该供应商下的所有模型
        int removedModels = 0;
        List<String> modelNamesToRemove = new ArrayList<>();
        for (Map.Entry<String, ModelDo> entry : settings().getModels().entrySet()) {
            ModelDo model = entry.getValue();
            if (name.equals(model.getProvider())) {
                modelNamesToRemove.add(entry.getKey());
            }
        }
        for (String modelName : modelNamesToRemove) {
            engine().removeModel(modelName);
            settings().getModels().remove(modelName);
            removedModels++;
        }

        // 若默认模型属于该供应商，一并清空
        String defaultModel = settings().getDefaultModel();
        if (Assert.isNotEmpty(defaultModel) && modelNamesToRemove.contains(defaultModel)) {
            settings().setDefaultModel(null);
        }

        settings().getProviders().remove(name);
        saveSettings();
        // 供应删除会级联删除模型（并可能清空默认模型），需同步到其它工作区引擎
        syncModelsToOtherWorkspaces();
        LOG.info("[Settings] Provider removed: {}, cascaded models: {}", name, removedModels);
        return Result.succeed();
    }

    /**
     * 切换供应商启用/禁用状态
     */
    @Post
    @Mapping("/web/settings/llm/providers/toggle")
    public Result providersToggle(@Param("name") String name, @Param("enabled") Boolean enabled) throws Exception {
        if (Assert.isEmpty(name) || enabled == null) {
            return Result.failure("name and enabled are required");
        }

        ProviderDo provider = settings().getProviders().get(name);
        if (provider == null) {
            return Result.failure("Provider not found: " + name);
        }

        provider.setEnabled(enabled);

        // 同步关联模型的启用状态
        for (ModelDo model : settings().getModels().values()) {
            if (name.equals(model.getProvider())) {
                model.setVisibled(enabled);
            }
        }

        saveSettings();
        reloadOtherWorkspaces();
        LOG.info("[Settings] Provider {} {}", name, enabled ? "enabled" : "disabled");
        return Result.succeed();
    }

    /**
     * 删除或停用供应商前的影响范围：关联模型数、其中已勾选（会出现在对话里）的数量、是否含默认模型
     */
    @Get
    @Mapping("/web/settings/llm/providers/impact")
    public Result<Map<String, Object>> providersImpact(@Param("name") String name) {
        if (Assert.isEmpty(name)) {
            return Result.failure("name is required");
        }
        int linked = 0;
        int selected = 0;
        String defaultModel = settings().getDefaultModel();
        boolean hasDefault = false;
        for (Map.Entry<String, ModelDo> e : settings().getModels().entrySet()) {
            if (name.equals(e.getValue().getProvider())) {
                linked++;
                if (e.getValue().isSelected()) {
                    selected++;
                }
                if (e.getKey().equals(defaultModel)) {
                    hasDefault = true;
                }
            }
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("models", linked);
        data.put("selected", selected);
        data.put("defaultModel", hasDefault ? defaultModel : null);
        return Result.succeed(data);
    }

    /**
     * 测试供应商连接：用当前表单（草稿）的连接信息对指定模型发一次真实对话请求。
     *
     * <p>与「拉取模型列表」不同：列表拉得到不代表对话请求一定成功（如余额、模型权限、协议不符）。
     * 传 name 时密钥留空与脱敏请求头沿用已存值。</p>
     */
    @Post
    @Mapping("/web/settings/llm/providers/test")
    public Result<Map<String, Object>> providersTest(@Body String json) {
        ONode root = ONode.ofJson(json);
        String apiUrl = root.get("apiUrl").getString();
        String model = stripContextLengthSuffix(root.get("model").getString());
        if (Assert.isEmpty(apiUrl) || Assert.isEmpty(model)) {
            return Result.failure("apiUrl and model are required");
        }

        String apiKey = root.get("apiKey").getString();
        Map<String, String> headers = parseHeaders(root);
        String name = root.get("name").getString();
        ProviderDo stored = Assert.isEmpty(name) ? null : settings().getProviders().get(name);
        if (stored != null) {
            apiKey = LlmSettingsSupport.keepSecret(apiKey, stored.getApiKey());
            headers = LlmSettingsSupport.keepHeaders(headers, stored.getHeaders());
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("model", model);
        try {
            data.put("latencyMs", testChat(apiUrl, apiKey, root.get("standard").getString("openai"), model, headers));
            return Result.succeed(data);
        } catch (Exception e) {
            LOG.warn("[Settings] Provider test failed: {}", e.getMessage());
            data.put("message", e.getMessage());
            return Result.failure(String.valueOf(e.getMessage()), data);
        }
    }

    /**
     * 常用供应商预设（只用于填充表单初始值，用户仍可修改）
     */
    @Get
    @Mapping("/web/settings/llm/presets")
    public Result<List<Map<String, Object>>> llmPresets() {
        return Result.succeed(LlmProviderPresets.load());
    }

    /**
     * 拉取供应商模型列表
     */
    @Post
    @Mapping("/web/settings/llm/providers/fetch")
    public Result providersFetch(@Param("apiUrl") String apiUrl, @Param(value = "apiKey", required = false) String apiKey,
                                 @Param(value = "standard", required = false) String standard,
                                 @Param(value = "headers", required = false) String headersJson,
                                 @Param(value = "name", required = false) String providerName) {
        if (Assert.isEmpty(apiUrl)) {
            return Result.failure("apiUrl is required",
                    fetchErrorData(ModelsFetchReason.INVALID_URL.name(), 0));
        }

        // 编辑已有供应商时表单不回显密钥：密钥留空与脱敏请求头沿用已存值
        ProviderDo stored = Assert.isEmpty(providerName) ? null : settings().getProviders().get(providerName);
        if (stored != null) {
            apiKey = LlmSettingsSupport.keepSecret(apiKey, stored.getApiKey());
        }

        try {
            // 先校验用户填的地址：缺协议、拼错协议或带空白/全角字符时立即反馈，
            // 否则会一路走到 HTTP 层白白耗掉一次超时，且提示不能指向地址本身
            ModelsHttp.requireHttpUrl(apiUrl.trim(), "Settings");

            // 使用 ModelsAdapterManager 获取对应的提供商
            ModelsAdapter provider = modelsAdapterManager.getAdapter(standard);
            String baseUrl = provider.deriveBaseUrl(apiUrl);

            // 认证头由各协议适配器按规范负责构建，避免给 Google/Anthropic 等协议发送错误的 Bearer 头
            Map<String, String> headers = new HashMap<>();
            if (Assert.isNotEmpty(headersJson)) {
                headers.putAll(parseHeaders(ONode.ofJson(headersJson)));
            }
            if (stored != null) {
                headers = new HashMap<>(LlmSettingsSupport.keepHeaders(headers, stored.getHeaders()));
            }

            // 调用提供商获取模型列表
            List<ModelInfo> models = provider.fetchModels(settings().getGeneral().getUserAgent(), baseUrl, headers, apiKey);
            if (models == null) {
                models = new ArrayList<>();
            }

            // 按 id 排序，保证每次返回顺序一致
            models.sort(Comparator.comparing(ModelInfo::getId, Comparator.nullsLast(String::compareTo)));

            // 转换为前端需要的格式
            List<Map<String, Object>> modelList = new ArrayList<>();
            for (ModelInfo model : models) {
                // 剥离模型名中的 [1m]/[256k] 后缀，避免影响后续请求
                String modelId = stripContextLengthSuffix(model.getId());
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("id", modelId);
                item.put("object", model.getObject());
                item.put("created", model.getCreated());
                item.put("ownedBy", model.getOwnedBy());
                item.put("owned_by", model.getOwnedBy());
                item.put("type", model.getType());
                item.put("displayName", model.getDisplayName());
                item.put("display_name", model.getDisplayName());
                item.put("maxInputTokens", model.getMaxInputTokens());
                item.put("max_input_tokens", model.getMaxInputTokens());
                item.put("maxTokens", model.getMaxTokens());
                item.put("max_tokens", model.getMaxTokens());
                long contextLength = resolveContextLength(model);
                if (contextLength > 0) {
                    item.put("contextLength", contextLength);
                    item.put("context_length", contextLength);
                }
                List<String> inputModalities = resolveInputModalities(model.getInputModalities(), modelId);
                if (inputModalities != null) {
                    item.put("inputModalities", inputModalities);
                }
                modelList.add(item);
            }

            modelList.sort((a, b) -> String.CASE_INSENSITIVE_ORDER.compare(String.valueOf(a.get("id")), String.valueOf(b.get("id"))));

            return Result.succeed(modelList);
        } catch (ModelsFetchException e) {
            // 失败原因需要透出：404 表示供应商没有模型列表接口，与“拉取失败”应给出不同处置建议
            LOG.warn("[Settings] Failed to fetch models: reason={}, status={}", e.getReason(), e.getStatus());
            return Result.failure("fetch models failed: " + e.getReason().name(), fetchErrorData(e.getReason().name(), e.getStatus()));
        } catch (Exception e) {
            LOG.warn("[Settings] Failed to fetch models");
            return Result.failure("fetch models failed: UNKNOWN", fetchErrorData(ModelsFetchReason.UNKNOWN.name(), 0));
        }
    }

    /**
     * 拉取失败的结构化信息，前端按 reason 决定提示文案与后续引导
     */
    private Map<String, Object> fetchErrorData(String reason, int status) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("reason", reason);
        data.put("status", status);
        return data;
    }

    /**
     * 同步供应商模型到 LLM 模型配置
     */
    @Post
    @Mapping("/web/settings/llm/providers/sync-models")
    public Result providersSyncModels(@Body String json) throws Exception {
        ONode root = ONode.ofJson(json);
        String providerName = root.get("providerName").getString();

        if (Assert.isEmpty(providerName)) {
            return Result.failure("providerName is required");
        }

        ProviderDo provider = settings().getProviders().get(providerName);
        if (provider == null) {
            return Result.failure("Provider not found: " + providerName);
        }

        // 获取供应商的模型列表（现在是 ModelInfo 类型）
        List<ModelInfo> providerModels = provider.getModels();
        if (providerModels == null) {
            providerModels = new ArrayList<>();
        }

        // 用户本次在供应商表单里显式改过的上下文长度（模型 id -> token 数），只有这些会覆盖已有模型的值
        Map<String, Long> ctxOverrides = new HashMap<>();
        if (root.get("ctxOverrides").isObject()) {
            for (Map.Entry<String, ONode> e : root.get("ctxOverrides").getObject().entrySet()) {
                long v = e.getValue().getLong(0L);
                if (v > 0) {
                    ctxOverrides.put(stripContextLengthSuffix(e.getKey()), v);
                }
            }
        }

        int syncCount = 0;
        String prefix = providerName + "-";

        // 本次期望保留的模型名集合（用于对账清理孤儿模型）
        Set<String> expectedNames = new HashSet<>();

        for (ModelInfo modelInfo : providerModels) {
            // 剥离模型名中的 [1m]/[256k] 后缀，实际请求使用纯模型 id
            String modelId = stripContextLengthSuffix(modelInfo.getId());
            if (Assert.isEmpty(modelId)) {
                continue;
            }

            String modelName = prefix + modelId;
            expectedNames.add(modelName);

            // 如果模型不存在，创建新模型配置
            if (!settings().getModels().containsKey(modelName)) {
                ModelDo modelDo = new ModelDo();
                modelDo.setName(modelName);
                modelDo.setModel(modelId);
                modelDo.setStandard(provider.getStandard());
                modelDo.setApiUrl(provider.getApiUrl());
                modelDo.setApiKey(provider.getApiKey());
                modelDo.setHeaders(provider.getHeaders());
                modelDo.setScope(provider.getScope());
                modelDo.setProvider(providerName);
                modelDo.setVisibled(provider.isEnabled());
                modelDo.setSelected(modelInfo.isSelected());

                // 可输入类型：供应商接口 → models.dev → 不限制
                modelDo.setInputModalities(resolveInputModalities(modelInfo.getInputModalities(), modelId));

                // 设置 contextLength：优先模型名后缀，其次 maxInputTokens，再次 maxTokens，最后从 models.json 查询
                long suffixLength = parseContextLengthSuffix(modelInfo.getId());
                if (suffixLength > 0) {
                    modelDo.setContextLength(suffixLength);
                } else if (modelInfo.getMaxInputTokens() != null && modelInfo.getMaxInputTokens() > 0) {
                    modelDo.setContextLength(modelInfo.getMaxInputTokens());
                } else if (modelInfo.getMaxTokens() != null && modelInfo.getMaxTokens() > 0) {
                    modelDo.setContextLength(modelInfo.getMaxTokens());
                } else {
                    // 从 models.json 查询上下文大小
                    Long contextLength = modelSpecService.getContextLength(modelId);
                    if (contextLength != null) {
                        modelDo.setContextLength(contextLength);
                    }
                }

                settings().getModels().put(modelName, modelDo);
                engine().addModel(modelDo);
                syncCount++;
            } else {
                // 模型已存在，检查是否需要同步状态
                ModelDo existingModel = settings().getModels().get(modelName);
                if (existingModel != null) { //providerName.equals(existingModel.getProvider())
                    syncCount++;

                    existingModel.setVisibled(provider.isEnabled());
                    existingModel.setSelected(modelInfo.isSelected());

                    // 可输入类型只在未声明时补上：用户在编辑页填过的值不覆盖
                    if (existingModel.getInputModalities() == null) {
                        existingModel.setInputModalities(resolveInputModalities(modelInfo.getInputModalities(), modelId));
                    }

                    // 更新 contextLength：优先模型名后缀，其次 maxInputTokens，再次 maxTokens，最后从 models.json 查询
                    long newContextLength = 0;
                    long suffixLength = parseContextLengthSuffix(modelInfo.getId());
                    if (suffixLength > 0) {
                        newContextLength = suffixLength;
                    } else if (modelInfo.getMaxInputTokens() != null && modelInfo.getMaxInputTokens() > 0) {
                        newContextLength = modelInfo.getMaxInputTokens();
                    } else if (modelInfo.getMaxTokens() != null && modelInfo.getMaxTokens() > 0) {
                        newContextLength = modelInfo.getMaxTokens();
                    } else {
                        // 从 models.json 查询上下文大小
                        Long contextLength = modelSpecService.getContextLength(modelId);
                        if (contextLength != null) {
                            newContextLength = contextLength;
                        }
                    }
                    // 不覆盖用户在模型编辑页设置的值：只在未设置时补上，或采用本次在供应商表单里显式改的值
                    long applied = LlmSettingsSupport.syncedContextLength(existingModel.getContextLength(), newContextLength, ctxOverrides.get(modelId));
                    if (applied > 0) {
                        existingModel.setContextLength(applied);
                    }

                    // 连接字段以供应商为准（模型编辑页对这些字段只读）
                    LlmSettingsSupport.inheritConnection(existingModel, provider);
                }
            }
        }

        // 对账清理：该 provider 名下、属于 sync 命名格式、但已不在供应商模型列表中的孤儿模型，
        // 不物理删除，仅将 selected 置为 false（保留历史配置，从可选列表中隐藏）
        int deselectCount = 0;
        for (Map.Entry<String, ModelDo> entry : settings().getModels().entrySet()) {
            String name = entry.getKey();
            ModelDo m = entry.getValue();
            if (providerName.equals(m.getProvider())
                    && name.startsWith(prefix)
                    && !expectedNames.contains(name)
                    && m.isSelected()) {
                m.setSelected(false);
                deselectCount++;
            }
        }

        // 同时设为默认模型（供应商表单里选的模型 id）：只接受本供应商已勾选的模型
        boolean defaultChanged = false;
        String defaultModelId = root.get("defaultModelId").getString();
        if (Assert.isNotEmpty(defaultModelId)) {
            String defaultName = prefix + stripContextLengthSuffix(defaultModelId);
            ModelDo target = settings().getModels().get(defaultName);
            if (target != null && target.isSelected() && defaultName.equals(settings().getDefaultModel()) == false) {
                settings().setDefaultModel(defaultName);
                engine().setDefaultModel(defaultName);
                defaultChanged = true;
            }
        }

        if (syncCount > 0 || deselectCount > 0 || defaultChanged) {
            saveSettings();
            syncModelsToOtherWorkspaces();
        }

        LOG.info("[Settings] Synced {} models from provider: {} (deselected {} orphans)", syncCount, providerName, deselectCount);
        // 返回变更总数（新增/更新 + 取消勾选），使前端在纯取消勾选时也能感知并刷新
        return Result.succeed(syncCount + deselectCount + (defaultChanged ? 1 : 0));
    }

    /**
     * API 密钥脱敏处理
     */
    private List<ModelInfo> parseProviderModels(ONode root) {
        List<ModelInfo> models = new ArrayList<>();
        if (root.hasKey("models") == false || root.get("models").isArray() == false) {
            return models;
        }

        for (ONode modelNode : root.get("models").getArray()) {
            ModelInfo modelInfo = new ModelInfo();
            // 剥离模型名中的 [1m]/[256k] 后缀，并自动填充上下文长度
            String modelId = stripContextLengthSuffix(modelNode.get("id").getString());
            long suffixLength = parseContextLengthSuffix(modelNode.get("id").getString());
            modelInfo.setId(modelId);
            modelInfo.setOwnedBy(modelNode.get("ownedBy").getString(modelNode.get("owned_by").getString()));
            modelInfo.setType(modelNode.get("type").getString());
            modelInfo.setObject(modelNode.get("object").getString());
            modelInfo.setCreated(modelNode.get("created").getLong());
            modelInfo.setDisplayName(modelNode.get("displayName").getString(modelNode.get("display_name").getString()));
            if (modelNode.hasKey("maxTokens")) {
                modelInfo.setMaxTokens(modelNode.get("maxTokens").getLong());
            }
            if (modelNode.hasKey("maxInputTokens")) {
                modelInfo.setMaxInputTokens(modelNode.get("maxInputTokens").getLong());
            }
            if (modelNode.hasKey("manual")) {
                modelInfo.setManual(modelNode.get("manual").getBoolean());
            }
            modelInfo.setInputModalities(ModelModalities.of(modelNode.get("inputModalities")));
            // 勾选状态：默认选中
            modelInfo.setSelected(modelNode.hasKey("selected") ? modelNode.get("selected").getBoolean() : true);

            // 模型名带 [1m]/[256k] 后缀时，自动用后缀解析值填充 maxInputTokens（用户显式指定，优先级最高）
            if (suffixLength > 0) {
                modelInfo.setMaxInputTokens(suffixLength);
            }

            if (Assert.isNotEmpty(modelInfo.getId())) {
                models.add(modelInfo);
            }
        }

        return models;
    }

    /**
     * 可输入类型的取值顺序（同 opencode：接口返回的优先，其次 models.dev）：
     * 供应商接口给出的 → models.dev 按模型 id 查到的 → null（不限制）。
     * 模型名后缀（[1m] 等）只管上下文长度，与此无关。
     */
    private List<String> resolveInputModalities(List<String> reported, String modelId) {
        List<String> normalized = ModelModalities.normalize(reported);
        if (normalized != null) {
            return normalized;
        }
        return modelSpecService.getInputModalities(modelId);
    }

    private long resolveContextLength(ModelInfo modelInfo) {
        if (modelInfo == null || Assert.isEmpty(modelInfo.getId())) {
            return 0;
        }
        // 优先解析模型名中的 [1m]/[256k] 后缀（用户显式指定，优先级最高）
        long suffixLength = parseContextLengthSuffix(modelInfo.getId());
        if (suffixLength > 0) {
            return suffixLength;
        }
        if (modelInfo.getMaxInputTokens() != null && modelInfo.getMaxInputTokens() > 0) {
            return modelInfo.getMaxInputTokens();
        }
        if (modelInfo.getMaxTokens() != null && modelInfo.getMaxTokens() > 0) {
            return modelInfo.getMaxTokens();
        }

        Long contextLength = modelSpecService.getContextLength(stripContextLengthSuffix(modelInfo.getId()));
        return contextLength == null ? 0 : contextLength;
    }

    /**
     * 解析模型名中的上下文长度后缀，如 glm5.2[1m] -> 1000000，glm5.2[256k] -> 256000
     * 支持 k（千）和 m（百万）单位；无有效后缀返回 -1
     */
    private long parseContextLengthSuffix(String modelId) {
        return ModelDoNormalizer.parseContextLengthSuffix(modelId);
    }

    /**
     * 剥离模型名中的上下文长度后缀，如 glm5.2[1m] -> glm5.2；无有效后缀原样返回
     */
    private String stripContextLengthSuffix(String modelId) {
        return ModelDoNormalizer.stripContextLengthSuffix(modelId);
    }

    /**
     * 处理单个模型配置的模型名后缀（Claude Code 风格）：
     * 若 model 带 [1m]/[256k] 后缀，则剥离为纯 id，并用后缀解析值设置上下文长度。
     * 后缀为用户在模型名中显式指定，优先级最高，会覆盖已有的上下文长度。
     */
    private void applyModelContextSuffix(ModelDo config) {
        ModelDoNormalizer.applyContextSuffix(config);
    }



    /**
     * 从请求体解析自定义请求头。
     *
     * <p>头部名为空或值为空的条目会被忽略，避免拼出非法的请求头。</p>
     */
    private Map<String, String> parseHeaders(ONode root) {
        Map<String, String> headers = new LinkedHashMap<>();
        if (root.hasKey("headers") && root.get("headers").isObject()) {
            for (Map.Entry<String, ONode> entry : root.get("headers").getObject().entrySet()) {
                String key = entry.getKey();
                String value = entry.getValue().getString();
                if (Assert.isNotEmpty(key) && Assert.isNotEmpty(value)) {
                    headers.put(key.trim(), value);
                }
            }
        }
        return headers;
    }


    /**
     * 从供应商生成模型配置
     */
    @Post
    @Mapping("/web/settings/llm/providers/generate")
    public Result providersGenerate(@Body String json) throws Exception {
        ONode root = ONode.ofJson(json);
        String providerName = root.get("providerName").getString();
        String standard = root.get("standard").getString("openai");
        String apiUrl = root.get("apiUrl").getString();
        String apiKey = root.get("apiKey").getString();
        String scope = root.get("scope").getString(AgentFlags.SCOPE_USER);

        // 供应商上的自定义请求头随生成的模型一起带上
        ProviderDo provider = settings().getProviders().get(providerName);
        Map<String, String> providerHeaders = provider != null ? provider.getHeaders() : null;

        // 解析模型列表
        ONode modelsNode = root.get("models");
        if (!modelsNode.isArray() || modelsNode.getArrayUnsafe().isEmpty()) {
            return Result.failure("请选择要生成的模型");
        }

        // 解析生成选项
        ONode optionsNode = root.get("options");
        String prefix = optionsNode.get("prefix").getString(providerName + "-");
        int timeout = optionsNode.get("timeout").getInt(0);
        boolean setDefault = optionsNode.get("setDefault").getBoolean(false);

        // 生成模型配置
        List<Map<String, Object>> generatedModels = new ArrayList<>();
        for (ONode modelNode : modelsNode.getArray()) {
            String modelId = stripContextLengthSuffix(modelNode.get("id").getString());
            long suffixLength = parseContextLengthSuffix(modelNode.get("id").getString());
            if (Assert.isEmpty(modelId)) {
                continue;
            }

            // 生成模型名称
            String modelName = prefix + modelId;

            // 检查是否已存在同名模型
            if (settings().getModels().containsKey(modelName)) {
                LOG.warn("[Settings] Model already exists, skipping: {}", modelName);
                continue;
            }

            // 创建模型配置
            ModelDo modelDo = new ModelDo();
            modelDo.setName(modelName);
            modelDo.setModel(modelId);
            modelDo.setStandard(standard);
            modelDo.setApiUrl(apiUrl);
            modelDo.setApiKey(apiKey);
            modelDo.setHeaders(providerHeaders);
            modelDo.setScope(scope);
            modelDo.setProvider(providerName);  // 设置所属供应商

            // 模型名带 [1m]/[256k] 后缀时，自动设置上下文长度（用户显式指定，优先级最高）
            if (suffixLength > 0) {
                modelDo.setContextLength(suffixLength);
            }

            // 可输入类型：提交里带了（来自拉取结果）就用，否则查 models.dev
            modelDo.setInputModalities(resolveInputModalities(ModelModalities.of(modelNode.get("inputModalities")), modelId));

            // 设置超时时间（只在显式传入时生效；否吴交给「模型默认」兜底）
            if (timeout > 0) {
                modelDo.setTimeout(java.time.Duration.ofSeconds(timeout));
            }

            // 保存模型配置
            settings().getModels().put(modelName, modelDo);

            // 注入运行时引擎（即时生效，无需重启）
            engine().addModel(modelDo);

            // 记录生成的模型信息
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", modelName);
            item.put("model", modelId);
            item.put("standard", standard);
            item.put("scope", scope);
            generatedModels.add(item);

            LOG.info("[Settings] Model generated: {} (from provider: {})", modelName, providerName);
        }

        // 如果设置了默认模型，更新默认模型
        if (setDefault && !generatedModels.isEmpty()) {
            String firstModelName = (String) generatedModels.get(0).get("name");
            settings().setDefaultModel(firstModelName);
            LOG.info("[Settings] Default model set to: {}", firstModelName);
        }

        // 保存配置
        saveSettings();
        syncModelsToOtherWorkspaces();

        return Result.succeed(generatedModels);
    }
}
package org.noear.solon.codecli.market.mcp.impl;

import org.noear.snack4.ONode;
import org.noear.solon.codecli.config.McpTypeResolver;
import org.noear.solon.codecli.config.ProxyConfig;
import org.noear.solon.codecli.market.MarketCategoryResource;
import org.noear.solon.codecli.market.mcp.McpAuthTemplate;
import org.noear.solon.codecli.market.mcp.McpLocaleHint;
import org.noear.solon.codecli.market.mcp.McpMarket;
import org.noear.solon.codecli.market.mcp.McpMarketCategory;
import org.noear.solon.codecli.market.mcp.McpMarketConfig;
import org.noear.solon.codecli.market.mcp.McpMarketDetail;
import org.noear.solon.codecli.market.mcp.McpMarketItem;
import org.noear.solon.codecli.market.mcp.McpMarketPage;
import org.noear.solon.codecli.market.mcp.McpMarketParam;
import org.noear.solon.codecli.market.mcp.McpServerDraft;
import org.noear.solon.codecli.market.skill.SkillMarketSslSupplier;
import org.noear.solon.core.handle.Result;
import org.noear.solon.core.util.Assert;
import org.noear.solon.net.http.HttpResponse;
import org.noear.solon.net.http.HttpUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 魔搭 ModelScope MCP 广场适配器 — 对接 modelscope.cn/mcp 的公开 OpenAPI（无需鉴权）。
 *
 * <p>实测契约（2026-12-17）：</p>
 * <ul>
 *     <li>列表/搜索：{@code PUT /openapi/v1/mcp/servers}，入参
 *     {@code {"filter":{"category":"<slug>"},"page_number":n,"page_size":m,"search":"<kw>"}}，
 *     返回 {@code data.mcp_server_list} 与 {@code data.total_count}。<b>匿名调用有配额：
 *     page_number × page_size 不得超过 100</b>（超出报 {@code QuotaLimitExceed}），
 *     因此每个搜索词/分类最多只能翻到前 100 条，本适配器按 25 条一页、最多 4 页。</li>
 *     <li>详情：{@code GET /openapi/v1/mcp/servers/{id}}，带结构化的 {@code server_config}
 *     （{@code mcpServers} 片段 + {@code parameters}：参数名、位置 env/header/query、是否必填、说明）。
 *     这是它比腾讯云广场（只能从 readme 里猜）可靠的地方。</li>
 *     <li>分类：没有接口，清单取自站点前端常量，内置为 {@link #CATEGORIES_RESOURCE}。</li>
 * </ul>
 *
 * <p>{@code server_config} 的写法并不规范，按实测样本处理：传输类型拼法五花八门
 * （{@code streamable_http / streamableHttp / Streamable HTTP / http}）、标着 stdio 实际只给了 url、
 * 同一片段里混入 {@code "..."} 占位的示例服务、多个片段重复同一配置——都在 {@link #parseConfigs} 里归一化。</p>
 *
 * @author noear 2026/12/17 created
 */
public class ModelScopeMcpMarket implements McpMarket {
    private static final Logger LOG = LoggerFactory.getLogger(ModelScopeMcpMarket.class);

    private static final String API_URL = "https://modelscope.cn/openapi/v1/mcp/servers";
    private static final String PAGE_URL = "https://modelscope.cn/mcp/servers/";
    private static final String USER_AGENT = "SolonCode/1.0";
    private static final String CATEGORIES_RESOURCE = "modelscope-categories.json";

    /** 匿名配额：page_number × page_size ≤ 100 */
    static final int QUOTA_MAX = 100;
    /** 单页条数：取 100 的约数，4 页正好用满配额 */
    static final int PAGE_SIZE = 25;
    private static final int CACHE_MAX = 300;

    /** 条目 id 形如 {@code @amap/amap-maps}、{@code bailian/BailianAutoMcp}；拼进 URL 前严格校验 */
    private static final Pattern ID_PATTERN = Pattern.compile("@?[A-Za-z0-9._-]+(/[A-Za-z0-9._-]+)*");

    private final Map<String, ONode> detailCache = Collections.synchronizedMap(
            new LinkedHashMap<String, ONode>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, ONode> eldest) {
                    return size() > CACHE_MAX;
                }
            });

    @Override
    public String name() {
        return "modelscope.cn";
    }

    @Override
    public String description() {
        return "魔搭 ModelScope MCP 广场（中文、万余条、带结构化启动配置；国内直连）";
    }

    // ==================== 分类 ====================

    @Override
    public Result<List<McpMarketCategory>> categories() {
        List<MarketCategoryResource.Entry> entries =
                MarketCategoryResource.load(ModelScopeMcpMarket.class, CATEGORIES_RESOURCE);

        List<McpMarketCategory> list = new ArrayList<>(entries.size());
        for (MarketCategoryResource.Entry entry : entries) {
            list.add(new McpMarketCategory().id(entry.getId()).name(entry.getName()));
        }
        return Result.succeed(list);
    }

    // ==================== 列表与搜索 ====================

    @Override
    public Result<McpMarketPage> list(String query, int limit, String cursor, String categoryId) {
        int page = pageOf(cursor);
        if (page * PAGE_SIZE > QUOTA_MAX) {
            // 配额外的页根本请求不到，直接给空页，避免一次必然失败的请求
            return Result.succeed(new McpMarketPage().items(new ArrayList<>()).nextCursor(null));
        }

        ONode filter = new ONode().asObject();
        if (Assert.isNotEmpty(categoryId)) {
            filter.set("category", categoryId.trim());
        }
        ONode body = new ONode().asObject()
                .set("filter", filter)
                .set("page_number", page)
                .set("page_size", PAGE_SIZE)
                .set("search", query == null ? "" : query.trim());

        try {
            ONode data = dataOf(request("PUT", API_URL, body.toJson()));

            List<McpMarketItem> items = new ArrayList<>();
            ONode listNode = data.get("mcp_server_list");
            if (listNode != null && listNode.isArray()) {
                for (ONode node : listNode.getArray()) {
                    McpMarketItem item = toItem(node);
                    if (item != null) {
                        items.add(item);
                    }
                }
            }

            long total = longOf(data, "total_count");
            return Result.succeed(new McpMarketPage().items(items).nextCursor(nextCursorOf(page, total)));
        } catch (Exception e) {
            LOG.warn("ModelScopeMcpMarket.list error: {}", e.getMessage());
            return Result.failure("获取连接器市场列表失败: " + e.getMessage());
        }
    }

    /** 下一页游标：受总数与匿名配额双重限制，到头返回 null */
    static String nextCursorOf(int page, long total) {
        long reachable = Math.min(total, QUOTA_MAX);
        return (long) page * PAGE_SIZE < reachable ? String.valueOf(page + 1) : null;
    }

    private int pageOf(String cursor) {
        if (Assert.isEmpty(cursor)) {
            return 1;
        }
        try {
            return Math.max(1, Integer.parseInt(cursor.trim()));
        } catch (NumberFormatException e) {
            return 1;
        }
    }

    // ==================== 详情 ====================

    @Override
    public Result<McpMarketDetail> detail(String id) {
        if (!isValidId(id)) {
            return Result.failure("连接器 id 不合法: " + id);
        }

        try {
            ONode node = detailCache.get(id);
            if (node == null) {
                node = dataOf(request("GET", API_URL + "/" + id, null));
                detailCache.put(id, node);
            }
            return Result.succeed(toDetail(id, node));
        } catch (Exception e) {
            LOG.warn("ModelScopeMcpMarket.detail error: {}", e.getMessage());
            return Result.failure("获取连接器详情失败: " + e.getMessage());
        }
    }

    static boolean isValidId(String id) {
        return id != null && !id.contains("..") && ID_PATTERN.matcher(id).matches();
    }

    // ==================== 配置草稿 ====================

    @Override
    public Result<McpServerDraft> resolve(String id, String configId) {
        Result<McpMarketDetail> detailResult = detail(id);
        if (detailResult.getCode() != 200 || detailResult.getData() == null) {
            return Result.failure(detailResult.getDescription());
        }

        McpMarketDetail detail = detailResult.getData();
        List<McpMarketConfig> configs = detail.getConfigs();
        if (configs == null || configs.isEmpty()) {
            return Result.failure("该连接器未提供可直接导入的启动配置；详情页: " + detail.getPageUrl());
        }

        McpMarketConfig config = null;
        for (McpMarketConfig c : configs) {
            if (Assert.isEmpty(configId) || configId.equals(c.getConfigId())) {
                config = c;
                break;
            }
        }
        if (config == null) {
            return Result.failure("接入方式不存在: " + configId);
        }

        return Result.succeed(toDraft(detail, config));
    }

    private McpServerDraft toDraft(McpMarketDetail detail, McpMarketConfig config) {
        McpServerDraft draft = new McpServerDraft()
                .name(pickName(config.getServerKey(), detail.getName(), detail.getId()))
                .type(config.getType())
                .description(detail.getDescription())
                .source(name())
                .sourceId(detail.getId())
                .configId(config.getConfigId());

        List<McpMarketParam> pending = new ArrayList<>();
        Map<String, String> env = new LinkedHashMap<>();
        Map<String, String> headers = new LinkedHashMap<>();

        for (McpMarketParam param : config.getParams()) {
            boolean filled = Assert.isNotEmpty(param.getDefaultValue());
            if (McpMarketParam.IN_ENV.equals(param.getIn())) {
                env.put(param.getName(), filled ? param.getDefaultValue() : "");
            } else if (McpMarketParam.IN_HEADER.equals(param.getIn())) {
                if (filled) {
                    headers.put(param.getName(), param.getDefaultValue());
                }
            }
            // query 参数写在 url 里（形如 ?APIKEY=<YOUR_API_KEY>），只提示用户改 url
            if (!filled && (param.isRequired() || param.isSecret() || !McpMarketParam.IN_HEADER.equals(param.getIn()))) {
                pending.add(param);
            }
        }

        if (McpTypeResolver.isStdio(config.getType())) {
            draft.command(config.getCommand()).args(config.getArgs()).env(env);
        } else {
            draft.url(config.getUrl()).headers(headers);
        }
        draft.pendingParams(pending);

        if (!pending.isEmpty()) {
            // 取值出处：广场详情页（多数条目在页面上写了去哪申请 key），其次源仓库
            String doc = Assert.isNotEmpty(detail.getPageUrl()) ? detail.getPageUrl()
                    : (Assert.isNotEmpty(detail.getRepositoryUrl()) ? detail.getRepositoryUrl() : detail.getHomepageUrl());
            if (Assert.isNotEmpty(doc)) {
                draft.note(McpLocaleHint.of("mcp.marketNoteDoc")).docUrl(doc);
            }
        }
        return draft;
    }

    // ==================== 解析：条目 ====================

    private McpMarketItem toItem(ONode node) {
        String id = str(node, "id");
        if (!isValidId(id)) {
            return null;
        }

        String displayName = firstNonEmpty(str(node, "chinese_name"), str(node, "name"), shortName(id));
        String owner = str(node, "owner");
        if (owner == null) {
            owner = id.contains("/") ? id.substring(0, id.indexOf('/')) : null;
        }

        return new McpMarketItem()
                .id(id)
                .name(firstNonEmpty(englishName(node), shortName(id)))
                .displayName(displayName)
                .owner(owner == null ? null : owner.replaceFirst("^@", ""))
                .description(str(node, "description"))
                .iconUrl(str(node, "logo_url"))
                .pageUrl(PAGE_URL + id)
                .verified(bool(node, "is_verified"))
                .useCount(longOf(node, "view_count"));
        // 列表不带启动配置，接入方式要看详情才知道，故不填 transports，避免显示不实的类型
    }

    private McpMarketDetail toDetail(String id, ONode node) {
        McpMarketItem item = toItem(node);
        List<McpMarketConfig> configs = parseConfigs(node.get("server_config"));

        McpMarketDetail detail = new McpMarketDetail().configs(configs);
        detail.id(id);
        detail.pageUrl(PAGE_URL + id);
        if (item != null) {
            detail.name(item.getName());
            detail.displayName(item.getDisplayName());
            detail.owner(item.getOwner());
            detail.description(item.getDescription());
            detail.iconUrl(item.getIconUrl());
            detail.verified(item.isVerified());
            detail.useCount(item.getUseCount());
        }

        // source_url 可能是 GitHub/Gitee 仓库，也可能是 npm 页或平台控制台页
        String sourceUrl = str(node, "source_url");
        if (isHttpUrl(sourceUrl)) {
            if (isRepositoryUrl(sourceUrl)) {
                detail.repositoryUrl(sourceUrl);
            } else {
                detail.homepageUrl(sourceUrl);
            }
        }

        List<String> transports = new ArrayList<>();
        List<String> matchKeys = new ArrayList<>();
        for (McpMarketConfig config : configs) {
            if (!transports.contains(config.getType())) {
                transports.add(config.getType());
            }
            if (Assert.isNotEmpty(config.getUrl())) {
                matchKeys.add(config.getUrl());
            }
        }
        detail.transports(transports);
        detail.matchKeys(matchKeys);
        return detail;
    }

    // ==================== 解析：server_config ====================

    /**
     * 把 {@code server_config} 数组解析为接入方式列表（去重、跳过示例占位与不完整片段）。
     */
    static List<McpMarketConfig> parseConfigs(ONode serverConfig) {
        List<McpMarketConfig> configs = new ArrayList<>();
        if (serverConfig == null || !serverConfig.isArray()) {
            return configs;
        }

        Set<String> seen = new HashSet<>();
        int index = 0;
        for (ONode cfg : serverConfig.getArray()) {
            index++;
            if (cfg == null || !cfg.isObject()) {
                continue;
            }
            ONode servers = cfg.get("mcpServers");
            if (servers == null || !servers.isObject()) {
                continue;
            }

            String transport = str(cfg, "transport");
            ONode parameters = cfg.get("parameters");

            int serverIndex = 0;
            for (Map.Entry<String, ONode> entry : servers.getObject().entrySet()) {
                serverIndex++;
                McpMarketConfig config = toConfig(entry.getKey(), entry.getValue(), transport, parameters,
                        "c" + index + "-" + serverIndex);
                if (config == null) {
                    continue;
                }
                String signature = config.getType() + "|" + config.getCommand() + "|" + config.getArgs() + "|" + config.getUrl();
                if (seen.add(signature)) {
                    configs.add(config);
                }
            }
        }
        return configs;
    }

    private static McpMarketConfig toConfig(String key, ONode server, String transport, ONode parameters, String configId) {
        if (server == null || !server.isObject()) {
            return null;
        }

        String url = str(server, "url");
        String command = str(server, "command");
        List<String> args = stringList(server.get("args"));

        McpMarketConfig config = new McpMarketConfig().configId(configId).serverKey(key);

        if (isHttpUrl(url)) {
            // 有 url 就按远程处理：有的条目标着 stdio 却只给了 url
            String type = httpTypeOf(str(server, "type"), transport, url);
            config.type(type).url(url).label(McpTypeResolver.displayName(type) + " · " + url);
        } else if (Assert.isNotEmpty(command)) {
            if (isExamplePlaceholder(command) || args.stream().anyMatch(ModelScopeMcpMarket::isExamplePlaceholder)) {
                // 片段里混入的「existing-server: {command: "..."}」之类示例，不是真配置
                return null;
            }
            config.type(McpTypeResolver.TYPE_STDIO).command(command).runtime(command).args(args)
                    .label("stdio · " + command + (args.isEmpty() ? "" : " " + String.join(" ", args)));
        } else {
            return null;
        }

        config.params(parseParams(server, parameters));
        return config;
    }

    /** 远程传输类型归一化：先看片段 type，再看外层 transport，都认不出时按 url 判断 */
    static String httpTypeOf(String rawType, String transport, String url) {
        for (String raw : new String[]{rawType, transport}) {
            if (Assert.isEmpty(raw)) {
                continue;
            }
            String std = McpTypeResolver.standardize(raw.replaceAll("\\s+", "").toLowerCase(Locale.ROOT));
            if (McpTypeResolver.isHttpType(std)) {
                return std;
            }
        }
        String path = url.toLowerCase(Locale.ROOT);
        int q = path.indexOf('?');
        if (q >= 0) {
            path = path.substring(0, q);
        }
        return path.endsWith("/sse") ? McpTypeResolver.TYPE_SSE : McpTypeResolver.TYPE_STREAMABLE;
    }

    /**
     * 参数清单：以 {@code parameters} 为准（带说明与必填），再补上片段 env/headers 里出现、
     * 但清单里没有的键，避免漏配。片段里的取值是占位文案时不预填。
     */
    static List<McpMarketParam> parseParams(ONode server, ONode parameters) {
        Map<String, String> envValues = stringMap(server.get("env"));
        Map<String, String> headerValues = stringMap(server.get("headers"));

        Map<String, McpMarketParam> params = new LinkedHashMap<>();

        if (parameters != null && parameters.isObject()) {
            for (ONode p : parameters.getObject().values()) {
                if (p == null || !p.isObject()) {
                    continue;
                }
                String name = str(p, "name");
                if (Assert.isEmpty(name)) {
                    continue;
                }
                String in = normalizeIn(str(p, "in"));
                String description = str(p, "description");
                String value = McpMarketParam.IN_HEADER.equals(in) ? headerValues.get(name)
                        : (McpMarketParam.IN_ENV.equals(in) ? envValues.get(name) : null);
                params.put(in + ":" + name, param(name, in, description, bool(p, "required"), value));
            }
        }

        for (Map.Entry<String, String> e : envValues.entrySet()) {
            params.putIfAbsent(McpMarketParam.IN_ENV + ":" + e.getKey(),
                    param(e.getKey(), McpMarketParam.IN_ENV, null, false, e.getValue()));
        }
        for (Map.Entry<String, String> e : headerValues.entrySet()) {
            params.putIfAbsent(McpMarketParam.IN_HEADER + ":" + e.getKey(),
                    param(e.getKey(), McpMarketParam.IN_HEADER, null, false, e.getValue()));
        }

        return new ArrayList<>(params.values());
    }

    private static McpMarketParam param(String name, String in, String description, boolean required, String value) {
        boolean secret = isSecretName(name);
        String defaultValue = value != null && !isPlaceholderValue(value) ? value : null;

        String prefix = null;
        if (McpMarketParam.IN_HEADER.equals(in)) {
            prefix = McpAuthTemplate.schemePrefix(value);
            if (prefix == null && "authorization".equalsIgnoreCase(name)) {
                // 说明里常写「格式：Bearer sk-xxx」，方案前缀预填，用户只补 key
                prefix = description != null && description.toLowerCase(Locale.ROOT).contains("bearer ") ? "Bearer " : null;
            }
            if (prefix != null && defaultValue != null && defaultValue.trim().equalsIgnoreCase(prefix.trim())) {
                defaultValue = null;
            }
        }
        if (secret && defaultValue != null && prefix == null) {
            // 机密项即使片段里有值也多半是示例，不预填
            defaultValue = null;
        }

        return new McpMarketParam()
                .name(name)
                .in(in)
                .description(McpAuthTemplate.hint(description))
                .required(required)
                .secret(secret)
                .defaultValue(defaultValue)
                .valuePrefix(prefix);
    }

    private static String normalizeIn(String in) {
        if (McpMarketParam.IN_HEADER.equalsIgnoreCase(in)) {
            return McpMarketParam.IN_HEADER;
        }
        if (McpMarketParam.IN_QUERY.equalsIgnoreCase(in)) {
            return McpMarketParam.IN_QUERY;
        }
        return McpMarketParam.IN_ENV;
    }

    // ==================== 工具方法 ====================

    /** 占位值：{@code <...>}、YOUR_xxx、your-xxx、YOUR API Key、xxx 等 */
    static boolean isPlaceholderValue(String value) {
        String v = value.trim();
        if (v.isEmpty() || (v.startsWith("<") && v.endsWith(">")) || isExamplePlaceholder(v)) {
            return true;
        }
        String lower = v.toLowerCase(Locale.ROOT);
        return lower.startsWith("your") || lower.contains("<your") || lower.contains("your_api")
                || lower.equals("xxx") || lower.endsWith("-xxx") || lower.contains("替换") || lower.contains("必填");
    }

    private static boolean isExamplePlaceholder(String value) {
        return value != null && value.trim().matches("\\.{2,}|…");
    }

    private static boolean isSecretName(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.contains("key") || lower.contains("token") || lower.contains("secret")
                || lower.contains("password") || lower.contains("authorization");
    }

    private static boolean isHttpUrl(String url) {
        return url != null && url.trim().matches("(?i)https?://\\S+");
    }

    private static boolean isRepositoryUrl(String url) {
        String lower = url.toLowerCase(Locale.ROOT);
        return lower.startsWith("https://github.com/") || lower.startsWith("https://gitee.com/")
                || lower.startsWith("https://gitlab.com/");
    }

    /** 配置名：片段服务名 → 英文名 → id 末段（仅保留 [a-z0-9_-]） */
    static String pickName(String serverKey, String englishName, String id) {
        for (String raw : new String[]{serverKey, englishName, shortName(id)}) {
            String name = suggestName(raw);
            if (name != null) {
                return name;
            }
        }
        return "mcp-server";
    }

    private static String suggestName(String raw) {
        if (Assert.isEmpty(raw)) {
            return null;
        }
        String name = raw.toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9_-]+", "-")
                .replaceAll("-{2,}", "-")
                .replaceAll("^-+|-+$", "");
        if (name.length() > 48) {
            name = name.substring(0, 48).replaceAll("-+$", "");
        }
        return name.isEmpty() ? null : name;
    }

    private static String shortName(String id) {
        if (id == null) {
            return null;
        }
        int slash = id.lastIndexOf('/');
        return slash >= 0 ? id.substring(slash + 1) : id.replaceFirst("^@", "");
    }

    private static String englishName(ONode node) {
        ONode locales = node.get("locales");
        if (locales == null || !locales.isObject()) {
            return null;
        }
        return str(locales.get("en"), "name");
    }

    private static String firstNonEmpty(String... values) {
        for (String v : values) {
            if (Assert.isNotEmpty(v)) {
                return v;
            }
        }
        return null;
    }

    /** 取 {@code data}，失败（含配额超限）时抛出带源站说明的异常 */
    private static ONode dataOf(ONode root) {
        if (root == null || !bool(root, "success")) {
            String message = root == null ? null : firstNonEmpty(str(root, "message"), str(root, "code"));
            throw new IllegalStateException(message == null ? "接口返回失败" : message);
        }
        ONode data = root.get("data");
        if (data == null || !data.isObject()) {
            throw new IllegalStateException("接口返回缺少 data");
        }
        return data;
    }

    private ONode request(String method, String url, String jsonBody) throws Exception {
        HttpUtils http = HttpUtils.http(url)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json")
                .timeout(20000)
                .ssl(SkillMarketSslSupplier.getInstance());
        ProxyConfig.applyIfNeeded(http);
        if (jsonBody != null) {
            http.bodyOfJson(jsonBody);
        }

        try (HttpResponse response = http.exec(method)) {
            String text = response.bodyAsString();
            if (text == null || !text.trim().startsWith("{")) {
                throw new IllegalStateException("HTTP " + response.code());
            }
            // 业务错误（如配额超限）也以 JSON 返回，交给 dataOf 给出源站说明
            return ONode.ofJson(text);
        }
    }

    private static List<String> stringList(ONode node) {
        List<String> list = new ArrayList<>();
        if (node != null && node.isArray()) {
            for (ONode item : node.getArray()) {
                if (item != null && !item.isNull()) {
                    list.add(item.getString());
                }
            }
        }
        return list;
    }

    private static Map<String, String> stringMap(ONode node) {
        Map<String, String> map = new LinkedHashMap<>();
        if (node != null && node.isObject()) {
            for (Map.Entry<String, ONode> e : node.getObject().entrySet()) {
                ONode v = e.getValue();
                map.put(e.getKey(), v == null || v.isNull() ? "" : v.getString());
            }
        }
        return map;
    }

    private static String str(ONode node, String key) {
        if (node == null || !node.isObject()) {
            return null;
        }
        ONode child = node.get(key);
        if (child == null || child.isNull()) {
            return null;
        }
        String value = child.getString();
        return value == null || value.trim().isEmpty() ? null : value.trim();
    }

    private static boolean bool(ONode node, String key) {
        ONode child = node == null ? null : node.get(key);
        return child != null && !child.isNull() && child.getBoolean();
    }

    private static long longOf(ONode node, String key) {
        ONode child = node == null ? null : node.get(key);
        if (child == null || child.isNull()) {
            return 0;
        }
        try {
            return child.getLong();
        } catch (Exception e) {
            return 0;
        }
    }
}

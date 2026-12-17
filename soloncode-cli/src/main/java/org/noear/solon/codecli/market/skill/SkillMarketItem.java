package org.noear.solon.codecli.market.skill;

/**
 * 技能市场列表项实体 — 统一封装技能在列表/搜索中的展示信息。
 *
 * @author noear 2026/5/29 created
 */
public class SkillMarketItem {
    private String slug;
    private String name;
    private String displayName;
    private String summary;
    private String description;
    private String ownerHandle;
    private String url;        // 技能市场详情页 URL
    private long installs;
    private long stars;
    private String version;    // 最新版本号（可能为空，市场不一定返回）
    private String iconUrl;    // 图标地址（可能为空，市场不一定返回；前端经后端代理加载）
    /**
     * 安装引用（可为空，为空时按 slug 安装）。
     * <p>部分市场的 slug 不唯一（如 ClawHub 允许不同发布者使用同名 slug），
     * 安装时需带上发布者；本地目录名与“已安装”判断仍用 slug。</p>
     */
    private String installRef;

    public SkillMarketItem() {
    }

    public SkillMarketItem slug(String slug) { this.slug = slug; return this; }
    public SkillMarketItem name(String name) { this.name = name; return this; }
    public SkillMarketItem displayName(String displayName) { this.displayName = displayName; return this; }
    public SkillMarketItem summary(String summary) { this.summary = summary; return this; }
    public SkillMarketItem description(String description) { this.description = description; return this; }
    public SkillMarketItem ownerHandle(String ownerHandle) { this.ownerHandle = ownerHandle; return this; }
    public SkillMarketItem url(String url) { this.url = url; return this; }
    public SkillMarketItem installs(long installs) { this.installs = installs; return this; }
    public SkillMarketItem stars(long stars) { this.stars = stars; return this; }
    public SkillMarketItem version(String version) { this.version = version; return this; }
    public SkillMarketItem iconUrl(String iconUrl) { this.iconUrl = iconUrl; return this; }
    public SkillMarketItem installRef(String installRef) { this.installRef = installRef; return this; }

    public String getSlug() { return slug; }
    public void setSlug(String slug) { this.slug = slug; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getDisplayName() { return displayName; }
    public void setDisplayName(String displayName) { this.displayName = displayName; }
    public String getSummary() { return summary; }
    public void setSummary(String summary) { this.summary = summary; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public String getOwnerHandle() { return ownerHandle; }
    public void setOwnerHandle(String ownerHandle) { this.ownerHandle = ownerHandle; }
    public String getUrl() { return url; }
    public void setUrl(String url) { this.url = url; }
    public long getInstalls() { return installs; }
    public void setInstalls(long installs) { this.installs = installs; }
    public long getStars() { return stars; }
    public void setStars(long stars) { this.stars = stars; }
    public String getVersion() { return version; }
    public void setVersion(String version) { this.version = version; }
    public String getIconUrl() { return iconUrl; }
    public void setIconUrl(String iconUrl) { this.iconUrl = iconUrl; }
    public String getInstallRef() { return installRef; }
    public void setInstallRef(String installRef) { this.installRef = installRef; }
}

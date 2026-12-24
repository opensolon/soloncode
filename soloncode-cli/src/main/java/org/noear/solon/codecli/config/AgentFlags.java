package org.noear.solon.codecli.config;

import org.noear.snack4.ONode;
import org.noear.solon.ai.harness.agent.ProjectRulesSource;
import org.noear.solon.ai.mount.source.FileMountSource;
import org.noear.solon.core.util.DateUtil;
import org.noear.solon.net.http.HttpUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.MalformedURLException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Date;

/**
 *
 * @author noear 2026/4/4 created
 *
 */
public class AgentFlags {
    private final static Logger LOG = LoggerFactory.getLogger(AgentFlags.class);
    public final static String NAME_CONFIG_YML = "config.yml";
    public final static String NAME_SETTINGS_JSON = "settings.json";
    public final static String NAME_AGENTS_MD = "AGENTS.md";

    public final static String X_SESSION_ID = "X-Session-Id";
    public final static String X_SESSION_CWD = "X-Session-Cwd";

    public final static String FLAG_VERSION = "version";
    public final static String FLAG_HELP = "help";

    public final static String FLAG_RUN = "run";
    public final static String FLAG_STREAM = "stream";
    public final static String FLAG_SERVE = "serve";
    public final static String FLAG_ACP = "acp";
    public final static String FLAG_WEB = "web";

    public final static String SCOPE_USER = "user"; //作用域：用户（用局）
    public final static String SCOPE_LOCAL = "workspace"; //作用域：本地
    public final static String SCOPE_BUILTIN = "builtin"; //作用域：内置（不落配置文件，不可删除）

    public final static String TRACE_KEY_MAIN = "__main";

    public static String getVersion() {
        return "v2026.12.24";
    }

    /**
     * 当前运行 SolonCode 的 JVM 版本（如 "21.0.1"、"1.8.0_402"）
     */
    public static String getJavaVersion() {
        return System.getProperty("java.version");
    }

    private static String lastVersion;

    public static String getLastVersion() {
        if (lastVersion == null) {
            try {
                HttpUtils http = HttpUtils.http("https://solon.noear.org/soloncode/info.json")
                        .timeout(2);
                ProxyConfig.applyIfNeeded(http);
                String json = http.get();

                lastVersion = ONode.ofJson(json).get("cli_version").getValueAs();
            } catch (Throwable e) {
                LOG.warn("Update detection failed: {}", e.getMessage());
            }
        }

        return lastVersion;
    }


    public static boolean checkUpdate() {
        String tmp = getLastVersion();
        if (tmp != null) {
            Date lastDate = DateUtil.parseTry(tmp.substring(1));
            Date currDate = DateUtil.parseTry(getVersion().substring(1));

            if (lastDate != null && currDate != null) {
                if (lastDate.getTime() > currDate.getTime()) {
                    return true;
                }
            }
        }

        return false;
    }

    //------------------

    //马具目录
    private static final String harnessHome = ".soloncode/";

    /**
     * 当前目录
     */
    public static String getUserDir() {
        return System.getProperty("user.dir");
    }

    /** 展开启动器可能传入的 shell 风格用户主目录路径。 */
    public static String expandHomePath(String path) {
        if (path == null) return null;
        String value = path.trim();
        String home = getUserHome();
        if ("~".equals(value)) return home;
        if (value.startsWith("~/") || value.startsWith("~\\")) return home + value.substring(1);
        return path;
    }

    /**
     * 用户主目录
     */
    public static String getUserHome() {
        return System.getProperty("user.home");
    }

    public static String getUserPlugins() {
        return Paths.get(getUserHome(), getHarnessHome(), "plugins").toString();

    }

    public static URL getConfigUrl() throws MalformedURLException {
        //1. 工作区配置
        Path path = Paths.get(getUserDir(), getHarnessHome(), NAME_CONFIG_YML);
        if (Files.exists(path)) {
            return path.toUri().toURL();
        }

        //2. 用户目录区配置
        path = Paths.get(getUserHome(), getHarnessHome(), NAME_CONFIG_YML);

        if (Files.exists(path)) {
            return path.toUri().toURL();
        }

        return null;
    }

    /**
     * 用户级 AGENTS.md（{@code ~/.soloncode/AGENTS.md}，所有工作区生效，排在项目各层之前）：
     * 登记给引擎的项目规范机制，主代理与所有子代理都带上、每次运行现读、运行中途的变更以消息追加。
     *
     * <p>项目各层的 AGENTS.md 由引擎自己读。工作区的 {@code .soloncode/AGENTS.md} 已取消（同行都没有这种位置，
     * 与根目录 AGENTS.md 作用重复），见 {@link #getLegacyWorkspaceAgentsMd(String)}。</p>
     */
    public static ProjectRulesSource getUserAgentsMdSource() {
        Path userHarnessHome = Paths.get(getUserHome(), getHarnessHome());
        return ProjectRulesSource.ofUser("~/" + getHarnessHome() + NAME_AGENTS_MD,
                FileMountSource.of(userHarnessHome, true), NAME_AGENTS_MD);
    }

    /**
     * 工作区里已取消的 {@code .soloncode/AGENTS.md}（存在时返回其路径，供启动时告警；不再加载）
     */
    public static Path getLegacyWorkspaceAgentsMd(String workspacePath) {
        if (workspacePath == null || workspacePath.trim().isEmpty()) {
            return null;
        }
        Path path = Paths.get(workspacePath, getHarnessHome(), NAME_AGENTS_MD);
        return Files.isRegularFile(path) ? path : null;
    }

    /**
     * 马具主目录
     */
    public static final String getHarnessHome() {
        return harnessHome;
    }

    /**
     * 马具会话存放区
     */
    public static final String getHarnessSessions() {
        return getHarnessHome() + "sessions/";
    }

    /**
     * 马具技能存放区
     */
    public static final String getHarnessSkills() {
        return getHarnessHome() + "skills/";
    }

    /**
     * 马具子代理描述存放区
     */
    public static final String getHarnessAgents() {
        return getHarnessHome() + "agents/";
    }

    /**
     * 马具命令描述存放区
     */
    public static final String getHarnessCommands() {
        return getHarnessHome() + "commands/";
    }

    /**
     * 马具记忆存放区
     */
    public static final String getHarnessMemory() {
        return getHarnessHome() + "memory/";
    }

    /**
     * 马具下载存放区
     */
    public static final String getHarnessDownload() {
        return getHarnessHome() + "download/";
    }

    /**
     * 马具连接通道存放区
     */
    public static final String getHarnessChannels() {
        return getHarnessHome() + "channels/";
    }

    /**
     * 马具循环任务状态存放区
     */
    public static final String getHarnessLoops() {
        return getHarnessHome() + "loops/";
    }

    /**
     * 马具皮肤存放区（用户安装的本地皮肤）
     */
    public static final String getHarnessSkins() {
        return getHarnessHome() + "skins/";
    }




}

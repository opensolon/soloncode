package org.noear.solon.codecli.market.mcp;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 从 stdio 连接器的启动命令里，严格识别「可以提前准备的本地依赖」。
 *
 * <p>只做识别、不做执行：调用方拿到包名 / 镜像名 / 预热参数后，只运行固定的准备命令
 * （{@code npm cache add}、{@code docker pull}、{@code uvx ... <系统空命令>}），绝不执行配置里的命令本身。
 * 任何一处拿不准（未知选项、路径、URL、非法字符）都返回 {@code null}，表示跳过准备、按原流程继续。</p>
 */
public final class McpMarketPreparation {
    private McpMarketPreparation() { }

    // ==================== 命令归一化 ====================

    /** 归一化后的调用：命令为小写基名（去掉目录与 .exe/.cmd/.bat 后缀） */
    public static final class Invocation {
        public final String command;
        public final List<String> args;

        Invocation(String command, List<String> args) {
            this.command = command;
            this.args = args;
        }
    }

    /**
     * 归一化启动命令：
     * <ul>
     *     <li>{@code C:\...\npx.cmd} → {@code npx}；</li>
     *     <li>Windows 包装写法 {@code cmd /c npx -y pkg} → {@code npx -y pkg}（只拆包装，不执行它）；</li>
     *     <li>{@code uv tool run ...} → {@code uvx ...}（两者同一实现、共用同一份缓存）。</li>
     * </ul>
     */
    public static Invocation normalize(String command, List<String> args) {
        List<String> rest = args == null ? Collections.<String>emptyList() : args;
        String base = baseName(command);

        for (int depth = 0; depth < 2; depth++) {
            if ("cmd".equals(base)) {
                int i = 0;
                // 跳过 /d /s /q 之类开关，直到 /c
                while (i < rest.size() && rest.get(i) != null && rest.get(i).matches("(?i)/[dsq]")) i++;
                if (i + 1 < rest.size() && "/c".equalsIgnoreCase(rest.get(i))) {
                    base = baseName(rest.get(i + 1));
                    rest = rest.subList(i + 2, rest.size());
                    continue;
                }
            }
            break;
        }

        if ("uv".equals(base) && rest.size() >= 2 && "tool".equals(rest.get(0)) && "run".equals(rest.get(1))) {
            base = "uvx";
            rest = rest.subList(2, rest.size());
        }
        return new Invocation(base, new ArrayList<>(rest));
    }

    private static String baseName(String command) {
        if (command == null) return "";
        String name = command.trim();
        int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        if (slash >= 0) name = name.substring(slash + 1);
        return name.toLowerCase(Locale.ROOT).replaceFirst("\\.(exe|cmd|bat)$", "");
    }

    // ==================== npx ====================

    public static String packageArgumentOf(List<String> args) {
        if (args == null || args.isEmpty()) return null;
        // npx 支持包名后带服务参数：按 npx 顺序取首个包目标，之后的值属于服务参数。
        // 显式 --package/-p 优先；非包选项与常见带值选项均不会被当成目标。
        for (int i = 0; i < args.size(); i++) {
            String arg = args.get(i);
            if (arg == null || arg.isEmpty()) return null;
            if ("--package".equals(arg) || "-p".equals(arg)) {
                return ++i < args.size() && isPackage(args.get(i)) ? args.get(i) : null;
            }
            if (arg.startsWith("--package=")) {
                String explicit = arg.substring("--package=".length());
                return isPackage(explicit) ? explicit : null;
            }
            if ("--registry".equals(arg) || "--cache".equals(arg) || "--prefix".equals(arg)) { i++; continue; }
            if ("-y".equals(arg) || "--yes".equals(arg) || "--quiet".equals(arg) || "-q".equals(arg)
                    || "--no-install".equals(arg) || "--".equals(arg)) continue;
            if (arg.startsWith("-") || arg.contains("://")) continue;
            if (isPackage(arg)) return arg;
        }
        return null;
    }

    private static boolean isPackage(String arg) {
        return arg != null && arg.matches("(?:@[A-Za-z0-9._-]+/)?[A-Za-z0-9][A-Za-z0-9._-]*(?:@[A-Za-z0-9.*~+_-]+)?");
    }

    /** 只放行已知 Puppeteer 浏览器安装命令及严格版本目标，避免执行任意 npx 子命令。 */
    public static String puppeteerBrowserInstallTarget(List<String> args) {
        if (args == null || args.size() != 3 || !"@puppeteer/browsers".equals(args.get(0)) || !"install".equals(args.get(1))) {
            return null;
        }
        String target = args.get(2);
        return target.matches("(?:chromedriver|chrome|chrome-headless-shell|firefox)@[0-9A-Za-z._-]+") ? target : null;
    }

    // ==================== uvx ====================

    /** Python 包需求：名称 + 可选 extras + 可选版本（{@code ==1.2}、{@code ~=1.2}、{@code @1.2}、{@code @latest}）；不接受 URL、路径、git 源 */
    private static final String PY_SPEC =
            "[A-Za-z0-9][A-Za-z0-9._-]*(?:\\[[A-Za-z0-9._-]+(?:,[A-Za-z0-9._-]+)*\\])?"
                    + "(?:(?:==|~=|>=|<=|!=)[A-Za-z0-9.*+!_-]+|@[A-Za-z0-9.*+!_-]+)?";
    /** Python 版本请求：{@code 3.12}、{@code cpython@3.12}、{@code python3.11}；不接受解释器路径 */
    private static final String PY_VERSION = "[A-Za-z0-9][A-Za-z0-9._@+-]*";
    /** 不影响环境内容、可原样带给预热命令的开关 */
    private static final Set<String> UVX_PASSTHROUGH_FLAGS = new HashSet<>(Arrays.asList(
            "-q", "--quiet", "--no-progress", "--native-tls"));

    /**
     * uvx 预热参数：返回放在 {@code uvx} 与系统空命令之间的参数（白名单选项 + {@code --from <包>}）。
     *
     * <p>预热必须与真实启动解析出同一个环境才能命中缓存（实测带 {@code --no-build} 预热后真实启动不复用），
     * 所以 {@code --with}/{@code --python} 原样保留；包需求放进 {@code --from}，命令位置换成绝对路径的系统空命令，
     * 这样不会启动 MCP 服务、也不会被包里自带的同名可执行文件劫持。</p>
     *
     * <p>出现白名单以外的选项（如 {@code --index-url}、{@code --with-editable}、{@code --isolated}）一律返回 null 跳过。</p>
     */
    public static List<String> uvxPrewarmArgs(List<String> args) {
        if (args == null || args.isEmpty()) return null;

        List<String> options = new ArrayList<>();
        String from = null;

        for (int i = 0; i < args.size(); i++) {
            String arg = args.get(i);
            if (arg == null || arg.isEmpty()) return null;

            String name = arg;
            String value = null;
            int eq = arg.indexOf('=');
            if (arg.startsWith("--") && eq > 0) {
                name = arg.substring(0, eq);
                value = arg.substring(eq + 1);
            }

            if ("--from".equals(name) || "--with".equals(name) || "--python".equals(name) || "-p".equals(name)) {
                if (value == null) {
                    if (++i >= args.size()) return null;
                    value = args.get(i);
                }
                boolean python = "--python".equals(name) || "-p".equals(name);
                if (value == null || !value.matches(python ? PY_VERSION : PY_SPEC)) return null;
                if ("--from".equals(name)) {
                    from = value;
                } else {
                    options.add(python ? "--python" : "--with");
                    options.add(value);
                }
                continue;
            }
            if (UVX_PASSTHROUGH_FLAGS.contains(arg)) {
                options.add(arg);
                continue;
            }
            if (arg.startsWith("-")) {
                return null;
            }

            // 第一个位置参数是命令（之后的都是服务参数，与预热无关）
            String requirement;
            if (from != null) {
                requirement = from;
            } else {
                if (!arg.matches(PY_SPEC)) return null;
                requirement = arg;
            }
            options.add("--from");
            options.add(toFromRequirement(requirement));
            return options;
        }
        return null;
    }

    /** {@code pkg@1.2} → {@code pkg==1.2}（兼容不认 @ 写法的旧版 uv）；{@code @latest} 保持原样 */
    private static String toFromRequirement(String spec) {
        int at = spec.lastIndexOf('@');
        if (at > 0 && !"latest".equals(spec.substring(at + 1))) {
            return spec.substring(0, at) + "==" + spec.substring(at + 1);
        }
        return spec;
    }

    // ==================== docker ====================

    /** docker run 中需要带值的选项（值不能被当成镜像名） */
    private static final Set<String> DOCKER_VALUE_OPTIONS = new HashSet<>(Arrays.asList(
            "-e", "--env", "--env-file", "-v", "--volume", "-p", "--publish", "--name", "--network", "--net",
            "-w", "--workdir", "-u", "--user", "--mount", "--entrypoint", "--platform", "-l", "--label",
            "--add-host", "--cpus", "-m", "--memory", "--pull", "-h", "--hostname", "--dns", "--device",
            "--cap-add", "--cap-drop", "--security-opt", "--tmpfs", "--ulimit", "--restart", "--runtime",
            "--shm-size", "--ipc", "--pid", "--gpus", "--log-driver", "--log-opt", "--stop-signal",
            "--group-add", "-a", "--attach", "--label-file", "--volumes-from"));
    /** docker run 中不带值的开关 */
    private static final Set<String> DOCKER_FLAGS = new HashSet<>(Arrays.asList(
            "-i", "--interactive", "-t", "--tty", "--rm", "-d", "--detach", "--init", "--privileged",
            "--read-only", "-P", "--publish-all", "-q", "--quiet", "--no-healthcheck", "--oom-kill-disable"));

    /**
     * 镜像名：只认 {@code docker run [选项] <镜像> [容器参数...]}，按 docker 参数规则跳过选项后取第一个位置参数。
     *
     * <p>{@code docker exec}（进已有容器）等其它子命令、出现未知选项时一律返回 null，避免把容器名或容器内命令
     * 误当成镜像去拉取。拉取镜像本身不运行容器。</p>
     */
    public static String dockerImageOf(List<String> args) {
        if (args == null || args.size() < 2 || !"run".equals(args.get(0))) return null;

        for (int i = 1; i < args.size(); i++) {
            String arg = args.get(i);
            if (arg == null || arg.isEmpty()) return null;
            if (arg.startsWith("--") && arg.indexOf('=') > 2) continue;
            if (DOCKER_VALUE_OPTIONS.contains(arg)) { i++; continue; }
            if (DOCKER_FLAGS.contains(arg) || arg.matches("-[itdPq]{2,}")) continue;
            if (arg.startsWith("-")) return null;

            if (arg.contains("..") || arg.contains("://")) return null;
            return arg.matches("[A-Za-z0-9][A-Za-z0-9._:/@-]*") ? arg : null;
        }
        return null;
    }
}

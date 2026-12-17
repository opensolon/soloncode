package org.noear.solon.codecli.market.mcp;

import java.util.List;

/** 仅从市场提供的 stdio 参数中提取可准备的包或镜像标识。 */
public final class McpMarketPreparation {
    private McpMarketPreparation() { }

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

    /**
     * 判断 `npm cache ls` 输出中是否有该包的 tarball 缓存项（形如 .../@scope/name/-/name-1.0.0.tgz）。
     * 仅有元数据缓存（packument）时返回 false。
     */
    public static boolean hasNpmTarball(String cacheLsOutput, String packageName) {
        if (cacheLsOutput == null || packageName == null) return false;
        String name = packageName;
        int at = name.lastIndexOf('@');
        if (at > 0) name = name.substring(0, at); // 去掉版本，保留 scope 前缀的 @
        String marker = "/" + name + "/-/";
        for (String line : cacheLsOutput.split("\\r?\\n")) {
            if (line.contains(marker) && line.trim().endsWith(".tgz")) return true;
        }
        return false;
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

    public static String dockerImageOf(List<String> args) {
        if (args == null || args.isEmpty()) return null;
        // 官方 Registry 适配器把镜像标识作为最后一个参数追加；不从任意 docker 参数猜镜像。
        String arg = args.get(args.size() - 1);
        if (arg == null || arg.startsWith("-") || arg.contains("..") || arg.contains("://")) return null;
        return arg.matches("[A-Za-z0-9][A-Za-z0-9._:/@-]*") ? arg : null;
    }
}

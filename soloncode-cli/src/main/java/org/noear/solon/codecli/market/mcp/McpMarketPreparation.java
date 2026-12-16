package org.noear.solon.codecli.market.mcp;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** 仅从市场提供的 stdio 参数中提取可准备的包或镜像标识。 */
public final class McpMarketPreparation {
    private McpMarketPreparation() { }

    public static String packageArgumentOf(List<String> args) {
        if (args == null) return null;
        // 市场适配器将包标识放在参数尾部；反向解析避免把运行时选项值误认成包名。
        for (int i = args.size() - 1; i >= 0; i--) {
            String arg = args.get(i);
            if (arg != null && arg.matches("(?:@[A-Za-z0-9._-]+/)?[A-Za-z0-9._-]+(?:@[A-Za-z0-9.*~+_-]+)?")) return arg;
        }
        return null;
    }

    public static String dockerImageOf(List<String> args) {
        if (args == null) return null;
        for (int i = args.size() - 1; i >= 0; i--) {
            String arg = args.get(i);
            if (arg != null && !arg.startsWith("-")
                    && !Arrays.asList("run", "create", "pull", "start", "stop", "inspect", "rm").contains(arg.toLowerCase(Locale.ROOT))
                    && arg.matches("[A-Za-z0-9][A-Za-z0-9._:/@-]*")) return arg;
        }
        return null;
    }
}

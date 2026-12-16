package org.noear.solon.codecli.market.mcp;

import java.util.List;

/** 仅从市场提供的 stdio 参数中提取可准备的包或镜像标识。 */
public final class McpMarketPreparation {
    private McpMarketPreparation() { }

    public static String packageArgumentOf(List<String> args) {
        if (args == null || args.isEmpty()) return null;
        // 仅接受市场适配器追加在参数末尾的包标识；不扫描/猜测其它用户参数。
        String arg = args.get(args.size() - 1);
        if (arg == null || arg.startsWith("-") || arg.contains("://") || arg.contains("/../")) return null;
        return arg.matches("(?:@[A-Za-z0-9._-]+/)?[A-Za-z0-9][A-Za-z0-9._-]*(?:@[A-Za-z0-9.*~+_-]+)?")
                ? arg : null;
    }

    public static String dockerImageOf(List<String> args) {
        if (args == null || args.isEmpty()) return null;
        // 官方 Registry 适配器把镜像标识作为最后一个参数追加；不从任意 docker 参数猜镜像。
        String arg = args.get(args.size() - 1);
        if (arg == null || arg.startsWith("-") || arg.contains("..") || arg.contains("://")) return null;
        return arg.matches("[A-Za-z0-9][A-Za-z0-9._:/@-]*") ? arg : null;
    }
}

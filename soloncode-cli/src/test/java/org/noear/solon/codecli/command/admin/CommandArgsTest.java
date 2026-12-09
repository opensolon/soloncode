package org.noear.solon.codecli.command.admin;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 管理命令参数解析：对齐 claude mcp add 的写法（引号成组且去掉、可重复选项、-- 之后原样）。
 */
class CommandArgsTest {
    private static final CommandArgs.Spec SPEC = new CommandArgs.Spec()
            .value("transport", "-t", "--transport")
            .value("scope", "-s", "--scope")
            .value("env", "-e", "--env")
            .value("header", "-H", "--header")
            .flag("disabled", "--disabled");

    private static CommandArgs parse(String text) {
        return CommandArgs.parse(CommandArgs.tokenize(text), SPEC);
    }

    @Test
    @DisplayName("引号成组且引号本身去掉（CmdUtil 会保留引号，这里不能）")
    void quotesAreGroupedAndStripped() {
        List<CommandArgs.Token> tokens = CommandArgs.tokenize("a \"b c\" 'd e' K=\"x y\"");
        assertEquals(4, tokens.size());
        assertEquals("a", tokens.get(0).text);
        assertEquals("b c", tokens.get(1).text);
        assertEquals("d e", tokens.get(2).text);
        assertEquals("K=x y", tokens.get(3).text);
        assertFalse(tokens.get(0).quoted);
        assertTrue(tokens.get(1).quoted);
    }

    @Test
    @DisplayName("远程服务：选项可在位置参数前后，-H 可重复")
    void remoteServerOptionsAnywhere() {
        CommandArgs args = parse("-t http api https://x.com/mcp -H \"Authorization: Bearer t\" --header X-A:1 -s workspace");
        assertEquals(Arrays.asList("api", "https://x.com/mcp"), args.positionals());
        assertEquals("http", args.value("transport"));
        assertEquals("workspace", args.value("scope"));
        assertEquals(Arrays.asList("Authorization: Bearer t", "X-A:1"), args.values("header"));
        assertFalse(args.hasRest());

        Map<String, String> headers = CommandArgs.parseHeaders(args.values("header"));
        assertEquals("Bearer t", headers.get("Authorization"));
        assertEquals("1", headers.get("X-A"));
    }

    @Test
    @DisplayName("stdio：-- 之后原样作为启动命令（含以 - 开头的参数）")
    void restAfterDoubleDash() {
        CommandArgs args = parse("-e K1=v1 --env=K2=v2 --disabled airtable -- npx -y \"some pkg\" --flag");
        assertEquals(Collections.singletonList("airtable"), args.positionals());
        assertTrue(args.hasRest());
        assertEquals(Arrays.asList("npx", "-y", "some pkg", "--flag"), args.rest());
        assertTrue(args.flag("disabled"));

        Map<String, String> env = CommandArgs.parseEnv(args.values("env"));
        assertEquals("v1", env.get("K1"));
        assertEquals("v2", env.get("K2"));
    }

    @Test
    @DisplayName("引号里的 -- 与 -x 按字面处理")
    void quotedDashIsLiteral() {
        CommandArgs args = parse("name \"--\" \"-t\"");
        assertEquals(Arrays.asList("name", "--", "-t"), args.positionals());
        assertFalse(args.hasRest());
    }

    @Test
    @DisplayName("未知选项与缺值报错（不接受 --api-key 之类未声明的选项）")
    void unknownOptionAndMissingValue() {
        CommandArgs.ArgsException e1 = assertThrows(CommandArgs.ArgsException.class, () -> parse("--api-key sk-1 m"));
        assertTrue(e1.getMessage().contains("--api-key"));

        CommandArgs.ArgsException e2 = assertThrows(CommandArgs.ArgsException.class, () -> parse("name -t"));
        assertTrue(e2.getMessage().contains("-t"));

        assertThrows(CommandArgs.ArgsException.class, () -> CommandArgs.parseEnv(Collections.singletonList("NOVALUE")));
        assertThrows(CommandArgs.ArgsException.class, () -> CommandArgs.parseHeaders(Collections.singletonList("novalue")));
    }

    @Test
    @DisplayName("参数文本从原始输入里取（跳过命令名）")
    void argsTextSkipsCommandName() {
        assertEquals("add -t http a https://x", CommandArgs.argsText("/mcp add -t http a https://x", null));
        assertEquals("", CommandArgs.argsText("/mcp", null));
        assertEquals("a b", CommandArgs.argsText(null, Arrays.asList("a", "b")));
    }
}

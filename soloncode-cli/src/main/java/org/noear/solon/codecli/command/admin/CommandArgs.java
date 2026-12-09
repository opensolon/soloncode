/*
 * Copyright 2017-2026 noear.org and authors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.noear.solon.codecli.command.admin;

import org.noear.solon.lang.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 管理命令的参数解析（对齐 {@code claude mcp add} 的写法）。
 *
 * <ul>
 *   <li>分词：空白分隔，单/双引号成组且引号本身去掉（{@code -H "Authorization: Bearer x"}、{@code KEY="a b"}）；</li>
 *   <li>选项：短名 {@code -t v}、长名 {@code --transport v} 或 {@code --transport=v}；值选项可重复（{@code -e}、{@code -H}）；</li>
 *   <li>选项可写在位置参数前后；{@code --} 之后的内容原样作为剩余参数（stdio 服务的启动命令）。</li>
 * </ul>
 *
 * <p>不复用 {@code CmdUtil.parseArguments}：它保留引号字符，{@code "Authorization: Bearer x"} 会连引号一起进配置。</p>
 *
 * @author noear 2026/12/9 created
 */
public final class CommandArgs {
    /**
     * 分词结果（quoted 表示该词含引号，引号内的 {@code --} 等按字面处理）
     */
    public static final class Token {
        public final String text;
        public final boolean quoted;

        Token(String text, boolean quoted) {
            this.text = text;
            this.quoted = quoted;
        }

        @Override
        public String toString() {
            return text;
        }
    }

    /**
     * 选项声明：值选项与开关，各自可带多个别名（首个为规范名）。
     */
    public static final class Spec {
        private final Map<String, String> valueOptions = new LinkedHashMap<>();
        private final Map<String, String> flagOptions = new LinkedHashMap<>();

        public Spec value(String name, String... aliases) {
            valueOptions.put(name, name);
            for (String alias : aliases) {
                valueOptions.put(alias, name);
            }
            return this;
        }

        public Spec flag(String name, String... aliases) {
            flagOptions.put(name, name);
            for (String alias : aliases) {
                flagOptions.put(alias, name);
            }
            return this;
        }
    }

    /**
     * 参数不合法（消息可直接展示给用户）
     */
    public static class ArgsException extends RuntimeException {
        public ArgsException(String message) {
            super(message);
        }
    }

    private final List<String> positionals;
    private final Map<String, List<String>> values;
    private final Set<String> flags;
    private final List<String> rest;
    private final boolean hasRest;

    private CommandArgs(List<String> positionals, Map<String, List<String>> values, Set<String> flags,
                        List<String> rest, boolean hasRest) {
        this.positionals = positionals;
        this.values = values;
        this.flags = flags;
        this.rest = rest;
        this.hasRest = hasRest;
    }

    // ==================== 分词 ====================

    /**
     * 按 shell 习惯分词：引号成组并去掉引号；未闭合的引号吃到行尾。
     */
    public static List<Token> tokenize(@Nullable String text) {
        List<Token> tokens = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            return tokens;
        }

        StringBuilder current = new StringBuilder();
        boolean inToken = false;
        boolean quoted = false;
        char quoteChar = 0;

        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);

            if (quoteChar != 0) {
                if (c == quoteChar) {
                    quoteChar = 0;
                } else {
                    current.append(c);
                }
                continue;
            }

            if (c == '"' || c == '\'') {
                quoteChar = c;
                quoted = true;
                inToken = true;
            } else if (Character.isWhitespace(c)) {
                if (inToken) {
                    tokens.add(new Token(current.toString(), quoted));
                    current.setLength(0);
                    inToken = false;
                    quoted = false;
                }
            } else {
                current.append(c);
                inToken = true;
            }
        }

        if (inToken) {
            tokens.add(new Token(current.toString(), quoted));
        }
        return tokens;
    }

    /**
     * 取命令名之后的参数文本（原始输入为空时退回已切好的参数）。
     *
     * @param rawInput    用户原始输入（含命令前缀与命令名）
     * @param fallbackArgs 原始输入不可用时的参数
     */
    public static String argsText(@Nullable String rawInput, @Nullable List<String> fallbackArgs) {
        if (rawInput != null) {
            String text = rawInput.trim();
            int idx = 0;
            while (idx < text.length() && Character.isWhitespace(text.charAt(idx)) == false) {
                idx++;
            }
            return text.substring(idx).trim();
        }

        if (fallbackArgs == null || fallbackArgs.isEmpty()) {
            return "";
        }
        return String.join(" ", fallbackArgs);
    }

    // ==================== 解析 ====================

    /**
     * 按选项声明解析。
     *
     * @throws ArgsException 未知选项、值选项缺值
     */
    public static CommandArgs parse(List<Token> tokens, Spec spec) {
        List<String> positionals = new ArrayList<>();
        Map<String, List<String>> values = new LinkedHashMap<>();
        Set<String> flags = new LinkedHashSet<>();
        List<String> rest = new ArrayList<>();
        boolean hasRest = false;

        for (int i = 0; i < tokens.size(); i++) {
            Token token = tokens.get(i);
            String text = token.text;

            if (hasRest) {
                rest.add(text);
                continue;
            }

            if (token.quoted || text.length() < 2 || text.charAt(0) != '-') {
                positionals.add(text);
                continue;
            }

            if ("--".equals(text)) {
                hasRest = true;
                continue;
            }

            String name;
            String inlineValue = null;
            if (text.startsWith("--")) {
                int eq = text.indexOf('=');
                if (eq > 0) {
                    name = text.substring(0, eq);
                    inlineValue = text.substring(eq + 1);
                } else {
                    name = text;
                }
            } else {
                name = text;
            }

            String valueName = spec.valueOptions.get(name);
            if (valueName != null) {
                String value = inlineValue;
                if (value == null) {
                    if (i + 1 >= tokens.size()) {
                        throw new ArgsException("option " + name + " requires a value");
                    }
                    value = tokens.get(++i).text;
                }
                values.computeIfAbsent(valueName, k -> new ArrayList<>()).add(value);
                continue;
            }

            String flagName = spec.flagOptions.get(name);
            if (flagName != null && inlineValue == null) {
                flags.add(flagName);
                continue;
            }

            throw new ArgsException("unknown option: " + name);
        }

        return new CommandArgs(positionals, values, flags, rest, hasRest);
    }

    // ==================== 读取 ====================

    public int positionalCount() {
        return positionals.size();
    }

    public @Nullable String positional(int index) {
        return index >= 0 && index < positionals.size() ? positionals.get(index) : null;
    }

    public List<String> positionals() {
        return Collections.unmodifiableList(positionals);
    }

    /**
     * 值选项的最后一个值（未给出为 null）
     */
    public @Nullable String value(String name) {
        List<String> list = values.get(name);
        return list == null || list.isEmpty() ? null : list.get(list.size() - 1);
    }

    /**
     * 值选项的全部值（未给出为空列表）
     */
    public List<String> values(String name) {
        List<String> list = values.get(name);
        return list == null ? Collections.<String>emptyList() : Collections.unmodifiableList(list);
    }

    public boolean has(String name) {
        return values.containsKey(name) || flags.contains(name);
    }

    public boolean flag(String name) {
        return flags.contains(name);
    }

    /**
     * {@code --} 之后的剩余参数
     */
    public List<String> rest() {
        return Collections.unmodifiableList(rest);
    }

    /**
     * 是否出现了 {@code --}
     */
    public boolean hasRest() {
        return hasRest;
    }

    // ==================== 键值解析 ====================

    /**
     * 解析 {@code KEY=VALUE}（环境变量）
     */
    public static Map<String, String> parseEnv(List<String> items) {
        Map<String, String> map = new LinkedHashMap<>();
        for (String item : items) {
            int eq = item.indexOf('=');
            if (eq <= 0) {
                throw new ArgsException("invalid env, expected KEY=VALUE: " + item);
            }
            map.put(item.substring(0, eq).trim(), item.substring(eq + 1));
        }
        return map;
    }

    /**
     * 解析 {@code "Name: Value"}（请求头；同时兼容 {@code Name=Value}）
     */
    public static Map<String, String> parseHeaders(List<String> items) {
        Map<String, String> map = new LinkedHashMap<>();
        for (String item : items) {
            int colon = item.indexOf(':');
            int eq = item.indexOf('=');
            int sep = colon > 0 ? colon : eq;
            if (sep <= 0) {
                throw new ArgsException("invalid header, expected \"Name: Value\": " + item);
            }
            String key = item.substring(0, sep).trim();
            if (key.isEmpty()) {
                throw new ArgsException("invalid header, expected \"Name: Value\": " + item);
            }
            map.put(key, item.substring(sep + 1).trim());
        }
        return map;
    }
}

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
package org.noear.solon.codecli.config.admin;

import org.noear.solon.ai.chat.ChatConfig;
import org.noear.solon.codecli.config.entity.ModelDo;
import org.noear.solon.codecli.model.discovery.ModelApiUrl;
import org.noear.solon.core.util.Assert;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 模型配置规范化（设置页与 /llm 命令共用，保证两条入口写进 settings.json 的内容一致）。
 *
 * @author noear 2026/12/9 created
 */
public final class ModelDoNormalizer {
    /** 模型名上下文长度后缀正则，如 glm5.2[1m]、glm5.2[256k] */
    private static final Pattern CONTEXT_SUFFIX_PATTERN = Pattern.compile("^(\\d+(?:\\.\\d+)?)([km])$", Pattern.CASE_INSENSITIVE);

    private ModelDoNormalizer() {
    }

    /**
     * 新增模型时的完整规范化：上下文长度后缀、接口规范、输入类型。
     */
    public static void normalizeForAdd(ModelDo config) {
        applyContextSuffix(config);
        ModelApiUrl.normalize(config);
        normalizeInputModalities(config);
    }

    /**
     * 解析模型名中的上下文长度后缀，如 glm5.2[1m] -> 1000000，glm5.2[256k] -> 256000
     * 支持 k（千）和 m（百万）单位；无有效后缀返回 -1
     */
    public static long parseContextLengthSuffix(String modelId) {
        if (Assert.isEmpty(modelId)) {
            return -1;
        }
        int idx = modelId.lastIndexOf('[');
        if (idx < 0 || modelId.endsWith("]") == false) {
            return -1;
        }
        String suffix = modelId.substring(idx + 1, modelId.length() - 1).trim();
        Matcher m = CONTEXT_SUFFIX_PATTERN.matcher(suffix);
        if (m.matches() == false) {
            return -1;
        }
        double value = Double.parseDouble(m.group(1));
        String unit = m.group(2).toLowerCase();
        return (long) Math.round(value * ("m".equals(unit) ? 1_000_000 : 1_000));
    }

    /**
     * 剥离模型名中的上下文长度后缀，如 glm5.2[1m] -> glm5.2；无有效后缀原样返回
     */
    public static String stripContextLengthSuffix(String modelId) {
        if (Assert.isEmpty(modelId) || parseContextLengthSuffix(modelId) < 0) {
            return modelId;
        }
        int idx = modelId.lastIndexOf('[');
        return modelId.substring(0, idx);
    }

    /**
     * 处理单个模型配置的模型名后缀（Claude Code 风格）：
     * 若 model 带 [1m]/[256k] 后缀，则剥离为纯 id，并用后缀解析值设置上下文长度。
     * 后缀为用户在模型名中显式指定，优先级最高，会覆盖已有的上下文长度。
     */
    public static void applyContextSuffix(ModelDo config) {
        if (config == null) {
            return;
        }
        String rawModel = config.getModel();
        long suffixLength = parseContextLengthSuffix(rawModel);
        if (suffixLength <= 0) {
            return;
        }
        config.setModel(stripContextLengthSuffix(rawModel));
        config.setContextLength(suffixLength);
    }

    /**
     * 规范化输入类型：空列表（或只有空白项）归为 null，不写进 settings.json。
     * 空白与大小写由 {@link ChatConfig#acceptsInput} 比较时处理，这里不改写。
     */
    public static void normalizeInputModalities(ChatConfig config) {
        if (config.getInputModalities() != null) {
            boolean declared = false;
            for (String m : config.getInputModalities()) {
                if (m != null && m.trim().isEmpty() == false) {
                    declared = true;
                    break;
                }
            }
            if (declared == false) {
                config.setInputModalities(null);
            }
        }
    }
}

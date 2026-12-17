package org.noear.solon.codecli.api.web.settings;

import org.noear.snack4.ONode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 常用供应商预设（资源文件 llm-provider-presets.json）。
 *
 * <p>只用于填充「添加供应商」表单的初始值（名称、接口规范、地址），用户仍可修改；
 * 地址集中在资源文件里维护，过期时只改这一处。</p>
 */
final class LlmProviderPresets {
    private static final Logger LOG = LoggerFactory.getLogger(LlmProviderPresets.class);
    static final String RESOURCE = "llm-provider-presets.json";

    private static volatile List<Map<String, Object>> cached;

    private LlmProviderPresets() {
    }

    static List<Map<String, Object>> load() {
        List<Map<String, Object>> list = cached;
        if (list == null) {
            list = Collections.unmodifiableList(read());
            cached = list;
        }
        return list;
    }

    private static List<Map<String, Object>> read() {
        List<Map<String, Object>> list = new ArrayList<>();
        try (InputStream in = LlmProviderPresets.class.getResourceAsStream(RESOURCE)) {
            if (in == null) {
                LOG.warn("[Settings] Provider presets resource not found: {}", RESOURCE);
                return list;
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            ONode root = ONode.ofJson(new String(out.toByteArray(), StandardCharsets.UTF_8));
            for (ONode node : root.getArray()) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("id", node.get("id").getString());
                item.put("label", node.get("label").getString());
                item.put("name", node.get("name").getString());
                item.put("standard", node.get("standard").getString("openai"));
                item.put("apiUrl", node.get("apiUrl").getString());
                item.put("keyRequired", node.get("keyRequired").getBoolean(true));
                list.add(item);
            }
        } catch (Exception e) {
            LOG.warn("[Settings] Failed to read provider presets: {}", e.getMessage());
        }
        return list;
    }
}

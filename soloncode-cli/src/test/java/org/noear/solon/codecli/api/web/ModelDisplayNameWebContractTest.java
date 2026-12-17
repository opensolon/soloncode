package org.noear.solon.codecli.api.web;

import org.junit.jupiter.api.Test;
import org.noear.solon.codecli.api.web.controller.ChatWebController;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * 模型显示名契约测试。
 *
 * <p>规则：输入面板、自动任务和智能体编辑的模型项统一为两行「model / provider [standard]」（chat-model-selector.js modelItemHtml），
 * 列表按 model 排序使同一模型的不同供应商排在一起；触发器展示 model 字段（缺失时回退 name），
 * 完整 name 保留在 title；选中值、去重键、状态比较一律仍用完整 name，避免同名模型串号。</p>
 */
public class ModelDisplayNameWebContractTest {
    @Test
    void sharedHelperPrefersModelFieldAndFallsBackToName() throws IOException {
        String base = resourceText("/static/js/chat/chat-model-selector.js");

        assertTrue(base.contains("window.modelDisplayName = function (m) {"),
                "显示名必须由 chat-model-selector.js 提供共享 helper（其余脚本只调用，不各写一份）");
        assertTrue(base.contains("var display = (m.model || '').trim();"),
                "显示名必须优先取 model 字段");
        assertTrue(base.contains("return display !== '' ? display : (m.name || '').trim();"),
                "model 为空时必须回退到 name，保证自定义命名用户不受影响");
        // provider 为空的模型（直接在设置里添加）必须能从 name 里剥出前缀，否则短名撞车无法区分
        assertTrue(base.contains("window.modelProviderLabel = function (m) {"),
                "必须提供来源标签 helper（provider 缺失时回退 name 前缀）");
        assertTrue(base.contains("window.compareModelItem = function (a, b) {"),
                "前端排序必须由 chat-model-selector.js 统一提供（与后端 compareModelItem 同规则）");
        assertTrue(base.contains("window.modelItemHtml = function (m) {"),
                "模型下拉项内容必须由 chat-model-selector.js 统一产出（输入面板与自动任务共用）");
        assertTrue(base.contains("'<span class=\"model-item-name\">' + escapeHtml(window.modelDisplayName(m))"),
                "下拉项第一行必须是 model");
        assertTrue(base.contains("'<span class=\"model-item-standard\">[' + escapeHtml(standard) + ']</span></span>'"),
                "下拉项第二行必须以 [standard] 结尾（前面是 provider）");
    }

    @Test
    void chatModelListKeepsNameAsSelectionKeyAndShowsFullName() throws IOException {
        String js = resourceText("/static/js/chat/chat-model-selector.js");

        assertTrue(js.contains("data-model=\"' + escapeHtml(m.name) + '\" data-search=\""),
                "下拉项 data-model 必须保留完整 name（选中与回填的锚点）");
        assertTrue(js.contains("var cls = m.name === currentModel ? ' active' : '';"),
                "选中态比较必须用完整 name，否则不同供应商的同名模型会一起高亮");
        assertTrue(js.contains("+ window.modelItemHtml(m)"),
                "输入面板下拉项必须复用共享的 model / provider [standard] 两行样式");
        assertTrue(js.contains("function modelDisplayOf(modelName) {"),
                "触发器需要按 name 反查显示名");
        assertTrue(js.contains("var searchKey = (m.name + ' ' + (m.model || '') + ' ' + window.modelProviderLabel(m)).toLowerCase();"),
                "搜索键必须汇总完整名、短名与来源标签（provider 缺失时回退 name 前缀）");
        assertTrue(js.contains("$(this).attr('data-search')"),
                "搜索输入必须匹配 data-search");
    }

    @Test
    void automationAndAgentEditorsReuseTheSameDisplayRule() throws IOException {
        String automation = resourceText("/static/js/management/management-automation.js");
        assertTrue(automation.contains("label: window.modelDisplayName(x) || v,"),
                "自动化任务页模型项必须使用显示名");
        assertTrue(automation.contains("html: window.modelItemHtml(x),"),
                "自动化任务页模型项必须与输入面板同一份条目样式");
        assertTrue(automation.contains("var desc = x.description || '';"),
                "自动化任务页必须读 description（接口字段名），此前读 desc 导致描述恒为空");
        assertTrue(automation.contains("function syncSelTrigger(box, value, emptyLabel, labelMap) {"),
                "触发器文案与 title 必须集中在一处同步，避免回显与手动选中两条路径不一致");
        assertTrue(automation.contains("current.setAttribute('title', value);"),
                "触发器的 title 必须保留完整模型值，供同名区分与溯源");
        assertTrue(automation.contains("syncSelTrigger(box, selected, emptyLabel, labelMap);"),
                "下拉项渲染后必须回写触发器，否则编辑既有任务时停在带供应商前缀的完整名上");

        String agents = resourceText("/static/js/management/management-agents.js");
        assertTrue(agents.contains("if (!name || seen[name]) return;"),
                "智能体模型下拉的去重键必须仍是完整 name，不能改成 model");
        assertTrue(agents.contains("+ window.modelItemHtml(item)"),
                "智能体模型下拉必须与输入面板同一份条目样式");
        assertTrue(agents.contains(".sort(window.compareModelItem)"),
                "智能体模型下拉必须按 model 排序（数据源按 name 排，需前端重排）");
    }

    @Test
    void modelListEndpointExposesProviderForDisambiguation() throws IOException {
        Path src = Paths.get("src/main/java/org/noear/solon/codecli/api/web/controller/ChatWebController.java");
        assumeTrue(Files.exists(src), "仅在工作目录为模块根时校验源码");

        String controller = new String(Files.readAllBytes(src), StandardCharsets.UTF_8);
        assertTrue(controller.contains("item.put(\"provider\", config.getProvider());"),
                "/web/chat/models 必须返回 provider，供短名同名时在副标题区分");
        assertTrue(controller.contains("list.sort(ChatWebController::compareModelItem);"),
                "/web/chat/models 必须按 model 排序");
    }

    @Test
    void modelListSortsByModelThenProvider() {
        List<Map> list = new ArrayList<>();
        list.add(item("zeta-glm-5", "glm-5", "zeta"));
        list.add(item("alpha-kimi-k2", "kimi-k2", "alpha"));
        list.add(item("alpha-glm-5", "glm-5", "alpha"));
        list.add(item("custom", "", ""));
        list.sort(ChatWebController::compareModelItem);

        List<String> names = new ArrayList<>();
        for (Map m : list) names.add((String) m.get("name"));
        // name 不参与主排序：同为 glm-5 的两个供应商相邻，model 为空时用 name 参与排序
        assertEquals(Arrays.asList("custom", "alpha-glm-5", "zeta-glm-5", "alpha-kimi-k2"), names);
    }

    private static Map<String, Object> item(String name, String model, String provider) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("model", model);
        m.put("provider", provider);
        return m;
    }

    private static String resourceText(String path) throws IOException {
        try (InputStream in = ModelDisplayNameWebContractTest.class.getResourceAsStream(path)) {
            if (in == null) throw new IOException("Missing resource: " + path);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            for (int n; (n = in.read(buffer)) >= 0; ) out.write(buffer, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}

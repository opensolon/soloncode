package org.noear.solon.codecli.config.entity;

import org.noear.solon.ai.chat.ChatConfig;
import org.noear.solon.codecli.config.AgentFlags;

import java.util.Map;

/**
 *
 * @author noear 2026/6/4 created
 *
 */
public class ModelDo extends ChatConfig {
    private boolean visibled = true;
    private boolean selected = true;

    //作用域（全局或本地）
    private String scope = AgentFlags.SCOPE_USER;
    private Map<String, Object> capabilities;


    public void setScope(String scope) {
        this.scope = scope;
    }

    public String getScope() {
        return scope;
    }

    public boolean isVisibled() {
        return visibled;
    }

    public void setVisibled(boolean visibled) {
        this.visibled = visibled;
    }

    public boolean isSelected() {
        return selected;
    }

    public void setSelected(boolean selected) {
        this.selected = selected;
    }

    @Override
    public boolean isEnabled() {
        return visibled && selected && enabled;
    }

    /**
     * 模型自身的启停开关（不含供应商启停 {@code visibled} 与目录勾选 {@code selected}）。
     * <p>不是 bean getter，不会被序列化；供设置页把「开关状态」和「最终是否可用」分开显示。</p>
     */
    public boolean selfEnabled() {
        return super.isEnabled();
    }
}

package org.noear.solon.codecli.api.web;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 技能市场「安装到」下拉：
 * 1) 下拉超出卡片、压在下一张卡片上；按下鼠标时卡片 :active 的 scale 会产生新层叠上下文，
 *    导致下一张卡片盖住下拉，后两项（@user-skills/@workspace-skills）点不到。展开时须把卡片抬起并取消 scale。
 * 2) 安装请求用 installRef（ClawHub 同名 slug 需带发布者），已安装判断仍用 slug。
 */
class SkillInstallDropdownWebContractTest {

    @Test
    void openDropdownLiftsItsCardAboveSiblings() throws IOException {
        String css = resource("/static/css/settings.css");
        String rule = ".settings-list-item:has(.skill-install-dropdown.active) {";
        int at = css.indexOf(rule);
        assertTrue(at >= 0, "展开下拉的卡片需要单独的层叠规则");
        String body = css.substring(at, css.indexOf('}', at));
        assertTrue(body.contains("z-index"), "展开下拉的卡片应抬到兄弟卡片之上");
        assertTrue(body.contains("transform: none"), "取消 :active 的 scale，避免按下时下拉被下一张卡片遮挡");
        assertTrue(at > css.indexOf(".settings-list-item:active"), "须在 :active 规则之后，保证覆盖");
    }

    @Test
    void externalPageActionUsesConnectorButtonStyleAndPrecedesInstallAction() throws IOException {
        String js = resource("/static/js/management/management-skills.js");
        int external = js.indexOf("class=\"skill-install-btn skill-item-external-btn\"");
        int install = js.indexOf("class=\"skill-install-btn\" data-slug=");

        assertTrue(external >= 0, "技能外链按钮应使用连接器市场相同的 skill-install-btn 风格");
        assertTrue(install > external, "技能外链按钮应位于安装到按钮左侧");
        assertTrue(js.contains("var SVG_EXTERNAL = '<svg"), "外链按钮应使用 SVG 图标，不使用符号字形");
    }

    @Test
    void installUsesInstallRefButInstalledStateUsesSlug() throws IOException {
        String js = resource("/static/js/management/management-skills.js");
        assertTrue(js.contains("var installRef = skill.installRef || name;"));
        assertTrue(js.contains("slug: $dropdown.attr('data-install-ref') || slug"));
        assertTrue(js.contains("slug: $btn.attr('data-install-ref') || slug"));
        assertTrue(js.contains("var isInstalled = !!installedMap[name];"));
    }

    private String resource(String path) throws IOException {
        try (InputStream in = getClass().getResourceAsStream(path)) {
            assertNotNull(in, "missing resource: " + path);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}

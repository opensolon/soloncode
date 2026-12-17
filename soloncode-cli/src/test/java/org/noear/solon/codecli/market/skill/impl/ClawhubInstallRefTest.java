package org.noear.solon.codecli.market.skill.impl;

import org.junit.jupiter.api.Test;
import org.noear.solon.codecli.market.skill.SkillMarketDetail;
import org.noear.solon.codecli.market.skill.SkillMarketItem;
import org.noear.solon.core.handle.Result;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * ClawHub 同名 slug（如 markitdown 有多个发布者）必须带 owner 才能定位与安装。
 * 解析部分为纯单元测试；detail/install 真实调用 clawhub.ai（禁止 mock）。
 */
class ClawhubInstallRefTest {

    @Test
    void parsesOwnerSlugAndRejectsUnsafeRefs() {
        assertArrayEquals(new String[]{"jeminay", "markitdown"}, ClawhubSkillMarket.parseInstallRef("jeminay/markitdown"));
        assertArrayEquals(new String[]{"jeminay", "markitdown"}, ClawhubSkillMarket.parseInstallRef("@jeminay/markitdown"));
        assertArrayEquals(new String[]{null, "markitdown"}, ClawhubSkillMarket.parseInstallRef("markitdown"));
        assertNull(ClawhubSkillMarket.parseInstallRef("../markitdown"));
        assertNull(ClawhubSkillMarket.parseInstallRef("jeminay/../x"));
        assertNull(ClawhubSkillMarket.parseInstallRef("a/b/c"));
        assertNull(ClawhubSkillMarket.parseInstallRef("owner/sl ug"));
        assertEquals("jeminay/markitdown", ClawhubSkillMarket.installRefOf("jeminay", "markitdown"));
        assertEquals("markitdown", ClawhubSkillMarket.installRefOf(null, "markitdown"));
    }

    @Test
    void searchItemsCarryOwnerQualifiedInstallRef() {
        Result<java.util.List<SkillMarketItem>> page = new ClawhubSkillMarket().search("MarkItDown", 20);
        assertEquals(200, page.getCode(), page.getDescription());
        SkillMarketItem item = page.getData().stream()
                .filter(i -> "markitdown".equals(i.getSlug()) && "jeminay".equals(i.getOwnerHandle()))
                .findFirst().orElse(null);
        assertNotNull(item, "搜索结果应包含 jeminay/markitdown");
        assertEquals("jeminay/markitdown", item.getInstallRef());
    }

    @Test
    void ambiguousSlugResolvesWithOwner() throws Exception {
        ClawhubSkillMarket market = new ClawhubSkillMarket();

        Result<SkillMarketDetail> ambiguous = market.detail("markitdown");
        assertNotEquals(200, ambiguous.getCode(), "不带发布者的同名 slug 无法唯一定位");

        Result<SkillMarketDetail> detail = market.detail("jeminay/markitdown");
        assertEquals(200, detail.getCode(), detail.getDescription());
        assertEquals("markitdown", detail.getData().getSlug());

        Path dir = Files.createTempDirectory("clawhub-ref-");
        try {
            Result<String> installed = market.install("jeminay/markitdown", dir);
            assertEquals(200, installed.getCode(), installed.getDescription());
            assertTrue(Files.isDirectory(dir.resolve("markitdown")), "目录名仍按 slug，不含发布者");
            assertFalse(Files.exists(dir.resolve("jeminay")));
        } finally {
            try (Stream<Path> walk = Files.walk(dir)) {
                walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
    }
}

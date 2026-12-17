package org.noear.solon.codecli.market.skill;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

class SkillMarketManagerTest {
    @Test
    void registersModelScopeAlongsideExistingMarkets() {
        SkillMarketManager manager = SkillMarketManager.getInstance();

        assertTrue(manager.getMarketNames().contains("modelscope.cn"));
        assertTrue(manager.getMarketInfos().stream()
                .anyMatch(info -> "modelscope.cn".equals(info.getName())));
    }
}

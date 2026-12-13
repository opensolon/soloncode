package org.noear.solon.codecli.entry.cli;

import org.junit.jupiter.api.Test;
import org.noear.solon.ai.AiUsage;
import org.noear.solon.ai.agent.AgentSession;
import org.noear.solon.ai.agent.react.ReActTrace;
import org.noear.solon.ai.agent.react.intercept.ContextSizeEvent;
import org.noear.solon.ai.agent.trace.Metrics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * CLI 的上下文占用显示必须取 {@link ContextSizeEvent#getTokenCount()}（当前上下文的估算），
 * 不能用 {@code metrics.getPromptTokens()}。
 *
 * <p>后者的语义是「同一任务内各推理回合累计的输入」：每回合一次 {@code addUsage}，
 * 只有新任务时才 {@code reset}。回合越多涨得越高，与「当前上下文占多少」无关，
 * 长任务里必然超过窗口；摘要请求入账后涨得更快。</p>
 */
class CliContextInfoTest {

    /** 构造事件；promptTokens 是“累计输入”，故意设得远大于当前占用，模拟长任务 */
    private static ContextSizeEvent event(int tokenCount, long contextLength, long accumulatedPromptTokens) {
        ReActTrace trace = mock(ReActTrace.class);
        when(trace.getRunId()).thenReturn("run");
        when(trace.getAgentName()).thenReturn("main");
        when(trace.getSession()).thenReturn(mock(AgentSession.class));

        Metrics metrics = new Metrics();
        if (accumulatedPromptTokens > 0) {
            metrics.addUsage(AiUsage.builder()
                    .promptTokens(accumulatedPromptTokens)
                    .totalTokens(accumulatedPromptTokens)
                    .build());
        }
        when(trace.getMetrics()).thenReturn(metrics);

        return new ContextSizeEvent(trace, contextLength, 10, tokenCount, false, 0, 0, 0, 0);
    }

    /**
     * 核心断言：累计输入 40 万（20 回合 × 2 万），当前占用只有 12k。
     * 显示必须是 12k；用 promptTokens 会算出 312%（>100%，正是旧实现的表现）。
     */
    @Test
    void usesEventTokenCountNotAccumulatedPromptTokens() {
        ContextSizeEvent event = event(12_300, 128_000L, 400_000L);

        // 前提校验：确保桩数据真的构成“累计值远超占用”的局面
        assertEquals(400_000L, event.getTrace().getMetrics().getPromptTokens());

        assertEquals("ctx 12k/128k (10%)", CliHostSink.contextInfo(event));
    }

    /** 累计输入与当前占用巧合相同时也应取事件值（避免断言“碰巧相等”而失去意义） */
    @Test
    void ignoresPromptTokensEvenWhenLargeEnoughToOverflow() {
        ContextSizeEvent event = event(8_000, 32_000L, 1_000_000L);
        // 用 promptTokens 会是 3125%
        assertEquals("ctx 8.0k/32k (25%)", CliHostSink.contextInfo(event));
    }

    @Test
    void formatsAcrossMagnitudes() {
        assertEquals("ctx 999/128k (1%)", CliHostSink.contextInfo(event(999, 128_000L, 0)));
        assertEquals("ctx 1.5k/1.0m (0%)", CliHostSink.contextInfo(event(1_500, 1_000_000L, 0)));
        assertEquals("ctx 3.0k/66k (5%)", CliHostSink.contextInfo(event(3_040, 65_536L, 0)));
    }

    @Test
    void hidesWhenNoEventOrUnknownWindow() {
        assertNull(CliHostSink.contextInfo(null), "未收到事件时宁可不显示，也不显示错值");
        assertNull(CliHostSink.contextInfo(event(100, 0L, 0)), "模型未配置上下文长度时不显示百分比");
        assertNull(CliHostSink.contextInfo(event(0, 128_000L, 0)), "占用为 0 时不显示");
    }

    @Test
    void tokenFormattingIsCompact() {
        assertEquals("999", CliHostSink.formatTokens(999));
        assertEquals("1.0k", CliHostSink.formatTokens(1_000));
        assertEquals("12k", CliHostSink.formatTokens(12_345));   // k>=10 时取整
        assertEquals("123k", CliHostSink.formatTokens(123_456));
        assertEquals("1.0m", CliHostSink.formatTokens(1_000_000));
    }
}

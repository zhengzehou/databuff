package com.databuff.apm.web.prometheus;

import java.util.List;

/**
 * 实时源与历史源的切分规则（Web 端与 MCP 端共用，避免阈值漂移）。
 *
 * <p>约定：时间点早于 cutoff 的样本只能由历史源提供；跨 cutoff 的查询窗口需要拆成
 * 历史段 + 实时段两次请求再合并。
 */
public final class PrometheusTimeWindow {

    private PrometheusTimeWindow() {
    }

    /** 一个查询窗口片段；historical=true 表示应发往历史源。 */
    public record Window(long start, long end, boolean historical) {
    }

    /**
     * 按 cutoff 切分窗口，历史段在前、实时段在后。
     *
     * <p>未配置历史源、或起点不早于 cutoff 时，只返回实时段（一个窗口），
     * 因此不传 historical 配置时行为与改造前完全一致。
     */
    public static List<Window> split(long start, long end, long cutoffEpochSeconds, boolean historicalAvailable) {
        if (!historicalAvailable || start >= cutoffEpochSeconds) {
            return List.of(new Window(start, end, false));
        }
        if (end <= cutoffEpochSeconds) {
            return List.of(new Window(start, end, true));
        }
        return List.of(
                new Window(start, cutoffEpochSeconds, true),
                new Window(cutoffEpochSeconds, end, false));
    }

    /** 单个时间点（instant 查询）是否应走历史源。 */
    public static boolean isHistorical(long pointEpochSeconds, long cutoffEpochSeconds) {
        return pointEpochSeconds <= cutoffEpochSeconds;
    }
}

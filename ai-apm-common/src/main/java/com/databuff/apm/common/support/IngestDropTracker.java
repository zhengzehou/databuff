package com.databuff.apm.common.support;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 全局丢失记账器。所有会丢数据的分支都在这里登记，Kafka 消费端据此判断是否提交 offset，
 * 同时提供按原因汇总的限流告警。
 *
 * <p>用静态单例而不是 Spring bean，是为了让 common 模块和手工 new 出来的组件（大量单测）
 * 都能直接记录，不需要改动现有构造器签名。业务侧用 {@link #total()} 的差值判断某个批次
 * 是否发生了丢失。
 */
public final class IngestDropTracker {

    public enum Reason {
        /** 日志行无法解析 / 字段缺失。 */
        CONVERT,
        /** Disruptor 环形队列满。 */
        PIPELINE_FULL,
        /** Trace 事件处理过程中抛异常。 */
        PROCESS_ERROR,
        /** 集群转发失败（无本地兜底）。 */
        CLUSTER_FORWARD,
        /** Doris ready 队列满且落盘兜底也失败。 */
        DORIS_QUEUE_FULL,
        /** Stream Load 连续失败达到上限，批次被丢弃。 */
        DORIS_STREAM_LOAD
    }

    private static final Logger log = LoggerFactory.getLogger(IngestDropTracker.class);
    private static final long WARN_INTERVAL_MS = 10_000L;
    private static final IngestDropTracker INSTANCE = new IngestDropTracker();

    private final Map<Reason, AtomicLong> counters = new EnumMap<>(Reason.class);
    private final AtomicLong total = new AtomicLong();
    private final Map<Reason, AtomicLong> pendingWarn = new EnumMap<>(Reason.class);
    private final Map<Reason, AtomicLong> lastWarnMs = new EnumMap<>(Reason.class);

    private IngestDropTracker() {
        for (Reason reason : Reason.values()) {
            counters.put(reason, new AtomicLong());
            pendingWarn.put(reason, new AtomicLong());
            lastWarnMs.put(reason, new AtomicLong());
        }
    }

    public static IngestDropTracker instance() {
        return INSTANCE;
    }

    /** 记录一次（或一批）丢弃，count 必须是实际条数。 */
    public void record(Reason reason, long count) {
        if (reason == null || count <= 0) {
            return;
        }
        counters.get(reason).addAndGet(count);
        total.addAndGet(count);
        warnThrottled(reason, count);
    }

    /** 全局累计丢弃条数。 */
    public long total() {
        return total.get();
    }

    public long get(Reason reason) {
        AtomicLong value = counters.get(reason);
        return value == null ? 0L : value.get();
    }

    public Map<Reason, Long> snapshot() {
        Map<Reason, Long> copy = new LinkedHashMap<>();
        for (Reason reason : Reason.values()) {
            copy.put(reason, get(reason));
        }
        return Collections.unmodifiableMap(copy);
    }

    /** 仅供测试使用。 */
    public void reset() {
        for (Reason reason : Reason.values()) {
            counters.get(reason).set(0);
            pendingWarn.get(reason).set(0);
            lastWarnMs.get(reason).set(0);
        }
        total.set(0);
    }

    private void warnThrottled(Reason reason, long count) {
        long now = System.currentTimeMillis();
        long accumulated = pendingWarn.get(reason).addAndGet(count);
        AtomicLong last = lastWarnMs.get(reason);
        long previous = last.get();
        if (now - previous < WARN_INTERVAL_MS || !last.compareAndSet(previous, now)) {
            return;
        }
        long reported = pendingWarn.get(reason).getAndSet(0);
        log.warn("Ingest data loss: reason={} rows={} (last 10s, total={}); check drop metrics and Kafka replay",
                reason, Math.max(accumulated, reported), total.get());
    }
}

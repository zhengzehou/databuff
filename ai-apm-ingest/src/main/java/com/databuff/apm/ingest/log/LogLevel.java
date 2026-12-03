package com.databuff.apm.ingest.log;

import com.databuff.apm.ingest.otel.OtlLogLine;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Locale;

/**
 * 接收日志的最低级别，顺序与 OTel {@code SeverityNumber} 单调递增区间一致。
 *
 * <p>OTel 标准把 severityNumber 按 4 个一档划分：TRACE=1..4、DEBUG=5..8、INFO=9..12、
 * WARN=13..16、ERROR=17..20、FATAL=21+。这里取每档起始值作为比较基准。
 */
public enum LogLevel {
    TRACE(1),
    DEBUG(5),
    INFO(9),
    WARN(13),
    ERROR(17),
    FATAL(21);

    private final int severityNumber;
    private Logger log = LoggerFactory.getLogger(this.name());

    LogLevel(int severityNumber) {
        this.severityNumber = severityNumber;
    }

    public int severityNumber() {
        return severityNumber;
    }

    /**
     * 解析配置值；级别名大小写不敏感，并兼容 WARNING/ERR/CRITICAL 等常见别名。
     * 无法识别时返回 {@code fallback}（调用方可据此告警）。
     */
    public static LogLevel parse(String value, LogLevel fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        String text = value.trim().toUpperCase(Locale.ROOT);
        for (LogLevel level : values()) {
            if (level.name().equals(text)) {
                return level;
            }
        }
        return switch (text) {
            case "WARNING", "WARNINGS" -> WARN;
            case "ERR" -> ERROR;
            case "CRITICAL", "CRIT" -> FATAL;
            case "INFORMATION", "INFORMATIONAL" -> INFO;
            case "DEBUGGING" -> DEBUG;
            default -> fallback;
        };
    }

    /**
     * 从日志行解析级别：优先看 {@code severity} 文本（兼容 NG-INFO 这类带前缀的文本），
     * 文本无法识别时再按 {@code severityNumber} 归档；两者都没有时返回 {@code null}，
     * 由调用方决定放行（默认放行未知级别，避免误丢数据）。
     */
    public static LogLevel from(OtlLogLine line) {
        return line == null ? null : from(line.severity(), line.severityNumber());
    }

    /** 在构造日志行之前就能判定级别：优先 severity 文本，其次 severityNumber。 */
    public static LogLevel from(String severityText, int severityNumber) {
        LogLevel fromText = fromText(severityText);
        if (fromText != null) {
            return fromText;
        }
        if (severityNumber >= FATAL.severityNumber) {
            return FATAL;
        }
        if (severityNumber >= ERROR.severityNumber) {
            return ERROR;
        }
        if (severityNumber >= WARN.severityNumber) {
            return WARN;
        }
        if (severityNumber >= INFO.severityNumber) {
            return INFO;
        }
        if (severityNumber >= DEBUG.severityNumber) {
            return DEBUG;
        }
        if (severityNumber >= TRACE.severityNumber) {
            return TRACE;
        }
        return null;
    }

    long preTime = 0;
    /** 未知级别放行，避免误丢数据。 */
    public boolean accepts(String severityText, int severityNumber) {
        severityText = severityText.replace("NG-","");
        LogLevel level = from(severityText, severityNumber);
        if(System.currentTimeMillis() - preTime > 300_000) {
            log.info("accept log level {} {} > {} result {}", severityText, severityNumber,level,level == null || level.ordinal() >= ordinal());
            preTime = System.currentTimeMillis();
        }
        return level == null || level.ordinal() >= ordinal();
    }

    public boolean accepts(OtlLogLine line) {
        LogLevel level = from(line);
        return level == null || level.ordinal() >= ordinal();
    }

    private static LogLevel fromText(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String upper = text.trim().toUpperCase(Locale.ROOT);
        LogLevel exact = parse(upper, null);
        if (exact != null) {
            return exact;
        }
        // 形如 "NG-DEBUG"、"level=DEBUG" 的文本：按独立单词匹配，避免把日志正文里的
        // 普通单词误判为级别（例如 "no warnings" 中的 WARN 前后不是词边界）。
        for (LogLevel level : values()) {
            if (containsWord(upper, level.name())) {
                return level;
            }
        }
        if (containsWord(upper, "WARNING")) {
            return WARN;
        }
        if (containsWord(upper, "ERR")) {
            return ERROR;
        }
        return null;
    }

    private static boolean containsWord(String text, String word) {
        int index = text.indexOf(word);
        while (index >= 0) {
            boolean leftBoundary = index == 0 || !Character.isLetterOrDigit(text.charAt(index - 1));
            int end = index + word.length();
            boolean rightBoundary = end == text.length() || !Character.isLetterOrDigit(text.charAt(end));
            if (leftBoundary && rightBoundary) {
                return true;
            }
            index = text.indexOf(word, index + 1);
        }
        return false;
    }
}

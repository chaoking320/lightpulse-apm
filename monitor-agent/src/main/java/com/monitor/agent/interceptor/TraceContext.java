package com.monitor.agent.interceptor;

/**
 * TraceID 上下文 —— 单独抽出来避免 Advice 类字段访问问题
 * 支持跨方法嵌套深度管理，并自动同步至 SLF4J MDC
 */
public class TraceContext {

    public static final String TRACE_HEADER = "X-Trace-Id";

    private static final ThreadLocal<String> TRACE_ID = new ThreadLocal<>();

    /** 当前线程内被拦截方法的嵌套深度，用于只在最外层方法退出时才清理 TraceID */
    private static final ThreadLocal<int[]> DEPTH = new ThreadLocal<int[]>() {
        @Override
        protected int[] initialValue() {
            return new int[1];
        }
    };

    public static String get() {
        return TRACE_ID.get();
    }

    public static void set(String traceId) {
        if (traceId == null || traceId.isEmpty()) return;
        TRACE_ID.set(traceId);
        MdcHelper.putTraceId(traceId);
    }

    public static void clear() {
        TRACE_ID.remove();
        MdcHelper.removeTraceId();
    }

    public static String getOrCreate() {
        String id = TRACE_ID.get();
        if (id == null) {
            id = generateTraceId();
            TRACE_ID.set(id);
            MdcHelper.putTraceId(id);
        }
        return id;
    }

    /**
     * 入口请求接收上游 X-Trace-Id（若存在且合法则沿用，否则新建）
     */
    public static String acceptOrCreate(String incomingTraceId) {
        if (incomingTraceId != null) {
            String trimmed = incomingTraceId.trim();
            if (!trimmed.isEmpty() && trimmed.length() <= 64) {
                set(trimmed);
                return trimmed;
            }
        }
        return getOrCreate();
    }

    /**
     * 进入一个被拦截的方法（嵌套深度 +1）
     */
    public static void enterMethod() {
        DEPTH.get()[0]++;
    }

    /**
     * 退出一个被拦截的方法（嵌套深度 -1）
     * @return true 表示已退出最外层，此时才应清理 TraceID；
     *         嵌套命中（如 Servlet -> Controller -> Service）时，内层退出不能清掉外层的 TraceID
     */
    public static boolean exitMethod() {
        int[] d = DEPTH.get();
        if (d[0] > 0) {
            d[0]--;
        }
        if (d[0] == 0) {
            DEPTH.remove();
            return true;
        }
        return false;
    }

    private static String generateTraceId() {
        return java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 16);
    }
}

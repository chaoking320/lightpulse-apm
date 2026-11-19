package com.monitor.agent.interceptor;

import java.lang.reflect.Method;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 零依赖反射注入 SLF4J MDC 工具
 * 让业务日志（Logback / Log4j2）自动打印当前请求的 traceId，无需引入任何日志框架编译依赖
 */
public class MdcHelper {

    public static final String MDC_KEY = "traceId";
    private static final Map<ClassLoader, Method[]> METHOD_CACHE = new ConcurrentHashMap<>();
    private static final Method[] NO_METHODS = new Method[0];

    public static void putTraceId(String traceId) {
        if (traceId == null || traceId.isEmpty()) return;
        try {
            Method[] methods = resolveMdcMethods();
            if (methods.length == 2 && methods[0] != null) {
                methods[0].invoke(null, MDC_KEY, traceId);
            }
        } catch (Throwable ignored) {}
    }

    public static void removeTraceId() {
        try {
            Method[] methods = resolveMdcMethods();
            if (methods.length == 2 && methods[1] != null) {
                methods[1].invoke(null, MDC_KEY);
            }
        } catch (Throwable ignored) {}
    }

    private static Method[] resolveMdcMethods() {
        ClassLoader cl = Thread.currentThread().getContextClassLoader();
        if (cl == null) cl = MdcHelper.class.getClassLoader();
        if (cl == null) return NO_METHODS;

        Method[] cached = METHOD_CACHE.get(cl);
        if (cached != null) return cached;

        try {
            Class<?> mdcClass = Class.forName("org.slf4j.MDC", false, cl);
            Method put = mdcClass.getMethod("put", String.class, String.class);
            Method remove = mdcClass.getMethod("remove", String.class);
            Method[] pair = new Method[]{put, remove};
            METHOD_CACHE.put(cl, pair);
            return pair;
        } catch (Throwable t) {
            METHOD_CACHE.put(cl, NO_METHODS);
            return NO_METHODS;
        }
    }
}

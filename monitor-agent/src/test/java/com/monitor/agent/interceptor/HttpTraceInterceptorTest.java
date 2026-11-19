package com.monitor.agent.interceptor;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class HttpTraceInterceptorTest {

    @AfterEach
    void cleanup() {
        while (TraceContext.get() != null) {
            TraceContext.clear();
            TraceContext.exitMethod();
        }
    }

    public static class MockServletRequest {
        private final String traceHeader;
        MockServletRequest(String traceHeader) { this.traceHeader = traceHeader; }
        public String getHeader(String name) {
            return TraceContext.TRACE_HEADER.equals(name) ? traceHeader : null;
        }
    }

    public static class MockServletResponse {
        final Map<String, String> headers = new HashMap<>();
        public void setHeader(String name, String val) { headers.put(name, val); }
    }

    public static class MockHeaders {
        final Map<String, String> map = new HashMap<>();
        public void set(String k, String v) { map.put(k, v); }
    }

    public static class MockSpringClientHttpRequest {
        final MockHeaders headers = new MockHeaders();
        public MockHeaders getHeaders() { return headers; }
    }

    public static class MockFeignTemplate {
        final Map<String, String[]> headers = new HashMap<>();
        public void header(String k, String... vals) { headers.put(k, vals); }
    }

    public static class MockOkHttpBuilder {
        final Map<String, String> headers = new HashMap<>();
        public MockOkHttpBuilder header(String k, String v) { headers.put(k, v); return this; }
    }

    @Test
    void servletReusesIncomingTraceIdAndInjectsDownstreamHeaders() {
        MockServletRequest req = new MockServletRequest("upstream-trace-9988");
        MockServletResponse resp = new MockServletResponse();

        HttpTraceInterceptor.onServletEnter(req, resp);
        assertEquals("upstream-trace-9988", TraceContext.get());
        assertEquals("upstream-trace-9988", resp.headers.get(TraceContext.TRACE_HEADER));

        // 模拟嵌套进入 Controller
        TraceContext.enterMethod();
        MockSpringClientHttpRequest springReq = new MockSpringClientHttpRequest();
        HttpTraceInterceptor.injectSpringHttpHeaders(springReq);
        assertEquals("upstream-trace-9988", springReq.headers.map.get(TraceContext.TRACE_HEADER));

        MockFeignTemplate feignReq = new MockFeignTemplate();
        HttpTraceInterceptor.injectFeignTemplate(feignReq);
        assertArrayEquals(new String[]{"upstream-trace-9988"}, feignReq.headers.get(TraceContext.TRACE_HEADER));

        MockOkHttpBuilder okReq = new MockOkHttpBuilder();
        HttpTraceInterceptor.injectOkHttpBuilder(okReq);
        assertEquals("upstream-trace-9988", okReq.headers.get(TraceContext.TRACE_HEADER));

        // 内层 Controller 退出不应清掉 TraceID
        assertFalse(TraceContext.exitMethod());
        assertEquals("upstream-trace-9988", TraceContext.get());

        // 最外层 Servlet 退出时才清理
        HttpTraceInterceptor.onServletExit();
        assertNull(TraceContext.get());
    }

    @Test
    void servletGeneratesTraceIdWhenHeaderMissing() {
        MockServletRequest req = new MockServletRequest(null);
        MockServletResponse resp = new MockServletResponse();

        HttpTraceInterceptor.onServletEnter(req, resp);
        String generated = TraceContext.get();
        assertNotNull(generated);
        assertFalse(generated.isEmpty());
        assertEquals(generated, resp.headers.get(TraceContext.TRACE_HEADER));

        HttpTraceInterceptor.onServletExit();
        assertNull(TraceContext.get());
    }
}

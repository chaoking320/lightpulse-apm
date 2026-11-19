package com.monitor.agent.interceptor;

import net.bytebuddy.agent.builder.AgentBuilder;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.matcher.ElementMatchers;

import java.lang.instrument.Instrumentation;
import java.lang.reflect.Method;

/**
 * 跨应用 HTTP 链路 TraceID 透传拦截器 (v0.0.14)
 * - 入站：拦截 javax/jakarta HttpServlet.service，自动提取请求头 X-Trace-Id 并写入 TraceContext + SLF4J MDC
 * - 出站：拦截 RestTemplate / OpenFeign / OkHttp3 / Apache HttpClient，自动向下游注入 X-Trace-Id 请求头
 * - 全部采用零编译依赖反射实现，绝不引发类加载器冲突
 */
public class HttpTraceInterceptor {

    public static void install(Instrumentation inst) {
        try {
            new AgentBuilder.Default()
                    .disableClassFormatChanges()
                    .with(AgentBuilder.RedefinitionStrategy.RETRANSFORMATION)
                    .ignore(ElementMatchers.nameStartsWith("com.monitor.agent.")
                            .or(ElementMatchers.nameStartsWith("java."))
                            .or(ElementMatchers.nameStartsWith("javax.crypto."))
                            .or(ElementMatchers.nameStartsWith("sun."))
                            .or(ElementMatchers.nameStartsWith("jdk.")))
                    // 1. 入站 Servlet 拦截 (兼容 Spring Boot 2.x javax.servlet 与 3.x jakarta.servlet)
                    .type(ElementMatchers.hasSuperType(ElementMatchers.named("javax.servlet.http.HttpServlet")
                            .or(ElementMatchers.named("jakarta.servlet.http.HttpServlet")))
                            .and(ElementMatchers.not(ElementMatchers.isInterface())))
                    .transform((builder, typeDescription, classLoader, module, pd) ->
                            builder.method(ElementMatchers.named("service")
                                    .and(ElementMatchers.takesArguments(2)))
                                    .intercept(Advice.to(ServletAdvice.class)))
                    // 2. 出站 Spring RestTemplate / ClientHttpRequest
                    .type(ElementMatchers.hasSuperType(ElementMatchers.named("org.springframework.http.client.ClientHttpRequest"))
                            .and(ElementMatchers.not(ElementMatchers.isInterface())))
                    .transform((builder, typeDescription, classLoader, module, pd) ->
                            builder.method(ElementMatchers.named("execute")
                                    .and(ElementMatchers.takesNoArguments()))
                                    .intercept(Advice.to(SpringClientHttpAdvice.class)))
                    // 3. 出站 OpenFeign RequestTemplate
                    .type(ElementMatchers.named("feign.RequestTemplate"))
                    .transform((builder, typeDescription, classLoader, module, pd) ->
                            builder.method(ElementMatchers.named("resolve"))
                                    .intercept(Advice.to(FeignTemplateAdvice.class)))
                    // 4. 出站 OkHttp3 Request$Builder
                    .type(ElementMatchers.named("okhttp3.Request$Builder"))
                    .transform((builder, typeDescription, classLoader, module, pd) ->
                            builder.method(ElementMatchers.named("build")
                                    .and(ElementMatchers.takesNoArguments()))
                                    .intercept(Advice.to(OkHttpBuilderAdvice.class)))
                    // 5. 出站 Apache HttpClient (CloseableHttpClient.doExecute)
                    .type(ElementMatchers.hasSuperType(ElementMatchers.named("org.apache.http.impl.client.CloseableHttpClient"))
                            .and(ElementMatchers.not(ElementMatchers.isInterface())))
                    .transform((builder, typeDescription, classLoader, module, pd) ->
                            builder.method(ElementMatchers.named("doExecute"))
                                    .intercept(Advice.to(ApacheHttpClientAdvice.class)))
                    .installOn(inst);

            System.out.println("[Monitor Agent] 跨服务 HTTP X-Trace-Id 透传拦截器安装完成 ✓");
        } catch (Throwable t) {
            System.err.println("[Monitor Agent] HTTP 透传拦截器安装异常（不影响应用运行）: " + t.getMessage());
        }
    }

    // ===== 供 Advice 调用的公共静态辅助方法（可被独立单测） =====

    public static void onServletEnter(Object request, Object response) {
        try {
            String incoming = null;
            if (request != null) {
                Method getHeader = request.getClass().getMethod("getHeader", String.class);
                Object val = getHeader.invoke(request, TraceContext.TRACE_HEADER);
                if (val instanceof String s && !s.isBlank()) {
                    incoming = s;
                }
            }
            String traceId = TraceContext.acceptOrCreate(incoming);
            TraceContext.enterMethod();

            if (response != null && traceId != null) {
                try {
                    Method setHeader = response.getClass().getMethod("setHeader", String.class, String.class);
                    setHeader.invoke(response, TraceContext.TRACE_HEADER, traceId);
                } catch (Throwable ignored) {}
            }
        } catch (Throwable ignored) {}
    }

    public static void onServletExit() {
        try {
            if (TraceContext.exitMethod()) {
                TraceContext.clear();
            }
        } catch (Throwable ignored) {}
    }

    public static void injectSpringHttpHeaders(Object clientHttpRequest) {
        try {
            String traceId = TraceContext.get();
            if (traceId == null || traceId.isEmpty() || clientHttpRequest == null) return;
            Method getHeaders = clientHttpRequest.getClass().getMethod("getHeaders");
            Object headers = getHeaders.invoke(clientHttpRequest);
            if (headers != null) {
                Method setMethod = headers.getClass().getMethod("set", String.class, String.class);
                setMethod.invoke(headers, TraceContext.TRACE_HEADER, traceId);
            }
        } catch (Throwable ignored) {}
    }

    public static void injectFeignTemplate(Object requestTemplate) {
        try {
            String traceId = TraceContext.get();
            if (traceId == null || traceId.isEmpty() || requestTemplate == null) return;
            Method headerMethod = requestTemplate.getClass().getMethod("header", String.class, String[].class);
            headerMethod.invoke(requestTemplate, TraceContext.TRACE_HEADER, new String[]{traceId});
        } catch (Throwable ignored) {}
    }

    public static void injectOkHttpBuilder(Object requestBuilder) {
        try {
            String traceId = TraceContext.get();
            if (traceId == null || traceId.isEmpty() || requestBuilder == null) return;
            Method headerMethod = requestBuilder.getClass().getMethod("header", String.class, String.class);
            headerMethod.invoke(requestBuilder, TraceContext.TRACE_HEADER, traceId);
        } catch (Throwable ignored) {}
    }

    public static void injectApacheHttpRequest(Object httpRequest) {
        try {
            String traceId = TraceContext.get();
            if (traceId == null || traceId.isEmpty() || httpRequest == null) return;
            Method setHeader = httpRequest.getClass().getMethod("setHeader", String.class, String.class);
            setHeader.invoke(httpRequest, TraceContext.TRACE_HEADER, traceId);
        } catch (Throwable ignored) {}
    }

    // ===== ByteBuddy Advice 定义 =====

    public static class ServletAdvice {
        @Advice.OnMethodEnter
        public static void enter(@Advice.Argument(0) Object req, @Advice.Argument(1) Object resp) {
            HttpTraceInterceptor.onServletEnter(req, resp);
        }

        @Advice.OnMethodExit(onThrowable = Throwable.class)
        public static void exit() {
            HttpTraceInterceptor.onServletExit();
        }
    }

    public static class SpringClientHttpAdvice {
        @Advice.OnMethodEnter
        public static void enter(@Advice.This Object self) {
            HttpTraceInterceptor.injectSpringHttpHeaders(self);
        }
    }

    public static class FeignTemplateAdvice {
        @Advice.OnMethodEnter
        public static void enter(@Advice.This Object self) {
            HttpTraceInterceptor.injectFeignTemplate(self);
        }
    }

    public static class OkHttpBuilderAdvice {
        @Advice.OnMethodEnter
        public static void enter(@Advice.This Object self) {
            HttpTraceInterceptor.injectOkHttpBuilder(self);
        }
    }

    public static class ApacheHttpClientAdvice {
        @Advice.OnMethodEnter
        public static void enter(@Advice.Argument(1) Object httpRequest) {
            HttpTraceInterceptor.injectApacheHttpRequest(httpRequest);
        }
    }
}

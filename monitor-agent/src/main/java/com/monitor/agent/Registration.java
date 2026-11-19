package com.monitor.agent;

import com.monitor.agent.config.AgentConfig;

import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;

/**
 * Agent 注册 —— 启动时向监控服务端注册应用信息
 */
public class Registration {

    private static String instanceId;
    private static String hostName;
    private static String ipAddress;
    private static final String AGENT_VERSION = resolveAgentVersion();

    private static String resolveAgentVersion() {
        try (var is = Registration.class.getClassLoader().getResourceAsStream("lightpulse-version.properties")) {
            if (is != null) {
                var props = new java.util.Properties();
                props.load(is);
                String v = props.getProperty("lightpulse.version");
                if (v != null && !v.isBlank() && !v.contains("${")) {
                    return v.trim();
                }
            }
        } catch (Throwable ignored) {}
        String pkgVer = Registration.class.getPackage().getImplementationVersion();
        return (pkgVer != null && !pkgVer.isBlank()) ? pkgVer : "0.0.14";
    }

    public static String getAgentVersion() {
        return AGENT_VERSION;
    }

    public static void register(AgentConfig config) throws Exception {
        // 收集机器信息
        hostName = config.getHostName();
        ipAddress = config.getIpAddress();
        // 稳定 instanceId 生成逻辑：
        // 1. 若配置显式指定了 instanceId，使用指定的
        // 2. 否则使用稳定标识 appName@hostName，进程重启后实例标识恒定，彻底杜绝 PID 变更产生幽灵离线实例！
        if (config.getInstanceId() != null && !config.getInstanceId().isBlank()) {
            instanceId = config.getInstanceId().trim();
        } else {
            instanceId = config.getAppName() + "@" + hostName;
        }

        String version = System.getProperty("java.version", "unknown");

        // 构建 JSON
        StringBuilder json = new StringBuilder();
        json.append("{");
        appendStr(json, "appName", config.getAppName());
        json.append(",");
        appendStr(json, "instanceId", instanceId);
        json.append(",");
        appendStr(json, "hostName", hostName);
        json.append(",");
        appendStr(json, "ipAddress", ipAddress);
        json.append(",");
        appendStr(json, "javaVersion", version);
        json.append(",");
        appendStr(json, "agentVersion", AGENT_VERSION);
        json.append("}");

        String baseUrl = config.getServerUrl();
        if (baseUrl.endsWith("/apm")) {
            baseUrl = baseUrl.substring(0, baseUrl.length() - 4);
            config.setServerUrl(baseUrl);
        }
        String url = baseUrl + "/api/v1/agent/register";
        int code = httpPost(url, json.toString(), config.getServerToken());

        // 以前无论服务端返回什么（甚至连接失败）都会打印"注册成功"，排查问题时会被误导
        if (code >= 200 && code < 300) {
            System.out.println("[Monitor Agent] 注册成功: " + config.getAppName() + " " + instanceId);
        } else {
            System.out.println("[Monitor Agent] 注册未成功 (HTTP " + code + ")，将由心跳自动补注册: "
                    + config.getAppName() + " " + instanceId);
        }
    }

    public static String getInstanceId() {
        return instanceId;
    }

    /** 构建心跳 JSON */
    public static String buildHeartbeatJson(AgentConfig config) {
        StringBuilder json = new StringBuilder();
        json.append("{");
        appendStr(json, "appName", config.getAppName());
        json.append(",");
        appendStr(json, "instanceId", instanceId);
        json.append(",");
        appendStr(json, "hostName", hostName);
        json.append(",");
        appendStr(json, "ipAddress", ipAddress);
        json.append(",");
        appendStr(json, "javaVersion", System.getProperty("java.version", ""));
        json.append(",");
        appendStr(json, "agentVersion", AGENT_VERSION);
        json.append("}");
        return json.toString();
    }

    private static int httpPost(String url, String body, String token) {
        try {
            HttpURLConnection conn = (HttpURLConnection) URI.create(url).toURL().openConnection();
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setConnectTimeout(3000);
            conn.setReadTimeout(3000);
            conn.setRequestProperty("Content-Type", "application/json");
            if (token != null && !token.isEmpty()) {
                conn.setRequestProperty("X-Agent-Token", token);
                conn.setRequestProperty("Authorization", "Bearer " + token);
            }
            try (OutputStream os = conn.getOutputStream()) {
                os.write(body.getBytes("UTF-8"));
            }
            int code = conn.getResponseCode();
            conn.disconnect();
            return code;
        } catch (Exception e) {
            System.err.println("[Monitor Agent] 注册异常: " + e.getClass().getSimpleName() + " - " + e.getMessage());
            return -1;
        }
    }

    private static String resolveHostName() {
        try {
            return InetAddress.getLocalHost().getHostName();
        } catch (UnknownHostException e) {
            return "unknown-host";
        }
    }

    private static String resolveIp() {
        try {
            return InetAddress.getLocalHost().getHostAddress();
        } catch (UnknownHostException e) {
            return "0.0.0.0";
        }
    }

    private static void appendStr(StringBuilder sb, String key, String value) {
        sb.append("\"").append(key).append("\":\"");
        if (value != null) sb.append(value.replace("\\", "\\\\").replace("\"", "\\\""));
        sb.append("\"");
    }
}

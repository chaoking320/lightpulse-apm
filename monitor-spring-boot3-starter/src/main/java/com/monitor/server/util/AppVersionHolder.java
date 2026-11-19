package com.monitor.server.util;

import java.io.InputStream;
import java.util.Properties;

/**
 * 统一版本号读取器（从 Maven 编译期注入的 lightpulse-version.properties 读取，消除多处硬编码不同步）
 */
public final class AppVersionHolder {

    private static final String VERSION = resolveVersion();

    private AppVersionHolder() {}

    public static String getVersion() {
        return VERSION;
    }

    private static String resolveVersion() {
        try (InputStream is = AppVersionHolder.class.getClassLoader().getResourceAsStream("lightpulse-version.properties")) {
            if (is != null) {
                Properties props = new Properties();
                props.load(is);
                String v = props.getProperty("lightpulse.version");
                if (v != null && !v.isBlank() && !v.contains("${")) {
                    return v.trim();
                }
            }
        } catch (Throwable ignored) {}
        Package pkg = AppVersionHolder.class.getPackage();
        String impl = pkg != null ? pkg.getImplementationVersion() : null;
        return (impl != null && !impl.isBlank()) ? impl : "0.0.14";
    }
}

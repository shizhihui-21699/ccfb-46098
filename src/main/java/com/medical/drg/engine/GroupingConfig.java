package com.medical.drg.engine;

import java.io.InputStream;
import java.util.Properties;

/**
 * 分组参数（倍率阈值、费率、规则开关），从 classpath 的 drg-config.properties 加载，缺省值内置。
 */
public record GroupingConfig(
        double highCostRatio,
        double lowCostRatio,
        double highLosRatio,
        double lowLosRatio,
        double baseRate,
        boolean sameMdcExcludesCc,
        int serverPort) {

    public static GroupingConfig defaults() {
        return new GroupingConfig(3.0, 0.30, 2.0, 0.50, 11000.0, true, 8080);
    }

    public static GroupingConfig load() {
        Properties p = new Properties();
        try (InputStream in = GroupingConfig.class.getResourceAsStream("/drg/drg-config.properties")) {
            if (in != null) {
                p.load(in);
            }
        } catch (Exception e) {
            // 配置缺失时使用内置默认值
            return defaults();
        }
        return new GroupingConfig(
                d(p, "highCostRatio", 3.0),
                d(p, "lowCostRatio", 0.30),
                d(p, "highLosRatio", 2.0),
                d(p, "lowLosRatio", 0.50),
                d(p, "baseRate", 11000.0),
                Boolean.parseBoolean(p.getProperty("sameMdcExcludesCc", "true")),
                i(p, "serverPort", 8080));
    }

    private static double d(Properties p, String key, double def) {
        try {
            return Double.parseDouble(p.getProperty(key, String.valueOf(def)).trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private static int i(Properties p, String key, int def) {
        try {
            return Integer.parseInt(p.getProperty(key, String.valueOf(def)).trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }
}

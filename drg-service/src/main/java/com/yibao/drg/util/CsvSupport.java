package com.yibao.drg.util;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 极简 CSV 读取：规则表由医保局下发，字段内不含逗号/引号，
 * 因此不引入第三方依赖，按行切分即可。# 开头为注释，空行跳过。
 */
public final class CsvSupport {

    private CsvSupport() {
    }

    /** 读取 CSV，每行返回去掉首尾空白后的字段数组 */
    public static List<String[]> read(Path file) {
        List<String[]> rows = new ArrayList<>();
        try (BufferedReader reader = Files.newBufferedReader(file)) {
            String line;
            while ((line = reader.readLine()) != null) {
                String trimmed = line.trim();
                if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                    continue;
                }
                String[] cells = trimmed.split(",", -1);
                for (int i = 0; i < cells.length; i++) {
                    cells[i] = cells[i].trim();
                }
                rows.add(cells);
            }
        } catch (IOException e) {
            throw new RuleLoadException("读取规则文件失败: " + file, e);
        }
        return rows;
    }

    /** 规则文件加载异常，启动期失败直接抛出，阻止服务带病运行 */
    public static class RuleLoadException extends RuntimeException {
        public RuleLoadException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}

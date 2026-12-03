package com.medical.drg.csv;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PushbackReader;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 最小 CSV 读取器：支持引号包裹、引号转义("")、字段内逗号与换行。
 */
public final class Csv {

    private Csv() {
    }

    public static List<String[]> readResource(String classpathResource) {
        try (InputStream in = Csv.class.getResourceAsStream(classpathResource)) {
            if (in == null) {
                throw new IllegalStateException("classpath 表资源不存在: " + classpathResource);
            }
            return read(new InputStreamReader(in, StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException("读取 CSV 失败: " + classpathResource, e);
        }
    }

    public static List<String[]> read(Reader reader) throws IOException {
        PushbackReader pr = new PushbackReader(
                reader instanceof BufferedReader br ? br : new BufferedReader(reader), 2);
        List<String[]> rows = new ArrayList<>();
        List<String> fields = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean inQuotes = false;
        int c;
        while ((c = pr.read()) != -1) {
            char ch = (char) c;
            if (inQuotes) {
                if (ch == '"') {
                    int next = pr.read();
                    if (next == '"') {
                        field.append('"');
                    } else {
                        inQuotes = false;
                        if (next != -1) {
                            pr.unread(next);
                        }
                    }
                } else {
                    field.append(ch);
                }
            } else if (ch == '"') {
                inQuotes = true;
            } else if (ch == ',') {
                fields.add(field.toString());
                field.setLength(0);
            } else if (ch == '\n') {
                fields.add(field.toString());
                rows.add(fields.toArray(new String[0]));
                fields = new ArrayList<>();
                field.setLength(0);
            } else if (ch == '\r') {
                // 兼容 CRLF / CR：交给后续 '\n' 收尾，或直接忽略
            } else {
                field.append(ch);
            }
        }
        if (field.length() > 0 || !fields.isEmpty()) {
            fields.add(field.toString());
            rows.add(fields.toArray(new String[0]));
        }
        return rows;
    }
}

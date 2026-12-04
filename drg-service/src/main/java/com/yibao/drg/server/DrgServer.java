package com.yibao.drg.server;

import com.yibao.drg.engine.DrgGroupingEngine;
import com.yibao.drg.model.GroupResult;
import com.yibao.drg.model.InpatientCase;
import com.yibao.drg.table.RuleRepository;
import com.yibao.drg.util.Json;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;

/**
 * 住院病例 DRG 分组 HTTP 服务（基于 JDK 内置 HttpServer，零外部依赖）。
 *
 * 接口：
 *   GET  /health              健康检查与规则版本信息
 *   POST /drg/group           单病例分组
 *   POST /drg/group/batch     批量分组（一次请求多份病案首页）
 *
 * 启动：java -Ddrg.rule.dir=/path/to/rules -jar drg-service.jar [port]
 */
public class DrgServer {

    private final DrgGroupingEngine engine;
    private final String ruleVersion;
    private final int port;
    private HttpServer httpServer;

    public DrgServer(Path ruleDir, int port) {
        RuleRepository repository = new RuleRepository(ruleDir);
        this.engine = new DrgGroupingEngine(repository);
        this.port = port;
        // 规则版本取规则目录名+文件时间戳，医保局换版后重启即可感知
        this.ruleVersion = ruleDir.getFileName() + "@" + Long.toHexString(ruleDir.toFile().lastModified());
    }

    public void start() throws IOException {
        httpServer = HttpServer.create(new InetSocketAddress(port), 0);
        httpServer.createContext("/health", this::handleHealth);
        httpServer.createContext("/drg/group/batch", this::handleBatch);
        httpServer.createContext("/drg/group", this::handleGroup);
        httpServer.setExecutor(Executors.newFixedThreadPool(
                Math.max(4, Runtime.getRuntime().availableProcessors())));
        httpServer.start();
        System.out.println("[DRG] 分组服务已启动: http://0.0.0.0:" + port
                + " 规则版本=" + ruleVersion);
        System.out.println("[DRG] 接口: POST /drg/group | POST /drg/group/batch | GET /health");
    }

    public void stop() {
        if (httpServer != null) {
            httpServer.stop(1);
        }
    }

    private void handleHealth(HttpExchange exchange) throws IOException {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", "UP");
        body.put("service", "drg-grouping-service");
        body.put("ruleVersion", ruleVersion);
        writeJson(exchange, 200, body);
    }

    private void handleGroup(HttpExchange exchange) throws IOException {
        if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
            writeJson(exchange, 405, Map.of("error", "仅支持 POST"));
            return;
        }
        try {
            Map<String, Object> request = Json.parseObject(readBody(exchange));
            InpatientCase inpatientCase = CaseRequestMapper.map(request);
            GroupResult result = engine.group(inpatientCase);
            writeJson(exchange, 200, ResponseAssembler.toMap(result));
        } catch (CaseRequestMapper.BadRequestException | IllegalArgumentException e) {
            writeJson(exchange, 400, Map.of("error", e.getMessage()));
        } catch (Exception e) {
            writeJson(exchange, 500, Map.of("error", "分组服务内部错误: " + e.getMessage()));
        }
    }

    private void handleBatch(HttpExchange exchange) throws IOException {
        if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
            writeJson(exchange, 405, Map.of("error", "仅支持 POST"));
            return;
        }
        try {
            Map<String, Object> request = Json.parseObject(readBody(exchange));
            Object casesObj = request.get("cases");
            if (!(casesObj instanceof List<?> cases)) {
                throw new CaseRequestMapper.BadRequestException("cases 必须是数组");
            }
            List<Map<String, Object>> results = new java.util.ArrayList<>();
            for (Object item : cases) {
                if (!(item instanceof Map<?, ?> raw)) {
                    throw new CaseRequestMapper.BadRequestException("cases 元素必须是对象");
                }
                @SuppressWarnings("unchecked")
                Map<String, Object> caseBody = (Map<String, Object>) raw;
                GroupResult result = engine.group(CaseRequestMapper.map(caseBody));
                results.add(ResponseAssembler.toMap(result));
            }
            writeJson(exchange, 200, Map.of("ruleVersion", ruleVersion, "results", results));
        } catch (CaseRequestMapper.BadRequestException | IllegalArgumentException e) {
            writeJson(exchange, 400, Map.of("error", e.getMessage()));
        } catch (Exception e) {
            writeJson(exchange, 500, Map.of("error", "分组服务内部错误: " + e.getMessage()));
        }
    }

    private static String readBody(HttpExchange exchange) throws IOException {
        byte[] bytes = exchange.getRequestBody().readAllBytes();
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static void writeJson(HttpExchange exchange, int statusCode, Object body) throws IOException {
        byte[] payload = Json.toJson(body).getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(statusCode, payload.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(payload);
        }
    }

    public static void main(String[] args) throws Exception {
        String ruleDir = System.getProperty("drg.rule.dir",
                System.getenv().getOrDefault("DRG_RULE_DIR", "data/rules"));
        int port = args.length > 0 ? Integer.parseInt(args[0])
                : Integer.parseInt(System.getProperty("drg.port",
                        System.getenv().getOrDefault("DRG_PORT", "8080")));
        new DrgServer(Path.of(ruleDir), port).start();
    }
}

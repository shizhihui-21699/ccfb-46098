package com.medical.drg.web;

import com.medical.drg.engine.DrgGrouper;
import com.medical.drg.engine.GroupingConfig;
import com.medical.drg.engine.GroupResult;
import com.medical.drg.json.Json;
import com.medical.drg.model.MedicalRecord;
import com.medical.drg.table.CodeTables;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;

/**
 * 住院病例分组 HTTP 服务（仅使用 JDK 内置 com.sun.net.httpserver，无第三方依赖）。
 * <ul>
 *   <li>POST /api/drg/group  单份病案首页 JSON → GroupResult</li>
 *   <li>POST /api/drg/batch  {"cases":[...]} 或 JSON 数组 → {"count":n,"results":[...]}</li>
 *   <li>GET  /api/drg/tables 编码表加载统计</li>
 *   <li>GET  /health         健康检查</li>
 *   <li>GET  /               内置联调页面</li>
 * </ul>
 */
public final class DrgHttpServer {

    private DrgHttpServer() {
    }

    public static void start(int port) throws IOException, InterruptedException {
        CodeTables tables = CodeTables.load();
        GroupingConfig config = GroupingConfig.load();
        DrgGrouper grouper = new DrgGrouper(tables, config);

        HttpServer server = HttpServer.create(new InetSocketAddress(port), 0);
        server.createContext("/api/drg/group", ex -> handleGroup(ex, grouper));
        server.createContext("/api/drg/batch", ex -> handleBatch(ex, grouper));
        server.createContext("/api/drg/tables", ex -> handleTables(ex, tables));
        server.createContext("/health", DrgHttpServer::handleHealth);
        server.createContext("/", DrgHttpServer::handlePage);
        server.setExecutor(Executors.newFixedThreadPool(Math.max(4, Runtime.getRuntime().availableProcessors())));
        server.start();

        System.out.println("╔══════════════════════════════════════════════════════════╗");
        System.out.println("║  简化版国家 DRG 住院病例分组服务已启动                    ║");
        System.out.println("║  联调页面:  http://127.0.0.1:" + pad(port) + "/                     ║");
        System.out.println("║  单例分组:  POST http://127.0.0.1:" + pad(port) + "/api/drg/group   ║");
        System.out.println("║  批量分组:  POST http://127.0.0.1:" + pad(port) + "/api/drg/batch   ║");
        System.out.println("║  编码表:    GET  http://127.0.0.1:" + pad(port) + "/api/drg/tables  ║");
        System.out.println("║  健康检查:  GET  http://127.0.0.1:" + pad(port) + "/health         ║");
        System.out.println("╚══════════════════════════════════════════════════════════╝");
        System.out.println("按 Ctrl+C 停止服务");

        CountDownLatch shutdown = new CountDownLatch(1);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            server.stop(0);
            shutdown.countDown();
        }));
        shutdown.await();
    }

    private static String pad(int port) {
        return String.valueOf(port);
    }

    // ---------------- 端点处理 ----------------

    private static void handleHealth(HttpExchange ex) throws IOException {
        if ("OPTIONS".equalsIgnoreCase(ex.getRequestMethod())) {
            cors(ex);
            ex.sendResponseHeaders(204, -1);
            ex.close();
            return;
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", "UP");
        body.put("service", "simplified-chs-drg-grouper");
        body.put("version", "1.0.0");
        sendJson(ex, 200, body);
    }

    private static void handleTables(HttpExchange ex, CodeTables tables) throws IOException {
        cors(ex);
        if (!"GET".equalsIgnoreCase(ex.getRequestMethod())) {
            sendJson(ex, 405, Map.of("error", "Method Not Allowed，仅支持 GET"));
            return;
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("mdcRules", tables.mdcRules().size());
        body.put("adrgRules", tables.adrgRules().size());
        body.put("ccMccRules", tables.ccRules().size());
        body.put("procedureRules", tables.procRules().size());
        body.put("exclusionRules", tables.exclusionRules().size());
        body.put("note", "简化版国家 CHS-DRG 规则表，可替换为官方完整编码表");
        sendJson(ex, 200, body);
    }

    private static void handleGroup(HttpExchange ex, DrgGrouper grouper) throws IOException {
        cors(ex);
        if ("OPTIONS".equalsIgnoreCase(ex.getRequestMethod())) {
            ex.sendResponseHeaders(204, -1);
            ex.close();
            return;
        }
        if (!"POST".equalsIgnoreCase(ex.getRequestMethod())) {
            sendJson(ex, 405, Map.of("error", "Method Not Allowed，仅支持 POST"));
            return;
        }
        try {
            String raw = readBody(ex);
            MedicalRecord record = parseRecord(raw);
            GroupResult result = grouper.group(record);
            sendJson(ex, 200, result);
        } catch (IllegalArgumentException e) {
            sendJson(ex, 400, Map.of("error", "请求 JSON 解析失败：" + e.getMessage()));
        } catch (Exception e) {
            sendJson(ex, 500, Map.of("error", "分组服务内部错误：" + e.getMessage()));
        }
    }

    @SuppressWarnings("unchecked")
    private static void handleBatch(HttpExchange ex, DrgGrouper grouper) throws IOException {
        cors(ex);
        if ("OPTIONS".equalsIgnoreCase(ex.getRequestMethod())) {
            ex.sendResponseHeaders(204, -1);
            ex.close();
            return;
        }
        if (!"POST".equalsIgnoreCase(ex.getRequestMethod())) {
            sendJson(ex, 405, Map.of("error", "Method Not Allowed，仅支持 POST"));
            return;
        }
        try {
            String raw = readBody(ex);
            Object parsed = Json.parse(raw);
            List<MedicalRecord> records = new ArrayList<>();
            if (parsed instanceof List<?> list) {
                for (Object item : list) {
                    records.add(MedicalRecord.fromMap((Map<String, Object>) item));
                }
            } else if (parsed instanceof Map<?, ?> map) {
                Object cases = map.get("cases");
                if (cases == null) {
                    cases = map.get("records");
                }
                if (cases == null) {
                    cases = map.get("data");
                }
                if (cases instanceof List<?> list) {
                    for (Object item : list) {
                        records.add(MedicalRecord.fromMap((Map<String, Object>) item));
                    }
                } else {
                    records.add(MedicalRecord.fromMap((Map<String, Object>) map));
                }
            } else {
                sendJson(ex, 400, Map.of("error", "批量请求体必须是 JSON 数组或 {\"cases\":[...]}"));
                return;
            }
            List<GroupResult> results = grouper.groupBatch(records);
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("count", results.size());
            body.put("results", results);
            sendJson(ex, 200, body);
        } catch (IllegalArgumentException e) {
            sendJson(ex, 400, Map.of("error", "请求 JSON 解析失败：" + e.getMessage()));
        } catch (Exception e) {
            sendJson(ex, 500, Map.of("error", "批量分组内部错误：" + e.getMessage()));
        }
    }

    @SuppressWarnings("unchecked")
    private static MedicalRecord parseRecord(String raw) {
        Object parsed = Json.parse(raw);
        if (parsed instanceof Map<?, ?> map) {
            Object wrapper = map.get("case");
            if (!(wrapper instanceof Map<?, ?>)) {
                wrapper = map.get("record");
            }
            if (wrapper instanceof Map<?, ?> w) {
                return MedicalRecord.fromMap((Map<String, Object>) w);
            }
            return MedicalRecord.fromMap((Map<String, Object>) map);
        }
        throw new IllegalArgumentException("请求体必须是病案首页 JSON 对象");
    }

    private static void handlePage(HttpExchange ex) throws IOException {
        cors(ex);
        if (!"GET".equalsIgnoreCase(ex.getRequestMethod())) {
            sendJson(ex, 405, Map.of("error", "Method Not Allowed"));
            return;
        }
        byte[] html = PAGE_HTML.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
        ex.sendResponseHeaders(200, html.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(html);
        }
    }

    // ---------------- 基础工具 ----------------

    private static void cors(HttpExchange ex) {
        ex.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
        ex.getResponseHeaders().set("Access-Control-Allow-Methods", "GET,POST,OPTIONS");
        ex.getResponseHeaders().set("Access-Control-Allow-Headers", "Content-Type");
    }

    private static String readBody(HttpExchange ex) throws IOException {
        try (InputStream is = ex.getRequestBody()) {
            return new String(is.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static void sendJson(HttpExchange ex, int status, Object body) throws IOException {
        byte[] bytes = Json.pretty(body).getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    /** 内置联调页面（零外部资源，离线可用）。 */
    private static final String PAGE_HTML = """
            <!doctype html>
            <html lang="zh-CN">
            <head>
            <meta charset="utf-8">
            <meta name="viewport" content="width=device-width, initial-scale=1">
            <title>简化版 DRG 分组服务 · 联调台</title>
            <style>
              :root { --bg:#f4f6fa; --card:#fff; --fg:#1f2937; --muted:#6b7280; --accent:#1d4ed8;
                      --ok:#047857; --warn:#b45309; --err:#b91c1c; --line:#e5e7eb; }
              * { box-sizing:border-box; }
              body { margin:0; font:14px/1.6 -apple-system,"PingFang SC","Microsoft YaHei",sans-serif;
                     background:var(--bg); color:var(--fg); padding:max(16px,env(safe-area-inset-top)) 16px 40px; }
              .wrap { max-width:1080px; margin:0 auto; }
              h1 { font-size:20px; margin:8px 0 4px; }
              .sub { color:var(--muted); margin-bottom:16px; }
              .grid { display:grid; grid-template-columns:1fr 1fr; gap:16px; }
              @media (max-width:860px){ .grid{ grid-template-columns:1fr; } }
              .card { background:var(--card); border:1px solid var(--line); border-radius:12px; padding:16px;
                      box-shadow:0 1px 2px rgba(16,24,40,.05); min-width:0; }
              textarea { width:100%; height:420px; font:12px/1.5 ui-monospace,SFMono-Regular,Menlo,monospace;
                         border:1px solid var(--line); border-radius:8px; padding:10px; resize:vertical; }
              .row { display:flex; flex-wrap:wrap; gap:8px; margin:10px 0; }
              button { border:0; border-radius:8px; padding:9px 16px; font-size:14px; cursor:pointer; }
              .primary { background:var(--accent); color:#fff; }
              .ghost { background:#eef2ff; color:var(--accent); }
              button:disabled { opacity:.6; cursor:wait; }
              .badge { display:inline-block; padding:2px 10px; border-radius:999px; font-size:12px; font-weight:600; }
              .b-grouped { background:#d1fae5; color:var(--ok); }
              .b-qy { background:#fef3c7; color:var(--warn); }
              .b-ungroupable { background:#fee2e2; color:var(--err); }
              .b-ffs { background:#ffedd5; color:#9a3412; }
              .drg { font-size:30px; font-weight:800; letter-spacing:1px; margin:6px 0; }
              table { border-collapse:collapse; width:100%; font-size:13px; }
              th,td { border-bottom:1px solid var(--line); padding:6px 8px; text-align:left; vertical-align:top; }
              th { color:var(--muted); font-weight:600; }
              details { margin-top:8px; }
              summary { cursor:pointer; font-weight:600; margin:6px 0; }
              pre { background:#0f172a; color:#e2e8f0; padding:12px; border-radius:8px; overflow:auto;
                    font-size:12px; max-height:420px; }
              .muted { color:var(--muted); }
              .kv { display:grid; grid-template-columns:96px 1fr; gap:2px 12px; margin:8px 0; }
              .kv div:nth-child(odd){ color:var(--muted); }
              .tag { font-size:12px; padding:1px 8px; border-radius:6px; background:#f3f4f6; }
              .tag.excl { background:#fee2e2; color:var(--err); }
              .tag.mcc { background:#dcfce7; color:var(--ok); }
              .tag.cc { background:#dbeafe; color:var(--accent); }
            </style>
            </head>
            <body>
            <div class="wrap">
              <h1>简化版国家 DRG 住院病例分组服务 · 联调台</h1>
              <div class="sub">粘贴医院上传的病案首页 JSON（支持中英文键），调用 <code>POST /api/drg/group</code> 查看完整分组决策链。</div>
              <div class="grid">
                <div class="card">
                  <div class="row">
                    <button class="primary" id="go">开始分组</button>
                    <button class="ghost" data-sample="stroke">示例：脑梗死 MCC</button>
                    <button class="ghost" data-sample="pci">示例：多手术选主 PCI</button>
                    <button class="ghost" data-sample="outlier">示例：高倍率转项目付费</button>
                  </div>
                  <textarea id="input"></textarea>
                </div>
                <div class="card" id="resultCard">
                  <div class="muted">分组结果将显示在这里</div>
                </div>
              </div>
            </div>
            <script>
            const SAMPLES = {
              stroke: {
                caseId: "WEB-001", hospitalCode: "H3301", gender: 1, age: 67, lengthOfStay: 11, totalCost: 11800,
                principalDiagnosisCode: "I63.901", principalDiagnosisName: "急性脑梗死",
                otherDiagnoses: [
                  { code: "I50.900", name: "心力衰竭" },
                  { code: "I10.000", name: "高血压病" },
                  { code: "I69.900", name: "脑梗死后遗症" },
                  { code: "Z54.800", name: "中风恢复期" }
                ],
                principalProcedureCode: "", principalProcedureName: "", otherProcedures: []
              },
              pci: {
                caseId: "WEB-002", age: 58, lengthOfStay: 6, totalCost: 48000,
                principalDiagnosisCode: "I21.901", principalDiagnosisName: "急性心肌梗死",
                otherDiagnoses: [ { code: "I10.900", name: "高血压病" }, { code: "E11.900", name: "2型糖尿病" } ],
                principalProcedureCode: "88.56001", principalProcedureName: "冠状动脉造影",
                otherProcedures: [ { code: "36.06001", name: "经皮冠状动脉支架置入术" } ]
              },
              outlier: {
                caseId: "WEB-003", age: 45, lengthOfStay: 4, totalCost: 180000,
                principalDiagnosisCode: "K80.000", principalDiagnosisName: "胆囊结石伴急性胆囊炎",
                otherDiagnoses: [ { code: "E11.900", name: "2型糖尿病" } ],
                principalProcedureCode: "51.23001", principalProcedureName: "腹腔镜胆囊切除术",
                otherProcedures: [ { code: "87.53001", name: "术中胆道造影" } ]
              }
            };
            const $ = id => document.getElementById(id);
            $("input").value = JSON.stringify(SAMPLES.stroke, null, 2);
            document.querySelectorAll("[data-sample]").forEach(b => b.onclick = () => {
              $("input").value = JSON.stringify(SAMPLES[b.dataset.sample], null, 2);
            });
            function esc(s){ return String(s ?? "").replace(/[&<>"]/g, c => ({"&":"&amp;","<":"&lt;",">":"&gt;",'"':"&quot;"}[c])); }
            function badge(r){
              if (r.status === "AMBIGUOUS_QY") return '<span class="badge b-qy">QY 歧义 · 人工审核</span>';
              if (r.status === "UNGROUPABLE") return '<span class="badge b-ungroupable">无法分组</span>';
              return r.paymentMode === "FFS_ITEMIZED" ? '<span class="badge b-ffs">DRG ' + esc(r.drgCode) + ' · 倍率异常转项目付费</span>'
                                                       : '<span class="badge b-grouped">DRG 分组成功</span>';
            }
            function render(r){
              const evals = (r.ccEvaluations || []).map(e => {
                const cls = e.decision === "ACCEPTED_MCC" ? "mcc" : e.decision === "ACCEPTED_CC" ? "cc"
                          : e.decision.startsWith("EXCLUDED") ? "excl" : "";
                return `<tr><td>${esc(e.code)}<br><span class="muted">${esc(e.name)}</span></td>
                  <td><span class="tag ${cls}">${esc(e.decision)}</span></td><td>${esc(e.severity)}</td>
                  <td class="muted">${esc(e.rule)}</td></tr>`;
              }).join("");
              const traces = (r.trace || []).map(t => `<tr><td>${esc(t.stage)}</td><td>${esc(t.detail)}</td></tr>`).join("");
              const reasons = (r.outlierReasons||[]).map(x => `<span class="tag excl">${esc(x)}</span>`).join(" ");
              $("resultCard").innerHTML = `
                <div>${badge(r)}</div>
                <div class="drg">${esc(r.drgCode || "—")}</div>
                <div><b>${esc(r.drgName || r.message || "")}</b></div>
                <div class="kv">
                  <div>大类 MDC</div><div>${esc(r.diagnosisMdcCode||"")} ${esc(r.diagnosisMdcName||"")}${r.mdcCode && r.mdcCode!==r.diagnosisMdcCode ? " → 最终 "+esc(r.mdcCode)+" "+esc(r.mdcName) : ""}</div>
                  <div>基础组 ADRG</div><div>${esc(r.adrgCode||"")} ${esc(r.adrgName||"")}（${esc(r.adrgKind||"")}）</div>
                  <div>主手术</div><div>${r.selectedProcedure ? esc(r.selectedProcedure.code)+" "+esc(r.selectedProcedure.name)+"（权重 "+r.selectedProcedure.resourceWeight+"）" : "无"}</div>
                  <div>严重度</div><div>${esc(r.severity||"")}　DRG权重 ${r.drgWeight}</div>
                  <div>倍率</div><div>费用 ${r.costRatio ?? "—"} / 天数 ${r.losRatio ?? "—"}　${reasons}</div>
                  <div>付费方式</div><div>${esc(r.paymentMode)}　模拟/参考金额 ${r.estimatedPayment} 元</div>
                </div>
                ${r.warnings && r.warnings.length ? '<div style="color:var(--warn)">⚠ ' + r.warnings.map(esc).join("<br>⚠ ") + "</div>" : ""}
                <details open><summary>其他诊断 CC/MCC 判定（排除表 + 同大类规则）</summary>
                  <table><thead><tr><th>编码/名称</th><th>决策</th><th>级别</th><th>依据</th></tr></thead><tbody>${evals}</tbody></table></details>
                <details><summary>分组决策链 trace（${(r.trace||[]).length} 步）</summary>
                  <table><tbody>${traces}</tbody></table></details>
                <details><summary>原始 JSON</summary><pre>${esc(JSON.stringify(r,null,2))}</pre></details>`;
            }
            $("go").onclick = async () => {
              const btn = $("go"); btn.disabled = true; btn.textContent = "分组中…";
              try {
                const resp = await fetch("/api/drg/group", { method:"POST", headers:{"Content-Type":"application/json"}, body:$("input").value });
                const data = await resp.json();
                if (!resp.ok) { $("resultCard").innerHTML = '<span style="color:var(--err)">请求失败：'+esc(data.error||resp.status)+"</span>"; }
                else { render(data); }
              } catch (e) {
                $("resultCard").innerHTML = '<span style="color:var(--err)">请求异常：'+esc(e.message)+"</span>";
              } finally { btn.disabled = false; btn.textContent = "开始分组"; }
            };
            $("go").click();
            </script>
            </body>
            </html>
            """;
}

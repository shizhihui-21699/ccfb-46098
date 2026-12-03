package com.medical.drg.cli;

import com.medical.drg.engine.DrgGrouper;
import com.medical.drg.engine.GroupingConfig;
import com.medical.drg.engine.GroupResult;
import com.medical.drg.json.Json;
import com.medical.drg.model.MedicalRecord;
import com.medical.drg.selftest.Selftest;
import com.medical.drg.table.CodeTables;
import com.medical.drg.web.DrgHttpServer;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * DRG 分组服务命令行入口。
 * <pre>
 *   ./run.sh selftest                 规则自检（10+ 断言场景）
 *   ./run.sh demo                     内置病例演示（含决策链）
 *   ./run.sh group &lt;病案.json&gt;        单份分组，输出结果 JSON
 *   ./run.sh batch &lt;文件或目录&gt;       批量分组（JSON 数组 / {"cases":[]} / 目录下 *.json）
 *   ./run.sh serve [端口]              启动 HTTP 服务（默认 8080）
 *   ./run.sh tables                   查看编码表装载情况
 * </pre>
 */
public final class DrgCli {

    public static void main(String[] args) throws Exception {
        if (args.length == 0) {
            printHelp();
            System.out.println();
            runDemo();
            return;
        }
        String command = args[0];
        switch (command) {
            case "selftest", "test" -> System.exit(Selftest.run());
            case "demo" -> runDemo();
            case "group" -> runGroup(args.length < 2 ? null : args[1]);
            case "batch" -> runBatch(args.length < 2 ? null : args[1]);
            case "serve", "server" -> {
                int port = args.length < 2 ? GroupingConfig.load().serverPort() : Integer.parseInt(args[1]);
                DrgHttpServer.start(port);
            }
            case "tables" -> printTables();
            case "help", "-h", "--help", "--usage" -> printHelp();
            default -> {
                System.err.println("未知命令：" + command);
                printHelp();
                System.exit(2);
            }
        }
    }

    // ---------------- 命令实现 ----------------

    private static void runGroup(String path) throws Exception {
        if (path == null) {
            System.err.println("用法：./run.sh group <病案首页 JSON 文件>");
            System.exit(2);
        }
        String json = Files.readString(Path.of(path), StandardCharsets.UTF_8);
        MedicalRecord record = MedicalRecord.fromJson(json);
        GroupResult result = new DrgGrouper().group(record);
        System.out.println(Json.pretty(result));
    }

    @SuppressWarnings("unchecked")
    private static void runBatch(String path) throws Exception {
        List<Path> files = new ArrayList<>();
        Path target = path == null ? Path.of("samples/cases") : Path.of(path);
        if (Files.isDirectory(target)) {
            try (Stream<Path> stream = Files.list(target)) {
                stream.filter(p -> p.toString().toLowerCase().endsWith(".json"))
                        .sorted(Comparator.naturalOrder())
                        .forEach(files::add);
            }
            if (files.isEmpty()) {
                System.err.println("目录中没有 *.json 病例文件：" + target.toAbsolutePath());
                System.exit(2);
            }
        } else if (Files.isRegularFile(target)) {
            files.add(target);
        } else {
            System.err.println("批量输入路径不存在：" + target.toAbsolutePath());
            System.exit(2);
        }

        DrgGrouper grouper = new DrgGrouper();
        List<GroupResult> results = new ArrayList<>();
        for (Path file : files) {
            String raw = Files.readString(file, StandardCharsets.UTF_8).trim();
            List<MedicalRecord> records = parseBatchPayload(raw);
            for (MedicalRecord record : records) {
                GroupResult result = grouper.group(record);
                results.add(result);
                System.err.printf("%s -> %s %s | %s | %s%n",
                        file.getFileName(),
                        result.status(),
                        nz(result.drgCode()),
                        nz(result.mdcCode()),
                        nz(result.paymentMode()));
            }
        }
        System.out.println(Json.pretty(results));
    }

    @SuppressWarnings("unchecked")
    private static List<MedicalRecord> parseBatchPayload(String raw) {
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
        }
        return records;
    }

    private static void runDemo() {
        DrgGrouper grouper = new DrgGrouper();
        System.out.println("################################################################");
        System.out.println("#  简化版国家 DRG 住院病例分组服务 · 内置规则演示");
        System.out.println("#  规则：MDC→ADRG(资源排序选主手术)→CC/MCC排除→DRG细分→倍率路由");
        System.out.println("################################################################");
        for (SampleCases.Scenario scenario : SampleCases.all()) {
            GroupResult r = grouper.group(scenario.record());
            System.out.println();
            System.out.println("━━━ [" + scenario.key() + "] " + scenario.title() + " ━━━");
            System.out.printf("  病例 %s | 主诊断 %s %s%n",
                    nz(r.caseId()), nz(r.principalDiagnosisCode()), nz(r.principalDiagnosisName()));
            System.out.printf("  结果: %s | MDC %s %s%s | ADRG %s %s | DRG %s %s%n",
                    r.status(),
                    nz(r.diagnosisMdcCode()), nz(r.diagnosisMdcName()),
                    r.mdcCode() != null && !r.mdcCode().equals(r.diagnosisMdcCode())
                            ? " → 最终 " + r.mdcCode() + " " + nz(r.mdcName()) : "",
                    nz(r.adrgCode()), nz(r.adrgName()),
                    nz(r.drgCode()), nz(r.drgName()));
            if (r.selectedProcedure() != null) {
                System.out.printf("  主手术: %s %s（资源权重 %s，%s）%n",
                        r.selectedProcedure().code(), r.selectedProcedure().name(),
                        r.selectedProcedure().resourceWeight(),
                        Boolean.FALSE.equals(r.principalProcedureConfirmed()) ? "与首页填报不一致已改选" : "与填报一致");
            }
            System.out.printf("  严重度=%s 权重=%s 费用倍率=%s 天数倍率=%s | 付费=%s 参考金额=%s 元%n",
                    nz(r.severity()), r.drgWeight(),
                    r.costRatio() == null ? "-" : r.costRatio(),
                    r.losRatio() == null ? "-" : r.losRatio(),
                    nz(r.paymentMode()), r.estimatedPayment());
            if (!r.outlierReasons().isEmpty()) {
                System.out.println("  倍率异常: " + r.outlierReasons() + " → 单独按项目付费");
            }
            for (GroupResult.CcEvaluation e : r.ccEvaluations()) {
                System.out.printf("    CC判定 %s %-12s %-22s %s%n",
                        e.code(), e.severity(), e.decision(), e.rule());
            }
            if (!r.warnings().isEmpty()) {
                for (String w : r.warnings()) {
                    System.out.println("  ⚠ " + w);
                }
            }
        }
        System.out.println();
        System.out.println("提示：`./run.sh selftest` 运行断言自检；`./run.sh serve 8080` 启动 HTTP 服务。");
    }

    private static void printTables() {
        CodeTables t = CodeTables.load();
        System.out.println("简化版 DRG 编码表装载情况（classpath:/drg/）：");
        System.out.println("  mdc.csv             MDC 映射规则      : " + t.mdcRules().size());
        System.out.println("  adrg.csv            ADRG 基础组       : " + t.adrgRules().size());
        System.out.println("  cc_mcc.csv          CC/MCC 诊断目录   : " + t.ccRules().size());
        System.out.println("  procedure_resource  手术资源权重      : " + t.procRules().size());
        System.out.println("  exclusion.csv       CC/MCC 排除规则   : " + t.exclusionRules().size());
        System.out.println();
        System.out.println("MDC 大类清单：");
        t.allMdcNames().forEach((code, name) -> System.out.println("  " + code + "  " + name));
    }

    private static void printHelp() {
        System.out.println("""
                简化版国家 DRG 住院病例分组服务（Java 17，零第三方依赖）

                用法:
                  ./run.sh selftest                 运行分组规则自检
                  ./run.sh demo                     运行内置 10 个演示病例
                  ./run.sh group <病例.json>         单份病案首页分组（输出 JSON）
                  ./run.sh batch <文件|目录>         批量分组（JSON 数组 / {"cases":[...]} / 目录）
                  ./run.sh serve [端口]              启动 HTTP 服务（默认 8080）
                  ./run.sh tables                    查看编码表与 MDC 清单
                构建: ./build.sh（仅需 JDK 17+）
                """);
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}

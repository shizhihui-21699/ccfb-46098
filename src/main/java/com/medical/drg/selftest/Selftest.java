package com.medical.drg.selftest;

import com.medical.drg.cli.SampleCases;
import com.medical.drg.engine.DrgGrouper;
import com.medical.drg.engine.GroupingConfig;
import com.medical.drg.engine.GroupResult;
import com.medical.drg.json.Json;
import com.medical.drg.model.MedicalRecord;
import com.medical.drg.table.CodeTables;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 零依赖规则自检：用 10 个构造病例 + 边界病例断言分组引擎的每条关键规则。
 * 由 `./run.sh selftest` 调用；全部通过退出码 0，否则 1。
 */
public final class Selftest {

    private static int passed = 0;
    private static int failed = 0;

    private Selftest() {
    }

    public static void main(String[] args) {
        System.exit(run());
    }

    public static int run() {
        CodeTables tables = CodeTables.load();
        DrgGrouper grouper = new DrgGrouper(tables, GroupingConfig.defaults());

        check(tables.adrgRules().size() >= 70, "编码表加载：ADRG 行数≥70（实际 " + tables.adrgRules().size() + "）");
        check(tables.resolveCc("N18.500").map(r -> "MCC".equals(r.severity())).orElse(false),
                "CC/MCC 最长前缀匹配：N18.500 → MCC（优先于 N18 CC）");
        check(tables.resolveCc("N18.900").map(r -> "CC".equals(r.severity())).orElse(false),
                "CC/MCC 前缀匹配：N18.900 → CC");
        check(CodeTables.patternMatches("T20-T32", "T31.900"), "区间模式：T31.900 命中 T20-T32 烧伤区间");
        check(!CodeTables.patternMatches("T20-T32", "T36.100"), "区间模式：T36.100 不命中 T20-T32");

        Map<String, GroupResult> results = new LinkedHashMap<>();
        for (SampleCases.Scenario s : SampleCases.all()) {
            results.put(s.key(), grouper.group(s.record()));
        }
        check(grouper.groupBatch(SampleCases.all().stream().map(SampleCases.Scenario::record).toList()).size() == 10,
                "批量分组 10 例全部返回结果");

        // 1. 脑梗死 + MCC/CC + 两类排除
        GroupResult r = results.get("stroke_mcc");
        eq("stroke_mcc 状态", DrgGrouper.STATUS_GROUPED, r.status());
        eq("stroke_mcc MDC", "B", r.mdcCode());
        eq("stroke_mcc ADRG", "BR2", r.adrgCode());
        eq("stroke_mcc DRG", "BR21", r.drgCode());
        eq("stroke_mcc 严重度", "MCC", r.severity());
        eq("stroke_mcc 付费方式", DrgGrouper.PAY_DRG, r.paymentMode());
        evalDecision(r, "I50.900", "ACCEPTED_MCC");
        evalDecision(r, "I10.000", "ACCEPTED_CC");
        evalDecision(r, "I69.900", "EXCLUDED_BY_TABLE");
        evalDecision(r, "Z54.800", "EXCLUDED_BY_TABLE");

        // 2. 多手术资源排序改选主手术 + 同大类排除
        r = results.get("pci_multi_proc");
        eq("pci 状态", DrgGrouper.STATUS_GROUPED, r.status());
        eq("pci 诊断MDC", "F", r.diagnosisMdcCode());
        eq("pci 最终MDC", "F", r.mdcCode());
        check(r.selectedProcedure() != null && "36.06001".equals(r.selectedProcedure().code()),
                "pci 选定主手术=36.06001（实际=" + (r.selectedProcedure() == null ? null : r.selectedProcedure().code()) + "）");
        check(r.selectedProcedure() != null && r.selectedProcedure().resourceWeight() > 2.0,
                "pci 主手术资源权重=" + (r.selectedProcedure() == null ? "无" : r.selectedProcedure().resourceWeight()));
        eq("pci 与首页填报不一致标记", Boolean.FALSE, r.principalProcedureConfirmed());
        eq("pci ADRG", "FM1", r.adrgCode());
        eq("pci DRG（糖尿病 CC）", "FM13", r.drgCode());
        evalDecision(r, "I10.900", "EXCLUDED_SAME_MDC");
        evalDecision(r, "E11.900", "ACCEPTED_CC");
        check(r.warnings().stream().anyMatch(w -> w.contains("不一致")), "pci 产生主手术不一致质控提示");

        // 3. 高费用倍率 → 按项目付费
        r = results.get("chole_high_outlier");
        eq("chole ADRG", "HB1", r.adrgCode());
        eq("chole DRG", "HB13", r.drgCode());
        eq("chole 付费方式", DrgGrouper.PAY_FFS, r.paymentMode());
        check(r.outlierReasons().contains("HIGH_COST_RATIO"), "chole 命中 HIGH_COST_RATIO（倍率=" + r.costRatio() + "）");
        check(r.costRatio() != null && r.costRatio() >= 7.0, "chole 费用倍率≈7.2");
        check(Math.abs(r.estimatedPayment() - 180000) < 0.01, "FFS 模拟金额=实际总费用");

        // 4. 低倍率
        r = results.get("hip_low_outlier");
        eq("hip DRG", "IB13", r.drgCode());
        eq("hip 付费方式", DrgGrouper.PAY_FFS, r.paymentMode());
        check(r.outlierReasons().contains("LOW_COST_RATIO"), "hip 命中 LOW_COST_RATIO（倍率=" + r.costRatio() + "）");
        check(r.outlierReasons().contains("LOW_LOS_RATIO"), "hip 命中 LOW_LOS_RATIO（天数倍率=" + r.losRatio() + "）");

        // 5. QY 歧义
        r = results.get("qy_mismatch");
        eq("qy 状态", DrgGrouper.STATUS_QY, r.status());
        eq("qy DRG", "QY00", r.drgCode());
        eq("qy 付费方式", DrgGrouper.PAY_MANUAL, r.paymentMode());
        eq("qy 诊断MDC", "B", r.diagnosisMdcCode());
        eq("qy 跨类手术归属ADRG", "GB2", r.adrgCode());
        eq("qy 主手术仍为填报手术", "47.01001", r.selectedProcedure().code());
        check(!r.trace().isEmpty() && r.trace().stream().anyMatch(t -> t.detail().contains("QY")),
                "qy 留痕包含 QY 判定说明");

        // 6. 肺炎 MCC + 同 MDC 慢阻肺排除
        r = results.get("pneumonia_mcc");
        eq("pneumonia DRG", "ES11", r.drgCode());
        eq("pneumonia 付费方式", DrgGrouper.PAY_DRG, r.paymentMode());
        evalDecision(r, "I50.900", "ACCEPTED_MCC");
        evalDecision(r, "J44.900", "EXCLUDED_SAME_MDC");
        check(r.outlierReasons().isEmpty(), "pneumonia 倍率正常");

        // 7. 糖尿病 + CKD5
        r = results.get("dm_ckd");
        eq("dm DRG", "KS11", r.drgCode());
        eq("dm 最高严重度", "MCC", r.severity());

        // 8. 多发创伤 + 天数高倍率
        r = results.get("polytrauma_los_outlier");
        eq("polytrauma 诊断MDC", "Z", r.diagnosisMdcCode());
        eq("polytrauma 最终MDC", "Z", r.mdcCode());
        eq("polytrauma ADRG", "ZZ1", r.adrgCode());
        eq("polytrauma DRG（不分层）", "ZZ19", r.drgCode());
        eq("polytrauma 选定主手术", "79.35001", r.selectedProcedure().code());
        eq("polytrauma 付费方式", DrgGrouper.PAY_FFS, r.paymentMode());
        check(r.outlierReasons().contains("HIGH_LOS_RATIO"), "polytrauma 命中 HIGH_LOS_RATIO（天数倍率=" + r.losRatio() + "）");

        // 9. 先期分组优先于诊断 MDC
        r = results.get("transplant_pre_mdc");
        eq("transplant 诊断MDC(H)", "H", r.diagnosisMdcCode());
        eq("transplant 最终MDC(A)", "A", r.mdcCode());
        eq("transplant ADRG", "AA1", r.adrgCode());
        eq("transplant DRG", "AA19", r.drgCode());
        eq("transplant 付费方式", DrgGrouper.PAY_DRG, r.paymentMode());
        evalDecision(r, "K74.900", "EXCLUDED_SAME_MDC");

        // 10. 单区域骨折走创伤手术组
        r = results.get("femur_fracture_single");
        eq("femur MDC", "V", r.mdcCode());
        eq("femur ADRG", "VB1", r.adrgCode());
        eq("femur DRG（无CC）", "VB15", r.drgCode());

        // 边界：空主诊断 → UNGROUPABLE
        MedicalRecord blank = new MedicalRecord("X-EMPTY", "H1", 1, 40, null, null, null, 3, 1000.0, null,
                "", "", List.of(), "", "", List.of(), "1");
        GroupResult bad = grouper.group(blank);
        eq("空主诊断状态", DrgGrouper.STATUS_UNGROUPABLE, bad.status());
        eq("空主诊断 DRG", "0000", bad.drgCode());
        eq("空主诊断付费", DrgGrouper.PAY_NONE, bad.paymentMode());

        // JSON 契约冒烟：结果可序列化且可回读
        String json = Json.pretty(results.get("stroke_mcc"));
        Map<String, Object> back = Json.parseObject(json);
        eq("JSON 回读 drgCode", "BR21", String.valueOf(back.get("drgCode")));
        check(json.contains("EXCLUDED_BY_TABLE") && json.contains("\"trace\""),
                "JSON 包含排除表决策与 trace 留痕");
        String pneumoniaJson = Json.pretty(results.get("pneumonia_mcc"));
        check(pneumoniaJson.contains("EXCLUDED_SAME_MDC"), "JSON 包含同大类(MDC)排除决策");

        System.out.println();
        System.out.println("==================================================");
        System.out.println(" DRG 规则自检结果：通过 " + passed + " 项，失败 " + failed + " 项");
        System.out.println("==================================================");
        return failed == 0 ? 0 : 1;
    }

    private static void evalDecision(GroupResult r, String code, String expected) {
        GroupResult.CcEvaluation e = r.ccEvaluations().stream()
                .filter(x -> x.code().equalsIgnoreCase(code))
                .findFirst().orElse(null);
        if (e == null) {
            check(false, "CC评估存在 " + code, "结果中缺少该诊断评估");
            return;
        }
        eq("CC判定 " + code + " → " + expected, expected, e.decision());
    }

    private static void eq(String name, Object expected, Object actual) {
        check(java.util.Objects.equals(expected, actual), name + "（期望=" + expected + "，实际=" + actual + "）",
                "");
    }

    private static void check(boolean condition, String name) {
        check(condition, name, "");
    }

    private static void check(boolean condition, String name, String detail) {
        if (condition) {
            passed++;
            System.out.println("[PASS] " + name);
        } else {
            failed++;
            System.out.println("[FAIL] " + name + (detail == null || detail.isBlank() ? "" : " —— " + detail));
        }
    }
}

package com.medical.drg.cli;

import com.medical.drg.model.MedicalRecord;

import java.util.List;

/**
 * 内置演示/自检病例集，覆盖分组流水线的全部关键规则：
 * MDC 归类、多手术资源排序选主、跨大类 QY 歧义、CC/MCC 排除表与同大类排除、
 * 严重度细分、高低倍率转项目付费、先期分组、多发创伤。
 */
public final class SampleCases {

    public record Scenario(String key, String title, MedicalRecord record) {
    }

    private SampleCases() {
    }

    public static List<Scenario> all() {
        return List.of(
                strokeMcc(),
                pciMultiProc(),
                choleHighOutlier(),
                hipLowOutlier(),
                qyMismatch(),
                pneumoniaMcc(),
                dmCkd(),
                polytraumaLosOutlier(),
                transplantPreMdc(),
                femurFractureSingle());
    }

    public static Scenario byKey(String key) {
        return all().stream().filter(s -> s.key().equals(key)).findFirst().orElseThrow();
    }

    private static MedicalRecord.Diag dx(String code, String name) {
        return new MedicalRecord.Diag(code, name);
    }

    private static MedicalRecord.Proc proc(String code, String name) {
        return new MedicalRecord.Proc(code, name);
    }

    private static MedicalRecord rec(String id, int age, int los, double cost,
                                     String pdx, String pdxName, List<MedicalRecord.Diag> others,
                                     String pp, String ppName, List<MedicalRecord.Proc> otherProcs) {
        return new MedicalRecord(id, "H3301", 1, age, null, null, null, los, cost, null,
                pdx, pdxName, others, pp, ppName, otherProcs, "1");
    }

    /** 1. 脑梗死 + 心衰(MCC) + 高血压(CC) + 同大类后遗症(排除) + 恢复期(排除表) → BR21 */
    public static Scenario strokeMcc() {
        MedicalRecord r = rec("CASE-001", 67, 11, 11800,
                "I63.901", "急性脑梗死",
                List.of(
                        dx("I50.900", "心力衰竭"),
                        dx("I10.000", "高血压病"),
                        dx("I69.900", "脑梗死后遗症"),
                        dx("Z54.800", "中风恢复期")),
                "", "", List.of());
        return new Scenario("stroke_mcc", "脑梗死伴心衰(MCC)，含同大类/排除表诊断", r);
    }

    /** 2. 急性心梗，首页误把冠脉造影填为主手术，支架在其他手术 → 资源排序改选支架 → FM13 */
    public static Scenario pciMultiProc() {
        MedicalRecord r = rec("CASE-002", 58, 6, 48000,
                "I21.901", "急性ST段抬高型心肌梗死",
                List.of(
                        dx("I10.900", "高血压病"),
                        dx("E11.900", "2型糖尿病")),
                "88.56001", "冠状动脉造影",
                List.of(proc("36.06001", "经皮冠状动脉支架置入术")));
        return new Scenario("pci_multi_proc", "心梗+造影/支架多手术，按资源消耗选主", r);
    }

    /** 3. 腹腔镜胆囊切除 + 糖尿病(CC)，费用 7.2 倍组均 → HB13 高倍率转项目付费 */
    public static Scenario choleHighOutlier() {
        MedicalRecord r = rec("CASE-003", 45, 4, 180000,
                "K80.000", "胆囊结石伴急性胆囊炎",
                List.of(dx("E11.900", "2型糖尿病")),
                "51.23001", "腹腔镜胆囊切除术",
                List.of(proc("87.53001", "术中胆道造影")));
        return new Scenario("chole_high_outlier", "胆囊切除费用超高倍率 → 按项目付费", r);
    }

    /** 4. 全髋置换 + 高血压(CC)，费用/天数双低倍率 → IB13 转项目付费 */
    public static Scenario hipLowOutlier() {
        MedicalRecord r = rec("CASE-004", 72, 5, 15000,
                "M16.900", "髋关节骨关节炎",
                List.of(dx("I10.900", "高血压病")),
                "81.51001", "全髋关节置换术",
                List.of());
        return new Scenario("hip_low_outlier", "髋关节置换低倍率病例 → 按项目付费", r);
    }

    /** 5. 脑梗死主诊断 + 阑尾切除主手术，跨大类不匹配 → QY00 歧义病案人工审核 */
    public static Scenario qyMismatch() {
        MedicalRecord r = rec("CASE-005", 34, 6, 15000,
                "I63.901", "脑梗死",
                List.of(),
                "47.01001", "腹腔镜阑尾切除术",
                List.of());
        return new Scenario("qy_mismatch", "主诊断与主手术跨大类不匹配 → QY", r);
    }

    /** 6. 肺炎 + 心衰(MCC，跨 MDC) + 慢阻肺(同 MDC E 排除) → ES11 */
    public static Scenario pneumoniaMcc() {
        MedicalRecord r = rec("CASE-006", 81, 12, 26000,
                "J18.900", "肺炎",
                List.of(
                        dx("I50.900", "心力衰竭"),
                        dx("J44.900", "慢性阻塞性肺疾病")),
                "", "", List.of());
        return new Scenario("pneumonia_mcc", "肺炎伴心力衰竭(MCC)，慢阻肺同大类排除", r);
    }

    /** 7. 2型糖尿病 + 慢性肾脏病5期(最长前缀命中 MCC) → KS11 */
    public static Scenario dmCkd() {
        MedicalRecord r = rec("CASE-007", 63, 7, 7500,
                "E11.900", "2型糖尿病",
                List.of(dx("N18.500", "慢性肾脏病5期")),
                "", "", List.of());
        return new Scenario("dm_ckd", "糖尿病伴CKD5期(MCC 最长编码匹配)", r);
    }

    /** 8. 三处身体区域骨折 + 股骨固定/桡骨固定多手术，住院天数超 2 倍 → MDCZ / ZZ19 / FFS */
    public static Scenario polytraumaLosOutlier() {
        MedicalRecord r = rec("CASE-008", 49, 52, 90000,
                "S22.001", "肋骨骨折",
                List.of(
                        dx("S72.101", "股骨干骨折"),
                        dx("S52.501", "桡骨下端骨折")),
                "79.35001", "股骨骨折开放复位内固定",
                List.of(proc("79.32001", "桡骨骨折开放复位内固定")));
        return new Scenario("polytrauma_los_outlier", "多发严重创伤且住院天数超高倍率", r);
    }

    /** 9. 肝衰竭主诊断 + 肝移植手术 → 先期分组 MDCA / AA19（诊断 MDC 仍记录为 H） */
    public static Scenario transplantPreMdc() {
        MedicalRecord r = rec("CASE-009", 52, 30, 260000,
                "K72.900", "肝功能衰竭",
                List.of(dx("K74.900", "肝硬化")),
                "50.51001", "原位肝移植术",
                List.of());
        return new Scenario("transplant_pre_mdc", "肝移植命中先期分组 MDCA", r);
    }

    /** 10. 单区域股骨颈骨折 + 半髋置换 → MDCV / VB15 正常 DRG */
    public static Scenario femurFractureSingle() {
        MedicalRecord r = rec("CASE-010", 78, 12, 45000,
                "S72.001", "股骨颈骨折",
                List.of(),
                "81.52001", "半髋关节置换术",
                List.of());
        return new Scenario("femur_fracture_single", "单区域髋部骨折半髋置换 → VB15", r);
    }
}

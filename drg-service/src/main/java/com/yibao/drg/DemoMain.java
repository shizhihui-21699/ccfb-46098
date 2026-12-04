package com.yibao.drg;

import com.yibao.drg.engine.DrgGroupingEngine;
import com.yibao.drg.model.CcLevel;
import com.yibao.drg.model.Diagnosis;
import com.yibao.drg.model.DiagnosisSide;
import com.yibao.drg.model.GroupResult;
import com.yibao.drg.model.InpatientCase;
import com.yibao.drg.model.Operation;
import com.yibao.drg.model.OperationSide;
import com.yibao.drg.table.RuleRepository;
import com.yibao.drg.util.Json;

import java.nio.file.Path;
import java.util.List;

/**
 * 命令行演示：不启动 HTTP 服务，直接跑内置示例并打印分组链路。
 * 用法：java com.yibao.drg.DemoMain [规则目录]
 */
public class DemoMain {

    public static void main(String[] args) {
        Path ruleDir = Path.of(args.length > 0 ? args[0] : "data/rules");
        DrgGroupingEngine engine = new DrgGroupingEngine(new RuleRepository(ruleDir));

        List<InpatientCase> demos = List.of(
                surgicalWithCc(),           // 外科组 + CC
                medicalMccAndExclusion(),   // 内科组 + MCC + 排除表拦截同类诊断
                multiOperationSelection(),  // 多手术按资源消耗选主
                preMdcTransplant(),         // 前置 MDC：肾移植
                highCostOutlier(),          // 高倍率按项目付费
                lowCostOutlier(),           // 低倍率按项目付费
                unmatchedDiagnosis()        // 歧义组
        );

        for (InpatientCase demo : demos) {
            GroupResult result = engine.group(demo);
            System.out.println("=".repeat(100));
            System.out.println(Json.toJson(ResponseView.of(result)));
            System.out.println("-".repeat(100));
            result.trace().forEach(step -> System.out.println("  " + step));
            result.warnings().forEach(w -> System.out.println("  [告警] " + w));
            System.out.println();
        }
    }

    /** 示例1：急性胆囊炎，腹腔镜胆囊切除 + 贫血(CC) */
    private static InpatientCase surgicalWithCc() {
        return new InpatientCase("CASE-SURG-01", 58, "F", 6, 23500,
                List.of(
                        new Diagnosis("K81.900", "急性胆囊炎", 1, DiagnosisSide.PRINCIPAL),
                        new Diagnosis("D64.900", "贫血", 2, DiagnosisSide.SECONDARY)),
                List.of(
                        new Operation("51.2300x001", "腹腔镜下胆囊切除术", 1, 100, OperationSide.PRINCIPAL)));
    }

    /** 示例2：急性心梗内科治疗；心衰与主诊断同属MDCF被排除，急性肾衰(N17, MCC)采纳 */
    private static InpatientCase medicalMccAndExclusion() {
        return new InpatientCase("CASE-MED-02", 72, "M", 9, 36000,
                List.of(
                        new Diagnosis("I21.900", "急性心肌梗死", 1, DiagnosisSide.PRINCIPAL),
                        new Diagnosis("I50.900", "心力衰竭", 2, DiagnosisSide.SECONDARY),
                        new Diagnosis("N17.900", "急性肾衰竭", 3, DiagnosisSide.SECONDARY)),
                List.of());
    }

    /** 示例3：阑尾炎两个手术，资源分值高的腹腔镜阑尾切除选为主手术 */
    private static InpatientCase multiOperationSelection() {
        return new InpatientCase("CASE-SURG-03", 35, "F", 4, 16000,
                List.of(new Diagnosis("K35.900", "急性阑尾炎", 1, DiagnosisSide.PRINCIPAL)),
                List.of(
                        new Operation("47.09001", "开腹阑尾切除术", 1, 60, OperationSide.PRINCIPAL),
                        new Operation("47.01001", "腹腔镜阑尾切除术", 2, 90, OperationSide.SECONDARY)));
    }

    /** 示例4：慢性肾衰主诊断 + 肾移植手术，前置 MDC 先期入组 AF15 */
    private static InpatientCase preMdcTransplant() {
        return new InpatientCase("CASE-PRE-04", 49, "M", 14, 118000,
                List.of(new Diagnosis("N18.900", "慢性肾脏病5期", 1, DiagnosisSide.PRINCIPAL)),
                List.of(new Operation("55.69001", "肾移植术", 1, 500, OperationSide.PRINCIPAL)));
    }

    /** 示例5：冠脉支架 + 严重并发症，但费用远超高倍率线 → 高倍率按项目付费 */
    private static InpatientCase highCostOutlier() {
        return new InpatientCase("CASE-HIGH-05", 67, "M", 12, 190000,
                List.of(
                        new Diagnosis("I21.901", "急性ST段抬高型心肌梗死", 1, DiagnosisSide.PRINCIPAL),
                        new Diagnosis("R57.200", "脓毒性休克", 2, DiagnosisSide.SECONDARY)),
                List.of(new Operation("36.07001", "药物洗脱冠脉支架置入", 1, 220, OperationSide.PRINCIPAL)));
    }

    /** 示例6：肺炎内科组，费用低于低倍率线 → 低倍率退出 DRG */
    private static InpatientCase lowCostOutlier() {
        return new InpatientCase("CASE-LOW-06", 41, "F", 2, 2000,
                List.of(new Diagnosis("J18.900", "肺炎", 1, DiagnosisSide.PRINCIPAL)),
                List.of());
    }

    /** 示例7：主诊断编码不在简化规则包内 → 歧义组 */
    private static InpatientCase unmatchedDiagnosis() {
        return new InpatientCase("CASE-ERR-07", 30, "M", 5, 8000,
                List.of(new Diagnosis("Z99.900", "依赖未特指机器和装置", 1, DiagnosisSide.PRINCIPAL)),
                List.of());
    }

    /** 演示输出视图（与 HTTP 响应字段一致） */
    private record ResponseView(String caseId, String mdcCode, String adrgCode, String drgCode,
                                CcLevel ccLevel, String outlierType, boolean feeForService) {
        static ResponseView of(GroupResult r) {
            return new ResponseView(r.caseId(), r.mdcCode(), r.adrgCode(), r.drgCode(),
                    r.ccLevel(), r.outlierType() == null ? null : r.outlierType().name(), r.feeForService());
        }
    }
}

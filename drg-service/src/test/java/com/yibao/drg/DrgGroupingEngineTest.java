package com.yibao.drg;

import com.yibao.drg.engine.DrgGroupingEngine;
import com.yibao.drg.model.CcLevel;
import com.yibao.drg.model.Diagnosis;
import com.yibao.drg.model.DiagnosisSide;
import com.yibao.drg.model.GroupResult;
import com.yibao.drg.model.InpatientCase;
import com.yibao.drg.model.Operation;
import com.yibao.drg.model.OperationSide;
import com.yibao.drg.model.OutlierType;
import com.yibao.drg.table.RuleRepository;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 分组引擎规则测试。每条用例对应国家方案中的一条核心规则，
 * 医保局替换规则包后应先跑本测试集做回归。
 */
class DrgGroupingEngineTest {

    private static DrgGroupingEngine engine;

    @BeforeAll
    static void setUp() {
        Path ruleDir = Path.of(System.getProperty("drg.rule.dir", "data/rules"));
        engine = new DrgGroupingEngine(new RuleRepository(ruleDir));
    }

    private static Diagnosis dx(String code, int no, DiagnosisSide side) {
        return new Diagnosis(code, "诊断" + code, no, side);
    }

    private static Operation op(String code, int no, double weight, OperationSide side) {
        return new Operation(code, "手术" + code, no, weight, side);
    }

    @Test
    @DisplayName("主诊断归入MDC大类，主手术定外科基础组，CC细分组")
    void surgicalGroupWithCc() {
        InpatientCase inpatientCase = new InpatientCase("T1", 58, "F", 6, 23500,
                List.of(dx("K81.900", 1, DiagnosisSide.PRINCIPAL),
                        dx("D64.900", 2, DiagnosisSide.SECONDARY)),
                List.of(op("51.2300x001", 1, 100, OperationSide.PRINCIPAL)));

        GroupResult r = engine.group(inpatientCase);

        assertEquals("MDCG", r.mdcCode());
        assertEquals("GJ1", r.adrgCode());
        assertEquals("GJ13", r.drgCode(), "贫血是CC，应入伴CC档 GJ13");
        assertEquals(CcLevel.CC, r.ccLevel());
        assertEquals(OutlierType.NORMAL, r.outlierType());
        assertFalse(r.feeForService());
    }

    @Test
    @DisplayName("CC排除表：与主诊断同MDC的其他诊断不计CC/MCC")
    void ccExcludedWhenSameMdc() {
        InpatientCase inpatientCase = new InpatientCase("T2", 72, "M", 9, 26000,
                List.of(dx("I21.900", 1, DiagnosisSide.PRINCIPAL),
                        dx("I50.900", 2, DiagnosisSide.SECONDARY)),
                List.of());

        GroupResult r = engine.group(inpatientCase);

        assertEquals("MDCF", r.mdcCode());
        assertEquals("EX15", r.drgCode(), "心衰与心梗同属MDCF，被排除表剔除，应入不伴CC档 EX15");
        assertEquals(CcLevel.NONE, r.ccLevel());
        assertTrue(r.trace().stream().anyMatch(s -> s.contains("按排除表不计CC/MCC")));
    }

    @Test
    @DisplayName("多条其他诊断取最高等级：MCC优先于CC")
    void mccDominatesCc() {
        InpatientCase inpatientCase = new InpatientCase("T3", 72, "M", 10, 40000,
                List.of(dx("I21.900", 1, DiagnosisSide.PRINCIPAL),
                        dx("N17.900", 2, DiagnosisSide.SECONDARY),
                        dx("D64.900", 3, DiagnosisSide.SECONDARY)),
                List.of());

        GroupResult r = engine.group(inpatientCase);

        assertEquals("EX11", r.drgCode(), "急性肾衰是MCC，应压过贫血CC，入EX11");
        assertEquals(CcLevel.MCC, r.ccLevel());
    }

    @Test
    @DisplayName("多个手术按资源消耗排序选主手术，而非按填报序号")
    void principalOperationByResourceWeight() {
        InpatientCase inpatientCase = new InpatientCase("T4", 35, "F", 4, 16000,
                List.of(dx("K35.900", 1, DiagnosisSide.PRINCIPAL)),
                List.of(op("47.09001", 1, 60, OperationSide.PRINCIPAL),
                        op("47.01001", 2, 90, OperationSide.SECONDARY)));

        GroupResult r = engine.group(inpatientCase);

        assertEquals("GB2", r.adrgCode(), "资源分值90的腹腔镜阑尾切除应被选为主手术");
        assertEquals("47.01001", r.principalOp());
        assertEquals("GB25", r.drgCode());
    }

    @Test
    @DisplayName("前置MDC：肾移植先期入组AF15，不受主诊断MDC影响")
    void preMdcTransplant() {
        InpatientCase inpatientCase = new InpatientCase("T5", 49, "M", 14, 118000,
                List.of(dx("N18.900", 1, DiagnosisSide.PRINCIPAL)),
                List.of(op("55.69001", 1, 500, OperationSide.PRINCIPAL)));

        GroupResult r = engine.group(inpatientCase);

        assertEquals("MDCA", r.mdcCode());
        assertEquals("AF1", r.adrgCode());
        assertEquals("AF15", r.drgCode());
        assertTrue(r.trace().stream().anyMatch(s -> s.contains("前置MDC")));
    }

    @Test
    @DisplayName("高倍率病例标记按项目付费")
    void highCostOutlier() {
        InpatientCase inpatientCase = new InpatientCase("T6", 67, "M", 12, 190000,
                List.of(dx("I21.901", 1, DiagnosisSide.PRINCIPAL),
                        dx("R57.200", 2, DiagnosisSide.SECONDARY)),
                List.of(op("36.07001", 1, 220, OperationSide.PRINCIPAL)));

        GroupResult r = engine.group(inpatientCase);

        assertEquals("FM11", r.drgCode());
        assertEquals(OutlierType.HIGH_COST, r.outlierType());
        assertTrue(r.feeForService());
    }

    @Test
    @DisplayName("低倍率病例退出DRG按项目付费")
    void lowCostOutlier() {
        InpatientCase inpatientCase = new InpatientCase("T7", 41, "F", 2, 2000,
                List.of(dx("J18.900", 1, DiagnosisSide.PRINCIPAL)),
                List.of());

        GroupResult r = engine.group(inpatientCase);

        assertEquals("JX15", r.drgCode());
        assertEquals(OutlierType.LOW_COST, r.outlierType());
        assertTrue(r.feeForService());
    }

    @Test
    @DisplayName("主诊断不在MDC入口表：不入组并告警")
    void unmatchedDiagnosisGoesUngrouped() {
        InpatientCase inpatientCase = new InpatientCase("T8", 30, "M", 5, 8000,
                List.of(dx("Z99.900", 1, DiagnosisSide.PRINCIPAL)),
                List.of());

        GroupResult r = engine.group(inpatientCase);

        assertNull(r.drgCode());
        assertNull(r.mdcCode());
        assertFalse(r.warnings().isEmpty());
    }

    @Test
    @DisplayName("主诊断大类与手术不匹配时忽略手术走内科路径")
    void mismatchedOperationFallsBackToMedical() {
        InpatientCase inpatientCase = new InpatientCase("T9", 60, "M", 7, 15000,
                List.of(dx("J18.900", 1, DiagnosisSide.PRINCIPAL)),
                List.of(op("51.2300x001", 1, 100, OperationSide.PRINCIPAL)));

        GroupResult r = engine.group(inpatientCase);

        assertEquals("MDCJ", r.mdcCode());
        assertEquals("JX15", r.drgCode(), "胆囊手术不属于MDCJ，应降级到肺炎内科组");
        assertNull(r.principalOp(), "未采纳的手术不应作为主手术输出");
        assertTrue(r.warnings().stream().anyMatch(w -> w.contains("不匹配")));
    }

    @Test
    @DisplayName("缺主要诊断的病案首页直接拒绝入组")
    void missingPrincipalDiagnosisRejected() {
        InpatientCase inpatientCase = new InpatientCase("T10", 50, "F", 3, 5000,
                List.of(dx("D64.900", 2, DiagnosisSide.SECONDARY)),
                List.of());

        GroupResult r = engine.group(inpatientCase);

        assertNull(r.drgCode());
        assertTrue(r.warnings().stream().anyMatch(w -> w.contains("主要诊断数量")));
    }

    @Test
    @DisplayName("短住院但费用正常：仅核查告警，不改变DRG结算")
    void shortStayKeepsDrgSettlement() {
        // JX15 参考最低住院2天，住院1天触发短住院；费用8000在[3900,39000]正常区间
        InpatientCase inpatientCase = new InpatientCase("T11", 55, "F", 1, 8000,
                List.of(dx("J18.900", 1, DiagnosisSide.PRINCIPAL)),
                List.of());

        GroupResult r = engine.group(inpatientCase);

        assertEquals("JX15", r.drgCode());
        assertEquals(OutlierType.SHORT_STAY, r.outlierType());
        assertFalse(r.feeForService(), "短住院仅核查，不退出DRG");
    }
}

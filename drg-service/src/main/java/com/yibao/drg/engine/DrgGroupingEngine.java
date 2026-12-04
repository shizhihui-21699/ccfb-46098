package com.yibao.drg.engine;

import com.yibao.drg.model.CcLevel;
import com.yibao.drg.model.Diagnosis;
import com.yibao.drg.model.GroupResult;
import com.yibao.drg.model.InpatientCase;
import com.yibao.drg.model.Operation;
import com.yibao.drg.model.OutlierType;
import com.yibao.drg.table.AdrgDefinition;
import com.yibao.drg.table.AdrgType;
import com.yibao.drg.table.DrgDefinition;
import com.yibao.drg.table.MedicalAdrgRule;
import com.yibao.drg.table.OperationAdrgRule;
import com.yibao.drg.table.PreMdcRule;
import com.yibao.drg.table.RuleRepository;

import java.util.List;
import java.util.Optional;

/**
 * DRG 分组主引擎（简化版国家 CHS-DRG 流程）。
 *
 * 决策链路：
 *   0. 病案首页校验（必须有且仅有一条主要诊断）
 *   1. 前置 MDC（MDCA）：器官移植/ECMO 等高资源手术先期入组
 *   2. 主要诊断 → MDC 主要诊断大类
 *   3. 多手术按资源消耗排序选主手术
 *   4. 主手术在本 MDC 内映射外科/操作类 ADRG；不匹配则降级内科路径
 *   5. 无有效手术时按主要诊断映射内科 ADRG
 *   6. 其他诊断查 CC/MCC 目录 + CC 排除表（同类疾病排除），取最高等级
 *   7. ADRG × CC等级 → 细分 DRG（1/3/5 码）
 *   8. 费用/住院天数判定高低倍率，极端病例退出按项目付费
 */
public class DrgGroupingEngine {

    private final RuleRepository rules;
    private final PrincipalOperationSelector operationSelector;
    private final CcEvaluator ccEvaluator;
    private final OutlierEvaluator outlierEvaluator;

    public DrgGroupingEngine(RuleRepository rules) {
        this.rules = rules;
        this.operationSelector = new PrincipalOperationSelector();
        this.ccEvaluator = new CcEvaluator(rules);
        this.outlierEvaluator = new OutlierEvaluator();
    }

    public GroupResult group(InpatientCase inpatientCase) {
        GroupResult.Builder result = GroupResult.builder(inpatientCase.caseId());

        // ---------- 步骤 0：首页校验 ----------
        List<Diagnosis> principalDxs = inpatientCase.diagnoses().stream()
                .filter(Diagnosis::isPrincipal).toList();
        if (principalDxs.size() != 1) {
            result.warn("主要诊断数量=" + principalDxs.size() + "，病案首页不合格，无法入组");
            return result.build();
        }
        Diagnosis principalDx = principalDxs.get(0);
        result.principalDx(principalDx.normalizedCode());
        result.step("步骤0 首页校验通过：主要诊断=" + principalDx.normalizedCode()
                + "，其他诊断" + inpatientCase.secondaryDiagnoses().size() + "条"
                + "，手术操作" + inpatientCase.operations().size() + "条");

        // ---------- 步骤 1：前置 MDC 先期分组 ----------
        List<String> opCodes = inpatientCase.operations().stream().map(Operation::normalizedCode).toList();
        Optional<PreMdcRule> preMdc = rules.findPreMdc(opCodes);
        String adrgCode;
        String mdcCode;
        if (preMdc.isPresent()) {
            PreMdcRule rule = preMdc.get();
            adrgCode = rule.adrg();
            AdrgDefinition adrgDef = rules.adrgDefinition(adrgCode);
            mdcCode = adrgDef == null ? "MDCA" : adrgDef.mdc();
            result.mdc(mdcCode).adrg(adrgCode);
            result.principalOp(rule.opPrefix());
            result.step("步骤1 前置MDC命中：手术" + rule.opPrefix() + "（" + rule.name()
                    + "）→ 先期入组 " + adrgCode + "，跳过常规MDC流程");
            return finalizeDrg(inpatientCase, mdcCode, adrgCode, result);
        }
        result.step("步骤1 未命中前置MDC规则，进入常规分组流程");

        // ---------- 步骤 2：主要诊断 → MDC ----------
        var mdcRule = rules.findMdcByDiagnosis(principalDx.normalizedCode());
        if (mdcRule.isEmpty()) {
            result.warn("主要诊断 " + principalDx.normalizedCode() + " 未命中MDC入口诊断表，进入歧义组（无法入组）");
            result.step("步骤2 失败：主诊断不在MDC入口表，建议核对编码或更新规则包");
            return result.build();
        }
        mdcCode = mdcRule.get().mdc();
        result.mdc(mdcCode);
        result.step("步骤2 主诊断 " + principalDx.normalizedCode() + " 按前缀" + mdcRule.get().dxPrefix()
                + " 归入主要诊断大类 " + mdcCode + "（" + mdcRule.get().name() + "）");

        // ---------- 步骤 3：选主手术 ----------
        Optional<Operation> principalOp = operationSelector.select(inpatientCase.operations());
        principalOp.ifPresent(op -> result.step("步骤3 多手术按资源消耗排序，选定主手术 "
                + op.normalizedCode() + "（" + op.name() + "，资源分值=" + op.resourceWeight() + "）"));
        if (principalOp.isEmpty()) {
            result.step("步骤3 无手术操作，走内科入组路径");
        }

        // ---------- 步骤 4：主手术 → 外科/操作类 ADRG ----------
        if (principalOp.isPresent()) {
            Optional<OperationAdrgRule> surgical =
                    rules.findSurgicalAdrg(mdcCode, principalOp.get().normalizedCode());
            if (surgical.isPresent()) {
                OperationAdrgRule rule = surgical.get();
                adrgCode = rule.adrg();
                result.adrg(adrgCode).principalOp(principalOp.get().normalizedCode());
                AdrgDefinition adrgDef = rules.adrgDefinition(adrgCode);
                String typeText = adrgDef == null ? "" : "（" + adrgDef.type().getDescription() + "）";
                result.step("步骤4 主手术前缀" + rule.opPrefix() + " 在" + mdcCode
                        + "内映射到 " + adrgCode + typeText + " " + rule.name());
                return finalizeDrg(inpatientCase, mdcCode, adrgCode, result);
            }
            result.warn("主手术 " + principalOp.get().normalizedCode()
                    + " 与主诊断大类 " + mdcCode + " 不匹配，按国家方案忽略该手术、转内科路径");
            result.step("步骤4 主手术不属于本MDC手术列表（可能为诊断性操作或首页填报有误），降级内科路径");
        }

        // ---------- 步骤 5：主要诊断 → 内科 ADRG ----------
        Optional<MedicalAdrgRule> medical =
                rules.findMedicalAdrg(mdcCode, principalDx.normalizedCode());
        if (medical.isEmpty()) {
            result.warn("主要诊断 " + principalDx.normalizedCode() + " 在 " + mdcCode
                    + " 内无对应内科ADRG规则，进入歧义组");
            return result.build();
        }
        adrgCode = medical.get().adrg();
        result.adrg(adrgCode);
        result.step("步骤5 按主诊断前缀" + medical.get().dxPrefix()
                + " 归入内科ADRG " + adrgCode + "（" + medical.get().name() + "）");

        return finalizeDrg(inpatientCase, mdcCode, adrgCode, result);
    }

    /** 步骤 6~8：CC 评估、细分组、高低倍率 */
    private GroupResult finalizeDrg(InpatientCase inpatientCase, String mdcCode,
                                    String adrgCode, GroupResult.Builder result) {
        AdrgDefinition adrgDef = rules.adrgDefinition(adrgCode);
        if (adrgDef == null) {
            result.warn("ADRG定义缺失: " + adrgCode);
            return result.build();
        }

        // 步骤 6：CC/MCC 评估（含排除表），链路日志写入同一份 trace
        result.step("步骤6 评估并发症/合并症（仅其他诊断，过CC排除表）");
        CcLevel ccLevel = ccEvaluator.evaluate(
                mdcCode, inpatientCase.secondaryDiagnoses(), result.traceView());
        result.ccLevel(ccLevel);

        // 步骤 7：细分 DRG
        Optional<DrgDefinition> drgOpt = rules.findDrg(adrgCode, ccLevel);
        if (drgOpt.isEmpty()) {
            result.warn(adrgCode + " 无任何细分组定义，进入歧义组");
            return result.build();
        }
        DrgDefinition drg = drgOpt.get();
        result.drg(drg.drgCode());
        result.step("步骤7 " + adrgCode + " × CC等级" + ccLevel + " → 细分DRG "
                + drg.drgCode() + "（" + drg.name() + "）"
                + (drg.ccLevel() != ccLevel ? "，该ADRG无对应档位，已降级到" + drg.ccLevel() + "档" : ""));

        // 步骤 8：高低倍率
        result.step("步骤8 高低倍率判定（例均费用=" + drg.avgCost() + "元）");
        OutlierType outlier = outlierEvaluator.evaluate(inpatientCase, drg, result);
        result.outlier(outlier);

        return result.build();
    }
}

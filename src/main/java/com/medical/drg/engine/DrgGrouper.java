package com.medical.drg.engine;

import com.medical.drg.model.MedicalRecord;
import com.medical.drg.table.CodeTables;
import com.medical.drg.table.CodeTables.AdrgMatch;
import com.medical.drg.table.CodeTables.AdrgRule;
import com.medical.drg.table.CodeTables.CcRule;
import com.medical.drg.table.CodeTables.ExclusionRule;
import com.medical.drg.table.CodeTables.MdcRule;
import com.medical.drg.table.CodeTables.ProcRule;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 简化版国家 DRG 分组引擎，流水线：
 * <pre>
 * 病案首页
 *  0 校验主诊断
 *  1 主要诊断 → 大类 MDC（含多发创伤 MDCZ 优先判定）
 *  2 全部手术/操作按资源消耗权重排序 → 选定主手术（多手术选资源消耗最高者）
 *  3 主手术/主诊断 → 基础组 ADRG（先期分组 PRE &gt; MDC内手术 &gt; 非手术室操作 &gt; 内科诊断；
 *     主手术与主诊断跨大类不匹配 → QY 歧义病案）
 *  4 其他诊断逐一判定 MCC/CC：先查 ADRG 排除表，再按“与主诊断同 MDC 不算”规则排除
 *  5 按严重程度细分 DRG（1 伴MCC / 3 伴CC / 5 不伴 / 9 不分层）
 *  6 费用/住院天数相对组基准的高低倍率判定 → 异常病例转按项目付费(FFS)
 * </pre>
 * 每一步都写入 {@link GroupResult#trace()}，可供医保审核与医院质控回溯。
 */
public final class DrgGrouper {

    public static final String STATUS_GROUPED = "GROUPED";
    public static final String STATUS_QY = "AMBIGUOUS_QY";
    public static final String STATUS_UNGROUPABLE = "UNGROUPABLE";

    public static final String PAY_DRG = "DRG";
    public static final String PAY_FFS = "FFS_ITEMIZED";
    public static final String PAY_MANUAL = "MANUAL_REVIEW";
    public static final String PAY_NONE = "NONE";

    private final CodeTables tables;
    private final GroupingConfig config;

    public DrgGrouper() {
        this(CodeTables.load(), GroupingConfig.load());
    }

    public DrgGrouper(CodeTables tables, GroupingConfig config) {
        this.tables = tables;
        this.config = config;
    }

    public CodeTables tables() {
        return tables;
    }

    public List<GroupResult> groupBatch(List<MedicalRecord> records) {
        List<GroupResult> results = new ArrayList<>();
        for (MedicalRecord r : records) {
            results.add(group(r));
        }
        return results;
    }

    // ================= 主流程 =================

    public GroupResult group(MedicalRecord r) {
        List<GroupResult.TraceStep> trace = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        String caseId = nz(r.caseId());
        String dx = CodeTables.normalize(r.principalDiagnosisCode());
        String dxName = nz(r.principalDiagnosisName());
        String submittedProc = CodeTables.normalize(r.principalProcedureCode());

        trace.add(new GroupResult.TraceStep("0-接收",
                "病例 " + (caseId.isBlank() ? "(无病案号)" : caseId)
                        + "：主要诊断=" + (dx.isBlank() ? "空" : dx + " " + dxName)
                        + "；填报主要手术=" + (submittedProc.isBlank() ? "无" : submittedProc)
                        + "；其他诊断 " + size(r.otherDiagnoses()) + " 条；其他手术/操作 " + size(r.otherProcedures()) + " 条"));

        // ---- Stage 0：主诊断必填 ----
        if (dx.isBlank()) {
            return ungroupable(r, trace, warnings, "主要诊断编码为空，无法确定 MDC 大类");
        }

        // ---- Stage 1：主要诊断 → MDC ----
        String traumaMdc = detectMultiTrauma(r);
        String diagMdc;
        String diagMdcName;
        if (traumaMdc != null) {
            diagMdc = traumaMdc;
            diagMdcName = tables.mdcName(diagMdc);
            trace.add(new GroupResult.TraceStep("1-MDC大类",
                    "检测到多发严重创伤（≥2 个身体区域存在骨折），按规则优先归入 MDCZ「" + diagMdcName + "」"));
        } else {
            Optional<MdcRule> mdcRule = tables.resolveMdc(dx);
            if (mdcRule.isEmpty()) {
                return ungroupable(r, trace, warnings,
                        "主要诊断 " + dx + " 未命中任何 MDC 映射规则，需人工核对 ICD-10 编码");
            }
            MdcRule rule = mdcRule.get();
            diagMdc = rule.mdc();
            diagMdcName = rule.name();
            trace.add(new GroupResult.TraceStep("1-MDC大类",
                    "主要诊断 " + dx + " 命中映射模式 " + rule.pattern()
                            + " → " + diagMdc + "「" + diagMdcName + "」"));
        }

        // ---- Stage 2：多手术资源排序选主 ----
        List<ProcCandidate> candidates = collectProcedures(r);
        List<ProcCandidate> surgical = candidates.stream().filter(ProcCandidate::orLike).toList();
        List<ProcCandidate> nonOr = candidates.stream().filter(c -> !c.orLike()).toList();

        ProcCandidate selected;
        String selectionBasis;
        if (!surgical.isEmpty()) {
            List<ProcCandidate> ranked = new ArrayList<>(surgical);
            ranked.sort(procedureComparator(submittedProc));
            selected = ranked.get(0);
            if (surgical.size() > 1) {
                selectionBasis = "存在 " + surgical.size() + " 个手术室手术，按资源消耗权重降序排序，取权重最高者为主手术";
            } else {
                selectionBasis = "仅 1 个手术室手术，直接定为主手术";
            }
            trace.add(new GroupResult.TraceStep("2-主手术选择",
                    "手术/操作资源排序：" + describeCandidates(candidates)
                            + "；→ 选定主手术 " + selected.code + " " + selected.displayName()
                            + "（资源权重 " + fmt(selected.weight()) + "）。" + selectionBasis));
        } else if (!nonOr.isEmpty()) {
            List<ProcCandidate> ranked = new ArrayList<>(nonOr);
            ranked.sort(procedureComparator(submittedProc));
            selected = ranked.get(0);
            selectionBasis = "无手术室手术，按资源消耗权重选取主要非手术室操作";
            trace.add(new GroupResult.TraceStep("2-主操作选择",
                    "无 OR 手术；非手术室操作资源排序：" + describeCandidates(nonOr)
                            + "；→ 选定主操作 " + selected.code + " " + selected.displayName()
                            + "（资源权重 " + fmt(selected.weight()) + "）"));
        } else {
            selected = null;
            selectionBasis = "病例无手术/操作编码";
            trace.add(new GroupResult.TraceStep("2-主手术选择", "病例未上报手术/操作，走内科诊断分组路径"));
        }

        if (selected != null && selected.rule == null) {
            warnings.add("手术编码 " + selected.code + " 未在简化版资源消耗表中，权重按 0 处理，建议补充官方操作编码表");
        }
        Boolean confirmed = submittedProc.isBlank() ? null
                : (selected != null && selected.code.equals(submittedProc));
        if (submittedProc.length() > 0 && selected != null && !submittedProc.equals(selected.code)) {
            warnings.add("病案首页填报主要手术 " + submittedProc + " 与资源排序选定的主手术 "
                    + selected.code + " 不一致，分组以引擎按资源消耗选定结果为准");
            trace.add(new GroupResult.TraceStep("2-主手术选择",
                    "首页填报主手术=" + submittedProc + "，引擎选定=" + selected.code
                            + "，二者不一致（已记录质控提示）"));
        }

        GroupResult.SelectedProcedure selectedView = selected == null ? null
                : new GroupResult.SelectedProcedure(selected.code, selected.displayName(),
                        round2(selected.weight()), selectionBasis);

        // ---- Stage 3：ADRG 基础组匹配 ----
        AdrgRule adrg = null;
        String via = null;

        // 3a 先期分组（MDCA）：移植/ECMO/满足时长的气管切开，全局最高优先
        AdrgMatch pre = matchPreGroup(r, candidates, trace);
        if (pre != null) {
            adrg = pre.adrg();
            via = "PRE_" + pre.adrg().kind();
            trace.add(new GroupResult.TraceStep("3-基础组ADRG",
                    "命中先期分组 " + adrg.code() + "「" + adrg.name() + "」（模式 " + pre.matchedPattern() + "）"));
        }

        // 3b MDC 内手术室手术组
        AdrgMatch surgicalInMdc = null;
        if (adrg == null && selected != null && selected.orLike()) {
            List<AdrgRule> surgicalGroups = tables.adrgRules().stream()
                    .filter(a -> a.mdc().equals(diagMdc) && "SURGICAL".equals(a.kind()))
                    .toList();
            surgicalInMdc = tables.bestAdrgMatch(surgicalGroups, selected.code, true);
            if (surgicalInMdc != null) {
                adrg = surgicalInMdc.adrg();
                via = "SURGICAL_PROCEDURE";
                trace.add(new GroupResult.TraceStep("3-基础组ADRG",
                        "主手术 " + selected.code + " 命中 MDC" + diagMdc + " 手术组 "
                                + adrg.code() + "「" + adrg.name() + "」（手术模式 " + surgicalInMdc.matchedPattern() + "）"));
            }
        }

        // 3c QY 歧义判定：主手术在其他 MDC 有明确手术组归属，而本 MDC 无手术组可收。
        // MDCZ 多发创伤为特例：其 ZZ1 组按创伤诊断归口（含手术模式），不参与跨大类歧义判定。
        if (adrg == null && selected != null && selected.orLike() && !"Z".equals(diagMdc)) {
            List<AdrgRule> allSurgical = tables.adrgRules().stream()
                    .filter(a -> "SURGICAL".equals(a.kind()))
                    .toList();
            AdrgMatch foreign = tables.bestAdrgMatch(allSurgical, selected.code, true);
            if (foreign != null && !foreign.adrg().mdc().equals(diagMdc)) {
                List<AdrgRule> medicalGroups = tables.adrgRules().stream()
                        .filter(a -> a.mdc().equals(diagMdc) && "MEDICAL".equals(a.kind()))
                        .toList();
                AdrgMatch medicalFallback = tables.bestAdrgMatch(medicalGroups, dx, false);
                return qyResult(r, trace, warnings, diagMdc, diagMdcName, dx, dxName,
                        selectedView, submittedProc, confirmed, foreign, medicalFallback);
            }
            if (foreign == null) {
                warnings.add("主手术 " + selected.code + " 未匹配到任何手术 ADRG，按主诊断走内科组");
                trace.add(new GroupResult.TraceStep("3-基础组ADRG",
                        "主手术 " + selected.code + " 未在 ADRG 手术表中命中，转内科诊断匹配"));
            }
        }

        // 3d 非手术室操作组（化疗/放疗等）
        if (adrg == null) {
            List<AdrgRule> nonOrGroups = tables.adrgRules().stream()
                    .filter(a -> a.mdc().equals(diagMdc) && "NON_OR".equals(a.kind()))
                    .toList();
            AdrgMatch nonOrMatch = null;
            for (ProcCandidate c : nonOr) {
                AdrgMatch m = tables.bestAdrgMatch(nonOrGroups, c.code, true);
                if (m != null) {
                    nonOrMatch = m;
                    break;
                }
            }
            if (nonOrMatch == null) {
                nonOrMatch = tables.bestAdrgMatch(nonOrGroups, dx, false);
            }
            if (nonOrMatch != null) {
                adrg = nonOrMatch.adrg();
                via = "NON_OR";
                trace.add(new GroupResult.TraceStep("3-基础组ADRG",
                        "命中非手术室操作组 " + adrg.code() + "「" + adrg.name() + "」"));
            }
        }

        // 3e 内科诊断组
        if (adrg == null) {
            List<AdrgRule> medicalGroups = tables.adrgRules().stream()
                    .filter(a -> a.mdc().equals(diagMdc) && "MEDICAL".equals(a.kind()))
                    .toList();
            AdrgMatch medical = tables.bestAdrgMatch(medicalGroups, dx, false);
            if (medical != null) {
                adrg = medical.adrg();
                via = "MEDICAL_DIAGNOSIS";
                trace.add(new GroupResult.TraceStep("3-基础组ADRG",
                        "主诊断 " + dx + " 命中内科组 " + adrg.code() + "「" + adrg.name()
                                + "」（诊断模式 " + medical.matchedPattern() + "）"));
            }
        }

        if (adrg == null) {
            return ungroupable(r, trace, warnings,
                    "主诊断 " + dx + " 与主手术 " + (selected == null ? "无" : selected.code)
                            + " 均未匹配到任何 ADRG 基础组");
        }

        // ---- Stage 4：其他诊断 → MCC/CC（排除表 + 同大类规则）----
        List<GroupResult.CcEvaluation> evaluations = evaluateOtherDiagnoses(r, adrg, diagMdc, trace);
        String maxSeverity = "NONE";
        for (GroupResult.CcEvaluation e : evaluations) {
            if ("MCC".equals(e.severity())) {
                maxSeverity = "MCC";
            } else if ("CC".equals(e.severity()) && !"MCC".equals(maxSeverity)) {
                maxSeverity = "CC";
            }
        }
        int acceptedMcc = (int) evaluations.stream().filter(e -> "ACCEPTED_MCC".equals(e.decision())).count();
        int acceptedCc = (int) evaluations.stream().filter(e -> "ACCEPTED_CC".equals(e.decision())).count();
        trace.add(new GroupResult.TraceStep("4-CC/MCC",
                "其他诊断评估完成：采纳 MCC " + acceptedMcc + " 条、CC " + acceptedCc
                        + " 条；最高严重程度=" + maxSeverity
                        + "（排除/不计入明细见 ccEvaluations）"));

        // ---- Stage 5：DRG 细分组 ----
        String suffix;
        String severityView;
        double severityFactor;
        String subgroupLabel;
        if (!adrg.ccSplit()) {
            suffix = "9";
            severityView = "NA";
            severityFactor = 1.0;
            subgroupLabel = "（该基础组不按CC/MCC分层）";
        } else if ("MCC".equals(maxSeverity)) {
            suffix = "1";
            severityView = "MCC";
            severityFactor = 1.30;
            subgroupLabel = " 伴严重并发症与合并症(MCC)";
        } else if ("CC".equals(maxSeverity)) {
            suffix = "3";
            severityView = "CC";
            severityFactor = 1.12;
            subgroupLabel = " 伴并发症与合并症(CC)";
        } else {
            suffix = "5";
            severityView = "NONE";
            severityFactor = 1.0;
            subgroupLabel = " 不伴并发症与合并症";
        }
        String drgCode = adrg.code() + suffix;
        String drgName = adrg.name() + subgroupLabel;
        double drgWeight = round2(adrg.baseWeight() * severityFactor);
        trace.add(new GroupResult.TraceStep("5-DRG细分",
                "ADRG=" + adrg.code() + " → DRG=" + drgCode + "「" + drgName
                        + "」；基础权重 " + fmt(adrg.baseWeight()) + " × 严重度系数 " + fmt(severityFactor)
                        + " = DRG权重 " + drgWeight));

        // ---- Stage 6：倍率异常与付费方式 ----
        Double costRatio = ratio(r.totalCost(), adrg.benchCost());
        Double losRatio = r.lengthOfStay() == null || adrg.benchLos() <= 0
                ? null : round3((double) r.lengthOfStay() / adrg.benchLos());
        List<String> reasons = new ArrayList<>();
        if (costRatio != null) {
            if (costRatio >= config.highCostRatio()) {
                reasons.add("HIGH_COST_RATIO");
            }
            if (costRatio <= config.lowCostRatio()) {
                reasons.add("LOW_COST_RATIO");
            }
        }
        if (losRatio != null) {
            if (losRatio >= config.highLosRatio()) {
                reasons.add("HIGH_LOS_RATIO");
            }
            if (losRatio <= config.lowLosRatio()) {
                reasons.add("LOW_LOS_RATIO");
            }
        }

        String paymentMode;
        double estimatedPayment;
        if (!reasons.isEmpty()) {
            paymentMode = PAY_FFS;
            estimatedPayment = r.totalCost() == null ? 0 : round2(r.totalCost());
            trace.add(new GroupResult.TraceStep("6-倍率与付费",
                    "费用倍率=" + (costRatio == null ? "无费用" : costRatio)
                            + "（高≥" + config.highCostRatio() + " / 低≤" + config.lowCostRatio()
                            + "，组均费用 " + adrg.benchCost() + "）；住院天数倍率="
                            + (losRatio == null ? "无天数" : losRatio)
                            + "（高≥" + config.highLosRatio() + " / 低≤" + config.lowLosRatio()
                            + "，组均天数 " + adrg.benchLos() + "）；命中异常 " + reasons
                            + " → 不进入 DRG 结算，单独按项目付费"));
        } else {
            paymentMode = PAY_DRG;
            estimatedPayment = round2(drgWeight * config.baseRate());
            trace.add(new GroupResult.TraceStep("6-倍率与付费",
                    "费用倍率=" + (costRatio == null ? "无费用" : costRatio)
                            + "、天数倍率=" + (losRatio == null ? "无天数" : losRatio) + " 均在正常区间"
                            + " → 按 DRG " + drgCode + " 结算；模拟支付=权重 " + drgWeight
                            + " × 费率 " + config.baseRate() + " = " + estimatedPayment + " 元"));
        }

        String finalMdc = adrg.mdc();
        return new GroupResult(
                caseId, STATUS_GROUPED,
                "分组成功：" + drgCode + " " + drgName,
                diagMdc, diagMdcName,
                finalMdc, tables.mdcName(finalMdc),
                dx, dxName,
                selectedView,
                submittedProc.isBlank() ? null : submittedProc,
                confirmed,
                adrg.code(), adrg.name(), adrg.kind(),
                drgCode, drgName, severityView,
                evaluations,
                drgWeight,
                adrg.benchCost() > 0 ? adrg.benchCost() : null,
                adrg.benchLos() > 0 ? adrg.benchLos() : null,
                costRatio, losRatio,
                reasons,
                paymentMode, estimatedPayment,
                warnings, trace);
    }

    // ================= CC/MCC 评估 =================

    private List<GroupResult.CcEvaluation> evaluateOtherDiagnoses(MedicalRecord r, AdrgRule adrg,
                                                                  String diagMdc,
                                                                  List<GroupResult.TraceStep> trace) {
        List<GroupResult.CcEvaluation> out = new ArrayList<>();
        List<MedicalRecord.Diag> others = r.otherDiagnoses() == null ? List.of() : r.otherDiagnoses();
        List<ExclusionRule> exclusions = tables.exclusionsFor(adrg.code());
        for (MedicalRecord.Diag d : others) {
            String code = CodeTables.normalize(d.code());
            if (code.isBlank()) {
                continue;
            }
            String name = nz(d.name());
            CcRule cc = tables.resolveCc(code).orElse(null);

            ExclusionRule hitExclusion = null;
            for (ExclusionRule e : exclusions) {
                if (CodeTables.patternMatches(e.pattern(), code)) {
                    hitExclusion = e;
                    break;
                }
            }

            String otherMdc = tables.resolveMdc(code).map(MdcRule::mdc).orElse(null);
            boolean sameMdc = config.sameMdcExcludesCc() && diagMdc.equals(otherMdc);

            String severity = "NONE";
            String decision;
            String rule;
            if (hitExclusion != null) {
                decision = "EXCLUDED_BY_TABLE";
                rule = "排除表[" + ( "*".equals(hitExclusion.adrgCode()) ? "全部ADRG" : hitExclusion.adrgCode())
                        + "]模式 " + hitExclusion.pattern() + "：" + hitExclusion.reason();
            } else if (sameMdc) {
                decision = "EXCLUDED_SAME_MDC";
                rule = "其他诊断与主诊断同属 MDC" + diagMdc + "（" + tables.mdcName(diagMdc)
                        + "），按简化规则同类不计 CC/MCC";
            } else if (cc != null) {
                severity = cc.severity();
                decision = "MCC".equals(cc.severity()) ? "ACCEPTED_MCC" : "ACCEPTED_CC";
                rule = "CC/MCC目录命中模式 " + cc.pattern() + "（" + cc.label() + "）→ " + cc.severity();
            } else {
                decision = "NOT_IN_CC_LIST";
                rule = "未收录于简化版 CC/MCC 目录，不计入严重程度分层";
            }
            out.add(new GroupResult.CcEvaluation(code, name, severity, decision, rule));
        }
        return out;
    }

    // ================= 先期分组匹配 =================

    private AdrgMatch matchPreGroup(MedicalRecord r, List<ProcCandidate> candidates,
                                    List<GroupResult.TraceStep> trace) {
        for (AdrgRule a : tables.adrgRules()) {
            if (!"PRE".equals(a.kind())) {
                continue;
            }
            if (a.ventHoursMin() > 0) {
                Integer hours = r.ventilatorHours();
                if (hours == null || hours < a.ventHoursMin()) {
                    trace.add(new GroupResult.TraceStep("3-基础组ADRG",
                            "先期组 " + a.code() + " 要求呼吸机支持≥" + a.ventHoursMin()
                                    + " 小时，病例上报 " + hours + " 小时，不满足，跳过"));
                    continue;
                }
            }
            for (String pattern : a.procPatterns()) {
                for (ProcCandidate c : candidates) {
                    if (CodeTables.patternMatches(pattern, c.code)) {
                        return new AdrgMatch(a, pattern + "（命中手术 " + c.code + "）");
                    }
                }
            }
        }
        return null;
    }

    // ================= 多发创伤识别 =================

    /**
     * 简化的多发严重创伤判定：创伤章节(S00-S99)诊断覆盖 ≥2 个不同身体区域，
     * 且至少含一处骨折编码（Sx2），即归 MDCZ。
     */
    private String detectMultiTrauma(MedicalRecord r) {
        List<MedicalRecord.Diag> all = new ArrayList<>();
        if (!nz(r.principalDiagnosisCode()).isBlank()) {
            all.add(new MedicalRecord.Diag(r.principalDiagnosisCode(), r.principalDiagnosisName()));
        }
        if (r.otherDiagnoses() != null) {
            all.addAll(r.otherDiagnoses());
        }
        Set<String> regions = new HashSet<>();
        boolean fracture = false;
        for (MedicalRecord.Diag d : all) {
            String c = CodeTables.normalize(d.code());
            if (c.length() < 3 || c.charAt(0) != 'S') {
                continue;
            }
            int tens;
            try {
                tens = Integer.parseInt(c.substring(1, 3));
            } catch (NumberFormatException e) {
                continue;
            }
            if (tens >= 0 && tens <= 99) {
                regions.add(regionOf(tens));
            }
            if (c.charAt(2) == '2') {
                fracture = true;
            }
        }
        return regions.size() >= 2 && fracture ? "Z" : null;
    }

    private String regionOf(int codeNumber) {
        int band = codeNumber / 10;
        return switch (band) {
            case 0 -> "头颈部(S00-S19)";
            case 1 -> "头颈部/颈部(S10-S19)";
            case 2 -> "胸部(S20-S29)";
            case 3 -> "腹部/腰/骨盆(S30-S39)";
            case 4 -> "肩/上臂(S40-S49)";
            case 5 -> "肘/前臂(S50-S59)";
            case 6 -> "腕/手(S60-S69)";
            case 7 -> "髋/大腿(S70-S79)";
            case 8 -> "膝/小腿(S80-S89)";
            default -> "踝/足(S90-S99)";
        };
    }

    // ================= 手术候选 =================

    private List<ProcCandidate> collectProcedures(MedicalRecord r) {
        Map<String, ProcCandidate> byCode = new LinkedHashMap<>();
        addProcedure(byCode, r.principalProcedureCode(), r.principalProcedureName());
        if (r.otherProcedures() != null) {
            for (MedicalRecord.Proc p : r.otherProcedures()) {
                addProcedure(byCode, p.code(), p.name());
            }
        }
        List<ProcCandidate> list = new ArrayList<>(byCode.values());
        // 补充资源表规则
        List<ProcCandidate> enriched = new ArrayList<>();
        for (ProcCandidate c : list) {
            ProcRule rule = tables.resolveProc(c.code).orElse(null);
            String name = c.name.isBlank() && rule != null ? rule.name() : c.name;
            enriched.add(new ProcCandidate(c.code, name, rule));
        }
        return enriched;
    }

    private void addProcedure(Map<String, ProcCandidate> byCode, String code, String name) {
        String normalized = CodeTables.normalize(code);
        if (normalized.isBlank()) {
            return;
        }
        String displayName = nz(name);
        ProcCandidate existing = byCode.get(normalized);
        if (existing == null) {
            byCode.put(normalized, new ProcCandidate(normalized, displayName, null));
        } else if (existing.name.isBlank() && !displayName.isBlank()) {
            byCode.put(normalized, new ProcCandidate(normalized, displayName, null));
        }
    }

    private static String describeCandidates(List<ProcCandidate> list) {
        List<String> parts = new ArrayList<>();
        for (ProcCandidate c : list) {
            parts.add(c.code + " " + c.displayName() + "(权重" + fmt(c.weight())
                    + (c.orLike() ? ",手术" : ",操作") + ")");
        }
        return String.join("；", parts);
    }

    // ================= 特殊结果 =================

    private GroupResult qyResult(MedicalRecord r, List<GroupResult.TraceStep> trace, List<String> warnings,
                                 String diagMdc, String diagMdcName, String dx, String dxName,
                                 GroupResult.SelectedProcedure selectedView, String submittedProc, Boolean confirmed,
                                 AdrgMatch foreign, AdrgMatch medicalFallback) {
        AdrgRule foreignAdrg = foreign.adrg();
        warnings.add("歧义病案(QY)：主诊断 " + dx + " 属 MDC" + diagMdc
                + "，但主手术 " + selectedView.code() + " 归属 MDC" + foreignAdrg.mdc()
                + " 的 " + foreignAdrg.code() + "「" + foreignAdrg.name() + "」，诊断与手术不匹配");
        trace.add(new GroupResult.TraceStep("3-基础组ADRG",
                "主手术跨大类命中 " + foreignAdrg.code() + "（MDC" + foreignAdrg.mdc() + "），与主诊断 MDC"
                        + diagMdc + " 不一致 → 判定 QY 歧义病案，DRG=QY00，转人工核对主要诊断/主要手术选择"
                        + (medicalFallback == null ? ""
                        : "；若仅按主诊断内科路径本可归入 " + medicalFallback.adrg().code()
                                + "「" + medicalFallback.adrg().name() + "」")));
        return new GroupResult(
                nz(r.caseId()), STATUS_QY,
                "歧义病案(QY)：主要诊断与主要手术操作不匹配，需人工审核",
                diagMdc, diagMdcName,
                diagMdc, diagMdcName,
                dx, dxName,
                selectedView,
                submittedProc.isBlank() ? null : submittedProc,
                confirmed,
                foreignAdrg.code(), foreignAdrg.name(), foreignAdrg.kind(),
                "QY00", "歧义病案（诊断-手术不匹配）", "NA",
                evaluateOtherDiagnoses(r, foreignAdrg, diagMdc, trace),
                0, null, null, null, null,
                List.of(), PAY_MANUAL, r.totalCost() == null ? 0 : round2(r.totalCost()),
                warnings, trace);
    }

    private GroupResult ungroupable(MedicalRecord r, List<GroupResult.TraceStep> trace,
                                    List<String> warnings, String reason) {
        warnings.add("无法分组：" + reason);
        trace.add(new GroupResult.TraceStep("结果", reason + " → DRG=0000，转人工编码/分组"));
        return new GroupResult(
                nz(r.caseId()), STATUS_UNGROUPABLE, reason,
                null, null, null, null,
                CodeTables.normalize(r.principalDiagnosisCode()), nz(r.principalDiagnosisName()),
                null,
                CodeTables.normalize(r.principalProcedureCode()).isBlank() ? null
                        : CodeTables.normalize(r.principalProcedureCode()),
                null,
                null, null, null,
                "0000", "无法分组病例", "NA",
                List.of(), 0, null, null, null, null,
                List.of(), PAY_NONE, 0,
                warnings, trace);
    }

    // ================= 工具 =================

    private static Double ratio(Double value, double benchmark) {
        if (value == null || benchmark <= 0) {
            return null;
        }
        return round3(value / benchmark);
    }

    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    private static double round3(double v) {
        return Math.round(v * 1000.0) / 1000.0;
    }

    private static String fmt(double v) {
        return v == Math.floor(v) ? String.valueOf((long) v) : String.valueOf(round2(v));
    }

    private static String nz(String s) {
        return s == null ? "" : s.trim();
    }

    private static int size(List<?> list) {
        return list == null ? 0 : list.size();
    }

    /** 手术候选 + 资源规则。 */
    private static final class ProcCandidate {
        final String code;
        final String name;
        final ProcRule rule;

        ProcCandidate(String code, String name, ProcRule rule) {
            this.code = code;
            this.name = name;
            this.rule = rule;
        }

        double weight() {
            return rule == null ? 0.0 : rule.resourceWeight();
        }

        boolean orLike() {
            return rule == null || rule.orProcedure();
        }

        String displayName() {
            return name == null || name.isBlank() ? code : name;
        }
    }

    /** 资源消耗排序：权重降序；同分优先首页填报主手术；再比编码长度/字典序。 */
    private static Comparator<ProcCandidate> procedureComparator(String submittedCode) {
        return (a, b) -> {
            int cmp = Double.compare(b.weight(), a.weight());
            if (cmp != 0) {
                return cmp;
            }
            boolean aMain = a.code.equals(submittedCode);
            boolean bMain = b.code.equals(submittedCode);
            if (aMain != bMain) {
                return aMain ? -1 : 1;
            }
            cmp = Integer.compare(b.code.length(), a.code.length());
            if (cmp != 0) {
                return cmp;
            }
            return a.code.compareTo(b.code);
        };
    }
}

package com.medical.drg.engine;

import java.util.List;

/**
 * DRG 分组结果（同时是对外 JSON 契约）。
 *
 * @param status                  GROUPED 分组成功 / AMBIGUOUS_QY 歧义病案 / UNGROUPABLE 无法分组
 * @param paymentMode             DRG 按组付费 / FFS_ITEMIZED 倍率异常转按项目付费 / MANUAL_REVIEW 人工审核 / NONE
 */
public record GroupResult(
        String caseId,
        String status,
        String message,
        String diagnosisMdcCode,
        String diagnosisMdcName,
        String mdcCode,
        String mdcName,
        String principalDiagnosisCode,
        String principalDiagnosisName,
        SelectedProcedure selectedProcedure,
        String submittedPrincipalProcedureCode,
        Boolean principalProcedureConfirmed,
        String adrgCode,
        String adrgName,
        String adrgKind,
        String drgCode,
        String drgName,
        String severity,
        List<CcEvaluation> ccEvaluations,
        double drgWeight,
        Double benchmarkCost,
        Integer benchmarkLos,
        Double costRatio,
        Double losRatio,
        List<String> outlierReasons,
        String paymentMode,
        double estimatedPayment,
        List<String> warnings,
        List<TraceStep> trace) {

    /** 被引擎选定的主手术/主操作（多手术按资源消耗排序）。 */
    public record SelectedProcedure(
            String code,
            String name,
            double resourceWeight,
            String selectionBasis) {
    }

    /** 单个其他诊断的 CC/MCC 判定过程（可审计）。 */
    public record CcEvaluation(
            String code,
            String name,
            String severity,
            String decision,
            String rule) {
    }

    /** 分组流水线每一步的决策留痕。 */
    public record TraceStep(String stage, String detail) {
    }
}

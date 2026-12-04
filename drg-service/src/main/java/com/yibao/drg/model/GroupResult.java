package com.yibao.drg.model;

import java.util.ArrayList;
import java.util.List;

/**
 * 分组结果。
 *
 * @param caseId          病例流水号
 * @param mdcCode         主要诊断大类（MDC，如 MDCB）；未入组时为 null
 * @param adrgCode        核心 DRG（ADRG，如 ES1）；未入组时为 null
 * @param drgCode         最终细分 DRG（如 ES13、ES15、ES11）；未入组时为 null
 * @param ccLevel         判定出的并发症/合并症等级
 * @param principalDx     实际使用的主要诊断编码
 * @param principalOp     实际选定的主要手术编码（内科组为 null）
 * @param outlierType     高低倍率/短住院判定
 * @param feeForService   是否退出 DRG 改按项目付费
 * @param warnings        分组过程告警（编码未命中、入歧义组等）
 * @param trace           分组决策链路，便于医院端核对与申诉
 */
public record GroupResult(String caseId,
                          String mdcCode,
                          String adrgCode,
                          String drgCode,
                          CcLevel ccLevel,
                          String principalDx,
                          String principalOp,
                          OutlierType outlierType,
                          boolean feeForService,
                          List<String> warnings,
                          List<String> trace) {

    public static Builder builder(String caseId) {
        return new Builder(caseId);
    }

    /** 分组过程逐步累积，避免引擎方法长参数传递 */
    public static final class Builder {
        private final String caseId;
        private String mdcCode;
        private String adrgCode;
        private String drgCode;
        private CcLevel ccLevel = CcLevel.NONE;
        private String principalDx;
        private String principalOp;
        private OutlierType outlierType = OutlierType.NORMAL;
        private boolean feeForService;
        private final List<String> warnings = new ArrayList<>();
        private final List<String> trace = new ArrayList<>();

        private Builder(String caseId) {
            this.caseId = caseId;
        }

        public Builder mdc(String v) { this.mdcCode = v; return this; }
        public Builder adrg(String v) { this.adrgCode = v; return this; }
        public Builder drg(String v) { this.drgCode = v; return this; }
        public Builder ccLevel(CcLevel v) { this.ccLevel = v; return this; }
        public Builder principalDx(String v) { this.principalDx = v; return this; }
        public Builder principalOp(String v) { this.principalOp = v; return this; }
        public Builder outlier(OutlierType v) { this.outlierType = v; return this; }
        public Builder feeForService(boolean v) { this.feeForService = v; return this; }
        public Builder warn(String v) { this.warnings.add(v); return this; }
        public Builder step(String v) { this.trace.add(v); return this; }

        /** 供引擎内部协作组件（CC评估器等）写入同一条分组链路 */
        public List<String> traceView() { return this.trace; }

        public GroupResult build() {
            return new GroupResult(caseId, mdcCode, adrgCode, drgCode, ccLevel,
                    principalDx, principalOp, outlierType, feeForService,
                    List.copyOf(warnings), List.copyOf(trace));
        }
    }
}

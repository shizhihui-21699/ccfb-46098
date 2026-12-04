package com.yibao.drg.server;

import com.yibao.drg.model.GroupResult;

import java.util.LinkedHashMap;
import java.util.Map;

/** 分组结果 → 对外 JSON 报文（字段命名与国家医保信息业务编码规范风格保持一致） */
public final class ResponseAssembler {

    private ResponseAssembler() {
    }

    public static Map<String, Object> toMap(GroupResult r) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("caseId", r.caseId());
        body.put("mdcCode", r.mdcCode());
        body.put("adrgCode", r.adrgCode());
        body.put("drgCode", r.drgCode());
        body.put("grouped", r.drgCode() != null);
        body.put("ccLevel", r.ccLevel() == null ? null : r.ccLevel().name());
        body.put("principalDiagnosis", r.principalDx());
        body.put("principalOperation", r.principalOp());
        body.put("outlierType", r.outlierType() == null ? null : r.outlierType().name());
        body.put("feeForService", r.feeForService());
        body.put("warnings", r.warnings());
        body.put("decisionTrace", r.trace());
        return body;
    }
}

package com.yibao.drg.model;

/**
 * 病案首页上的一条诊断（ICD-10）。
 *
 * @param code       ICD-10 编码（国家临床版 2.0，如 I21.900）
 * @param name       诊断名称
 * @param diagnosisNo 诊断序号；1 表示主要诊断，其余为其他诊断
 * @param side       主次标识：PRINCIPAL=主要诊断，SECONDARY=其他诊断
 */
public record Diagnosis(String code, String name, int diagnosisNo, DiagnosisSide side) {

    public boolean isPrincipal() {
        return side == DiagnosisSide.PRINCIPAL;
    }

    /** 编码统一大写、去空格，作为后续查表键 */
    public String normalizedCode() {
        return code == null ? "" : code.trim().toUpperCase();
    }
}

package com.yibao.drg.table;

/**
 * 内科 ADRG 入组规则：MDC + 主要诊断前缀 → 内科 ADRG。
 *
 * @param mdc       所属 MDC
 * @param adrg      内科 ADRG 编码，如 EX1
 * @param dxPrefix  主要诊断 ICD-10 前缀
 * @param name      ADRG 名称
 */
public record MedicalAdrgRule(String mdc, String adrg, String dxPrefix, String name) {
}

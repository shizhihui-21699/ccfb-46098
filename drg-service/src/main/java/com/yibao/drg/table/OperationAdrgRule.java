package com.yibao.drg.table;

/**
 * 手术操作 → 外科 ADRG 映射规则（对应国家方案《ADRG 手术操作列表》的简化版）。
 * 前提：病例已进入某 MDC；主手术编码命中本表前缀时归入对应外科 ADRG。
 *
 * @param mdc       所属 MDC
 * @param adrg      核心 DRG 编码，如 ES1
 * @param opPrefix  ICD-9-CM-3 编码前缀，如 51.23
 * @param name      ADRG 名称
 */
public record OperationAdrgRule(String mdc, String adrg, String opPrefix, String name) {
}

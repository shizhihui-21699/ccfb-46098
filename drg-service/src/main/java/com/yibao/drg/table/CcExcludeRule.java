package com.yibao.drg.table;

/**
 * CC/MCC 排除表（对应国家方案《CC 排除表》的简化版）。
 * 国家方案以 ADRG 为单位排除；本简化版按 MDC 排除，即：
 * 其他诊断与主要诊断同属一个 MDC 大类时，视为同类疾病，不计为 CC/MCC。
 * 例如主诊断 I21 急性心梗（MDCF），其他诊断 I50 心衰（同为循环系统 MDCF），
 * 心衰不计为该病案的 CC。
 *
 * @param mdc       适用的主要诊断大类
 * @param dxPrefix  被排除的其他诊断 ICD-10 前缀
 * @param name      说明
 */
public record CcExcludeRule(String mdc, String dxPrefix, String name) {
}

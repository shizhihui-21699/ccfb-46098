package com.yibao.drg.table;

/**
 * 诊断 → MDC 大类映射规则（对应国家方案《MDC 入口诊断表》的简化版）。
 * 采用 ICD-10 前缀匹配，最长前缀优先。
 *
 * @param mdc        主要诊断大类编码，如 MDCB
 * @param dxPrefix   ICD-10 编码前缀，如 I21
 * @param name       规则名称/类目说明
 */
public record DiagnosisMdcRule(String mdc, String dxPrefix, String name) {
}

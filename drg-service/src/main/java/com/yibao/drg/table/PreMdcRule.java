package com.yibao.drg.table;

/**
 * 前置 MDC（MDCA）先期分组规则。
 * 国家方案规定：器官移植、ECMO、有创呼吸机长期支持等资源消耗极高的手术操作，
 * 无论主要诊断是什么，先分入 MDCA 的 ADRG，不再走常规 MDC 流程。
 *
 * @param adrg       前置 ADRG 编码，如 AH1
 * @param opPrefix   ICD-9-CM-3 手术编码前缀
 * @param name       规则名称
 */
public record PreMdcRule(String adrg, String opPrefix, String name) {
}

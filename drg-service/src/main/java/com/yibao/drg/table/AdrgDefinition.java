package com.yibao.drg.table;

/**
 * ADRG（核心 DRG）定义。
 *
 * @param adrg  ADRG 编码（三位：MDC 字母 + 一位类型字母 A-J 外科/K-Q 非手术/R-Z 内科 + 两位序号）
 * @param mdc   所属 MDC
 * @param type  ADRG 类型
 * @param name  名称
 */
public record AdrgDefinition(String adrg, String mdc, AdrgType type, String name) {
}

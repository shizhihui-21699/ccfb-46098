package com.yibao.drg.table;

import com.yibao.drg.model.CcLevel;

/**
 * 并发症/合并症目录（对应国家方案《CC/MCC 表》的简化版）。
 * 命中编码前缀的其他诊断，具备对应等级的 CC/MCC 资格；
 * 能否最终计入还要过 CC 排除表（与主诊断同类的排除）。
 *
 * @param dxPrefix  其他诊断 ICD-10 前缀
 * @param level     MCC 或 CC
 * @param name      诊断名称
 */
public record CcRule(String dxPrefix, CcLevel level, String name) {
}

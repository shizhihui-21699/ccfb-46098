package com.yibao.drg.table;

import com.yibao.drg.model.CcLevel;

/**
 * DRG 细分组定义与付费参数（对应国家方案《DRG 分组表》与医保局权重费率参数的简化版）。
 *
 * 细分码规则（国家 CHS-DRG）：
 *   1 = 伴 MCC，3 = 伴 CC，5 = 不伴 CC/MCC；
 *   部分 ADRG 仅含 1/5 两档或仅 9（不细分）。
 *
 * @param adrg           所属 ADRG
 * @param ccLevel        该 DRG 对应的 CC 等级
 * @param drgCode        最终 DRG 编码，如 ES13
 * @param name           DRG 名称
 * @param avgCost        组内例均费用（元，医保局按历史数据测算下发）
 * @param highThreshold  高倍率阈值倍数（如 3.0：费用 > 均值×3 判高倍率）
 * @param lowThreshold   低倍率阈值倍数（如 0.3：费用 < 均值×0.3 判低倍率）
 * @param minStayDays    参考最低住院天数，低于此值告警核查
 */
public record DrgDefinition(String adrg,
                            CcLevel ccLevel,
                            String drgCode,
                            String name,
                            double avgCost,
                            double highThreshold,
                            double lowThreshold,
                            int minStayDays) {
}

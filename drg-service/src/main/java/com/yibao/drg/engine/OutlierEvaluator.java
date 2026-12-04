package com.yibao.drg.engine;

import com.yibao.drg.model.GroupResult;
import com.yibao.drg.model.InpatientCase;
import com.yibao.drg.model.OutlierType;
import com.yibao.drg.table.DrgDefinition;

/**
 * 高低倍率（极端病例）评估器。
 *
 * 国家 CHS-DRG 付费办法规定：
 *  - 高倍率病例：住院费用高于本组例均费用 × 高倍率阈值（常用 3 倍），
 *    打包标准内按 DRG 结算，超出部分另行按项目据实支付；
 *  - 低倍率病例：住院费用低于本组例均费用 × 低倍率阈值（常用 0.3 倍），
 *    不进入 DRG 打包，整体按项目付费；
 *  - 住院天数低于参考下限的，标记短住院核查（防范低标入院、分解住院）。
 *
 * 阈值按 DRG 组配置（drg_definition.csv），医保局可按本地数据调整。
 */
public class OutlierEvaluator {

    public OutlierType evaluate(InpatientCase inpatientCase,
                                DrgDefinition drg,
                                GroupResult.Builder result) {
        double highLine = drg.avgCost() * drg.highThreshold();
        double lowLine = drg.avgCost() * drg.lowThreshold();

        if (inpatientCase.totalCost() > highLine) {
            result.step(String.format("费用%.2f > 高倍率线%.2f（均值%.2f×%.1f），判高倍率，超出部分按项目付费",
                    inpatientCase.totalCost(), highLine, drg.avgCost(), drg.highThreshold()));
            result.feeForService(true);
            return OutlierType.HIGH_COST;
        }
        if (inpatientCase.totalCost() < lowLine) {
            result.step(String.format("费用%.2f < 低倍率线%.2f（均值%.2f×%.1f），判低倍率，退出DRG按项目付费",
                    inpatientCase.totalCost(), lowLine, drg.avgCost(), drg.lowThreshold()));
            result.feeForService(true);
            return OutlierType.LOW_COST;
        }
        if (inpatientCase.lengthOfStay() < drg.minStayDays()) {
            result.step(String.format("住院%d天 < 参考下限%d天，标记短住院核查（费用仍在正常区间，DRG结算不变）",
                    inpatientCase.lengthOfStay(), drg.minStayDays()));
            result.warn("短住院病例，建议核查是否存在低标入院/分解住院");
            return OutlierType.SHORT_STAY;
        }
        result.step(String.format("费用%.2f处于[%.2f, %.2f]正常区间，住院天数达标，按DRG正常结算",
                inpatientCase.totalCost(), lowLine, highLine));
        return OutlierType.NORMAL;
    }
}

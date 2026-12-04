package com.yibao.drg.engine;

import com.yibao.drg.model.CcLevel;
import com.yibao.drg.model.Diagnosis;
import com.yibao.drg.table.CcRule;
import com.yibao.drg.table.RuleRepository;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 并发症/合并症（CC/MCC）评估器。
 *
 * 国家方案规则要点（本简化版逐条落实）：
 * 1. 只有"其他诊断"参与 CC/MCC 判定，主要诊断本身不参与；
 * 2. 其他诊断先命中 CC/MCC 目录取得候选等级；
 * 3. 再过 CC 排除表：与主要诊断同属一个 MDC（同类疾病）的诊断排除，不计 CC/MCC；
 * 4. 多条其他诊断时取最高等级：任一 MCC 则整案按 MCC，否则任一 CC 按 CC。
 */
public class CcEvaluator {

    private final RuleRepository rules;

    public CcEvaluator(RuleRepository rules) {
        this.rules = rules;
    }

    /**
     * @param mdc                 主诊断归入的 MDC
     * @param secondaryDiagnoses  其他诊断列表
     * @param trace               分组链路日志（记录每条诊断的采纳/排除原因，便于医院申诉核对）
     */
    public CcLevel evaluate(String mdc, List<Diagnosis> secondaryDiagnoses, List<String> trace) {
        CcLevel result = CcLevel.NONE;
        List<String> accepted = new ArrayList<>();

        for (Diagnosis dx : secondaryDiagnoses) {
            String code = dx.normalizedCode();
            Optional<CcRule> hit = rules.findCc(mdc, code);
            if (hit.isEmpty()) {
                // 区分"目录外"与"被排除表剔除"两种情况，写进链路便于核查
                boolean inCatalog = rules.findCcCatalogOnly(code).isPresent();
                if (inCatalog) {
                    trace.add("其他诊断 " + code + " 命中CC目录但与主诊断同类，按排除表不计CC/MCC");
                }
                continue;
            }
            CcRule rule = hit.get();
            accepted.add(code + "(" + rule.level() + ")");
            if (rule.level() == CcLevel.MCC) {
                result = CcLevel.MCC;
            } else if (result == CcLevel.NONE) {
                result = CcLevel.CC;
            }
        }

        if (!accepted.isEmpty()) {
            trace.add("采纳的CC/MCC诊断: " + String.join("、", accepted) + "，最终等级=" + result);
        } else {
            trace.add("无有效CC/MCC诊断，等级=NONE");
        }
        return result;
    }
}

package com.yibao.drg.engine;

import com.yibao.drg.model.Operation;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * 主手术选择器。
 *
 * 国家方案原则：多个手术操作并存时，以资源消耗最大者作为主要手术/操作
 * （依据历史例均费用测算的手术权重；与资源消耗一致时尊重病案首页填报序号）。
 *
 * 排序键依次为：
 *   1. 资源消耗分值 resourceWeight 降序（医保局按历史费用测算下发）
 *   2. 病案首页主手术标识优先
 *   3. 手术序号升序（填报顺序兜底，保证结果确定）
 */
public class PrincipalOperationSelector {

    private static final Comparator<Operation> ORDER =
            Comparator.comparingDouble(Operation::resourceWeight).reversed()
                    .thenComparing(op -> op.isPrincipal() ? 0 : 1)
                    .thenComparingInt(Operation::operationNo);

    public Optional<Operation> select(List<Operation> operations) {
        if (operations == null || operations.isEmpty()) {
            return Optional.empty();
        }
        return operations.stream().sorted(ORDER).findFirst();
    }
}

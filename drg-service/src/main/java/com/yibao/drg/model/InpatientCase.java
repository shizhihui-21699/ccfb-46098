package com.yibao.drg.model;

import java.util.List;

/**
 * 住院病例（病案首页摘要）——分组服务的输入。
 *
 * @param caseId          病例流水号
 * @param age             年龄（岁；与年龄相关的 MDC 如 MDC P 使用）
 * @param gender          性别：M/F
 * @param lengthOfStay    住院天数
 * @param totalCost       本次住院总费用（元）
 * @param diagnoses       诊断列表，必须含且仅含一条主要诊断
 * @param operations      手术操作列表，可空
 */
public record InpatientCase(String caseId,
                            int age,
                            String gender,
                            int lengthOfStay,
                            double totalCost,
                            List<Diagnosis> diagnoses,
                            List<Operation> operations) {

    public List<Diagnosis> secondaryDiagnoses() {
        return diagnoses.stream().filter(d -> !d.isPrincipal()).toList();
    }
}

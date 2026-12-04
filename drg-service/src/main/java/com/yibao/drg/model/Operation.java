package com.yibao.drg.model;

/**
 * 病案首页上的一条手术/操作（ICD-9-CM-3）。
 *
 * @param code            手术操作编码（如 51.2300x001 腹腔镜下胆囊切除术）
 * @param name            手术操作名称
 * @param operationNo     手术序号；1 表示主要手术
 * @param resourceWeight  资源消耗分值（简化版用此分值排序选主手术；
 *                        国家方案以历史费用均值为依据，由医保局定期下发）
 * @param side            主次标识
 */
public record Operation(String code, String name, int operationNo,
                        double resourceWeight, OperationSide side) {

    public boolean isPrincipal() {
        return side == OperationSide.PRINCIPAL;
    }

    public String normalizedCode() {
        return code == null ? "" : code.trim().toUpperCase();
    }
}

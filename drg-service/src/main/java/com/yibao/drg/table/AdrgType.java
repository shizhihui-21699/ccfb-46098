package com.yibao.drg.table;

/** ADRG 类型：外科手术组、非手术室操作组、内科组 */
public enum AdrgType {
    /** 外科手术 ADRG：含手术室手术，按主手术入组 */
    SURGICAL("外科手术组"),
    /** 非手术室操作 ADRG：含介入/操作但非手术室手术（如内镜、介入治疗） */
    PROCEDURE("非手术室操作组"),
    /** 内科 ADRG：无有效手术，按主要诊断入组 */
    MEDICAL("内科组");

    private final String description;

    AdrgType(String description) {
        this.description = description;
    }

    public String getDescription() {
        return description;
    }
}

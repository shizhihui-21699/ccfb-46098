package com.yibao.drg.model;

/** 手术操作主次标识 */
public enum OperationSide {
    /** 主要手术：多个手术时按资源消耗排序后取第一 */
    PRINCIPAL,
    /** 次要手术/操作 */
    SECONDARY
}

package com.yibao.drg.model;

/** 诊断主次标识 */
public enum DiagnosisSide {
    /** 主要诊断：本次住院主要治疗的疾病，决定 MDC 大类 */
    PRINCIPAL,
    /** 其他诊断：并发症/合并症（CC/MCC）的候选来源 */
    SECONDARY
}

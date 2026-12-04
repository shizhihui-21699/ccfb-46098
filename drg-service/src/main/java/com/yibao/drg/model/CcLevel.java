package com.yibao.drg.model;

/**
 * CC/MCC 严重程度等级。
 * 国家 CHS-DRG 方案采用三级细分：
 *   伴严重并发症/合并症（MCC）、伴并发症/合并症（CC）、不伴（W/O）。
 */
public enum CcLevel {
    /** 严重并发症或合并症 */
    MCC,
    /** 一般并发症或合并症 */
    CC,
    /** 不伴并发症/合并症 */
    NONE
}

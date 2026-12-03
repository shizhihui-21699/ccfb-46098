package com.medical.drg.model;

import com.medical.drg.json.Json;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 住院病案首页（分组服务输入）。
 * 字段同时兼容英文键与国家病案首页常见中文键，方便医院端直接上传。
 */
public record MedicalRecord(
        String caseId,
        String hospitalCode,
        Integer gender,
        Integer age,
        Integer ageDays,
        Integer birthWeightGrams,
        Integer gestationalWeeks,
        Integer lengthOfStay,
        Double totalCost,
        Integer ventilatorHours,
        String principalDiagnosisCode,
        String principalDiagnosisName,
        List<Diag> otherDiagnoses,
        String principalProcedureCode,
        String principalProcedureName,
        List<Proc> otherProcedures,
        String dischargeStatus) {

    /** 诊断条目（ICD-10）。 */
    public record Diag(String code, String name) {
    }

    /** 手术/操作条目（ICD-9-CM-3）。 */
    public record Proc(String code, String name) {
    }

    public static MedicalRecord fromJson(String json) {
        return fromMap(Json.parseObject(json));
    }

    public static MedicalRecord fromMap(Map<String, Object> m) {
        return new MedicalRecord(
                str(m, "caseId", "case_id", "caseNo", "case_no", "visitId", "病案号", "住院号", "就诊号", "病历号"),
                str(m, "hospitalCode", "hospital_code", "orgCode", "医院编码", "医疗机构编码", "机构编码"),
                integer(m, "gender", "sex", "性别"),
                integer(m, "age", "年龄", "ageYears"),
                integer(m, "ageDays", "age_days", "birthAgeDays", "日龄", "出生天数"),
                integer(m, "birthWeightGrams", "birthWeight", "birth_weight_g", "出生体重克", "出生体重(g)", "出生体重"),
                integer(m, "gestationalWeeks", "gestational_weeks", "gestationWeeks", "孕周", "妊娠周数"),
                integer(m, "lengthOfStay", "length_of_stay", "los", "stayDays", "住院天数", "实际住院天数"),
                doubleValue(m, "totalCost", "total_cost", "totalFee", "cost", "住院总费用", "总费用", "住院费用", "费用合计"),
                integer(m, "ventilatorHours", "ventilator_hours", "ventHours", "呼吸机小时", "呼吸机使用时长", "机械通气小时"),
                str(m, "principalDiagnosisCode", "principal_diagnosis_code", "principalDiagnosis", "mainDiagnosisCode",
                        "主要诊断编码", "主要诊断代码", "主诊断编码"),
                str(m, "principalDiagnosisName", "principal_diagnosis_name", "mainDiagnosisName",
                        "主要诊断名称", "主诊断名称"),
                diagList(firstList(m, "otherDiagnoses", "other_diagnoses", "additionalDiagnoses", "其他诊断", "其他诊断列表")),
                str(m, "principalProcedureCode", "principal_procedure_code", "principalProcedure", "mainProcedureCode",
                        "主要手术编码", "主要手术操作编码", "主要手术代码", "主手术编码"),
                str(m, "principalProcedureName", "principal_procedure_name", "mainProcedureName",
                        "主要手术名称", "主要手术操作名称", "主手术名称"),
                procList(firstList(m, "otherProcedures", "other_procedures", "additionalProcedures", "其他手术", "其他手术操作", "其他操作")),
                str(m, "dischargeStatus", "discharge_status", "leaveMode", "离院方式", "出院方式"));
    }

    // ---------------- 映射辅助 ----------------

    static Object firstList(Map<String, Object> m, String... keys) {
        for (String k : keys) {
            Object v = m.get(k);
            if (v instanceof List<?> list && !list.isEmpty()) {
                return v;
            }
        }
        return null;
    }

    static List<Diag> diagList(Object raw) {
        List<Diag> result = new ArrayList<>();
        if (!(raw instanceof List<?> list)) {
            return result;
        }
        for (Object item : list) {
            if (item instanceof Map<?, ?> map) {
                String code = strMap(map, "code", "diagnosisCode", "icd10", "icd10Code", "诊断编码", "疾病编码", "诊断代码");
                String name = strMap(map, "name", "diagnosisName", "diagName", "诊断名称", "疾病名称");
                if (!code.isBlank()) {
                    result.add(new Diag(code, name));
                }
            } else if (item != null) {
                String text = item.toString().trim();
                int sp = firstSpace(text);
                String code = sp < 0 ? text : text.substring(0, sp);
                String name = sp < 0 ? "" : text.substring(sp + 1).trim();
                if (!code.isBlank()) {
                    result.add(new Diag(code, name));
                }
            }
        }
        return result;
    }

    static List<Proc> procList(Object raw) {
        List<Proc> result = new ArrayList<>();
        if (!(raw instanceof List<?> list)) {
            return result;
        }
        for (Object item : list) {
            if (item instanceof Map<?, ?> map) {
                String code = strMap(map, "code", "procedureCode", "operationCode", "icd9", "icd9cm3",
                        "手术编码", "手术操作编码", "操作编码", "手术代码");
                String name = strMap(map, "name", "procedureName", "operationName", "手术名称", "手术操作名称", "操作名称");
                if (!code.isBlank()) {
                    result.add(new Proc(code, name));
                }
            } else if (item != null) {
                String text = item.toString().trim();
                int sp = firstSpace(text);
                String code = sp < 0 ? text : text.substring(0, sp);
                String name = sp < 0 ? "" : text.substring(sp + 1).trim();
                if (!code.isBlank()) {
                    result.add(new Proc(code, name));
                }
            }
        }
        return result;
    }

    private static int firstSpace(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (Character.isWhitespace(s.charAt(i))) {
                return i;
            }
        }
        return -1;
    }

    static String str(Map<String, Object> m, String... keys) {
        for (String k : keys) {
            Object v = m.get(k);
            if (v != null && !v.toString().isBlank()) {
                return v.toString().trim();
            }
        }
        return "";
    }

    @SuppressWarnings("unchecked")
    static String strMap(Map<?, ?> m, String... keys) {
        for (String k : keys) {
            Object v = m.get(k);
            if (v != null && !v.toString().isBlank()) {
                return v.toString().trim();
            }
        }
        return "";
    }

    static Integer integer(Map<String, Object> m, String... keys) {
        Object v = firstValue(m, keys);
        if (v == null) {
            return null;
        }
        if (v instanceof Number n) {
            return n.intValue();
        }
        String digits = v.toString().replaceAll("[^0-9-]", "");
        if (digits.isEmpty() || "-".equals(digits)) {
            return null;
        }
        try {
            return Integer.parseInt(digits);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static Double doubleValue(Map<String, Object> m, String... keys) {
        Object v = firstValue(m, keys);
        if (v == null) {
            return null;
        }
        if (v instanceof Number n) {
            return n.doubleValue();
        }
        String num = v.toString().replace(",", "").replaceAll("[^0-9.\\-]", "");
        if (num.isEmpty()) {
            return null;
        }
        try {
            return Double.parseDouble(num);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Object firstValue(Map<String, Object> m, String... keys) {
        for (String k : keys) {
            Object v = m.get(k);
            if (v != null && !v.toString().isBlank()) {
                return v;
            }
        }
        return null;
    }
}

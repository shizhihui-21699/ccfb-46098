package com.yibao.drg.server;

import com.yibao.drg.model.Diagnosis;
import com.yibao.drg.model.DiagnosisSide;
import com.yibao.drg.model.InpatientCase;
import com.yibao.drg.model.Operation;
import com.yibao.drg.model.OperationSide;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 入参 JSON → 领域模型映射。
 * 报文格式见 docs/api.md；字段缺失时给出明确中文错误，避免医院端对接猜字段。
 */
public final class CaseRequestMapper {

    private CaseRequestMapper() {
    }

    public static InpatientCase map(Map<String, Object> body) {
        String caseId = requireString(body, "caseId");
        int age = getInt(body, "age", 0);
        String gender = getString(body, "gender", "U");
        int lengthOfStay = getInt(body, "lengthOfStay", 0);
        double totalCost = getDouble(body, "totalCost", 0d);

        List<Diagnosis> diagnoses = new ArrayList<>();
        for (Object item : getList(body, "diagnoses")) {
            Map<?, ?> dx = asMap(item, "diagnoses[]");
            String code = requireString(dx, "code");
            String name = getString(dx, "name", "");
            int no = getInt(dx, "diagnosisNo", diagnoses.size() + 1);
            // 显式 side 优先；未传时诊断序号 1 视为主诊断
            DiagnosisSide side = dx.containsKey("side")
                    ? DiagnosisSide.valueOf(getString(dx, "side", "").toUpperCase())
                    : (no == 1 ? DiagnosisSide.PRINCIPAL : DiagnosisSide.SECONDARY);
            diagnoses.add(new Diagnosis(code, name, no, side));
        }
        if (diagnoses.isEmpty()) {
            throw new BadRequestException("diagnoses 不能为空，至少包含一条主要诊断");
        }

        List<Operation> operations = new ArrayList<>();
        for (Object item : getList(body, "operations")) {
            Map<?, ?> op = asMap(item, "operations[]");
            String code = requireString(op, "code");
            String name = getString(op, "name", "");
            int no = getInt(op, "operationNo", operations.size() + 1);
            double weight = getDouble(op, "resourceWeight", 0d);
            OperationSide side = op.containsKey("side")
                    ? OperationSide.valueOf(getString(op, "side", "").toUpperCase())
                    : (no == 1 ? OperationSide.PRINCIPAL : OperationSide.SECONDARY);
            operations.add(new Operation(code, name, no, weight, side));
        }

        return new InpatientCase(caseId, age, gender, lengthOfStay, totalCost,
                List.copyOf(diagnoses), List.copyOf(operations));
    }

    private static String requireString(Map<?, ?> body, String key) {
        Object value = body.get(key);
        if (value == null || value.toString().isBlank()) {
            throw new BadRequestException("缺少必填字段: " + key);
        }
        return value.toString().trim();
    }

    private static String getString(Map<?, ?> body, String key, String defaultValue) {
        Object value = body.get(key);
        return value == null ? defaultValue : value.toString().trim();
    }

    private static int getInt(Map<?, ?> body, String key, int defaultValue) {
        Object value = body.get(key);
        if (value == null) {
            return defaultValue;
        }
        return ((Number) value).intValue();
    }

    private static double getDouble(Map<?, ?> body, String key, double defaultValue) {
        Object value = body.get(key);
        if (value == null) {
            return defaultValue;
        }
        return ((Number) value).doubleValue();
    }

    private static List<?> getList(Map<String, Object> body, String key) {
        Object value = body.get(key);
        if (value == null) {
            return List.of();
        }
        if (!(value instanceof List<?> list)) {
            throw new BadRequestException(key + " 必须是数组");
        }
        return list;
    }

    private static Map<?, ?> asMap(Object item, String field) {
        if (!(item instanceof Map<?, ?> map)) {
            throw new BadRequestException(field + " 元素必须是对象");
        }
        return map;
    }

    /** 400 类入参错误 */
    public static class BadRequestException extends RuntimeException {
        public BadRequestException(String message) {
            super(message);
        }
    }
}

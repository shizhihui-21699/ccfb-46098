# 接口文档

所有接口仅支持 JSON（`Content-Type: application/json; charset=utf-8`），编码 UTF-8。

## 1. 健康检查

`GET /health`

```json
{
  "status": "UP",
  "service": "drg-grouping-service",
  "ruleVersion": "rules@1a241d05e33"
}
```

## 2. 单病例分组

`POST /drg/group`

### 请求字段

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| caseId | string | 是 | 病例流水号 |
| age | number | 否 | 年龄（岁） |
| gender | string | 否 | M/F |
| lengthOfStay | number | 否 | 住院天数 |
| totalCost | number | 否 | 本次住院总费用（元） |
| diagnoses | array | 是 | 诊断列表，须含且仅含一条 `side=PRINCIPAL`（不传 side 时 diagnosisNo=1 视为主诊断） |
| diagnoses[].code | string | 是 | ICD-10 编码 |
| diagnoses[].name | string | 否 | 诊断名称 |
| diagnoses[].diagnosisNo | number | 否 | 诊断序号 |
| diagnoses[].side | string | 否 | PRINCIPAL / SECONDARY |
| operations | array | 否 | 手术操作列表 |
| operations[].code | string | 是 | ICD-9-CM-3 编码 |
| operations[].name | string | 否 | 手术名称 |
| operations[].operationNo | number | 否 | 手术序号 |
| operations[].resourceWeight | number | 否 | 资源消耗分值，多手术选主的排序依据 |
| operations[].side | string | 否 | PRINCIPAL / SECONDARY |

### 请求示例

```json
{
  "caseId": "HOSP-2026-0001",
  "age": 72,
  "gender": "M",
  "lengthOfStay": 9,
  "totalCost": 36000,
  "diagnoses": [
    {"code": "I21.900", "name": "急性心肌梗死", "diagnosisNo": 1, "side": "PRINCIPAL"},
    {"code": "I50.900", "name": "心力衰竭", "diagnosisNo": 2, "side": "SECONDARY"},
    {"code": "N17.900", "name": "急性肾衰竭", "diagnosisNo": 3, "side": "SECONDARY"}
  ],
  "operations": []
}
```

### 响应字段

| 字段 | 说明 |
| --- | --- |
| grouped | 是否成功入组 |
| mdcCode | 主要诊断大类，如 MDCF |
| adrgCode | 核心 DRG，如 EX1 |
| drgCode | 最终细分 DRG，如 EX11；未入组为 null |
| ccLevel | MCC / CC / NONE |
| principalDiagnosis | 实际使用的主要诊断编码 |
| principalOperation | 实际选定的主手术编码（内科组为 null） |
| outlierType | NORMAL / HIGH_COST / LOW_COST / SHORT_STAY |
| feeForService | true 表示退出 DRG 按项目付费 |
| warnings | 告警列表（编码未命中、手术不匹配、短住院核查等） |
| decisionTrace | 逐步分组链路，供医院端核对与申诉 |

### 响应示例（节选）

```json
{
  "caseId": "HOSP-2026-0001",
  "mdcCode": "MDCF",
  "adrgCode": "EX1",
  "drgCode": "EX11",
  "grouped": true,
  "ccLevel": "MCC",
  "outlierType": "NORMAL",
  "feeForService": false,
  "warnings": [],
  "decisionTrace": [
    "步骤2 主诊断 I21.900 按前缀I21 归入主要诊断大类 MDCF（急性心肌梗死）",
    "其他诊断 I50.900 命中CC目录但与主诊断同类，按排除表不计CC/MCC",
    "步骤7 EX1 × CC等级MCC → 细分DRG EX11（急性心梗伴MCC）"
  ]
}
```

## 3. 批量分组

`POST /drg/group/batch`

请求体 `{"cases": [ <单病例请求>, ... ]}`，响应：

```json
{
  "ruleVersion": "rules@1a241d05e33",
  "results": [ <单病例响应>, ... ]
}
```

## 4. 错误响应

HTTP 400（入参问题，服务可用）：

```json
{"error": "diagnoses 不能为空，至少包含一条主要诊断"}
{"error": "JSON 解析失败：位置 2 期望 '\"' 实际 'b'"}
```

HTTP 405：方法不允许；HTTP 500：服务内部错误。
未入组不是接口错误：HTTP 仍为 200，`grouped=false` 且 `warnings` 说明原因，
由医保核心系统转歧义组人工审核流程。

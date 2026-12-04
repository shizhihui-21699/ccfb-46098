# 住院病例 DRG 分组服务（国家 CHS-DRG 方案简化版）

面向市医保局住院病例分组场景：医院上传病案首页，服务按国家疾病诊断相关分组（CHS-DRG）
规则的简化版本完成自动入组，并对极端病例标记按项目付费。

## 一、分组流程（与国家方案对应）

```
病案首页
  │
  ├─ 0. 首页校验：必须有且仅有一条主要诊断
  │
  ├─ 1. 前置 MDC（MDCA）先期分组
  │     器官移植、ECMO、有创呼吸机>96h 等高资源手术命中即先期入组，跳过常规流程
  │
  ├─ 2. 主要诊断 → MDC 主要诊断大类（ICD-10 最长前缀匹配，共 26 个 MDC，本简化版含 6 个）
  │
  ├─ 3. 主手术选择：多个手术按资源消耗分值降序，分值相同尊重首页序号
  │
  ├─ 4. 主手术 → 外科/非手术操作类 ADRG（须与主诊断 MDC 匹配，不匹配则降级内科路径）
  │     无手术 → 5. 主要诊断 → 内科 ADRG
  │
  ├─ 6. CC/MCC 评估：
  │     其他诊断查 CC/MCC 目录 → 再过 CC 排除表（与主诊断同 MDC 的同类疾病不计）
  │     多条诊断取最高等级（MCC > CC > NONE）
  │
  ├─ 7. ADRG × CC等级 → 细分 DRG（1=伴MCC，3=伴CC，5=不伴；档位缺失自动降级）
  │
  └─ 8. 高低倍率判定：
        费用 > 例均费用×高倍率阈值 → 高倍率，超出部分按项目付费
        费用 < 例均费用×低倍率阈值 → 低倍率，整体退出 DRG 按项目付费
        住院天数 < 参考下限        → 短住院核查告警（不改变结算方式）
```

## 二、技术特点

- **零运行期外部依赖**：仅用 JDK 21 内置 HTTP Server，无 Spring/无第三方 jar，便于医保内网离线部署
- **规则与代码分离**：全部规则在 `data/rules/*.csv`，医保局换版只换文件、重启服务，不改代码
- **分组全程留痕**：响应中 `decisionTrace` 给出每一步判定依据，支持医院端核对与申诉
- **确定性结果**：同一份病案首页任意时刻分组结果一致（前缀匹配有序、排序有兜底键）

## 三、目录结构

```
drg-service/
├── build.gradle / settings.gradle      Gradle 构建（主程序零依赖，测试用 JUnit5）
├── data/
│   ├── rules/                          规则包（CSV，可按国家正式方案整表替换）
│   │   ├── diagnosis_mdc.csv           诊断 → MDC 入口表
│   │   ├── pre_mdc.csv                 前置 MDC 先期分组表
│   │   ├── operation_adrg.csv          手术 → ADRG 映射表
│   │   ├── adrg_definition.csv         ADRG 定义（外科/操作/内科）
│   │   ├── medical_adrg.csv            内科 ADRG 入组表
│   │   ├── cc_catalog.csv              CC/MCC 目录
│   │   ├── cc_exclude.csv              CC 排除表（同类疾病排除）
│   │   └── drg_definition.csv          DRG 细分组 + 例均费用/倍率阈值
│   └── samples/                        接口报文样例
├── docs/
│   ├── api.md                          接口文档
│   └── rules.md                        规则表与国家方案对照说明
└── src/main/java/com/yibao/drg/
    ├── model/                          领域模型（病案首页、分组结果、枚举）
    ├── table/                          规则表实体 + 内存查表仓库
    ├── engine/                         分组引擎（主手术选择、CC评估、倍率判定、编排）
    ├── server/                         HTTP 服务、入参映射、响应组装
    └── util/                           CSV 与极简 JSON 工具
```

## 四、构建与运行

需要 JDK 21（本机示例路径 `/opt/homebrew/opt/openjdk@21`）。

```bash
# 编译 + 跑全部规则测试（离线环境可加 --offline）
gradle test --offline

# 命令行演示（不启服务，打印 7 个典型病例的分组链路）
gradle compileJava
java -cp build/classes/java/main com.yibao.drg.DemoMain data/rules

# 启动 HTTP 服务（端口可选，默认 8080）
java -cp build/classes/java/main com.yibao.drg.server.DrgServer 18901
# 或通过 -Ddrg.rule.dir 指定规则包目录
java -Ddrg.rule.dir=/opt/yibao/rules/2026Q1 -cp build/classes/java/main com.yibao.drg.server.DrgServer
```

## 五、接口速览

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/health` | 健康检查，返回规则版本 |
| POST | `/drg/group` | 单病例分组 |
| POST | `/drg/group/batch` | 批量分组 |

报文与响应字段详见 `docs/api.md`。

## 六、简化边界（上线前需替换为国家正式方案内容）

1. 规则数据为可运行示例（6 个 MDC、约 60 个 DRG），正式部署须导入国家 CHS-DRG 全量
   376 个 ADRG / 618 个 DRG 的编码表与本地测算权重；
2. CC 排除表国家方案按 ADRG 维度排除，本版按 MDC 维度简化；
3. 主手术资源消耗分值为示例值，正式版以医保局历史例均费用测算结果下发；
4. 未实现 MDC P（新生儿）、MDC Y（HIV）等特殊 MDC 的年龄/体重条件分支；
5. 歧义组（无法入组病例）当前仅标记返回，未实现 0001-0100 歧义组编码映射。

# 住院病例 DRG 分组服务（简化版国家 CHS-DRG）

面向市医保局的**住院病案首页 DRG 分组服务**，使用 Java 17 编写，**零第三方依赖、离线可编译运行**。
医院上传病案首页（JSON，兼容国家病案首页中文键），服务按国家疾病诊断相关分组（CHS-DRG）的核心规则
完成「主要诊断归大类 → 主手术定基础组 → 多手术按资源消耗选主 → 其他诊断查 CC/MCC 与排除表 →
按严重程度细分 DRG → 高低倍率病例转按项目付费」的完整流水线，并输出每一步的可审计决策链。

> 本项目是按国家分组方案思路做的**简化实现**：内置一套可运行的精简编码表（91 条 MDC 映射、
> 78 个 ADRG、49 条 CC/MCC、79 条手术资源权重、22 条排除规则），结构与官方表一致、全部表驱动，
> 替换为国家医保版完整编码表即可用于生产。详见文末[与国家方案的差异及生产化建议](#与国家方案的差异及生产化建议)。

---

## 一、分组规则流水线

```
病案首页 JSON
   │
   0. 校验主要诊断（为空 → 0000 无法分组）
   │
   1. 主要诊断 ICD-10 ──→ MDC 大类（26 个字母大类，前缀/区间最长匹配）
   │     特殊优先：多发严重创伤(≥2 身体区域骨折) → MDCZ
   │               HIV(B20-B24) → MDCY；烧伤(T20-T32) → MDCW；
   │               酒精药物(F10-F19) → MDCU
   │
   2. 全部手术/操作 ──→ 查资源消耗权重表
   │     多个手术室手术：按资源权重降序选主（同分优先首页填报主手术）
   │     无手术时取权重最高的非手术室操作（化疗/放疗/透析…）
   │     引擎选定主手术与首页填报不一致 → 结果中给出质控提示
   │
   3. 主手术/主诊断 ──→ ADRG 基础组，匹配优先级：
   │     ① 先期分组 PRE（器官移植、ECMO、气管切开伴呼吸机≥96h）→ MDCA，全局最高优先
   │     ② 主手术命中「本 MDC 内手术室手术组」(SURGICAL)
   │     ③ 主手术在其他 MDC 有手术组归属、本 MDC 无手术组可收 → QY00 歧义病案，转人工审核
   │     ④ 非手术室操作组 (NON_OR，如化疗 RR2)
   │     ⑤ 主诊断命中内科组 (MEDICAL)
   │
   4. 其他诊断逐条判定 CC/MCC：
   │     a. 先查该 ADRG 的「排除表」(exclusion.csv，支持 * 全局规则) → EXCLUDED_BY_TABLE
   │     b. 与主诊断同属一个 MDC（“与主诊断同类的不算”）→ EXCLUDED_SAME_MDC
   │     c. 命中 CC/MCC 目录（最长编码前缀优先，如 N18.5 优先于 N18）→ ACCEPTED_MCC / ACCEPTED_CC
   │     d. 其余 → NOT_IN_CC_LIST
   │
   5. DRG 细分组（ADRG 3 位码 + 1 位分层码）：
   │     有 MCC → 后缀 1（如 BR21）；有 CC → 后缀 3（BR23）；
   │     无 CC → 后缀 5（BR25）；该 ADRG 不按严重度分层 → 后缀 9（如 AA19）
   │     DRG 权重 = ADRG 基础权重 × 严重度系数（MCC 1.30 / CC 1.12 / 无 1.00）
   │
   6. 倍率与付费路由（对照 ADRG 组均费用、组均住院天数）：
         费用倍率 = 病例总费用 / 组均费用；天数倍率 = 住院天数 / 组均天数
         命中高/低阈值（默认 费用≥3.0 或 ≤0.30；天数≥2.0 或 ≤0.50）
           → paymentMode = FFS_ITEMIZED，单独按项目付费（参考金额=实际总费用）
         正常 → paymentMode = DRG，模拟支付 = DRG权重 × 费率(默认 11000 元/权重)
```

所有判定都写入结果的 `trace`（9~12 步中文留痕）与 `ccEvaluations`（每条其他诊断的决策与依据），
可直接用于医保审核、医院质控和分组争议回溯。

### 关键规则在代码中的位置

| 规则 | 实现 |
| --- | --- |
| MDC 归类与前缀/区间最长匹配 | `table/CodeTables.java`（`resolveMdc`、`patternMatches`）、`resources/drg/mdc.csv` |
| 多发创伤 MDCZ 判定 | `engine/DrgGrouper.java#detectMultiTrauma` |
| 多手术资源排序选主 | `engine/DrgGrouper.java#collectProcedures` + `procedureComparator`、`procedure_resource.csv` |
| ADRG 五级匹配与 QY | `engine/DrgGrouper.java#group` Stage 3、`adrg.csv` |
| CC/MCC 与排除表/同大类排除 | `engine/DrgGrouper.java#evaluateOtherDiagnoses`、`cc_mcc.csv`、`exclusion.csv` |
| DRG 细分与权重 | `DrgGrouper` Stage 5 |
| 高低倍率与按项目付费 | `DrgGrouper` Stage 6、`drg-config.properties` |
| HTTP 服务 | `web/DrgHttpServer.java`（JDK 内置 HttpServer） |
| 命令行/批量 | `cli/DrgCli.java` |
| 73 项规则自检 | `selftest/Selftest.java`、`cli/SampleCases.java` |

---

## 二、目录结构

```
workspace/
├── build.sh                       # 零依赖构建（javac 17，编译并拷贝资源到 build/classes）
├── run.sh                         # 运行入口（自动探测 Homebrew JDK17 / 系统 JDK）
├── README.md
├── samples/cases/                 # 9 份可直接上传的病案首页 JSON（覆盖全部规则）
└── src/main/
    ├── java/com/medical/drg/
    │   ├── json/Json.java        # 无依赖 JSON 解析/序列化（record 感知）
    │   ├── csv/Csv.java          # CSV 读取（引号/转义）
    │   ├── model/MedicalRecord.java  # 病案首页模型 + 中英文键映射
    │   ├── table/CodeTables.java  # 编码表注册、前缀/区间/最长匹配
    │   ├── engine/               # GroupingConfig / GroupResult / DrgGrouper（核心）
    │   ├── web/DrgHttpServer.java# HTTP 服务 + 内置联调页面
    │   ├── cli/DrgCli.java       # selftest/demo/group/batch/serve/tables
    │   └── selftest/Selftest.java
    └── resources/drg/
        ├── mdc.csv                # 主诊断 ICD-10 → MDC 映射（含区间模式）
        ├── adrg.csv               # 78 个 ADRG：手术/诊断模式、CC分层、组均基准、权重
        ├── cc_mcc.csv             # CC/MCC 目录（支持区间与最长前缀）
        ├── exclusion.csv         # CC/MCC 排除表（按 ADRG，* 为全局）
        ├── procedure_resource.csv # 手术/操作资源消耗权重 + 是否手术室手术
        └── drg-config.properties  # 倍率阈值、费率、同大类排除开关、端口
```

---

## 三、快速开始

要求 **JDK 17+**（本机已验证 Homebrew OpenJDK 17.0.21；`/usr/bin/java` 占位失效时 `run.sh` 会自动选用
`/opt/homebrew/opt/openjdk@17`）。无需 Maven/Gradle、无需联网、无第三方 jar。

```bash
# 1. 构建（产物在 build/classes）
./build.sh

# 2. 运行 73 项规则自检（全部通过退出码 0）
./run.sh selftest

# 3. 查看 10 个内置病例的分组演示（含每条 CC 判定与决策链）
./run.sh demo

# 4. 单份病例分组，输出完整结果 JSON
./run.sh group samples/cases/case02_pci_multi_proc.json

# 5. 批量分组整个目录（进度摘要走 stderr，结果 JSON 数组走 stdout）
./run.sh batch samples/cases > /tmp/results.json

# 6. 启动 HTTP 服务（注意 8080/18080 在本机被其他服务占用，可换端口）
./run.sh serve 18765
#    浏览器打开 http://127.0.0.1:18765/ 即内置联调台（可粘贴 JSON、看分组结果与 trace）

# 7. 查看编码表装载量与 26 个 MDC 清单
./run.sh tables
```

---

## 四、HTTP 接口

服务启动后（示例端口 18765）：

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/` | 内置中文联调页面（零外部资源） |
| GET | `/health` | 健康检查 |
| GET | `/api/drg/tables` | 编码表装载统计 |
| POST | `/api/drg/group` | 单份病案首页 JSON → `GroupResult` |
| POST | `/api/drg/batch` | 请求体为 JSON 数组，或 `{"cases":[...]}` → `{"count":n,"results":[...]}` |

所有响应为 `application/json; charset=utf-8`，并带 `Access-Control-Allow-Origin: *` 与 OPTIONS 预检支持，
便于医院前端/医保前置机跨域调用。

```bash
# 单例分组：心梗 + 冠脉造影/支架多手术（引擎按资源权重改选支架 → FM13）
curl -s -X POST http://127.0.0.1:18765/api/drg/group \
  -H 'Content-Type: application/json' \
  --data-binary @samples/cases/case02_pci_multi_proc.json | jq .

# 批量
curl -s -X POST http://127.0.0.1:18765/api/drg/batch \
  -H 'Content-Type: application/json' \
  --data-binary @samples/cases/case01_stroke_mcc.json   # 也可直接传单对象；数组/{"cases":[]} 均可
```

`GroupResult` 关键字段：`status`（GROUPED / AMBIGUOUS_QY / UNGROUPABLE）、
`diagnosisMdcCode/Name`（主诊断归的大类）、`mdcCode/Name`（最终大类，先期分组时可能变为 A）、
`selectedProcedure`（引擎选定主手术及资源权重、是否与填报一致）、`adrgCode/Name/Kind`、
`drgCode/drgName/severity/drgWeight`、`ccEvaluations[]`（每条其他诊断的 severity/decision/rule）、
`costRatio/losRatio/outlierReasons`、`paymentMode`（DRG / FFS_ITEMIZED / MANUAL_REVIEW / NONE）、
`estimatedPayment`、`warnings[]`、`trace[]`。

---

## 五、病案首页输入字段

输入为一个 JSON 对象（CLI/HTTP 均支持），键名同时接受英文与国家病案首页常见中文键：

| 含义 | 英文键（首选） | 可识别中文键 |
| --- | --- | --- |
| 病案号 | `caseId` | `病案号`/`住院号`/`就诊号` |
| 医疗机构 | `hospitalCode` | `医疗机构编码`/`医院编码` |
| 性别/年龄 | `gender`/`age` | `性别`/`年龄` |
| 出生天数/出生体重g/孕周 | `ageDays`/`birthWeightGrams`/`gestationalWeeks` | `出生天数`/`出生体重`/`孕周`（新生儿 MDC P 扩展用） |
| 住院天数 | `lengthOfStay` | `住院天数`/`实际住院天数` |
| 住院总费用 | `totalCost` | `住院总费用`/`总费用`/`住院费用` |
| 呼吸机小时 | `ventilatorHours` | `呼吸机使用时长`（AB1 气管切开≥96h 条件） |
| 主要诊断编码/名称 | `principalDiagnosisCode/Name` | `主要诊断编码`/`主要诊断名称` |
| 其他诊断 | `otherDiagnoses[]`：`{code,name}` | `其他诊断`：`{诊断编码,诊断名称}`；也支持 `"I50.9 心衰"` 字符串 |
| 主要手术编码/名称 | `principalProcedureCode/Name` | `主要手术操作编码`/`主要手术操作名称` |
| 其他手术 | `otherProcedures[]` | `其他手术操作`：`{手术编码,手术名称}` |
| 离院方式 | `dischargeStatus` | `离院方式` |

编码匹配兼容医保版扩展码：表中前缀 `I63` 可命中 `I63.901`；区间模式 `B20-B24`、`T20-T32`、
`C81-C96` 按点号前核心码比较。

---

## 六、内置样例与预期分组（已被 73 项自检固化）

| 样例文件 | 病例要点 | 预期 DRG | 付费路由 |
| --- | --- | --- | --- |
| `case01_stroke_mcc.json` | 脑梗死 + 心衰(MCC) + 高血压(CC) + 后遗症(排除表) + 恢复期(全局排除) | **BR21** | DRG |
| `case02_pci_multi_proc.json` | 急性心梗；首页填造影、另有支架 → 资源排序改选支架；高血压同 MDC 排除、糖尿病 CC | **FM13** | DRG（模拟 22400 权重×1.12×费率=24640 元） |
| `case03_cholecystectomy_high_outlier.json` | 腹腔镜胆囊切除 + 糖尿病 CC；费用 18 万 vs 组均 2.5 万（7.2 倍） | **HB13** | **FFS_ITEMIZED** `HIGH_COST_RATIO` |
| `case04_hip_arthroplasty_low_outlier.json` | 全髋置换 + 高血压 CC；费用 0.27 倍、天数 0.42 倍 | **IB13** | **FFS_ITEMIZED** `LOW_COST_RATIO`+`LOW_LOS_RATIO` |
| `case05_qy_mismatch.json` | 脑梗死主诊断 + 阑尾切除主手术，跨大类不匹配 | **QY00** | MANUAL_REVIEW（附本可归入的 BR2 提示） |
| `case06_pneumonia_mcc.json` | 肺炎 + 心衰(MCC，跨 MDC) + 慢阻肺(同 MDC E 排除) | **ES11** | DRG |
| `case07_dm_ckd.json` | 2 型糖尿病 + CKD5 期（`N18.5` 最长前缀压过 `N18`） | **KS11** | DRG |
| `case08_polytrauma_los_outlier.json` | 肋骨+股骨干+桡骨三处骨折；股骨/桡骨双固定选高权重；住院 52 天 vs 组均 21 | **ZZ19** | **FFS_ITEMIZED** `HIGH_LOS_RATIO` |
| `case09_chinese_keys_chemo.json` | 全中文键病案首页；Z51.1 化疗 + 99.25 化疗操作 → 非手术室操作组 | **RR29** | DRG（同时验证中文键映射） |

内置 `demo` 另有肝移植（K72 + 50.51 → 先期分组 **AA19**，诊断 MDC H 记录保留）和
单区域股骨颈骨折半髋置换（**VB15**）两个场景，共 10 个演示病例。

---

## 七、参数本地化（`src/main/resources/drg/drg-config.properties`）

```properties
highCostRatio=3.0      # 费用倍率高限（各地常见 2~3）
lowCostRatio=0.30      # 费用倍率低限
highLosRatio=2.0        # 住院天数倍率高限
lowLosRatio=0.50       # 住院天数倍率低限
baseRate=11000.0       # DRG 费率（元/权重），按地市医保测算值替换
sameMdcExcludesCc=true # “与主诊断同大类(MDC)的其他诊断不计 CC/MCC”简化开关
serverPort=8080
```

组均费用/天数与 ADRG 基础权重在 `adrg.csv` 每行维护（`bench_cost,bench_los,base_weight`），
应替换为本地近三年同组病例均值与医保发布权重。

---

## 八、扩展为生产服务的方式

1. **替换编码表**：将国家医保版 CHS-DRG 2.0/3.0 的 MDC 诊断表、ADRG 定义（手术/诊断匹配）、
   CC/MCC 表与**排除表**、手术操作资源/权重表按本 CSV 列格式导出覆盖 `resources/drg/*.csv`
   （或改为数据库表 + 实现 `CodeTables` 的加载源）。引擎只依赖表结构与匹配器，无需改代码。
2. **接入医院上传通道**：HTTP 层已可直接对接病案首页推送；建议前面加网关鉴权、HTTPS、
   请求幂等与调用日志；批量接口对应医保局/医院的定期分组任务。
3. **倍率与结算政策本地化**：高低倍率阈值、是否按项目付费还是“高倍率特例单议”、
   低倍率是否入院指征审核等，按本市医保办法调整 `drg-config.properties` 与 Stage 6 路由。
4. **持久化与并发**：当前为无状态内存分组（表启动加载，单次分组纯计算），可水平扩展；
   生产可加分组结果落库、版本化编码表（每次分组记录表版本）、与结算系统对接。
5. **工程化**：可用 Maven/Gradle 包装（本项目刻意零依赖以保证任何 JDK17 环境可构建），
   补 JUnit 测试与 CI；`Selftest` 可作为回归基线。

---

## 九、与国家方案的差异（务必向医保局说明的简化点）

- **编码覆盖为示例子集**：表内仅收录常见高发病组与演示编码，非全量；官方方案有数千 ADRG/DRG 与
  数万条 CC/MCC/排除关系。匹配引擎（前缀+区间+最长特异性）已按全量表设计。
- **“同类不算”按 MDC 大类简化**：国家 CHS-DRG 的 CC/MCC 排除是**按 ADRG/DRG 的排除表**
  逐条编码排除（范围通常小于整个 MDC）。本实现同时提供 ADRG 排除表与「同 MDC 一律排除」开关，
  后者是题目要求的简化规则；接入官方排除表后可将 `sameMdcExcludesCc` 置为 `false` 以更贴近国标。
- **主手术选择**：国家病案首页的主要手术由医院按规则填报；本服务额外实现了「多手术按资源消耗
  权重排序选主」的引擎侧兜底（题目要求），并对与填报不一致给出质控提示而非静默覆盖。
- **倍率处置**：真实政策中高/低倍率病例多为「DRG 结算 + 特例单议/倍数支付」，题目要求
  异常病例**单独按项目付费**，本服务按此路由并输出原因码；阈值为可配置的演示值。
- **未实现**：新生儿体重/孕周分层（字段已预留）、年龄/性别特殊分组、ICU 时长、
  多机构费率差异、歧义病案的细分 QY 组与人工复核工作流（当前输出 QY00 + 留痕）。

---

## 十、验证记录

- `./build.sh`：JDK 17 `javac -source 17 -target 17 -Xlint:all` 编译通过，资源拷贝完整。
- `./run.sh selftest`：**73 项断言全部通过，退出码 0**，覆盖 MDC 映射、最长前缀/区间匹配、
  资源排序选主、跨类 QY、两类排除、MCC/CC 分层、四种倍率原因、先期分组、多发创伤、
  空主诊断、JSON 契约往返。
- `./run.sh batch samples/cases`：9 份样例全部输出预期 DRG 与付费路由，stdout 为合法 JSON 数组。
- HTTP 实测：`/health`、`/api/drg/tables`、`/api/drg/group`、`/api/drg/batch`、`/` 联调页、
  非法 JSON 返回 400，均验证通过。

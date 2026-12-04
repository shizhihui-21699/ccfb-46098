package com.yibao.drg.table;

import com.yibao.drg.model.CcLevel;
import com.yibao.drg.util.CsvSupport;

import java.nio.file.Path;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 规则仓库：启动时一次性加载全部 CSV 到内存，分组期纯内存查表。
 * 真实部署中由医保局按季度下发规则包，重启服务即完成换版；
 * 也可扩展为从数据库/配置中心加载。
 */
public class RuleRepository {

    /** 诊断前缀 -> MDC 规则（长前缀优先匹配） */
    private final List<DiagnosisMdcRule> diagnosisMdcRules;

    /** 前置 MDC 规则（按手术前缀） */
    private final List<PreMdcRule> preMdcRules;

    /** 手术 -> ADRG 规则，按 MDC 分桶 */
    private final Map<String, List<OperationAdrgRule>> operationAdrgRulesByMdc;

    /** ADRG 编码 -> 定义 */
    private final Map<String, AdrgDefinition> adrgDefinitions;

    /** 内科入组规则，按 MDC 分桶 */
    private final Map<String, List<MedicalAdrgRule>> medicalRulesByMdc;

    /** CC/MCC 目录（长前缀优先匹配） */
    private final List<CcRule> ccRules;

    /** CC 排除规则，按 MDC 分桶 */
    private final Map<String, List<CcExcludeRule>> ccExcludeRulesByMdc;

    /** (ADRG, CC等级) -> DRG 细分组定义 */
    private final Map<String, DrgDefinition> drgDefinitions;

    public RuleRepository(Path ruleDir) {
        this.diagnosisMdcRules = loadDiagnosisMdc(ruleDir.resolve("diagnosis_mdc.csv"));
        this.preMdcRules = loadPreMdc(ruleDir.resolve("pre_mdc.csv"));
        this.operationAdrgRulesByMdc = loadOperationAdrg(ruleDir.resolve("operation_adrg.csv"));
        this.adrgDefinitions = loadAdrgDefinitions(ruleDir.resolve("adrg_definition.csv"));
        this.medicalRulesByMdc = loadMedicalAdrg(ruleDir.resolve("medical_adrg.csv"));
        this.ccRules = loadCcCatalog(ruleDir.resolve("cc_catalog.csv"));
        this.ccExcludeRulesByMdc = loadCcExclude(ruleDir.resolve("cc_exclude.csv"));
        this.drgDefinitions = loadDrgDefinitions(ruleDir.resolve("drg_definition.csv"));
    }

    // ------------------------------------------------------------------
    // 查询方法
    // ------------------------------------------------------------------

    /** 主要诊断编码 -> MDC，最长前缀优先 */
    public Optional<DiagnosisMdcRule> findMdcByDiagnosis(String dxCode) {
        return longestPrefixMatch(diagnosisMdcRules, dxCode, DiagnosisMdcRule::dxPrefix);
    }

    /** 前置 MDC：任一手术编码命中即返回（取最长前缀命中的规则） */
    public Optional<PreMdcRule> findPreMdc(List<String> opCodes) {
        PreMdcRule best = null;
        for (String opCode : opCodes) {
            Optional<PreMdcRule> hit = longestPrefixMatch(preMdcRules, opCode, PreMdcRule::opPrefix);
            if (hit.isPresent() && (best == null || hit.get().opPrefix().length() > best.opPrefix().length())) {
                best = hit.get();
            }
        }
        return Optional.ofNullable(best);
    }

    /** 在指定 MDC 内按主手术编码查外科/操作 ADRG，最长前缀优先 */
    public Optional<OperationAdrgRule> findSurgicalAdrg(String mdc, String opCode) {
        List<OperationAdrgRule> rules = operationAdrgRulesByMdc.getOrDefault(mdc, List.of());
        return longestPrefixMatch(rules, opCode, OperationAdrgRule::opPrefix);
    }

    public AdrgDefinition adrgDefinition(String adrg) {
        return adrgDefinitions.get(adrg);
    }

    /** 在指定 MDC 内按主要诊断查内科 ADRG */
    public Optional<MedicalAdrgRule> findMedicalAdrg(String mdc, String dxCode) {
        List<MedicalAdrgRule> rules = medicalRulesByMdc.getOrDefault(mdc, List.of());
        return longestPrefixMatch(rules, dxCode, MedicalAdrgRule::dxPrefix);
    }

    /** 仅查 CC 目录、不应用排除表；用于分组链路区分"目录外"与"被排除表剔除" */
    public Optional<CcRule> findCcCatalogOnly(String secondaryDxCode) {
        return longestPrefixMatch(ccRules, secondaryDxCode, CcRule::dxPrefix);
    }

    /**
     * 判定一条其他诊断的 CC/MCC 资格。
     * 先查 CC 目录得到等级，再查本 MDC 的排除表：
     * 与主诊断同类（命中排除前缀）的诊断不计 CC/MCC。
     */
    public Optional<CcRule> findCc(String mdc, String secondaryDxCode) {
        Optional<CcRule> catalogHit = longestPrefixMatch(ccRules, secondaryDxCode, CcRule::dxPrefix);
        if (catalogHit.isEmpty()) {
            return Optional.empty();
        }
        List<CcExcludeRule> excludes = ccExcludeRulesByMdc.getOrDefault(mdc, List.of());
        boolean excluded = excludes.stream()
                .anyMatch(rule -> secondaryDxCode.startsWith(rule.dxPrefix()));
        return excluded ? Optional.empty() : catalogHit;
    }

    /** 取 ADRG 在指定 CC 等级下的细分组；若该 ADRG 无此档位，按 MCC→CC→NONE 降级兜底 */
    public Optional<DrgDefinition> findDrg(String adrg, CcLevel level) {
        DrgDefinition exact = drgDefinitions.get(key(adrg, level));
        if (exact != null) {
            return Optional.of(exact);
        }
        return switch (level) {
            case MCC -> Optional.ofNullable(drgDefinitions.get(key(adrg, CcLevel.CC)))
                    .or(() -> Optional.ofNullable(drgDefinitions.get(key(adrg, CcLevel.NONE))));
            case CC -> Optional.ofNullable(drgDefinitions.get(key(adrg, CcLevel.NONE)));
            case NONE -> Optional.empty();
        };
    }

    // ------------------------------------------------------------------
    // 加载方法
    // ------------------------------------------------------------------

    private List<DiagnosisMdcRule> loadDiagnosisMdc(Path file) {
        return CsvSupport.read(file).stream()
                .map(r -> new DiagnosisMdcRule(r[1], upper(r[0]), r[2]))
                .sorted(Comparator.comparingInt((DiagnosisMdcRule r) -> r.dxPrefix().length()).reversed())
                .toList();
    }

    private List<PreMdcRule> loadPreMdc(Path file) {
        return CsvSupport.read(file).stream()
                .map(r -> new PreMdcRule(r[0], upper(r[1]), r[2]))
                .sorted(Comparator.comparingInt((PreMdcRule r) -> r.opPrefix().length()).reversed())
                .toList();
    }

    private Map<String, List<OperationAdrgRule>> loadOperationAdrg(Path file) {
        Map<String, List<OperationAdrgRule>> map = new HashMap<>();
        for (String[] r : CsvSupport.read(file)) {
            OperationAdrgRule rule = new OperationAdrgRule(r[0], r[1], upper(r[2]), r[3]);
            map.computeIfAbsent(rule.mdc(), k -> new java.util.ArrayList<>()).add(rule);
        }
        map.values().forEach(list ->
                list.sort(Comparator.comparingInt((OperationAdrgRule r) -> r.opPrefix().length()).reversed()));
        return Map.copyOf(map);
    }

    private Map<String, AdrgDefinition> loadAdrgDefinitions(Path file) {
        Map<String, AdrgDefinition> map = new HashMap<>();
        for (String[] r : CsvSupport.read(file)) {
            map.put(r[0], new AdrgDefinition(r[0], r[1], AdrgType.valueOf(r[2]), r[3]));
        }
        return Map.copyOf(map);
    }

    private Map<String, List<MedicalAdrgRule>> loadMedicalAdrg(Path file) {
        Map<String, List<MedicalAdrgRule>> map = new HashMap<>();
        for (String[] r : CsvSupport.read(file)) {
            MedicalAdrgRule rule = new MedicalAdrgRule(r[0], r[1], upper(r[2]), r[3]);
            map.computeIfAbsent(rule.mdc(), k -> new java.util.ArrayList<>()).add(rule);
        }
        map.values().forEach(list ->
                list.sort(Comparator.comparingInt((MedicalAdrgRule r) -> r.dxPrefix().length()).reversed()));
        return Map.copyOf(map);
    }

    private List<CcRule> loadCcCatalog(Path file) {
        return CsvSupport.read(file).stream()
                .map(r -> new CcRule(upper(r[0]), CcLevel.valueOf(r[1]), r[2]))
                .sorted(Comparator.comparingInt((CcRule r) -> r.dxPrefix().length()).reversed())
                .toList();
    }

    private Map<String, List<CcExcludeRule>> loadCcExclude(Path file) {
        Map<String, List<CcExcludeRule>> map = new HashMap<>();
        for (String[] r : CsvSupport.read(file)) {
            CcExcludeRule rule = new CcExcludeRule(r[0], upper(r[1]), r[2]);
            map.computeIfAbsent(rule.mdc(), k -> new java.util.ArrayList<>()).add(rule);
        }
        return Map.copyOf(map);
    }

    private Map<String, DrgDefinition> loadDrgDefinitions(Path file) {
        Map<String, DrgDefinition> map = new HashMap<>();
        for (String[] r : CsvSupport.read(file)) {
            DrgDefinition def = new DrgDefinition(
                    r[0], CcLevel.valueOf(r[1]), r[2], r[3],
                    Double.parseDouble(r[4]), Double.parseDouble(r[5]),
                    Double.parseDouble(r[6]), Integer.parseInt(r[7]));
            map.put(key(def.adrg(), def.ccLevel()), def);
        }
        return Map.copyOf(map);
    }

    // ------------------------------------------------------------------
    // 工具
    // ------------------------------------------------------------------

    private static String key(String adrg, CcLevel level) {
        return adrg + "|" + level.name();
    }

    private static String upper(String s) {
        return s == null ? "" : s.trim().toUpperCase();
    }

    /** 通用最长前缀匹配：规则表已按前缀长度降序排好，首个 startsWith 命中即最优 */
    private static <T> Optional<T> longestPrefixMatch(List<T> rules, String code,
                                                      java.util.function.Function<T, String> prefixGetter) {
        if (code == null || code.isBlank()) {
            return Optional.empty();
        }
        String normalized = code.trim().toUpperCase();
        return rules.stream()
                .filter(rule -> normalized.startsWith(prefixGetter.apply(rule)))
                .findFirst();
    }
}

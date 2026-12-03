package com.medical.drg.table;

import com.medical.drg.csv.Csv;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 国家 DRG 方案简化版的全部编码表：
 * mdc.csv 主要诊断→大类(MDC)；adrg.csv 基础组(ADRG)；cc_mcc.csv 并发症/合并症目录；
 * exclusion.csv CC/MCC 排除表；procedure_resource.csv 手术操作资源消耗权重。
 * 表驱动：替换为官方完整编码表即可扩展分组覆盖范围，引擎无需改动。
 */
public final class CodeTables {

    public record MdcRule(String mdc, String name, String pattern, int priority) {
    }

    public record CcRule(String pattern, String severity, String label) {
    }

    public record ProcRule(String pattern, String name, boolean orProcedure, double resourceWeight) {
    }

    public record AdrgRule(
            String code,
            String mdc,
            String name,
            String kind,
            List<String> procPatterns,
            List<String> dxPatterns,
            boolean ccSplit,
            double benchCost,
            int benchLos,
            double baseWeight,
            int ventHoursMin) {
    }

    public record ExclusionRule(String adrgCode, String pattern, String reason) {
    }

    private final List<MdcRule> mdcRules;
    private final List<CcRule> ccRules;
    private final List<ProcRule> procRules;
    private final List<AdrgRule> adrgRules;
    private final List<ExclusionRule> exclusionRules;
    private final Map<String, String> mdcNames = new LinkedHashMap<>();
    private final Map<String, AdrgRule> adrgByCode = new LinkedHashMap<>();

    /** 国家 CHS-DRG 26 个 MDC 标准名称（表中未出现的先期分组 A 等也能正确显示）。 */
    private static final Map<String, String> STANDARD_MDC_NAMES = Map.ofEntries(
            Map.entry("A", "先期分组（器官移植/ECMO/气管切开等）"),
            Map.entry("B", "神经系统疾病及功能障碍"),
            Map.entry("C", "眼疾病及功能障碍"),
            Map.entry("D", "耳、鼻、口、咽疾病及功能障碍"),
            Map.entry("E", "呼吸系统疾病及功能障碍"),
            Map.entry("F", "循环系统疾病及功能障碍"),
            Map.entry("G", "消化系统疾病及功能障碍"),
            Map.entry("H", "肝、胆、胰疾病及功能障碍"),
            Map.entry("I", "骨骼、肌肉疾病及功能障碍"),
            Map.entry("J", "皮肤、皮下组织及乳腺疾病"),
            Map.entry("K", "内分泌、营养、代谢疾病及功能障碍"),
            Map.entry("L", "肾脏及泌尿系统疾病及功能障碍"),
            Map.entry("M", "男性生殖系统疾病及功能障碍"),
            Map.entry("N", "女性生殖系统疾病及功能障碍"),
            Map.entry("O", "妊娠、分娩及产褥期"),
            Map.entry("P", "新生儿及其他围产期疾病"),
            Map.entry("Q", "血液、免疫疾病及功能障碍"),
            Map.entry("R", "骨髓增生疾病及肿瘤"),
            Map.entry("S", "感染及寄生虫病"),
            Map.entry("T", "精神疾病及功能障碍"),
            Map.entry("U", "酒精/药物使用及其引起的器质性障碍"),
            Map.entry("V", "创伤、中毒及药物毒性反应"),
            Map.entry("W", "烧伤"),
            Map.entry("X", "影响健康因素及其他就医情况"),
            Map.entry("Y", "HIV感染疾病及相关操作"),
            Map.entry("Z", "多发严重创伤"));

    private CodeTables(List<MdcRule> mdcRules, List<CcRule> ccRules, List<ProcRule> procRules,
                       List<AdrgRule> adrgRules, List<ExclusionRule> exclusionRules) {
        this.mdcRules = mdcRules;
        this.ccRules = ccRules;
        this.procRules = procRules;
        this.adrgRules = adrgRules;
        this.exclusionRules = exclusionRules;
        for (MdcRule r : mdcRules) {
            mdcNames.putIfAbsent(r.mdc(), r.name());
        }
        for (AdrgRule r : adrgRules) {
            adrgByCode.put(r.code(), r);
        }
    }

    public static CodeTables load() {
        List<String[]> mdcRows = Csv.readResource("/drg/mdc.csv");
        List<String[]> ccRows = Csv.readResource("/drg/cc_mcc.csv");
        List<String[]> procRows = Csv.readResource("/drg/procedure_resource.csv");
        List<String[]> adrgRows = Csv.readResource("/drg/adrg.csv");
        List<String[]> exclRows = Csv.readResource("/drg/exclusion.csv");

        List<MdcRule> mdcRules = new ArrayList<>();
        for (int i = 1; i < mdcRows.size(); i++) {
            String[] r = mdcRows.get(i);
            if (r.length < 4 || blank(r[0])) {
                continue;
            }
            mdcRules.add(new MdcRule(r[0].trim(), r[1].trim(), r[2].trim(), parseInt(r[3], 99)));
        }

        List<CcRule> ccRules = new ArrayList<>();
        for (int i = 1; i < ccRows.size(); i++) {
            String[] r = ccRows.get(i);
            if (r.length < 3 || blank(r[0])) {
                continue;
            }
            ccRules.add(new CcRule(r[0].trim().toUpperCase(), r[1].trim().toUpperCase(), r[2].trim()));
        }

        List<ProcRule> procRules = new ArrayList<>();
        for (int i = 1; i < procRows.size(); i++) {
            String[] r = procRows.get(i);
            if (r.length < 4 || blank(r[0])) {
                continue;
            }
            procRules.add(new ProcRule(r[0].trim().toUpperCase(), r[1].trim(),
                    "1".equals(r[2].trim()), parseDouble(r[3], 0)));
        }

        List<AdrgRule> adrgRules = new ArrayList<>();
        for (int i = 1; i < adrgRows.size(); i++) {
            String[] r = adrgRows.get(i);
            if (r.length < 11 || blank(r[0])) {
                continue;
            }
            adrgRules.add(new AdrgRule(
                    r[0].trim().toUpperCase(),
                    r[1].trim().toUpperCase(),
                    r[2].trim(),
                    r[3].trim().toUpperCase(),
                    splitPatterns(r[4]),
                    splitPatterns(r[5]),
                    "1".equals(r[6].trim()),
                    parseDouble(r[7], 0),
                    parseInt(r[8], 0),
                    parseDouble(r[9], 0),
                    parseInt(r[10], 0)));
        }

        List<ExclusionRule> exclusionRules = new ArrayList<>();
        for (int i = 1; i < exclRows.size(); i++) {
            String[] r = exclRows.get(i);
            if (r.length < 3 || blank(r[0]) || blank(r[1])) {
                continue;
            }
            exclusionRules.add(new ExclusionRule(r[0].trim().toUpperCase(), r[1].trim().toUpperCase(), r[2].trim()));
        }

        return new CodeTables(mdcRules, ccRules, procRules, adrgRules, exclusionRules);
    }

    // ---------------- 查询 ----------------

    public List<MdcRule> mdcRules() {
        return mdcRules;
    }

    public List<CcRule> ccRules() {
        return ccRules;
    }

    public List<ProcRule> procRules() {
        return procRules;
    }

    public List<ExclusionRule> exclusionRules() {
        return exclusionRules;
    }

    public List<AdrgRule> adrgRules() {
        return adrgRules;
    }

    public String mdcName(String mdc) {
        if (mdc == null) {
            return "";
        }
        return STANDARD_MDC_NAMES.getOrDefault(mdc, mdcNames.getOrDefault(mdc, mdc));
    }

    /** 全部 MDC 编码→名称（标准名称为准，表内自定义名称作为补充），供 tables 命令展示。 */
    public Map<String, String> allMdcNames() {
        Map<String, String> all = new java.util.TreeMap<>(mdcNames);
        all.putAll(STANDARD_MDC_NAMES);
        return all;
    }

    public AdrgRule adrg(String code) {
        return adrgByCode.get(code.toUpperCase());
    }

    public List<ExclusionRule> exclusionsFor(String adrgCode) {
        List<ExclusionRule> result = new ArrayList<>();
        for (ExclusionRule e : exclusionRules) {
            if ("*".equals(e.adrgCode()) || e.adrgCode().equalsIgnoreCase(adrgCode)) {
                result.add(e);
            }
        }
        return result;
    }

    /** 主诊断编码 → MDC 规则（最长模式优先，同长度按 priority）。 */
    public Optional<MdcRule> resolveMdc(String code) {
        String c = normalize(code);
        MdcRule best = null;
        int bestScore = -1;
        for (MdcRule rule : mdcRules) {
            if (patternMatches(rule.pattern(), c)) {
                int score = specificity(rule.pattern());
                if (score > bestScore || (score == bestScore && best != null && rule.priority() < best.priority())) {
                    best = rule;
                    bestScore = score;
                }
            }
        }
        return Optional.ofNullable(best);
    }

    /** 手术编码 → 资源规则（最长前缀优先）。 */
    public Optional<ProcRule> resolveProc(String code) {
        String c = normalize(code);
        ProcRule best = null;
        int bestScore = -1;
        for (ProcRule rule : procRules) {
            if (patternMatches(rule.pattern(), c)) {
                int score = specificity(rule.pattern());
                if (score > bestScore) {
                    best = rule;
                    bestScore = score;
                }
            }
        }
        return Optional.ofNullable(best);
    }

    /** 其他诊断编码 → CC/MCC 规则（最长前缀优先）。 */
    public Optional<CcRule> resolveCc(String code) {
        String c = normalize(code);
        CcRule best = null;
        int bestScore = -1;
        for (CcRule rule : ccRules) {
            if (patternMatches(rule.pattern(), c)) {
                int score = specificity(rule.pattern());
                if (score > bestScore) {
                    best = rule;
                    bestScore = score;
                }
            }
        }
        return Optional.ofNullable(best);
    }

    /**
     * 在候选 ADRG 中找与编码最匹配的一条：取命中模式特异性最高者，
     * 同分时保持表内顺序（由调用方传入有序列表）。
     */
    public AdrgMatch bestAdrgMatch(List<AdrgRule> candidates, String code, boolean byProcedure) {
        String c = normalize(code);
        AdrgRule best = null;
        String matchedPattern = null;
        int bestScore = -1;
        for (AdrgRule adrg : candidates) {
            List<String> patterns = byProcedure ? adrg.procPatterns() : adrg.dxPatterns();
            for (String pattern : patterns) {
                if (patternMatches(pattern, c)) {
                    int score = specificity(pattern);
                    if (score > bestScore) {
                        best = adrg;
                        matchedPattern = pattern;
                        bestScore = score;
                    }
                }
            }
        }
        return best == null ? null : new AdrgMatch(best, matchedPattern);
    }

    public record AdrgMatch(AdrgRule adrg, String matchedPattern) {
    }

    public int tableCountsSummary() {
        return mdcRules.size() + ccRules.size() + procRules.size() + adrgRules.size() + exclusionRules.size();
    }

    // ---------------- 编码匹配 ----------------

    /** 编码规范化：去空白、大写。 */
    public static String normalize(String code) {
        return code == null ? "" : code.trim().toUpperCase().replace(" ", "");
    }

    /**
     * 模式匹配：
     * 1) 前缀模式（如 I63、N18.5、51.2）：编码以模式开头即命中（兼容医保版扩展码，如 I63.901）；
     * 2) 区间模式（如 B20-B24、T20-T32、C81-C96）：取编码点号前的核心码做字典序区间比较
     *    （ICD 编码字母+定长数字，字典序与数值序一致）。
     */
    public static boolean patternMatches(String pattern, String code) {
        if (pattern == null || code == null) {
            return false;
        }
        String p = pattern.trim().toUpperCase();
        String c = normalize(code);
        if (p.isEmpty() || c.isEmpty()) {
            return false;
        }
        int dash = p.indexOf('-');
        if (dash > 0 && dash < p.length() - 1) {
            String lo = p.substring(0, dash);
            String hi = p.substring(dash + 1);
            String core = coreCode(c);
            return core.compareTo(lo) >= 0 && core.compareTo(hi) <= 0;
        }
        return c.startsWith(p);
    }

    /** 模式特异性分值：区间模式高于短前缀，长前缀高于短前缀（最长匹配优先）。 */
    public static int specificity(String pattern) {
        String p = pattern.trim().toUpperCase();
        if (p.indexOf('-') > 0) {
            return 100 + p.length();
        }
        return p.length();
    }

    private static String coreCode(String code) {
        int dot = code.indexOf('.');
        return dot < 0 ? code : code.substring(0, dot);
    }

    private static List<String> splitPatterns(String raw) {
        List<String> list = new ArrayList<>();
        if (raw == null || raw.isBlank()) {
            return list;
        }
        for (String p : raw.split(";")) {
            if (!p.isBlank()) {
                list.add(p.trim().toUpperCase());
            }
        }
        return list;
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    private static int parseInt(String s, int def) {
        try {
            return Integer.parseInt(s.trim());
        } catch (Exception e) {
            return def;
        }
    }

    private static double parseDouble(String s, double def) {
        try {
            return Double.parseDouble(s.trim());
        } catch (Exception e) {
            return def;
        }
    }
}

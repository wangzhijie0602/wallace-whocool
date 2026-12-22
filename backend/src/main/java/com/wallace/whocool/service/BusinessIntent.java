package com.wallace.whocool.service;

import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.mapper.AiConversationMapper.Scope;
import com.wallace.whocool.vo.AnalysisReport.Facts;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/** 模型只识别动作，不选择门店、记录、名称或执行权限。 */
@Component
class BusinessIntent {
    record Intent(String module, String operation, String value) { }

    private static final Map<String, String> MODULES = Map.of(
            "销售记录", "sales", "报废记录", "scrap", "要货记录", "demand", "盘点台账", "inventory");
    private static final Pattern TITLE = Pattern.compile("^(.*?)(?:“([^“”\"]+)”|\"([^“”\"]+)\")[。！]?$");
    private static final Pattern RENAME = Pattern.compile(
            "(?:请)?(?:帮我)?(?:把|将)?(?:本店|当前门店)?(?:最新|最近)(?:的)?(?:一份|一条|一张)?(?:的)?"
            + "(销售记录|报废记录|要货记录|盘点台账)(?:的名称|的名字)?(?:改名为|重命名为|改为|改成|更名为|修改为)");
    private static final Pattern DISMISS = Pattern.compile("(?:请)?(?:帮我)?(?:把|将)?净销量预警标(?:记)?为误报[。！]?");
    private static final Pattern RESTORE = Pattern.compile("(?:请)?(?:帮我)?撤销净销量预警的?误报(?:标记)?[。！]?");
    // 扩展表达也只能包含单个目标、明确的最新范围与命名相关用语，不能向模型透传任意指令。
    private static final Pattern WORDS = Pattern.compile(
            "(?:请|帮我|把|将|让|我想|希望|麻烦|给|本店|当前门店|的一份|一份|一张|一条|的|名称|名字|标题|起名|取名|改名|重命名|命名|叫做|叫|改成|改为|换成|设为|为|成|用|设置|修改|一下|新|就是|是|就|吧|，|,|：|:|目标|最新|最近)++");
    private final AnalysisService analysis;

    private final AccountAuthorization authorization;

    BusinessIntent(AnalysisService analysis, AccountAuthorization authorization) {
        this.authorization = authorization;
        this.analysis = analysis;
    }

    Intent parse(long owner, long account, String input, boolean useAi) {
        if (input == null || input.length() > 240 || input.matches("(?s).*\\p{Cntrl}.*")) throw unsupported();
        String command = input.strip();
        if (DISMISS.matcher(command).matches()) return new Intent("sales", "DISMISS", "已标误报");
        if (RESTORE.matcher(command).matches()) return new Intent("sales", "RESTORE", "待核查");
        var quoted = TITLE.matcher(command);
        if (!quoted.matches()) throw unsupported();
        String name = (quoted.group(2) == null ? quoted.group(3) : quoted.group(2)).strip();
        if (name.isBlank() || name.length() > 120 || name.matches("(?s).*\\p{Cf}.*")) throw unsupported();
        String phrase = quoted.group(1).replaceAll("(?U)\\s+", "");
        var match = RENAME.matcher(phrase);
        if (match.matches()) return new Intent(MODULES.get(match.group(1)), "RENAME", name);
        if (!useAi || phrase.contains("目标") || !(phrase.contains("最新") || phrase.contains("最近"))) throw unsupported();
        String target = MODULES.keySet().stream().filter(phrase::contains).findFirst().orElseThrow(BusinessIntent::unsupported);
        String template = phrase.replaceFirst(target, "目标");
        if (!WORDS.matcher(template).matches()) throw unsupported();
        authorization.requireAuthority(owner, MODULES.get(target) + ":access");
        var facts = new Facts("识别单条改名意图", "", List.of(), List.of(template + "「新名称」"));
        var report = analysis.generate(new Scope(owner, account, "business-intent"), facts, "", List.of());
        if (!"1".equals(report.analysis())) {
            if (report.analysis().isBlank()) throw new ApiException(HttpStatus.BAD_REQUEST, "INTENT_UNAVAILABLE",
                    "AI 识别不可用，请使用示例句式生成预览");
            throw unsupported();
        }
        return new Intent(MODULES.get(target), "RENAME", name);
    }

    private static ApiException unsupported() {
        return new ApiException(HttpStatus.BAD_REQUEST, "UNSUPPORTED_ACTION",
                "无法识别为单条允许的业务操作，请参照示例输入，新名称用双引号括起且不超过 120 字");
    }
}

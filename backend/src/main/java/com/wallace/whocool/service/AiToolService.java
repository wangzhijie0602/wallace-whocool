package com.wallace.whocool.service;

import com.wallace.whocool.mapper.AiConversationMapper.Scope;
import com.wallace.whocool.mapper.ManyibaoAccountMapper;
import com.wallace.whocool.vo.AnalysisReport.Facts;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.ai.chat.messages.AssistantMessage.ToolCall;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage.ToolResponse;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;
import tools.jackson.databind.json.JsonMapper;

/** 只允许复核当前记录的统计口径。工具按请求绑定，模型无法选择身份、门店、日期或记录。 */
@Service
public class AiToolService {
    private static final Duration TIMEOUT = Duration.ofSeconds(2);
    private static final Pattern CALL_ID = Pattern.compile("[a-zA-Z0-9_-]{1,128}");
    private static final Pattern EMPTY_INPUT = Pattern.compile("[ \\t\\r\\n]*\\{[ \\t\\r\\n]*}[ \\t\\r\\n]*");
    private static final String SCHEMA = """
            {"type":"object","properties":{},"additionalProperties":false}
            """;
    private final AccountAuthorization authorization;
    private final ManyibaoAccountMapper accounts;
    private final JsonMapper json;

    public AiToolService(AccountAuthorization authorization, ManyibaoAccountMapper accounts, JsonMapper json) {
        this.authorization = authorization;
        this.accounts = accounts;
        this.json = json;
    }

    /** 只注册当前业务的一项工具。复用业务服务生成的已授权快照，不重查原始记录或上游。 */
    ToolCallback bind(Scope scope, Facts facts) {
        var definition = switch (scope.module()) {
            case "material" -> definition("materialCoverage", "复核物料候选和需要人工核对的冲突数量");
            case "recipe" -> definition("recipeCoverage", "复核共享商品库的候选数量和来源范围");
            case "comparison" -> definition("comparisonCoverage", "复核门店样本和可比项数");
            case "work-hours" -> definition("hoursCoverage", "复核考勤范围、缺失天数和未配对人日");
            case "schedule" -> definition("scheduleCoverage", "核查排班草案缺口和休息间隔");
            case "alert" -> definition("alertCoverage", "复核经营预警的历史样本数与比较口径");
            case "forecast" -> definition("forecastCoverage", "复核腌制预测的样本门槛、缺库存和回测口径");
            case "replenishment" -> definition("replenishmentCoverage", "核对配送周期、包装取整和待补充项");
            case "correlation" -> definition("correlationCoverage", "复核销售与库存耗用的可比行、配方缺失和差额方向");
            case "daily" -> definition("dailyCoverage", "核对营业日的已保存模块和缺失模块数量");
            case "inventory" -> definition("inventoryCoverage", "复核当前台账的可计算行数、差异口径与缺失输入");
            case "demand" -> definition("demandCoverage", "复核进货标准数量、可比物料和规格变化");
            case "scrap" -> definition("scrapCoverage", "复核报废审批状态、同期销售覆盖与报废率口径");
            case "sales" -> definition("salesCoverage", "复核销售比较周期、重复与重叠记录及退货口径");
            case "marinade" -> definition("marinadeCoverage", "复核当前腌制记录的统计天数、日均分母和待核对销售");
            default -> throw new IllegalArgumentException("未知分析业务");
        };
        return new ToolCallback() {
            @Override
            public ToolDefinition getToolDefinition() {
                return definition;
            }

            @Override
            public String call(String input) {
                // 不接受额外字段、尾随 JSON 或自由文本，即使模型忽略了参数声明也不能扩大查询。
                validateInput(input);
                authorization.requireAuthority(scope.owner(), "ai:use");
                if ("comparison".equals(scope.module())) {
                    var rule = OperatingAlertRules.of(facts.metrics().getFirst().label());
                    if (scope.comparisonAccounts().size() < 2 || rule == OperatingAlertRules.DEMAND) {
                        throw new IllegalStateException("无可用对比范围");
                    }
                    for (var permission : rule.permissions) authorization.requireAuthority(scope.owner(), permission);
                    for (long account : scope.comparisonAccounts()) {
                        if (accounts.findView(scope.owner(), account) == null) throw new IllegalStateException("门店不可用");
                    }
                    return json.writeValueAsString(coverage(scope.module(), facts));
                }
                if ("work-hours".equals(scope.module())) {
                    authorization.requireAuthority(scope.owner(), "work-hours:access");
                    if (facts.metrics().stream().anyMatch(m -> "排班人日".equals(m.label()))) {
                        authorization.requireAuthority(scope.owner(), "schedules:access");
                    }
                    if (scope.account() != 0) {
                        authorization.requireAuthority(scope.owner(), "sales:access");
                        if (accounts.findView(scope.owner(), scope.account()) == null) throw new IllegalStateException("门店不可用");
                    }
                    return json.writeValueAsString(coverage(scope.module(), facts));
                }
                // 排班归用户所有，不依赖满意堡账号。
                if ("schedule".equals(scope.module())) {
                    authorization.requireAuthority(scope.owner(), "schedules:access");
                    return json.writeValueAsString(coverage(scope.module(), facts));
                }
                // 共享货物资料没有门店归属，仅凭当前用户的资料管理和 AI 权限复核。
                if ("recipe".equals(scope.module()) || "material".equals(scope.module())) {
                    authorization.requireAuthority(scope.owner(), "catalog:manage");
                    return json.writeValueAsString(coverage(scope.module(), facts));
                }
                if ("alert".equals(scope.module())) {
                    var rule = OperatingAlertRules.of(facts.metrics().getFirst().label());
                    for (var permission : rule.permissions) authorization.requireAuthority(scope.owner(), permission);
                } else if ("forecast".equals(scope.module())) {
                    authorization.requireAuthority(scope.owner(), "marinade:access");
                } else if ("replenishment".equals(scope.module())) {
                    authorization.requireAuthority(scope.owner(), "demand:access");
                    authorization.requireAuthority(scope.owner(), "sales:access");
                } else if ("correlation".equals(scope.module())) {
                    authorization.requireAuthority(scope.owner(), "inventory:access");
                    authorization.requireAuthority(scope.owner(), "sales:access");
                } else if ("daily".equals(scope.module())) {
                    // 复核已授权模块，不披露未授权业务是否有数据。
                    for (var metric : facts.metrics()) {
                        if (!DailyReportService.MODULES.contains(metric.label())) throw new IllegalArgumentException("日报模块无效");
                        authorization.requireAuthority(scope.owner(), metric.label() + ":access");
                    }
                } else {
                    authorization.requireAuthority(scope.owner(), scope.module() + ":access");
                }
                if ("scrap".equals(scope.module()) && ScrapAnalysis.usesSales(facts)) {
                    authorization.requireAuthority(scope.owner(), "sales:access");
                }
                if (accounts.findView(scope.owner(), scope.account()) == null) {
                    throw new IllegalStateException("门店不可用");
                }
                return json.writeValueAsString(coverage(scope.module(), facts));
            }
        };
    }

    private static ToolDefinition definition(String name, String description) {
        return ToolDefinition.builder().name(name).description(description).inputSchema(SCHEMA).build();
    }

    private static void validateInput(String input) {
        if (input == null || input.length() > 64 || !EMPTY_INPUT.matcher(input).matches()) {
            throw new IllegalArgumentException("工具参数无效");
        }
    }

    /** 在模型计量结束前拒绝非法工具请求。第二轮不再有可用工具。 */
    static void validate(ToolCallback callback, ToolCall call) {
        if (callback == null || !callback.getToolDefinition().name().equals(call.name())
                || !"function".equals(call.type()) || call.id() == null || !CALL_ID.matcher(call.id()).matches()) {
            throw new IllegalArgumentException("工具请求无效");
        }
        validateInput(call.arguments());
    }

    /** 仅接收单个白名单调用。停止或超时后不把迟到结果发送给模型。 */
    static ToolResponseMessage execute(ToolCallback callback, ToolCall call, Mono<Void> stopped) {
        validate(callback, call);
        String result = Mono.fromCallable(() -> callback.call(call.arguments()))
                .subscribeOn(Schedulers.boundedElastic()).timeout(TIMEOUT).takeUntilOther(stopped)
                .blockOptional().orElseThrow(() -> new IllegalStateException("工具调用已停止"));
        return ToolResponseMessage.builder().responses(List.of(new ToolResponse(call.id(), call.name(), result))).build();
    }

    // 仅读取服务端生成的固定指标。业务名称、明细文本与历史回答均不参与工具选择或结果拼接。
    private static Coverage coverage(String module, Facts facts) {
        if ("material".equals(module)) {
            return new Coverage("共享物料库", facts.period(), "编码、正式配送别名和规格优先，名称相似仅供参考，必须人工选择",
                    Map.of("候选数", metric(facts, "候选数")), Map.of("风险候选", metric(facts, "风险候选")));
        }
        if ("recipe".equals(module)) {
            return new Coverage("共享商品库", facts.period(), "仅取名称相似且配方有完整单位和正用量的商品，必须人工复核",
                    Map.of("参考商品", metric(facts, "参考商品")), Map.of("目标已有条目", 0));
        }
        if ("comparison".equals(module)) {
            return new Coverage("门店对比", facts.period(), "按同一期间和单位比较，缺项不计零",
                    Map.of("可比项数", metric(facts, "可比项数"), "所选门店", facts.metrics().getFirst().value()),
                    Map.of("无有效样本门店", metric(facts, "无有效样本门店")));
        }
        if ("work-hours".equals(module)) {
            return new Coverage("工时记录", facts.period(), "跨夜按考勤日期，配对工时不使用计薪取整",
                    Map.of("考勤天数", metric(facts, "考勤天数")), Map.of("缺记录天数", metric(facts, "缺记录天数"),
                            "未配对人日", metric(facts, "未配对人日")));
        }
        if ("schedule".equals(module)) {
            return new Coverage("本人排班", facts.period(), "仅补空位，已有班次和休息日保留",
                    Map.of("班间休息分钟", metric(facts, "班间休息分钟")), Map.of("缺口", metric(facts, "缺口")));
        }
        if ("alert".equals(module)) {
            return new Coverage("经营预警", facts.period(), "本期不计入历史中位数，至少三份可比历史",
                    Map.of("历史样本", facts.metrics().getFirst().value()), Map.of());
        }
        if ("forecast".equals(module)) {
            return new Coverage("腌制记录结束日次日", facts.period(), "近7天至少5天，同星期至少3周。仅用回测日前的数据比较平均绝对误差",
                    Map.of("品类数", metric(facts, "品类数")), Map.of("样本不足", metric(facts, "样本不足"),
                            "库存未知", metric(facts, "库存未知"), "待核对日", metric(facts, "待核对日")));
        }
        if ("replenishment".equals(module)) {
            return new Coverage("所选销售与手填数量", facts.period(), "周期消耗加安全库存减现存和在途，正缺口按包装向上取整",
                    Map.of("配送周期天数", metric(facts, "配送周期天数"), "建议补货", metric(facts, "建议补货")),
                    Map.of("缺输入", metric(facts, "缺输入"), "需复核", metric(facts, "需复核")));
        }
        if ("correlation".equals(module)) {
            return new Coverage("同店台账和整月销售", facts.period(), "差额为库存推算耗用减理论耗用，已处理调拨、调整和报废",
                    Map.of("可比行", metric(facts, "可比行"), "推算偏高", metric(facts, "推算偏高"),
                            "推算偏低", metric(facts, "推算偏低")),
                    Map.of("未比较行", metric(facts, "未比较行"), "配方待核行", metric(facts, "配方待核行")));
        }
        if ("daily".equals(module)) {
            int available = (int) facts.metrics().stream().filter(m -> m.value() == 1).count();
            return new Coverage("已保存单日记录", facts.period(), "每个有权限的模块仅使用同店当日最新单日记录",
                    Map.of("可用模块", available), Map.of("缺少记录", facts.metrics().size() - available));
        }
        if ("inventory".equals(module)) {
            int rows = metric(facts, "物料行数");
            int missing = metric(facts, "无法计算");
            return new Coverage("已保存盘点台账", facts.period(), "调整后差异 N 已计入报废与调整，缺少输入不按零计算",
                    Map.of("物料行数", rows, "可计算行数", rows - missing), Map.of("无法计算行数", missing));
        }
        if ("demand".equals(module)) {
            return new Coverage("已保存要货记录", facts.period(), "同店等长且不重叠，按保存时的标准数量比较",
                    Map.of("本期货单", metric(facts, "本期货单"), "可比物料", metric(facts, "可比物料")),
                    Map.of("规格变化", metric(facts, "规格变化"), "未匹配项", metric(facts, "未匹配项")));
        }
        if ("scrap".equals(module)) {
            return new Coverage("已保存报废快照", facts.period(), "仅所选已通过报废量除以同期销售折算的同物料同单位耗用",
                    Map.of("所选单据", metric(facts, "所选单据"), "已通过单据", metric(facts, "已通过单据"),
                            "同期销售记录", metric(facts, "同期销售记录"), "异常高值组", metric(facts, "异常高值组")),
                    Map.of());
        }
        if ("sales".equals(module)) {
            return new Coverage("已保存销售记录", facts.period(), "本期取选定记录，前一等长基期取同段最新记录，净销量含退货",
                    Map.of("每期天数", metric(facts, "每期天数"), "基期记录数", metric(facts, "基期记录数"),
                            "本期退货行", metric(facts, "本期退货行"), "本期零值行", metric(facts, "本期零值行")),
                    Map.of("同段重复记录", metric(facts, "同段重复记录"), "其他重叠记录", metric(facts, "其他重叠记录")));
        }
        int days = metric(facts, "有销售天数");
        int missing = metric(facts, "无销售天数");
        return new Coverage("已保存逐日销售与当前配方", facts.period(), "理论消耗日均仅计有销售日期，保留零值与负值",
                Map.of("期间天数", days + missing, "日均分母天数", days),
                Map.of("无销售天数", missing, "待核对销售", metric(facts, "待核对销售")));
    }

    private static int metric(Facts facts, String label) {
        return facts.metrics().stream().filter(metric -> label.equals(metric.label()))
                .findFirst().orElseThrow(() -> new IllegalStateException("缺少统计指标")).value();
    }

    private record Coverage(String source, String period, String definition,
            Map<String, Integer> metrics, Map<String, Integer> missing) { }
}

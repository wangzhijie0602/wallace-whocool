package com.wallace.whocool.controller;

import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.security.SessionPrincipal;
import com.wallace.whocool.service.AiConversationService.Pending;
import com.wallace.whocool.service.AiConversationService;
import com.wallace.whocool.service.AiStreamService;
import com.wallace.whocool.service.DemandRecordService;
import com.wallace.whocool.service.InventoryService;
import com.wallace.whocool.service.InventorySalesAnalysis;
import com.wallace.whocool.service.MarinadeService;
import com.wallace.whocool.service.SalesRecordService;
import com.wallace.whocool.service.ScrapRecordService;
import com.wallace.whocool.vo.AnalysisReport;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** 路径规则校验业务权限，方法安全再校验 AI 权限。本地降级也需授权，避免按配置绕过检查。 */
@RestController
@PreAuthorize("hasAuthority('ai:use')")
@RequestMapping("/manyibao-accounts/{accountId}")
public class AnalysisController {
    private static final String CORRELATION_ACCESS = "hasAuthority('ai:use') and hasAuthority('inventory:access')"
            + " and hasAuthority('sales:access')";
    private final InventorySalesAnalysis correlation;
    private final InventoryService inventory;
    private final DemandRecordService demand;
    private final ScrapRecordService scrap;
    private final SalesRecordService sales;
    private final MarinadeService marinade;
    private final AiConversationService analysis;
    private final AiStreamService streams;

    public AnalysisController(InventoryService inventory, MarinadeService marinade, AiConversationService analysis,
            SalesRecordService sales, ScrapRecordService scrap, DemandRecordService demand, AiStreamService streams,
            InventorySalesAnalysis correlation) {
        this.correlation = correlation;
        this.demand = demand;
        this.scrap = scrap;
        this.sales = sales;
        this.streams = streams;
        this.inventory = inventory;
        this.marinade = marinade;
        this.analysis = analysis;
    }

    /** 分析当前用户在同店已保存的本期及前两个月台账，传入会话标识时续问，过期版本返回 409。 */
    @PostMapping("/inventory/ledgers/{id}/analysis")
    public ResponseEntity<AnalysisReport> inventory(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable @Positive long accountId, @PathVariable @Pattern(regexp = "[a-f0-9-]{36}") String id,
            @RequestParam @PositiveOrZero long version,
            @RequestParam(required = false) UUID conversationId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(analysis.generate(prepareInventory(user.id(), accountId, id, version, conversationId)));
    }

    /** 盘点流式分析。建立事件流前完成归属和版本检查，校验失败仍返回普通 HTTP 错误。 */
    @PostMapping("/inventory/ledgers/{id}/analysis/stream")
    public ResponseEntity<SseEmitter> inventoryStream(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable @Positive long accountId, @PathVariable @Pattern(regexp = "[a-f0-9-]{36}") String id,
            @RequestParam @PositiveOrZero long version,
            @RequestParam(required = false) UUID conversationId) {
        return stream(prepareInventory(user.id(), accountId, id, version, conversationId));
    }

    private Pending prepareInventory(long owner, long accountId, String id, long version, UUID conversationId) {
        var ledger = inventory.analysisSnapshot(owner, accountId, id);
        checkVersion(ledger.current().version(), version);
        return analysis.inventory(owner, ledger, conversationId);
    }

    /** 按台账所属月份匹配销售原件。两个业务权限都必须具备，过期版本返回 409。 */
    @PostMapping("/inventory/ledgers/{id}/correlation/analysis")
    @PreAuthorize(CORRELATION_ACCESS)
    public ResponseEntity<AnalysisReport> correlation(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable @Positive long accountId, @PathVariable @Pattern(regexp = "[a-f0-9-]{36}") String id,
            @RequestParam @PositiveOrZero long version, @RequestParam(required = false) UUID conversationId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(analysis.generate(prepareCorrelation(user.id(), accountId, id, version, conversationId)));
    }

    /** 关联分析流式请求在建流前核验两项业务权限、归属和版本。 */
    @PostMapping("/inventory/ledgers/{id}/correlation/analysis/stream")
    @PreAuthorize(CORRELATION_ACCESS)
    public ResponseEntity<SseEmitter> correlationStream(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable @Positive long accountId, @PathVariable @Pattern(regexp = "[a-f0-9-]{36}") String id,
            @RequestParam @PositiveOrZero long version, @RequestParam(required = false) UUID conversationId) {
        return stream(prepareCorrelation(user.id(), accountId, id, version, conversationId));
    }

    private Pending prepareCorrelation(long owner, long accountId, String id, long version, UUID conversationId) {
        var snapshot = correlation.snapshot(owner, accountId, id);
        checkVersion(snapshot.version(), version);
        return analysis.correlation(owner, accountId, snapshot, conversationId);
    }

    /** 只分析已保存进货快照，缺少基期时只展示本期。 */
    @PostMapping("/demand/records/{id}/analysis")
    public ResponseEntity<AnalysisReport> demand(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable @Positive long accountId, @PathVariable @Positive long id,
            @RequestParam @PositiveOrZero long version, @RequestParam(required = false) UUID conversationId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(analysis.generate(prepareDemand(user.id(), accountId, id, version, conversationId)));
    }

    /** 进货流式分析，建流前检查归属和版本。 */
    @PostMapping("/demand/records/{id}/analysis/stream")
    public ResponseEntity<SseEmitter> demandStream(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable @Positive long accountId, @PathVariable @Positive long id,
            @RequestParam @PositiveOrZero long version, @RequestParam(required = false) UUID conversationId) {
        return stream(prepareDemand(user.id(), accountId, id, version, conversationId));
    }

    private Pending prepareDemand(long owner, long account, long id, long version, UUID conversationId) {
        var snapshot = demand.analysisSnapshot(owner, account, id);
        checkVersion(snapshot.version(), version);
        return analysis.demand(owner, account, snapshot, conversationId);
    }

    /** 只分析已保存报废快照，缺少同期销售时保留分组统计。 */
    @PostMapping("/scrap/records/{id}/analysis")
    public ResponseEntity<AnalysisReport> scrap(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable @Positive long accountId, @PathVariable @Positive long id,
            @RequestParam @PositiveOrZero long version, @RequestParam(required = false) UUID conversationId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(analysis.generate(prepareScrap(user.id(), accountId, id, version, conversationId)));
    }

    /** 报废流式分析，建流前检查归属和版本。 */
    @PostMapping("/scrap/records/{id}/analysis/stream")
    public ResponseEntity<SseEmitter> scrapStream(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable @Positive long accountId, @PathVariable @Positive long id,
            @RequestParam @PositiveOrZero long version, @RequestParam(required = false) UUID conversationId) {
        return stream(prepareScrap(user.id(), accountId, id, version, conversationId));
    }

    private Pending prepareScrap(long owner, long account, long id, long version, UUID conversationId) {
        var snapshot = scrap.analysisSnapshot(owner, account, id);
        checkVersion(snapshot.version(), version);
        return analysis.scrap(owner, account, snapshot, conversationId);
    }

    /** 比较本期和紧邻等长基期，缺少完整基期时只返回本期统计和补取提示。 */
    @PostMapping("/sales/{id}/analysis")
    public ResponseEntity<AnalysisReport> sales(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable @Positive long accountId, @PathVariable @Pattern(regexp = "[a-f0-9-]{36}") String id,
            @RequestParam @PositiveOrZero long version, @RequestParam(required = false) UUID conversationId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(analysis.generate(prepareSales(user.id(), accountId, id, version, conversationId)));
    }

    /** 销售流式分析，建流前校验归属和本期版本，版本过期返回 409。 */
    @PostMapping("/sales/{id}/analysis/stream")
    public ResponseEntity<SseEmitter> salesStream(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable @Positive long accountId, @PathVariable @Pattern(regexp = "[a-f0-9-]{36}") String id,
            @RequestParam @PositiveOrZero long version, @RequestParam(required = false) UUID conversationId) {
        return stream(prepareSales(user.id(), accountId, id, version, conversationId));
    }

    private Pending prepareSales(long owner, long account, String id, long version, UUID conversationId) {
        var snapshot = sales.analysisSnapshot(owner, account, id);
        checkVersion(snapshot.version(), version);
        return analysis.sales(owner, account, snapshot, conversationId);
    }

    /** 仅读取已保存的逐日销售并按当前配方重算，传入会话标识时续问，不拉取上游数据。 */
    @PostMapping("/sales/marinade/{id}/analysis")
    public ResponseEntity<AnalysisReport> marinade(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable @Positive long accountId, @PathVariable UUID id, @RequestParam @PositiveOrZero long version,
            @RequestParam(required = false) UUID conversationId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(analysis.generate(prepareMarinade(user.id(), accountId, id, version, conversationId)));
    }

    /** 腌制流式分析。建立事件流前完成归属和版本检查，校验失败仍返回普通 HTTP 错误。 */
    @PostMapping("/sales/marinade/{id}/analysis/stream")
    public ResponseEntity<SseEmitter> marinadeStream(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable @Positive long accountId, @PathVariable UUID id, @RequestParam @PositiveOrZero long version,
            @RequestParam(required = false) UUID conversationId) {
        return stream(prepareMarinade(user.id(), accountId, id, version, conversationId));
    }

    private Pending prepareMarinade(long owner, long accountId, UUID id, long version, UUID conversationId) {
        var saved = marinade.get(owner, accountId, id);
        checkVersion(saved.record().version(), version);
        return analysis.marinade(owner, accountId, saved, conversationId);
    }

    private ResponseEntity<SseEmitter> stream(Pending pending) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header("X-Accel-Buffering", "no")
                .contentType(MediaType.TEXT_EVENT_STREAM).body(streams.open(pending));
    }

    private void checkVersion(long actual, long requested) {
        if (actual != requested) {
            throw new ApiException(HttpStatus.CONFLICT, "ANALYSIS_STALE", "记录已更新，请重新打开后分析。");
        }
    }
}

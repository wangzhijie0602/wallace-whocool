package com.wallace.whocool.controller;

import com.wallace.whocool.dto.SaveInventoryLedgerRequest;
import com.wallace.whocool.dto.RenameInventoryLedgerRequest;
import com.wallace.whocool.security.SessionPrincipal;
import com.wallace.whocool.service.BackgroundTaskService;
import com.wallace.whocool.service.BackgroundTaskService.Kind;
import com.wallace.whocool.service.InventoryService;
import com.wallace.whocool.vo.InventoryModels;
import com.wallace.whocool.vo.PageView;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/manyibao-accounts/{accountId}/inventory")
public class InventoryController {
    private final InventoryService inventory;
    private final BackgroundTaskService tasks;
    public InventoryController(InventoryService inventory, BackgroundTaskService tasks) {
        this.inventory = inventory;
        this.tasks = tasks;
    }
    @GetMapping
    public PageView<InventoryModels.Document> list(@AuthenticationPrincipal SessionPrincipal user, @PathVariable @Positive long accountId,
            @RequestParam(defaultValue="1") @Min(1) int page, @RequestParam(defaultValue="20") @Min(1) @Max(100) int size) {
        return inventory.documents(user.id(), accountId, page, size);
    }
    @PostMapping("/sync")
    public List<InventoryModels.Document> sync(@AuthenticationPrincipal SessionPrincipal user, @PathVariable @Positive long accountId) {
        return inventory.synchronize(user.id(), accountId);
    }
    @PostMapping("/query")
    public PageView<InventoryModels.Document> query(@AuthenticationPrincipal SessionPrincipal user, @PathVariable @Positive long accountId,
            @RequestParam(defaultValue="1") @Min(1) int page) { return inventory.query(user.id(),accountId,page); }
    @GetMapping("/{documentId}")
    public ResponseEntity<InventoryModels.Snapshot> detail(@AuthenticationPrincipal SessionPrincipal user, @PathVariable @Positive long accountId,
            @PathVariable @Positive long documentId) {
        var snapshot = inventory.detail(user.id(), accountId, documentId);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .header(BackgroundTaskService.RECEIPT_HEADER, tasks.inventoryReceipt(user.id(), accountId, documentId, snapshot))
            .body(snapshot);
    }
    @PostMapping("/{documentId}/fetch")
    public InventoryModels.Snapshot fetch(@AuthenticationPrincipal SessionPrincipal user, @PathVariable @Positive long accountId,
            @PathVariable @Positive long documentId) { return inventory.fetchDetail(user.id(), accountId, documentId); }

    @PostMapping(value="/query", headers="Prefer=respond-async")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public BackgroundTaskService.Accepted backgroundPage(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable @Positive long accountId, @RequestParam(defaultValue="1") @Min(1) int page) {
        return tasks.submit(user.id(), accountId, Kind.INVENTORY_PAGE, page);
    }

    @PostMapping(value="/sync", headers="Prefer=respond-async")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public BackgroundTaskService.Accepted backgroundSync(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable @Positive long accountId) {
        return tasks.submit(user.id(), accountId, Kind.INVENTORY_SYNC, null);
    }

    @PostMapping(value="/{documentId}/fetch", headers="Prefer=respond-async")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public BackgroundTaskService.Accepted backgroundDetail(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable @Positive long accountId, @PathVariable @Positive long documentId) {
        return tasks.submit(user.id(), accountId, Kind.INVENTORY_DETAIL, documentId);
    }
    /** 在保留台账响应体的同时，通过回执头返回该台账对应的消息 ID。 */
    @PostMapping("/{documentId}/ledgers")
    public ResponseEntity<InventoryModels.Ledger> create(@AuthenticationPrincipal SessionPrincipal user, @PathVariable @Positive long accountId,
            @PathVariable @Positive long documentId, @RequestParam(required = false) UUID taskId) {
        var created = inventory.createLedgerWithNotice(user.id(), accountId, documentId, taskId);
        return ResponseEntity.status(HttpStatus.CREATED)
                .header(BackgroundTaskService.RECEIPT_HEADER, created.noticeId())
                .body(created.ledger());
    }
    @GetMapping("/ledgers")
    public PageView<InventoryModels.LedgerSummary> ledgers(@AuthenticationPrincipal SessionPrincipal user, @PathVariable @Positive long accountId,
            @RequestParam(defaultValue="1") @Min(1) int page, @RequestParam(defaultValue="10") @Min(1) @Max(100) int size) {
        return inventory.ledgers(user.id(), accountId, page, size);
    }
    @GetMapping("/ledgers/{id}")
    public InventoryModels.Ledger ledger(@AuthenticationPrincipal SessionPrincipal user, @PathVariable @Positive long accountId,
            @PathVariable @Pattern(regexp="[a-f0-9-]{36}") String id) { return inventory.ledger(user.id(), accountId, id); }
    @PatchMapping("/ledgers/{id}/name")
    public InventoryModels.LedgerSummary rename(@AuthenticationPrincipal SessionPrincipal user, @PathVariable @Positive long accountId,
            @PathVariable @Pattern(regexp="[a-f0-9-]{36}") String id, @Valid @RequestBody RenameInventoryLedgerRequest body) {
        return inventory.rename(user.id(), accountId, id, body);
    }
    @PutMapping("/ledgers/{id}")
    public InventoryModels.Ledger save(@AuthenticationPrincipal SessionPrincipal user, @PathVariable @Positive long accountId,
            @PathVariable @Pattern(regexp="[a-f0-9-]{36}") String id, @Valid @RequestBody SaveInventoryLedgerRequest body) {
        return inventory.save(user.id(), accountId, id, body);
    }
    @DeleteMapping("/ledgers/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal SessionPrincipal user,@PathVariable @Positive long accountId,
            @PathVariable @Pattern(regexp="[a-f0-9-]{36}") String id,@RequestParam @Min(0) long version) {
        inventory.deleteLedger(user.id(),accountId,id,version);
    }
}

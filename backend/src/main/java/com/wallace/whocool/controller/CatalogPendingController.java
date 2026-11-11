package com.wallace.whocool.controller;

import com.wallace.whocool.security.SessionPrincipal;
import com.wallace.whocool.service.CatalogAdministrationService;
import com.wallace.whocool.service.CatalogPendingService;
import jakarta.validation.constraints.Positive;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/admin/catalog/pending")
@PreAuthorize("hasAuthority('catalog:manage')")
public class CatalogPendingController {
    private final CatalogPendingService pending;
    public CatalogPendingController(CatalogPendingService pending) {this.pending=pending;}
    @GetMapping
    public CatalogAdministrationService.Page list(@AuthenticationPrincipal SessionPrincipal actor,
            @RequestParam(defaultValue="1") int page,@RequestParam(defaultValue="20") int size,
            @RequestParam(defaultValue="") String query,@RequestParam(defaultValue="") String targetTable) {
        return pending.list(actor.id(),page,size,query,targetTable);
    }
    @PostMapping("/{id}/complete") @ResponseStatus(HttpStatus.NO_CONTENT)
    public void complete(@AuthenticationPrincipal SessionPrincipal actor,@PathVariable @Positive long id,
            @RequestBody CatalogAdministrationService.Mutation request) {pending.complete(actor.id(),id,request);}
}

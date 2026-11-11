package com.wallace.whocool.controller;

import com.wallace.whocool.security.SessionPrincipal;
import com.wallace.whocool.service.CatalogAdministrationService;
import com.wallace.whocool.service.CatalogTables;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/admin/catalog")
@PreAuthorize("hasAuthority('catalog:manage')")
public class CatalogAdministrationController {
    private final CatalogAdministrationService catalog;
    private final com.wallace.whocool.service.CatalogRecipeService recipes;
    public CatalogAdministrationController(CatalogAdministrationService catalog,com.wallace.whocool.service.CatalogRecipeService recipes) { this.catalog=catalog;this.recipes=recipes; }
    @GetMapping("/statuses")
    public List<String> statuses(@AuthenticationPrincipal SessionPrincipal actor) {catalog.tables(actor.id());return CatalogTables.SPECIAL_STATUSES;}
    @GetMapping("/choices/{kind}")
    public List<java.util.Map<String,String>> choices(@AuthenticationPrincipal SessionPrincipal actor,@PathVariable String kind,@RequestParam(defaultValue="") String query) {return recipes.choices(actor.id(),kind,query);}
    @GetMapping("/recipes/{code}")
    public com.wallace.whocool.service.CatalogRecipeService.Snapshot recipe(@AuthenticationPrincipal SessionPrincipal actor,@PathVariable String code) {return recipes.get(actor.id(),code);}
    @PutMapping("/recipes/{code}") @ResponseStatus(HttpStatus.NO_CONTENT)
    public void recipe(@AuthenticationPrincipal SessionPrincipal actor,@PathVariable String code,@RequestBody com.wallace.whocool.service.CatalogRecipeService.Save request) {recipes.replace(actor.id(),code,request);}
    @GetMapping("/tables")
    public List<CatalogTables.Table> tables(@AuthenticationPrincipal SessionPrincipal actor) { return catalog.tables(actor.id()); }
    @GetMapping("/{table}")
    public CatalogAdministrationService.Page list(@AuthenticationPrincipal SessionPrincipal actor, @PathVariable String table,
        @RequestParam(defaultValue="1") int page, @RequestParam(defaultValue="20") int size, @RequestParam(defaultValue="") String query,
        @RequestParam(defaultValue="") String status) {
        return catalog.list(actor.id(),table,page,size,query,status);
    }
    @PostMapping("/{table}") @ResponseStatus(HttpStatus.CREATED)
    public void create(@AuthenticationPrincipal SessionPrincipal actor, @PathVariable String table, @RequestBody CatalogAdministrationService.Mutation request) {
        catalog.create(actor.id(),table,request);
    }
    @PutMapping("/{table}") @ResponseStatus(HttpStatus.NO_CONTENT)
    public void update(@AuthenticationPrincipal SessionPrincipal actor, @PathVariable String table, @RequestBody CatalogAdministrationService.Mutation request) {
        catalog.update(actor.id(),table,request);
    }
    @DeleteMapping("/{table}") @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal SessionPrincipal actor, @PathVariable String table, @RequestBody CatalogAdministrationService.Mutation request) {
        catalog.delete(actor.id(),table,request);
    }
}

package com.wallace.whocool.migration;

import static com.wallace.whocool.migration.BusinessChecks.require;

import com.wallace.whocool.mapper.AccessMapper;
import com.wallace.whocool.mapper.CatalogAdministrationMapper;
import com.wallace.whocool.mapper.CatalogPendingMapper;
import com.wallace.whocool.mapper.CatalogRecipeMapper;
import com.wallace.whocool.mapper.DemandDeliveryPendingMapper;
import com.wallace.whocool.mapper.DemandLedgerMapper;
import com.wallace.whocool.mapper.DemandSupplierMapper;
import com.wallace.whocool.mapper.InventoryMaterialSyncMapper;
import com.wallace.whocool.mapper.MaterialMatchMapper;
import com.wallace.whocool.mapper.UserMapper;
import com.wallace.whocool.service.AccessService;
import com.wallace.whocool.service.AccountAuthorization;
import com.wallace.whocool.service.CatalogAdministrationService;
import com.wallace.whocool.service.CatalogPendingService;
import com.wallace.whocool.service.CatalogRecipeService;
import com.wallace.whocool.service.CatalogTables;
import com.wallace.whocool.service.MaterialMatchService;
import com.wallace.whocool.vo.MaterialMatch;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.session.SqlSession;
import tools.jackson.databind.json.JsonMapper;

/** 复用外层回滚事务中的临时账号和物料，验证从上报到确认的整条路径。 */
final class PendingCatalogCheck {
    private PendingCatalogCheck() {
    }

    static void verify(SqlSession session, String key) {
        var users = session.getMapper(UserMapper.class);
        var access = session.getMapper(AccessMapper.class);
        long actor = users.findByUsername(key).id();
        long role = access.findRoleByCode(key).id();
        access.grantPermission(role, access.findPermissions().stream()
                .filter(permission -> "catalog:manage".equals(permission.code())).findFirst().orElseThrow().id());
        access.assignRole(actor, role);
        var authorization = new AccountAuthorization(new AccessService(users, access), access);
        var catalog = session.getMapper(CatalogAdministrationMapper.class);
        var admin = new CatalogAdministrationService(catalog, authorization,
                new CatalogRecipeService(session.getMapper(CatalogRecipeMapper.class), authorization));
        var pending = session.getMapper(CatalogPendingMapper.class);
        var json = JsonMapper.builder().build();
        var drafts = new CatalogPendingService(pending, admin, json);
        verifyInventorySync(session, key, catalog, json);
        verifySuppliers(session, key, actor, drafts, pending, catalog);
        var matches = new MaterialMatchService(session.getMapper(MaterialMatchMapper.class), pending, drafts, json);
        verifyMatch(session, key, actor, matches, pending);
    }

    private static void verifyInventorySync(SqlSession session, String key, CatalogAdministrationMapper catalog,
            JsonMapper json) {
        var materials = CatalogTables.require("catalog_materials");
        var sync = session.getMapper(InventoryMaterialSyncMapper.class);
        String blank = key + "-blank";
        String conflict = key + "-conflict";
        String fresh = key + "-fresh";
        catalog.create(materials, Map.of("code", blank, "name", "原名", "unit_price", 9));
        String snapshot = json.writeValueAsString(Map.of("rows", List.of(
                Map.of("code", blank, "name", "更新名称", "unit", " 克 "),
                Map.of("code", key, "name", "不能覆盖", "unit", "斤"),
                Map.of("code", conflict, "name", "名称甲", "unit", "个"),
                Map.of("code", conflict, "name", "名称乙", "unit", "个"),
                Map.of("code", fresh, "name", "新物料", "unit", "箱"),
                Map.of("code", fresh, "name", "新物料", "unit", "包"))));
        sync.synchronize(snapshot);
        sync.synchronize(snapshot);
        var filled = catalog.list(materials, blank, "", 1, 0).getFirst();
        require("原名".equals(filled.get("name")) && "克".equals(filled.get("standard_unit"))
                && "2".equals(filled.get("version")) && filled.get("unit_price") == null, "空单位仅补一次并清价");
        require(catalog.count(materials, conflict, "") == 0, "名称冲突不导入");
        var inserted = catalog.list(materials, fresh, "", 1, 0).getFirst();
        require("1".equals(inserted.get("version")) && inserted.get("standard_unit") == null, "单位冲突不猜测");
        require("千克".equals(catalog.list(materials, key, "", 1, 0).getFirst().get("standard_unit")), "保留已有单位");
    }

    private static void verifySuppliers(SqlSession session, String key, long actor, CatalogPendingService drafts,
            CatalogPendingMapper pending, CatalogAdministrationMapper catalog) {
        var suppliers = session.getMapper(DemandSupplierMapper.class);
        require(suppliers.lockPending() == 1, "供应商上报锁");
        String legacy = "001" + key;
        require(suppliers.stage(legacy, "旧货单", "", "测试", "2026-01-01", "01") == 1, "旧单上报");
        require(suppliers.stage(legacy, "旧货单", "重复", "测试", "2026-01-02", "02") == 0, "旧单去重");
        require(pending.count("%" + legacy + "%", "catalog_supplier_materials") == 1, "保留前导零");
        var table = CatalogTables.require("catalog_delivery_suppliers");
        catalog.create(table, Map.of("delivery_code", key, "material_name", "原名", "supplier_name", "原供应商",
                "contact_phone", "  ", "storage_condition", "常温"));
        var batch = List.of(new DemandSupplierMapper.Supplier("店", "2026-01-01", "01", key, "新名"),
                new DemandSupplierMapper.Supplier("店", "2026-01-01", "01", key + "b", "新商品"));
        suppliers.stageDelivery(batch);
        suppliers.stageDelivery(batch);
        var rows = pending.list("%" + key + "%", table.name(), 10, 0);
        require(rows.size() == 2, "批量新建和更新去重");
        var draft = rows.stream().filter(row -> "update".equals(row.action())).findFirst().orElseThrow();
        require("[\"contact_phone\"]".equals(draft.missingFields()), "检测空白字段");
        long id = Long.parseLong(draft.id());
        require("1".equals(pending.lockDraft(id).get("base_version")), "记录供应商基准版本");
        catalog.update(table, Map.of("supplier_name", "后来修改"), Map.of("delivery_code", key), "1");
        drafts.complete(actor, id, new CatalogAdministrationService.Mutation(null,
                Map.of("delivery_code", key, "contact_phone", "123", "supplier_name", "过时提交"), draft.version()));
        var saved = pending.lockSupplier(key);
        require("后来修改".equals(saved.get("supplier_name")) && "123".equals(saved.get("contact_phone"))
                && "3".equals(saved.get("version")), "仅补空字段");
        suppliers.stageDelivery(batch);
        require(pending.count("%" + key + "%", table.name()) == 1, "完整供应商不重复上报");
    }

    private static void verifyMatch(SqlSession session, String key, long actor, MaterialMatchService matches,
            CatalogPendingMapper pending) {
        var delivery = session.getMapper(DemandDeliveryPendingMapper.class);
        require(delivery.lockPending() == 1, "规格上报锁");
        require(delivery.stage(key, "测试物料", null, "袋") == 0, "正式规格去重");
        require(delivery.stage(key, "测试物料", null, "箱") == 1, "同编码新增单位");
        require(delivery.stage(key, "重复", "重复", "箱") == 0, "重复草稿不重写");
        var draft = pending.list("%" + key + "%", "catalog_delivery_options", 1, 0).getFirst();
        long id = Long.parseLong(draft.id());
        var preview = matches.preview(id);
        require(key.equals(preview.draft().materialCode()) && preview.draft().specification().isEmpty()
                && "千克".equals(preview.draft().conversionUnit()), "单一物料预填与 JSON 空值");
        matches.confirm(actor, id, new MaterialMatch.Choice(preview.fingerprint(), key, "1.25", "千克", true));
        require(pending.lockDraft(id) == null && delivery.stage(key, "测试物料", null, "箱") == 0, "确认后草稿转正");
        require(matches.recent().stream().anyMatch(row -> key.equals(row.deliveryCode())
                && "1.25".equals(row.factor())), "确认历史与换算精度");
        var catalog = session.getMapper(CatalogAdministrationMapper.class);
        catalog.create(CatalogTables.require("catalog_delivery_options"), Map.of("delivery_code", key,
                "delivery_name", "多物料", "material_code", key + "-blank", "delivery_unit", "包",
                "conversion_factor", 1, "conversion_unit", "克"));
        require(delivery.stage(key, "多物料", null, "套") == 1, "新增多物料规格草稿");
        long ambiguous = Long.parseLong(pending.list("%" + key + "%", "catalog_delivery_options", 1, 0)
                .getFirst().id());
        var unknown = session.getMapper(MaterialMatchMapper.class).draft(ambiguous);
        require(unknown.materialCode().isEmpty() && unknown.conversionUnit().isEmpty(), "多物料不自动预填");
        require(session.getMapper(DemandLedgerMapper.class).options().stream()
                .filter(item -> key.equals(item.code())).count() == 3, "一个编码保留三种正式单位");
    }
}

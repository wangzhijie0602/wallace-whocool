package com.wallace.whocool.service;

import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.vo.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 网络响应和数据库原始缓存使用相同的纯解析器；不执行认证、网络或写入。 */
@Component
public class ManyibaoResponseParser {
    private final JsonMapper json;
    public ManyibaoResponseParser(JsonMapper json) {
        this.json=json.rebuild().enable(tools.jackson.databind.cfg.JsonNodeFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .disable(tools.jackson.databind.cfg.JsonNodeFeature.STRIP_TRAILING_BIGDECIMAL_ZEROES).build();
    }
    private JsonNode reply(String raw) {
        try {
            var root=json.readTree(raw);
            if(!root.isObject() || !"200".equals(root.path("code").asString(""))) throw malformed();
            return root;
        } catch(RuntimeException error) { throw malformed(); }
    }
    public InventoryModels.Snapshot inventory(String raw,String storeId,String remoteId) {
        JsonNode result=reply(raw);
        JsonNode data = result.path("data"), info = data.path("info"), rows = data.path("list");
        if (!info.isObject() || !rows.isArray() || rows.isEmpty() || rows.size() > 2000) throw malformed();
        var summary = inventorySummary(info, storeId, true, raw);
        if (!remoteId.equals(summary.remoteId())) throw malformed();
        List<InventoryModels.Material> materials = new ArrayList<>();
        int index = 0;
        for (JsonNode row : rows) {
            if (!row.isObject() || !row.has("factQty")) throw malformed();
            String unit = text(row, "unitName", 128, false);
            if (unit.isEmpty()) unit = text(row, "minUnitName", 128, false);
            materials.add(new InventoryModels.Material(index++, text(row, "materialNum", 128, false),
                    text(row, "materialName", 256, true), unit, number(row.get("factQty")),
                    number(row.get("theryQty")), number(row.get("adjustedQty")), number(row.get("accQty"))));
        }
        return new InventoryModels.Snapshot(summary, materials,raw);
    }

    public List<DemandModels.Detail> demand(String raw,DemandModels.Delivery requested) {
        var merges=reply(raw).path("data").path("mergeInfoList");
        return demand(raw,requested,!requested.usesMergedDetails() || !merges.isArray() || merges.isEmpty());
    }
    public List<DemandModels.Detail> demand(String raw,DemandModels.Delivery requested,boolean single) {
        JsonNode data=reply(raw).path("data");
        try {
            JsonNode info=data.path("info"), rows=data.path("list"), merges=data.path("mergeInfoList");
            if (!info.isObject() || !rows.isArray() || rows.isEmpty() || rows.size()>20000
                    || (!merges.isMissingNode() && !merges.isArray()) || merges.size()>2000) throw malformedDemand();
            String store=text(info,"storeId",32,true), name=text(info,"storeName",256,true);
            String upBill=text(info,"upBillNo",128,false), billNo=text(info,"billNo",128,true);
            LocalDate day=LocalDate.parse(text(info,"deliverDate",64,true).substring(0,10));
            String supplier=text(info,"supplierId",128,false), supplierName=text(info,"supplierName",256,false);
            String billType=text(info,"billType",128,false);
            if (billType.isEmpty()) billType=requested.billType();
            String orderNo=upBill.isEmpty()?billNo:upBill, expectedOrder=requested.upBillNo().isEmpty()?requested.billNo():requested.upBillNo();
            if (!store.equals(requested.storeId()) || !name.equals(requested.storeName())
                    || !day.equals(requested.deliverDate()) || !orderNo.equals(expectedOrder)
                    || !supplier.equals(requested.supplierId()) || !supplierName.equals(requested.supplierName())) throw malformedDemand();
            Map<String,DemandModels.Delivery> children=new LinkedHashMap<>();
            Map<String,String> billIds=new HashMap<>();
            if (single) {
                String id=text(info,"id",32,true);
                if (!id.equals(requested.id()) || !billNo.equals(requested.billNo())) throw malformedDemand();
                children.put(id,new DemandModels.Delivery(id,store,name,billNo,upBill,day,supplier,supplierName,billType));
                billIds.put(billNo,id);
            } else {
                if (!merges.isArray() || merges.isEmpty()) throw malformedDemand();
                for (JsonNode child:merges) {
                    String id=text(child,"id",32,true), childBill=text(child,"originVoucherNo",128,false);
                    if (childBill.isEmpty()) childBill=text(child,"billNo",128,true);
                    String childSupplier=text(child,"supplierName",256,false), childType=text(child,"billType",128,false);
                    if (!id.matches("[0-9]{1,32}") || children.containsKey(id) || billIds.containsKey(childBill)
                            || (!childSupplier.isEmpty() && !childSupplier.equals(supplierName))) throw malformedDemand();
                    children.put(id,new DemandModels.Delivery(id,store,name,childBill,upBill,day,supplier,supplierName,childType.isEmpty()?billType:childType));
                    billIds.put(childBill,id);
                }
            }
            if (!children.containsKey(requested.id()) || !children.get(requested.id()).billNo().equals(requested.billNo())) throw malformedDemand();
            Map<String,Map<String,DemandModels.Line>> lines=new LinkedHashMap<>();
            for (JsonNode row:rows) {
                if (!row.isObject()) throw malformedDemand();
                String childId=text(row,"billId",32,false), rowBill=text(row,"billNo",128,false);
                if (single) {
                    if ((!childId.isEmpty() && !childId.equals(requested.id())) || (!rowBill.isEmpty() && !rowBill.equals(billNo))) throw malformedDemand();
                    childId=requested.id();
                } else if (childId.isEmpty()) childId=billIds.getOrDefault(rowBill,"");
                if (!children.containsKey(childId) || (!rowBill.isEmpty() && !rowBill.equals(children.get(childId).billNo()))) throw malformedDemand();
                String lineId=text(row,"id",128,false);
                if (lineId.isEmpty()) lineId=text(row,"cgeneralbid",128,true);
                BigDecimal deliveryQuantity = number(row.get("materialDeliveryQty"));
                if (single && deliveryQuantity == null) deliveryQuantity = number(row.get("materialQty"));
                String materialId=text(row,"materialId",128,false);
                var line=new DemandModels.Line(lineId,text(row,"materialNum",128,true),text(row,"materialName",256,true),
                    text(row,"materialModel",512,false),text(row,"unitName",128,false),deliveryQuantity,number(row.get("requireQty")),number(row.get("price")),number(row.get("totalAmount")),
                    materialId,text(row,"supplierName",256,false),ledgerFields(row,childId,lineId,materialId,deliveryQuantity));
                var perChild=lines.computeIfAbsent(childId,ignored->new LinkedHashMap<>());
                var old=perChild.put(lineId,line);
                if (old!=null && !old.withLedger(line.ledger()).equals(line)) throw malformedDemand();
            }
            if (!lines.containsKey(requested.id())) throw malformedDemand();
            List<DemandModels.Detail> result=new ArrayList<>();
            for (var entry:lines.entrySet()) result.add(new DemandModels.Detail(children.get(entry.getKey()),List.copyOf(entry.getValue().values()),raw));
            return List.copyOf(result);
        } catch (RuntimeException error) { throw malformedDemand(); }
    }

    private DemandModels.LedgerFields ledgerFields(JsonNode row, String childId, String lineId, String materialId,
            BigDecimal deliveryQuantity) {
        String tenancy=row.path("tenancyId").asString("");
        String recordId=row.path("id").asString("").strip();
        String rowNo=row.path("thirdRowNo").asString("").strip();
        List<String> key;
        if (!recordId.isEmpty()) key=List.of("id",tenancy,recordId);
        else if (!rowNo.isEmpty() && !materialId.isEmpty()) key=List.of("business",tenancy,childId,rowNo,materialId);
        else key=List.of("detail",tenancy,childId,lineId);
        BigDecimal sentQuantity;
        try { sentQuantity = number(row.get("deliveNum")); }
        catch (ApiException ignored) { sentQuantity = null; }
        String sentUnit = sentQuantity == null ? "" : row.path("sendUnitName").asString("").strip();
        String batch = row.path("thirdBatchNo").asString("").strip();
        if (batch.isEmpty()) batch = row.path("batchNo").asString("").strip();
        return new DemandModels.LedgerFields(key,row.path("createTime").asString("").strip(),
            sentQuantity == null ? deliveryQuantity : sentQuantity,sentUnit,batch);
    }

    public PageView<DemandModels.Delivery> driverPage(String raw,String storeId,int page,LocalDate startDate,LocalDate endDate) {
        try {
            JsonNode data = reply(raw).path("data");
            JsonNode rows = data.path("records");
            long total = data.path("total").asLong(-1);
            if (!rows.isArray() || total < 0 || total > 15000 || data.path("size").asInt(-1) != 30
                    || data.path("current").asInt(-1) != page || data.path("pages").asLong(-1) != (total+29)/30
                    || rows.size() != Math.min(30L,Math.max(0L,total-(page-1L)*30))) throw malformedDemand();
            var items = new ArrayList<DemandModels.Delivery>();
            var ids = new HashSet<String>();
            for (var row : rows) {
                var item = driverInfo(row,storeId);
                if (!ids.add(item.id()) || (startDate != null && (item.deliverDate().isBefore(startDate) || item.deliverDate().isAfter(endDate))))
                    throw malformedDemand();
                items.add(item);
            }
            return new PageView<>(items,total,page,30,raw);
        } catch (RuntimeException error) { throw malformedDemand(); }
    }

    private DemandModels.Delivery driverInfo(JsonNode row,String storeId) {
        String id = text(row,"id",32,true), store = text(row,"storeId",32,true);
        if (!identifier(row.path("id")) || !store.equals(storeId)) throw malformedDemand();
        String bill = text(row,"billNo",128,true);
        LocalDate day = LocalDate.parse(text(row,"deliveryDate",64,true).substring(0,10));
        return new DemandModels.Delivery(DemandModels.DRIVER_PREFIX+id,store,text(row,"storeName",256,true),
            bill,bill,day,"","",text(row,"billType",128,true));
    }

    public DemandModels.Detail driverDetail(String raw,DemandModels.Delivery requested) {
        try {
            JsonNode data = reply(raw).path("data"), rows = data.path("list");
            var info = driverInfo(data.path("info"),requested.storeId());
            if (!info.id().equals(requested.id()) || !info.billNo().equals(requested.billNo())
                    || !info.deliverDate().equals(requested.deliverDate()) || !info.billType().equals(requested.billType())
                    || !rows.isArray() || rows.isEmpty() || rows.size() > 20000) throw malformedDemand();
            String id = info.id().substring(DemandModels.DRIVER_PREFIX.length());
            var lines = new LinkedHashMap<String,DemandModels.Line>();
            for (var row : rows) {
                if (!text(row,"billId",32,true).equals(id) || !text(row,"billNo",128,true).equals(info.billNo()))
                    throw malformedDemand();
                String lineId = text(row,"id",128,true);
                String child = text(row,"xcCode",128,true);
                BigDecimal quantity = number(row.get("deliveNum"));
                String date = text(row,"billDate",64,false);
                if (date.isEmpty()) date = info.deliverDate().toString();
                var ledger = new DemandModels.LedgerFields(List.of("driver",id,lineId),date,quantity,"",
                    text(row,"vbatchCode",128,false));
                var line = new DemandModels.Line(lineId,text(row,"materialCode",128,true),text(row,"materialName",256,true),
                    text(row,"materialSpec",512,false),text(row,"unitName",128,false),quantity,
                    number(row.get("orderNum")),number(row.get("price")),number(row.get("totalPrice")),"","",child,ledger);
                var previous = lines.putIfAbsent(lineId,line);
                if (previous != null && !previous.equals(line)) throw malformedDemand();
            }
            return new DemandModels.Detail(info,List.copyOf(lines.values()),raw);
        } catch (RuntimeException error) { throw malformedDemand(); }
    }

    public ScrapModels.Catalog scrapCatalog(String raw) {
        JsonNode rows=reply(raw).path("data");
        try {
            if (!rows.isArray() || rows.size()>20000) throw malformedScrap();
            var ids=new HashSet<String>();
            var items=new ArrayList<ScrapModels.Material>();
            for (JsonNode row:rows) {
                String id=text(row,"id",32,true);
                if (!identifier(row.path("id")) || !ids.add(id)) throw malformedScrap();
                items.add(new ScrapModels.Material(id,text(row,"materialNo",128,false),
                        text(row,"materialName",256,true),text(row,"unitName",128,false)));
            }
            return new ScrapModels.Catalog(items,raw);
        } catch (RuntimeException error) { throw malformedScrap(); }
    }

    public ScrapModels.Detail scrap(String raw,ScrapModels.Bill requested) {
        JsonNode data=reply(raw).path("data");
        try {
            var info=scrapBill(data.path("info"),requested.storeId());
            if (!info.id().equals(requested.id()) || !info.storeId().equals(requested.storeId())
                    || !info.storeName().equals(requested.storeName()) || !info.billNo().equals(requested.billNo())
                    || !info.billDate().equals(requested.billDate())) throw malformedScrap();
            JsonNode rows=data.path("list");
            if (!rows.isArray() || rows.isEmpty() || rows.size()>20000) throw malformedScrap();
            var ids=new HashSet<String>();
            var lines=new ArrayList<ScrapModels.Line>();
            int index=0;
            for (JsonNode row:rows) {
                if (!row.isObject() || !identifier(row.path("materialId"))) throw malformedScrap();
                String billId=text(row,"billId",32,false), billNo=text(row,"billNo",128,false);
                if ((!billId.isEmpty() && !billId.equals(info.id())) || (!billNo.isEmpty() && !billNo.equals(info.billNo()))) throw malformedScrap();
                String id=text(row,"id",128,false);
                if (id.isEmpty()) id="row:"+index;
                index++;
                BigDecimal quantity=number(row.get("scrapQuantity"));
                if (!ids.add(id) || quantity==null) throw malformedScrap();
                String code=text(row,"materialNum",128,false);
                if (code.isEmpty()) code=text(row,"materialNo",128,false);
                lines.add(new ScrapModels.Line(id,text(row,"materialId",32,true),code,text(row,"materialName",256,false),
                        text(row,"unitName",128,false),quantity,number(row.get("materialPrice")),number(row.get("scrapAmount"))));
            }
            return new ScrapModels.Detail(info,lines,raw);
        } catch (RuntimeException error) { throw malformedScrap(); }
    }

    public ScrapModels.Bill scrapBill(JsonNode row,String storeId) {
        if (!row.isObject() || !identifier(row.path("id")) || !storeId.equals(text(row,"storeId",32,true))
                || !"1".equals(text(row,"scrapType",16,true))) throw malformedScrap();
        String status=switch(text(row,"auditStatus",256,false)) {
            case "approving" -> "审核中";
            case "reviewing" -> "督导审批中";
            case "approved" -> "督导审批通过";
            default -> text(row,"approvalStatus",256,false);
        };
        if (!List.of("审核中","督导审批中","督导审批通过").contains(status)) throw malformedScrap();
        return new ScrapModels.Bill(text(row,"id",32,true),storeId,text(row,"storeName",256,true),text(row,"billNo",128,true),
                LocalDate.parse(text(row,"billDate",64,true).substring(0,10)),status,text(row,"scrapReason",512,false),number(row.get("scrapAmount")));
    }
    private ApiException malformedScrap() {
        return new ApiException(HttpStatus.BAD_GATEWAY,"MANYIBAO_INVALID_SCRAP_DATA","满意堡返回的报废数据不完整或门店不匹配，请刷新后重试");
    }

    public InventoryModels.Summary inventorySummary(JsonNode node, String storeId, boolean detail, String raw) {
        if (!identifier(node.path("id"))) throw malformed();
        String stockType = node.path("stockType").asString("");
        if (!stockType.isEmpty() && !stockType.equals("month_inventory")) throw malformed();
        String returnedStore = node.path("storeId").asString("");
        if ((!returnedStore.isEmpty() && !returnedStore.equals(storeId)) || (!detail && returnedStore.isEmpty())) throw malformed();
        String date = text(node, "busiDate", 64, true);
        LocalDate day;
        try { day = LocalDate.parse(date.substring(0, 10)); } catch (RuntimeException error) { throw malformed(); }
        return new InventoryModels.Summary(node.path("id").asString(), storeId, text(node, "storeName", 256, true),
                text(node, "orgCode", 128, detail), day, text(node, "billNo", 128, true), text(node, "auditStatus", 128, false),raw);
    }

    private boolean identifier(JsonNode node) { return node != null && node.asString("").matches("[0-9]{1,32}"); }
    private String text(JsonNode parent, String field, int max, boolean required) {
        JsonNode node = parent.path(field);
        String value = node.isNull() || node.isMissingNode() ? "" : node.asString("").strip();
        if (value.length() > max || value.indexOf('\0') >= 0 || (required && value.isEmpty())) throw malformed();
        return value;
    }
    private BigDecimal number(JsonNode node) {
        if (node == null || node.isNull() || node.asString("").isEmpty()) return null;
        try {
            if (!node.isNumber() && !node.isString()) throw malformed();
            BigDecimal value = new BigDecimal(node.asString());
            if (value.precision() > 24 || value.scale() > 8 || value.abs().compareTo(new BigDecimal("1000000000000")) > 0) throw malformed();
            return value;
        } catch (RuntimeException error) { throw malformed(); }
    }

    private ApiException malformedDemand() {return new ApiException(HttpStatus.BAD_GATEWAY,"MANYIBAO_INVALID_DEMAND_DATA","满意堡返回的要货数据不完整或门店不匹配，请刷新后重试");}
    private ApiException malformed() {return new ApiException(HttpStatus.BAD_GATEWAY,"MANYIBAO_INVALID_DATA","满意堡原始响应不完整或与当前单据不匹配，请重新获取");}
}

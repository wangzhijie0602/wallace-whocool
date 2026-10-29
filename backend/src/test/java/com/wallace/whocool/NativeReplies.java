package com.wallace.whocool;

import com.wallace.whocool.vo.*;
import java.util.*;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** 网关替身返回原生协议形状，避免用业务 DTO 冒充满意堡原始响应。 */
final class NativeReplies {
    private static final JsonMapper JSON=JsonMapper.builder()
        .enable(tools.jackson.databind.cfg.JsonNodeFeature.USE_BIG_DECIMAL_FOR_FLOATS)
        .disable(tools.jackson.databind.cfg.JsonNodeFeature.STRIP_TRAILING_BIGDECIMAL_ZEROES).build();
    private static ObjectNode root(String extra) {
        var root=extra==null?JSON.createObjectNode():(ObjectNode)JSON.readTree(extra);
        root.put("code",200);
        if(!root.path("data").isObject()) root.set("data",JSON.createObjectNode());
        return root;
    }
    private static Map<String,Object> map(Object... pairs) {
        var result=new LinkedHashMap<String,Object>();
        for(int i=0;i<pairs.length;i+=2) result.put((String)pairs[i],pairs[i+1]);
        return result;
    }
    static InventoryModels.Snapshot inventory(InventoryModels.Summary info,List<InventoryModels.Material> rows) {return inventory(info,rows,null);}
    static InventoryModels.Snapshot inventory(InventoryModels.Summary info,List<InventoryModels.Material> rows,String extra) {
        var root=root(extra);var data=(ObjectNode)root.path("data");
        data.set("info",JSON.valueToTree(map("id",info.remoteId(),"storeId",info.storeId(),"storeName",info.storeName(),
            "orgCode",info.orgCode(),"busiDate",info.busiDate().toString(),"billNo",info.billNo(),"auditStatus",info.status())));
        data.set("list",JSON.valueToTree(rows.stream().map(row->map("materialNum",row.code(),"materialName",row.name(),
            "unitName",row.unit(),"factQty",row.factQty(),"theryQty",row.theryQty(),
            "adjustedQty",row.adjustedQty(),"accQty",row.accQty())).toList()));
        return new InventoryModels.Snapshot(info,rows,JSON.writeValueAsString(root));
    }
    static DemandModels.Detail demand(DemandModels.Delivery info,List<DemandModels.Line> lines) {return demand(info,lines,null);}
    static DemandModels.Detail demand(DemandModels.Delivery info,List<DemandModels.Line> lines,String extra) {
        var root=root(extra);var data=(ObjectNode)root.path("data");
        data.set("info",JSON.valueToTree(map("id",info.id(),"storeId",info.storeId(),"storeName",info.storeName(),"billNo",info.billNo(),
            "upBillNo",info.upBillNo(),"deliverDate",info.deliverDate().toString(),"supplierId",info.supplierId(),"supplierName",info.supplierName(),"billType",info.billType())));
        data.set("list",JSON.valueToTree(lines.stream().map(line->map("id",line.id(),"materialNum",line.code(),"materialName",line.name(),
            "materialModel",line.specification(),"unitName",line.unit(),"materialDeliveryQty",line.quantity(),"requireQty",line.requireQty(),
            "price",line.price(),"totalAmount",line.amount(),"materialId",line.materialId(),"supplierName",line.supplierName())).toList()));
        return new DemandModels.Detail(info,lines,JSON.writeValueAsString(root));
    }
    static ScrapModels.Detail scrap(ScrapModels.Bill info,List<ScrapModels.Line> lines,String extra) {
        var root=root(extra);var data=(ObjectNode)root.path("data");
        data.set("info",JSON.valueToTree(map("id",info.id(),"storeId",info.storeId(),"storeName",info.storeName(),"billNo",info.billNo(),
            "billDate",info.billDate().toString(),"scrapType","1","auditStatus",switch(info.status()) {
                case "审核中" -> "approving";case "督导审批中" -> "reviewing";default -> "approved";
            },"scrapReason",info.reason(),"scrapAmount",info.amount())));
        data.set("list",JSON.valueToTree(lines.stream().map(line->map("id",line.id(),"materialId",line.materialId(),"materialNum",line.code(),
            "materialName",line.name(),"unitName",line.unit(),"scrapQuantity",line.quantity(),"materialPrice",line.price(),"scrapAmount",line.amount())).toList()));
        return new ScrapModels.Detail(info,lines,JSON.writeValueAsString(root));
    }
    static List<DemandModels.Detail> merged(List<DemandModels.Detail> children) {
        var root=(ObjectNode)JSON.readTree(children.getFirst().rawResponseJson());
        var data=(ObjectNode)root.path("data");
        data.set("mergeInfoList",JSON.valueToTree(children.stream().map(child->map("id",child.info().id(),
            "originVoucherNo",child.info().billNo(),"supplierName",child.info().supplierName(),"billType",child.info().billType())).toList()));
        var rows=JSON.createArrayNode();
        for(var child:children) for(var row:JSON.readTree(child.rawResponseJson()).path("data").path("list")) {
            var original=(ObjectNode)row.deepCopy();original.put("billId",child.info().id());original.put("billNo",child.info().billNo());rows.add(original);
        }
        data.set("list",rows);String raw=JSON.writeValueAsString(root);
        return children.stream().map(child->new DemandModels.Detail(child.info(),child.lines(),raw)).toList();
    }
    static ScrapModels.Catalog catalog(List<ScrapModels.Material> items,String extra) {
        var root=root(extra);
        root.set("data",JSON.valueToTree(items.stream().map(item->map("id",item.id(),"materialNo",item.code(),"materialName",item.name(),"unitName",item.unit())).toList()));
        return new ScrapModels.Catalog(items,JSON.writeValueAsString(root));
    }
}

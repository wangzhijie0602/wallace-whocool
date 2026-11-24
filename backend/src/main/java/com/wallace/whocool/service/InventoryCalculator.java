package com.wallace.whocool.service;

import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.vo.InventoryModels;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/** 固定业务列计算。调拨调整账面应存，现存保留为实际盘点数；空白与零严格区分。 */
@Component
public class InventoryCalculator {
    public static final Set<String> INPUT_COLUMNS = Set.of("C", "E", "G", "transferIn", "transferOut", "I", "K", "L", "O");

    public void validate(Map<String, Map<String, BigDecimal>> inputs, int rowCount) {
        if (inputs == null || inputs.size() > rowCount) throw invalid();
        for (var entry : inputs.entrySet()) {
            if (!entry.getKey().matches("0|[1-9][0-9]{0,3}")) throw invalid();
            int row = Integer.parseInt(entry.getKey());
            if (row >= rowCount || entry.getValue() == null || entry.getValue().size() > INPUT_COLUMNS.size()) throw invalid();
            for (var cell : entry.getValue().entrySet()) {
                if (!INPUT_COLUMNS.contains(cell.getKey())) throw invalid();
                BigDecimal number = cell.getValue();
                if (number != null && (number.precision() > 24 || number.scale() > 8 || number.abs().compareTo(new BigDecimal("1000000000000")) > 0)) throw invalid();
            }
        }
    }

    public InventoryModels.LedgerRow row(InventoryModels.Material source, Map<String, BigDecimal> inputs) {
        return row(source,inputs,null);
    }
    public InventoryModels.LedgerRow row(InventoryModels.Material source, Map<String, BigDecimal> inputs,BigDecimal referencePrice) {
        return row(source, inputs, referencePrice, null);
    }
    InventoryModels.LedgerRow row(InventoryModels.Material source, Map<String, BigDecimal> inputs,
            BigDecimal referencePrice, String remark) {
        Map<String, BigDecimal> result = new LinkedHashMap<>();
        BigDecimal b = source.factQty(), c = inputs.get("C"), e = inputs.get("E"), g = inputs.get("G");
        BigDecimal i = zero(inputs.get("I")), k = inputs.get("K"), l = zero(inputs.get("L")), price = inputs.get("O");
        if(price==null) price=referencePrice;
        BigDecimal d = b == null ? null : b.add(zero(c));
        BigDecimal f = d == null || c == null || e == null ? null
                : d.subtract(e).add(zero(inputs.get("transferIn"))).subtract(zero(inputs.get("transferOut")));
        BigDecimal h = g == null || f == null ? null : g.subtract(f);
        BigDecimal j = h == null ? null : h.add(i);
        BigDecimal adjustmentBase = k == null ? g : k;
        BigDecimal m = adjustmentBase == null ? null : adjustmentBase.add(l);
        BigDecimal n = m == null || f == null ? null : m.subtract(f).add(i);
        BigDecimal p = n == null ? null : n.signum() >= 0 ? BigDecimal.ZERO : price == null ? null : n.multiply(price);
        result.put("B", b); result.put("D", d); result.put("F", f); result.put("H", h);
        result.put("J", j); result.put("M", m); result.put("N", n); result.put("P", p);
        return new InventoryModels.LedgerRow(source, new LinkedHashMap<>(inputs), result, referencePrice, remark);
    }

    private BigDecimal zero(BigDecimal number) { return number == null ? BigDecimal.ZERO : number; }
    private ApiException invalid() { return new ApiException(HttpStatus.BAD_REQUEST, "INVALID_LEDGER_INPUT", "台账仅允许填写指定单元格，数量最多 8 位小数，且不能超出允许范围"); }
}

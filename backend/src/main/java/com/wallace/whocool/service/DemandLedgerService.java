package com.wallace.whocool.service;

import com.wallace.whocool.vo.DemandModels;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.*;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class DemandLedgerService {
    private static final Pattern SPECIFICATION_PARTS = Pattern.compile("[＊*×,，、;；:：\\r\\n]+|(?i:\\s*x\\s*)(?=\\d)");
    private static final Pattern PER_UNIT = Pattern.compile(".*\\d.*[/／]\\s*(\\p{L}+)");
    private record Material(String name, String supplier, String phone, String storage) { }
    private record Missing(String materialId, String deliveryCode, String name) { }
    private record DeliveryName(String code,String unit) { }
    private record Entry(DemandModels.Line line, LocalDateTime time) { }
    private final JdbcTemplate jdbc;

    public DemandLedgerService(JdbcTemplate jdbc) {
        this.jdbc=jdbc;
    }

    public DemandModels.Ledger build(List<DemandModels.Source> sources) {
        Map<List<String>, DemandModels.Line> unique=new LinkedHashMap<>();
        sources.stream().sorted(Comparator.comparing(DemandModels.Source::fetchedAt,
                Comparator.nullsFirst(Comparator.naturalOrder()))).forEach(source -> {
            for (var line:source.lines()) {
                var key=line.ledger()==null ? List.of("detail",source.info().id(),line.id()) : line.ledger().key();
                unique.put(key,line);
            }
        });
        var entries=unique.values().stream().map(line->new Entry(line,parseTime(line.ledger()==null?"":line.ledger().createTime())))
            .sorted(Comparator.comparing(Entry::time,Comparator.nullsLast(Comparator.naturalOrder()))).toList();
        var legacy=materials("SELECT manyibao_material_id AS lookup_key,material_name,supplier_name,contact_phone,storage_condition FROM catalog_supplier_materials");
        var suppliers=materials("SELECT delivery_code AS lookup_key,material_name,supplier_name,contact_phone,storage_condition FROM catalog_delivery_suppliers");
        var aliases=new HashMap<String,String>();
        jdbc.query("SELECT manyibao_material_id,delivery_code FROM catalog_delivery_supplier_aliases",rs -> {
            aliases.put(rs.getString(1),rs.getString(2));
        });
        var names=new HashMap<DeliveryName,String>();
        var defaultNames=new HashMap<String,String>();
        jdbc.query("SELECT delivery_code,delivery_unit,delivery_name FROM catalog_delivery_options ORDER BY delivery_unit NULLS LAST,id",rs -> {
            String code=rs.getString(1),name=rs.getString(3);
            if (name!=null && !name.isBlank()) {
                names.put(new DeliveryName(code,Objects.requireNonNullElse(rs.getString(2),"")),name);
                defaultNames.putIfAbsent(code,name);
            }
        });
        List<DemandModels.LedgerRow> frozen=new ArrayList<>(),dry=new ArrayList<>();
        Map<Missing,Integer> unclassified=new LinkedHashMap<>();
        for (var entry:entries) {
            var line=entry.line();
            var fields=line.ledger();
            String unit = fields == null || fields.quantityUnit().isEmpty() ? line.unit() : fields.quantityUnit();
            String code=aliases.getOrDefault(line.materialId(),line.code());
            var legacyMaterial=legacy.get(line.materialId());
            var material=legacyMaterial==null?suppliers.get(code):null;
            String name=line.name();
            if (material!=null) {
                name=names.getOrDefault(new DeliveryName(code,unit),defaultNames.getOrDefault(code,material.name()));
            } else {
                material=legacyMaterial;
                if (material!=null && !material.name().isBlank()) name=material.name();
            }
            String storage=material==null ? "" : material.storage();
            if (!List.of("冷冻","冷藏","常温").contains(storage)) {
                unclassified.merge(new Missing(line.materialId(),line.materialId().isEmpty()?code:"",name),1,Integer::sum);
                continue;
            }
            String date=entry.time()!=null ? entry.time().toLocalDate().toString() : fields==null ? "" : fields.createTime();
            var row=new DemandModels.LedgerRow(date,name,specificationForUnit(line.specification(),unit),
                fields==null?null:fields.quantity(),unit,material.supplier(),material.phone(),
                fields==null?"":fields.batchNumber(),storage);
            ("常温".equals(storage)?dry:frozen).add(row);
        }
        var missing=unclassified.entrySet().stream().map(entry->new DemandModels.LedgerMissing(
            entry.getKey().materialId(),entry.getKey().name(),entry.getValue(),entry.getKey().deliveryCode())).toList();
        return new DemandModels.Ledger(frozen,dry,missing);
    }

    private String specificationForUnit(String specification, String unit) {
        if (unit.isBlank()) return specification;
        var matching = new LinkedHashSet<String>();
        boolean hasPackagingUnit = false;
        for (String part : SPECIFICATION_PARTS.split(specification)) {
            String text = part.strip();
            var perUnit = PER_UNIT.matcher(text);
            if (perUnit.matches()) {
                hasPackagingUnit = true;
                if (perUnit.group(1).equalsIgnoreCase(unit)) matching.add(text);
            }
        }
        return hasPackagingUnit ? String.join("；", matching) : specification;
    }

    private Map<String,Material> materials(String sql) {
        Map<String,Material> rows=new HashMap<>();
        jdbc.query(sql,rs -> {
                rows.put(rs.getString("lookup_key"),new Material(rs.getString("material_name"),
                    Objects.requireNonNullElse(rs.getString("supplier_name"),""),
                    Objects.requireNonNullElse(rs.getString("contact_phone"),""),
                    Objects.requireNonNullElse(rs.getString("storage_condition"),"").strip()));
            });
        return rows;
    }

    private LocalDateTime parseTime(String value) {
        String text=value.replace(' ','T');
        for (int length:new int[]{19,16}) {
            if (text.length()>=length) {
                try { return LocalDateTime.parse(text.substring(0,length)); }
                catch (DateTimeParseException ignored) { }
            }
        }
        try { return LocalDate.parse(text.substring(0,Math.min(10,text.length()))).atStartOfDay(); }
        catch (DateTimeParseException ignored) { return null; }
    }
}

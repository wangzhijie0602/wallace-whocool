package com.wallace.whocool.service;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Stream;
import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.entity.ManyibaoAccount;
import com.wallace.whocool.mapper.ManyibaoAccountMapper;
import com.wallace.whocool.vo.PageView;
import com.wallace.whocool.vo.SalesModels;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@Service
public class SalesRecordService {
    private static final int MAX_STORE_NAME_LENGTH = 60;
    private static final int HISTORY_PAGE_SIZE = 10;
    private final JdbcTemplate jdbc;
    private final ManyibaoAccountMapper accounts;
    private final JsonMapper json;
    public SalesRecordService(JdbcTemplate jdbc,ManyibaoAccountMapper accounts,JsonMapper json) {
        this.jdbc=jdbc;this.accounts=accounts;
        this.json=json.rebuild().enable(tools.jackson.databind.cfg.JsonNodeFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .disable(tools.jackson.databind.cfg.JsonNodeFeature.STRIP_TRAILING_BIGDECIMAL_ZEROES).build();
    }
    private void requireAccount(long owner,long account) {
        if(accounts.find(owner,account)==null) throw missing();
    }
    @Transactional(isolation=Isolation.REPEATABLE_READ)
    public SalesModels.Detail save(ManyibaoAccount account,SalesModels.Report report) {
        DemandService.unchanged(account,accounts.lock(account.ownerId(),account.id()));
        if(report==null || report.rawResponseJson()==null) throw SalesReportProtocol.invalid();
        var parsed=SalesReportProtocol.parse(json.readTree(report.rawResponseJson()),report.startDate(),report.endDate());
        supplementProducts(parsed.rows().stream());
        String id=UUID.randomUUID().toString();
        String name=defaultName(account,report.startDate(),report.endDate(),"销售",id);
        var record=new SalesModels.Record(id,report.startDate(),report.endDate(),report.fetchedAt(),parsed.rows().size(),name,0);
        jdbc.update("INSERT INTO sales_records(id,owner_id,account_id,start_date,end_date,fetched_at,line_count,raw_response_json,name) VALUES(?,?,?,?,?,?,?,?,?)",
            record.id(),account.ownerId(),account.id(),record.startDate(),record.endDate(),record.fetchedAt(),record.lineCount(),report.rawResponseJson(),record.name());
        return detail(record,parsed.rows(),report.rawResponseJson());
    }
    /** 销售和腌制记录共用名称规则，截断门店备注时保留完整的 Unicode 字符。 */
    static String defaultName(ManyibaoAccount account, LocalDate start, LocalDate end, String label, String id) {
        String store = account.remark() == null ? "" : account.remark().replaceAll("\\p{Cntrl}", " ").strip();
        if (store.isEmpty()) {
            store = account.username().replaceAll("\\p{Cntrl}", " ").strip();
        }
        if (store.length() > MAX_STORE_NAME_LENGTH) {
            int endIndex = MAX_STORE_NAME_LENGTH;
            if (Character.isHighSurrogate(store.charAt(endIndex - 1))) {
                endIndex--;
            }
            store = store.substring(0, endIndex);
        }
        return store + " " + start + " 至 " + end + " " + label + " · " + id.substring(0, 8);
    }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public PageView<SalesModels.Record> list(long owner,long account,int page) {
        requireAccount(owner,account);
        if(page<1 || page>1000000) throw new ApiException(HttpStatus.BAD_REQUEST,"INVALID_PAGE","销售记录页码无效");
        long total=jdbc.queryForObject("SELECT count(*) FROM sales_records WHERE owner_id=? AND account_id=?",Long.class,owner,account);
        if (total == 0) {
            return new PageView<>(List.of(), total, page, HISTORY_PAGE_SIZE);
        }
        var rows = jdbc.query("""
                SELECT id, name, version, start_date, end_date, fetched_at, line_count
                FROM sales_records WHERE owner_id=? AND account_id=?
                ORDER BY fetched_at DESC, id DESC LIMIT ? OFFSET ?
                """, (rs, index) -> new SalesModels.Record(rs.getString("id"),
                        rs.getObject("start_date", LocalDate.class), rs.getObject("end_date", LocalDate.class),
                        rs.getObject("fetched_at", OffsetDateTime.class), rs.getInt("line_count"),
                        rs.getString("name"), rs.getLong("version")),
                owner, account, HISTORY_PAGE_SIZE, (long) (page - 1) * HISTORY_PAGE_SIZE);
        return new PageView<>(rows, total, page, HISTORY_PAGE_SIZE);
    }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public SalesModels.Detail get(long owner,long account,String id) {
        requireAccount(owner,account);
        var rows=jdbc.query("SELECT id,name,version,start_date,end_date,fetched_at,line_count,raw_response_json FROM sales_records WHERE owner_id=? AND account_id=? AND id=?",
            (rs,n)-> {
                var record=new SalesModels.Record(rs.getString("id"),rs.getObject("start_date",LocalDate.class),rs.getObject("end_date",LocalDate.class),rs.getObject("fetched_at",OffsetDateTime.class),rs.getInt("line_count"),rs.getString("name"),rs.getLong("version"));
                String raw=rs.getString("raw_response_json");
                return new AbstractMap.SimpleImmutableEntry<>(record,raw);
            },owner,account,id);
        if(rows.isEmpty()) throw missing();
        var saved=rows.getFirst();
        return detail(saved.getKey(),SalesReportProtocol.parse(json.readTree(saved.getValue()),saved.getKey().startDate(),saved.getKey().endDate()).rows(),saved.getValue());
    }
    @Transactional
    public SalesModels.Record rename(long owner,long account,String id,com.wallace.whocool.dto.RenameSalesRecordRequest request) {
        requireAccount(owner,account);
        String name=request.name().strip();
        if(name.isBlank()) throw new ApiException(HttpStatus.BAD_REQUEST,"INVALID_SALES_NAME","请输入销售名称");
        var rows=jdbc.query("UPDATE sales_records SET name=?,version=version+1 WHERE owner_id=? AND account_id=? AND id=? AND version=? RETURNING id,name,version,start_date,end_date,fetched_at,line_count",
            (rs,n)->new SalesModels.Record(rs.getString("id"),rs.getObject("start_date",LocalDate.class),rs.getObject("end_date",LocalDate.class),rs.getObject("fetched_at",OffsetDateTime.class),rs.getInt("line_count"),rs.getString("name"),rs.getLong("version")),
            name,owner,account,id,request.version());
        if(rows.isEmpty()) {
            if(jdbc.queryForObject("SELECT count(*) FROM sales_records WHERE owner_id=? AND account_id=? AND id=?",Long.class,owner,account,id)==0) throw missing();
            throw new ApiException(HttpStatus.CONFLICT,"SALES_RECORD_CONFLICT","销售名称已在其他页面更新，请刷新后再重命名");
        }
        return rows.getFirst();
    }
    @Transactional
    public void delete(long owner,long account,String id) {
        requireAccount(owner,account);
        if(jdbc.update("DELETE FROM sales_records WHERE owner_id=? AND account_id=? AND id=?",owner,account,id)==0)
            throw missing();
    }
    void supplementProducts(Stream<SalesModels.Row> rows) {
        // 同一编码只补一次；按编码排序写入，已有名称、标签和配方均不覆盖。
        var products=new TreeMap<String,String>();
        rows.forEach(row->products.putIfAbsent(row.code(),row.name()));
        var values=products.entrySet().stream().map(entry->new Object[]{entry.getKey(),entry.getValue()}).toList();
        if(!values.isEmpty()) jdbc.batchUpdate("INSERT INTO catalog_products(code,name) VALUES(?,?) ON CONFLICT(code) DO NOTHING",values);
    }
    private SalesModels.Detail detail(SalesModels.Record record,List<SalesModels.Row> rows,String raw) {
        var products=loadProducts(rows.stream().map(SalesModels.Row::code).toList());
        return new SalesModels.Detail(record,rows,SalesUsageCalculator.calculate(rows,products),raw);
    }
    Map<String,SalesUsageCalculator.Product> loadProducts(Collection<String> productCodes) {
        var products=new HashMap<String,SalesUsageCalculator.Product>();
        var codes=productCodes.stream().distinct().sorted().toList();
        for(int offset=0;offset<codes.size();offset+=500) {
            var batch=codes.subList(offset,Math.min(offset+500,codes.size()));
            String placeholders=String.join(",",Collections.nCopies(batch.size(),"?"));
            jdbc.query("SELECT p.code,p.status,r.material_code,r.material_name,r.unit,r.quantity FROM catalog_products p LEFT JOIN catalog_recipe_details r ON r.product_code=p.code AND (p.status IS NULL OR btrim(p.status)='' OR p.status='已记录') WHERE p.code IN ("+placeholders+") ORDER BY p.code,r.id",rs->{
                String status=rs.getString("status");
                var product=products.computeIfAbsent(rs.getString("code"),key->new SalesUsageCalculator.Product(status,new ArrayList<>()));
                if(rs.getString("material_code")!=null) product.ingredients().add(new SalesUsageCalculator.Ingredient(rs.getString("material_code"),rs.getString("material_name"),rs.getString("unit"),rs.getBigDecimal("quantity")));
            },batch.toArray());
        }
        return products;
    }
    private static ApiException missing() { return new ApiException(HttpStatus.NOT_FOUND,"SALES_RECORD_NOT_FOUND","销售记录或满意堡账号不存在"); }
}

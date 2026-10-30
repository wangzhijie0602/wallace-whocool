package com.wallace.whocool.service;

import java.math.BigDecimal;
import java.net.URI;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.*;
import java.util.regex.Pattern;
import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.vo.SalesModels;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.JsonNode;

/** 与 hls月盘 的固定销售报表契约对应，禁止使用客户端提供的门店或报表地址。 */
final class SalesReportProtocol {
    static final String SHARE="a491bc2e2ad0fc0a5002c70d2a68bed3";
    static final String PAGE="d_ada15-64ehfiyz-3235bk";
    static final String RESOURCE="dc_ada15-2i3vswv7-28dg4k";
    static final String DASHBOARD="/dashboard/"+SHARE;
    static final String CHART="/api/dashboardShare/"+SHARE+"/dashboard/"+PAGE+"/chart-data/"+RESOURCE;
    private SalesReportProtocol() { }
    static Map<String,String> context(JsonNode user,String store,String username) {
        if(!user.isObject() || !user.path("storeId").asString("").equals(store)
                || !user.path("id").asString("").matches("[0-9]{1,32}")
                || !user.path("username").asString("").equals(username)) throw invalid();
        String job=user.path("jobTitle").asString("");
        String whole=user.path("ifWholeStore").asString("");
        if(!user.path("jobTitle").isString() || job.isBlank() || job.length()>256
                || !Set.of("true","false","0","1").contains(whole)) throw invalid();
        var result=new LinkedHashMap<String,String>();
        result.put("organId",store); result.put("ifWholeStore",Set.of("true","1").contains(whole)?"true":"false");
        result.put("jobTitle",job); result.put("userName",username); result.put("userId",user.path("id").asString());
        return result;
    }
    static boolean authorized(JsonNode node) {
        if(node.isObject()) {
            if("14607".equals(node.path("id").asString("")) && node.path("newUrl").isString()) {
                try {
                    URI link=URI.create(node.path("newUrl").asString());
                    if("https".equals(link.getScheme()) && "hkbi2.whocool.cn".equals(link.getHost())
                            && (link.getPort()==-1 || link.getPort()==443) && link.getUserInfo()==null
                            && link.getRawQuery()==null && link.getFragment()==null
                            && (DASHBOARD.equals(link.getPath()) || (DASHBOARD+"/").equals(link.getPath()))) return true;
                } catch(IllegalArgumentException ignored) { }
            }
            for(var entry:node.properties()) if(authorized(entry.getValue())) return true;
        } else if(node.isArray()) { for(var item:node) if(authorized(item)) return true; }
        return false;
    }
    static String csrf(String html) {
        var tags=Pattern.compile("<meta\\b[^>]*>",Pattern.CASE_INSENSITIVE).matcher(html);
        var attributes=Pattern.compile("([a-zA-Z-]+)\\s*=\\s*([\"'])(.*?)\\2",Pattern.DOTALL);
        while(tags.find()) {
            var values=new HashMap<String,String>();
            var attrs=attributes.matcher(tags.group());
            while(attrs.find()) values.put(attrs.group(1).toLowerCase(Locale.ROOT),attrs.group(3));
            if("csrf-token".equalsIgnoreCase(values.get("name"))) {
                String token=values.getOrDefault("content","");
                if(token.matches("[A-Za-z0-9_+/=-]{1,512}")) return token;
            }
        }
        throw invalid();
    }
    private static Map<String,Object> ordered(Object... pairs) {
        var result=new LinkedHashMap<String,Object>();
        for(int index=0;index<pairs.length;index+=2) result.put((String)pairs[index],pairs[index+1]);
        return result;
    }
    static Map<String,Object> refererConditions(LocalDate start,LocalDate end) {
        return ordered("select1","1","select","3","date2",end.toString(),"date1",start.toString());
    }
    static Map<String,Object> payload(Map<String,String> context,LocalDate start,LocalDate end) {
        return ordered("querys",context,"conditions",List.of(
                ordered("k","select1","t","select","v","1"),ordered("k","select","t","select","v","3"),
                ordered("k","date2","t","date","v",end.toString()),ordered("k","date1","t","date","v",start.toString())),
                "conditionsDisplayValue",ordered("select1","门店","select","单品+明细"),"resourceHash",RESOURCE,"pageHash",PAGE);
    }
    static SalesModels.Report parse(JsonNode response,LocalDate start,LocalDate end) {
        var status=response.path("status");
        if(!(status.isString() || status.isNumber()) || !"0".equals(status.asString(""))) throw invalid();
        var data=response.path("data"); var rows=data.path("rows"); var columns=data.path("columns");
        if(!data.isObject() || !rows.isArray() || !columns.isArray()) throw invalid();
        boolean empty=data.path("isDataEmpty").isBoolean() && data.path("isDataEmpty").asBoolean() && rows.isEmpty() && columns.isEmpty();
        if(!empty) {
            var ids=new HashSet<String>();
            for(var column:columns) ids.add(column.path("id").asString(""));
            if(!ids.containsAll(Set.of("item_num","item_name","item_count"))) throw invalid();
        }
        var items=new ArrayList<SalesModels.Row>();
        for(var row:rows) {
            var code=row.path("item_num"); var name=row.path("item_name"); var count=row.path("item_count");
            if(!code.isString() || code.asString().isBlank() || !name.isString() || name.asString().isBlank()
                    || !(count.isString() || count.isNumber())) throw invalid();
            try {
                // 直接解析十进制，不经double；重复编码行、零销量和负销量均保留原始含义。
                var quantity=new BigDecimal(count.asString());
                if(quantity.precision()>100 || Math.abs((long)quantity.scale())>100) throw invalid();
                items.add(new SalesModels.Row(code.asString(),name.asString(),quantity));
            } catch(NumberFormatException error) { throw invalid(); }
        }
        return new SalesModels.Report(start,end,OffsetDateTime.now(ZoneOffset.ofHours(8)),List.copyOf(items));
    }
    static ApiException invalid() {
        return new ApiException(HttpStatus.BAD_GATEWAY,"SALES_INVALID_DATA","销售报表不可用或数据不完整，请重新获取");
    }
}

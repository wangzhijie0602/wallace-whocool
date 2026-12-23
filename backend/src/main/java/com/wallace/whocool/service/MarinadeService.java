package com.wallace.whocool.service;

import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.dto.RenameSalesRecordRequest;
import com.wallace.whocool.entity.ManyibaoAccount;
import com.wallace.whocool.mapper.ManyibaoAccountMapper;
import com.wallace.whocool.service.ManyibaoBusinessCache.Kind;
import com.wallace.whocool.vo.MarinadeModels;
import com.wallace.whocool.vo.PageView;
import com.wallace.whocool.vo.SalesModels;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import com.wallace.whocool.mapper.MarinadeMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@Service
public class MarinadeService {
    private static final ZoneId STORE_TIME_ZONE = ZoneId.of("Asia/Shanghai");
    private static final int HISTORY_PAGE_SIZE = 10;
    private static final int MAX_QUERY_DAYS = 366;
    private static final TypeReference<List<SalesModels.Row>> SALES_ROWS = new TypeReference<>() { };
    private static final TypeReference<List<MarinadeCalculator.DailySales>> DAILY_SALES = new TypeReference<>() { };
    private record StoredReport(MarinadeModels.Record record, List<MarinadeCalculator.DailySales> dailySales) { }
    private final ManyibaoAccountMapper accounts;
    private final ManyibaoPasswordCipher cipher;
    private final ManyibaoClient client;
    private final SalesRecordService records;
    private final MarinadeMapper mapper;
    private final TransactionTemplate transactions;
    private final ManyibaoBusinessCache sharedCache;
    private final Object[] cacheLocks = java.util.stream.IntStream.range(0,64).mapToObj(ignored -> new Object()).toArray();
    private final JsonMapper json;

    public MarinadeService(ManyibaoAccountMapper accounts, ManyibaoPasswordCipher cipher, ManyibaoClient client,
            SalesRecordService records, MarinadeMapper mapper, TransactionTemplate transactions, JsonMapper json,
            ManyibaoBusinessCache sharedCache) {
        this.accounts = accounts;
        this.cipher = cipher;
        this.client = client;
        this.records = records;
        this.mapper = mapper;
        this.transactions = transactions;
        this.sharedCache = sharedCache;
        this.json = json;
    }

    /** 以门店时区区分当天与历史，并按含首尾日期的范围逐日读取销售。 */
    public MarinadeModels.SavedReport query(long owner, long accountId, LocalDate start, LocalDate end) {
        return query(owner, accountId, start, end, LocalDate.now(STORE_TIME_ZONE));
    }

    MarinadeModels.SavedReport query(long owner, long accountId, LocalDate start, LocalDate end, LocalDate today) {
        if (start == null || end == null || start.getYear() < 2000 || end.getYear() > 2099
                || start.isAfter(end) || ChronoUnit.DAYS.between(start, end) >= MAX_QUERY_DAYS)
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_MARINADE_RANGE", "请选择有效的日期范围，一次最多查询 366 天");

        var account = requireAccount(owner, accountId);
        var dailySales = new ArrayList<MarinadeCalculator.DailySales>();
        var reader = new DailySalesReader(account);
        for (LocalDate date = start; !date.isAfter(end); date = date.plusDays(1))
            dailySales.add(reader.read(date, date.isBefore(today)));
        UUID id = UUID.randomUUID();
        var record = new MarinadeModels.Record(id, start, end, OffsetDateTime.now(STORE_TIME_ZONE),
            dailySales.stream().mapToLong(day -> day.rows().size()).sum(),
            SalesRecordService.defaultName(account, start, end, "腌制消耗", id.toString()), 0);
        String salesJson = json.writeValueAsString(dailySales);
        return transactions.execute(status -> {
            DemandService.unchanged(account, accounts.lock(owner, accountId));
            var report = supplementAndCalculate(dailySales);
            mapper.create(id, owner, accountId, start, end, record.savedAt(), record.lineCount(), record.name(), salesJson);
            return new MarinadeModels.SavedReport(record, report);
        });
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageView<MarinadeModels.Record> list(long owner, long accountId, int page) {
        requireAccount(owner, accountId);
        if (page < 1 || page > 1000000)
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PAGE", "腌制消耗记录页码无效");
        long total = mapper.count(owner, accountId);
        if (total == 0) {
            return new PageView<>(List.of(), total, page, HISTORY_PAGE_SIZE);
        }
        var items = mapper.list(owner, accountId, HISTORY_PAGE_SIZE, (long) (page - 1) * HISTORY_PAGE_SIZE);
        return new PageView<>(items, total, page, HISTORY_PAGE_SIZE);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public MarinadeModels.SavedReport get(long owner, long accountId, UUID id) {
        requireAccount(owner, accountId);
        var saved = readSavedReport(owner, accountId, id);
        return new MarinadeModels.SavedReport(saved.record(), calculate(saved.dailySales()));
    }

    @Transactional
    public MarinadeModels.SavedReport open(long owner, long accountId, UUID id) {
        if (accounts.lock(owner, accountId) == null) throw DemandService.missing();
        var saved = readSavedReport(owner, accountId, id);
        return new MarinadeModels.SavedReport(saved.record(), supplementAndCalculate(saved.dailySales()));
    }

    private StoredReport readSavedReport(long owner, long accountId, UUID id) {
        var row = mapper.detail(owner, accountId, id);
        if (row == null) throw missingRecord();
        return new StoredReport(row.summary(), json.readValue(row.dailySales(), DAILY_SALES));
    }

    /** 条件更新与回查共用事务，保留原始销量快照，版本过期时返回 409。 */
    @Transactional
    public MarinadeModels.Record rename(long owner, long accountId, UUID id, RenameSalesRecordRequest request) {
        requireAccount(owner, accountId);
        String name = request.name().strip();
        if (name.isBlank())
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_MARINADE_NAME", "请输入腌制消耗名称");
        int changed = mapper.rename(name, owner, accountId, id, request.version());
        var renamed = mapper.summary(owner, accountId, id);
        if (renamed == null) throw missingRecord();
        if (changed == 1) return renamed;
        throw new ApiException(HttpStatus.CONFLICT, "MARINADE_RECORD_CONFLICT", "腌制消耗名称已在其他页面更新，请刷新后再重命名");
    }

    @Transactional
    public void delete(long owner, long accountId, UUID id) {
        requireAccount(owner, accountId);
        if (mapper.delete(owner, accountId, id) == 0)
            throw missingRecord();
    }

    private static ApiException missingRecord() {
        return new ApiException(HttpStatus.NOT_FOUND, "MARINADE_RECORD_NOT_FOUND", "腌制消耗记录不存在");
    }


    private ManyibaoAccount requireAccount(long owner, long accountId) {
        var account = accounts.find(owner, accountId);
        if (account == null) throw DemandService.missing();
        return account;
    }

    private MarinadeModels.Report supplementAndCalculate(List<MarinadeCalculator.DailySales> dailySales) {
        records.supplementProducts(dailySales.stream().flatMap(day -> day.rows().stream()));
        return calculate(dailySales);
    }

    private MarinadeModels.Report calculate(List<MarinadeCalculator.DailySales> dailySales) {
        var productCodes = new TreeSet<String>();
        dailySales.forEach(day -> day.rows().forEach(row -> productCodes.add(row.code())));
        return MarinadeCalculator.calculate(dailySales, records.loadProducts(productCodes));
    }

    private final class DailySalesReader {
        private final ManyibaoAccount account;
        private String password;
        private ManyibaoClient.SalesCacheScope scope;

        private DailySalesReader(ManyibaoAccount account) {
            this.account = account;
        }

        private MarinadeCalculator.DailySales read(LocalDate date, boolean historical) {
            try {
                if (!historical) {
                    var rows = checkedRows(client.sales(account, password(), date, date), date);
                    return new MarinadeCalculator.DailySales(date, false, rows);
                }
                var local = cachedRows(account, date);
                if (local != null) return new MarinadeCalculator.DailySales(date, true, local);
                synchronized (cacheLocks[Math.floorMod(account.username().hashCode(), cacheLocks.length)]) {
                    local = cachedRows(account, date);
                    if (local != null) return new MarinadeCalculator.DailySales(date, true, local);
                    String credential = password();
                    if (scope == null) scope = client.salesCacheScope(account, credential);
                    var shared = sharedCache.find(Kind.DAILY_SALES, scope.identity(), date.toString(), scope.reportContext());
                    if (shared != null)
                        return new MarinadeCalculator.DailySales(date, true, json.readValue(shared.raw(), SALES_ROWS));
                    var fetched = client.salesWithScope(account, credential, date, date);
                    scope = fetched.scope();
                    return cacheDay(account, date, checkedRows(fetched.report(), date), scope);
                }
            } catch (ApiException error) {
                throw new ApiException(error.status(), error.code(), date + " 获取销售失败：" + error.getMessage());
            }
        }

        private String password() {
            DemandService.unchanged(account, accounts.find(account.ownerId(), account.id()));
            if (password == null) password = cipher.decrypt(account.ownerId(), account.username(), account.passwordCiphertext());
            return password;
        }
    }

    private static List<SalesModels.Row> checkedRows(SalesModels.Report report, LocalDate date) {
        if (report == null || report.rows() == null
                || !date.equals(report.startDate()) || !date.equals(report.endDate())) {
            throw SalesReportProtocol.invalid();
        }
        return report.rows();
    }

    private List<SalesModels.Row> cachedRows(ManyibaoAccount account, LocalDate date) {
        String cached = mapper.dailySales(account.id(), account.ownerId(), date);
        return cached == null ? null : json.readValue(cached, SALES_ROWS);
    }

    private MarinadeCalculator.DailySales cacheDay(ManyibaoAccount account, LocalDate date, List<SalesModels.Row> rows,
            ManyibaoClient.SalesCacheScope scope) {
        String serialized = json.writeValueAsString(rows);
        return transactions.execute(status -> {
            DemandService.unchanged(account, accounts.lock(account.ownerId(), account.id()));
            int inserted = mapper.cacheDay(account.id(), account.ownerId(), date, serialized);
            if (inserted == 1) {
                sharedCache.save(Kind.DAILY_SALES, scope.identity(), serialized, date.toString(), scope.reportContext());
                return new MarinadeCalculator.DailySales(date, false, rows);
            }
            // 其他实例已先写入时，沿用其原件，不得用本次请求的数据覆盖共享缓存。
            String saved = mapper.lockedDay(account.id(), account.ownerId(), date);
            if (saved == null) throw new IllegalStateException("未找到已写入的逐日销量");
            return new MarinadeCalculator.DailySales(date, true, json.readValue(saved, SALES_ROWS));
        });
    }
}

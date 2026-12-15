package com.wallace.whocool.service;

import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.vo.PageView;
import com.wallace.whocool.vo.ScheduleModels.*;
import java.time.*;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import com.wallace.whocool.mapper.ScheduleMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import tools.jackson.databind.json.JsonMapper;

@Service
public class ScheduleService {
    private static final int PAGE_SIZE = 8;
    private static final int MAX_PAGE = 1_000_000;
    private final ScheduleMapper mapper;
    private final JsonMapper json;
    private final ScheduleRules rules;
    public ScheduleService(ScheduleMapper mapper, JsonMapper json, ScheduleRules rules) { this.mapper = mapper; this.json = json; this.rules = rules; }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageView<Summary> list(long owner, int page) {
        if (page < 1 || page > MAX_PAGE) throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PAGE", "排班页码无效");
        long total = mapper.count(owner);
        long offset = (long) (page - 1) * PAGE_SIZE;
        if (offset >= total) {
            return new PageView<>(List.of(), total, page, PAGE_SIZE);
        }
        var rows = mapper.list(owner, PAGE_SIZE, offset);
        return new PageView<>(rows, total, page, PAGE_SIZE);
    }

    @Transactional(readOnly = true)
    public Detail get(long owner, String id) {
        var row = mapper.detail(owner, id);
        if (row == null) throw missing();
        return new Detail(row.summary(), json.readValue(row.content(), Content.class));
    }

    @Transactional
    public Detail create(long owner, Create body) {
        String name = rules.name(body.name());
        var checked = rules.check(body.startDate(), body.endDate(), body.content() == null ? rules.defaults() : body.content());
        String id = UUID.randomUUID().toString();
        var now = OffsetDateTime.now(ZoneOffset.UTC);
        mapper.create(id, owner, name, body.startDate(), body.endDate(), checked.content().employees().size(), checked.assignedDays(), checked.plannedMinutes(), json.writeValueAsString(checked.content()), now);
        return get(owner, id);
    }

    /**
     * 校验并保存完整快照。已发布表仅允许用原内容撤回，最终写入仍以传入版本为条件。
     */
    @Transactional
    public Detail save(long owner, String id, Save body) {
        var previous = get(owner, id);
        version(body.version());
        if (previous.record().version() != body.version()) throw conflict();
        String name = rules.name(body.name());
        if (body.status() == null || !Set.of("DRAFT", "PUBLISHED").contains(body.status()))
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_SCHEDULE_STATUS", "排班状态无效");
        var checked = rules.check(previous.record().startDate(), previous.record().endDate(), body.content());
        if (previous.record().status().equals("PUBLISHED") && (!body.status().equals("DRAFT")
                || !previous.record().name().equals(name) || !previous.content().equals(checked.content())))
            throw new ApiException(HttpStatus.CONFLICT, "SCHEDULE_PUBLISHED", "排班已发布，请先撤回为草稿再修改");
        if (body.status().equals("PUBLISHED") && checked.plannedMinutes() == 0)
            throw new ApiException(HttpStatus.BAD_REQUEST, "EMPTY_SCHEDULE", "请至少为一位员工安排班次后再发布");
        int updated = mapper.save(name, body.status(), checked.content().employees().size(), checked.assignedDays(), checked.plannedMinutes(), json.writeValueAsString(checked.content()), OffsetDateTime.now(ZoneOffset.UTC), owner, id, body.version());
        if (updated == 0) conflictOrMissing(owner, id);
        return get(owner, id);
    }

    @Transactional
    public void delete(long owner, String id, long version) {
        version(version);
        if (mapper.delete(owner, id, version) == 0) conflictOrMissing(owner, id);
    }
    private void version(Long version) {
        if (version == null || version < 0) throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_VERSION", "排班版本无效");
    }
    private void conflictOrMissing(long owner, String id) {
        if (mapper.countById(owner, id) == 0) throw missing();
        throw conflict();
    }
    private ApiException missing() { return new ApiException(HttpStatus.NOT_FOUND, "SCHEDULE_NOT_FOUND", "排班表不存在或无权访问"); }
    private ApiException conflict() { return new ApiException(HttpStatus.CONFLICT, "SCHEDULE_CONFLICT", "排班表已在其他页面更新，请刷新排班后重试；当前输入已保留"); }
}

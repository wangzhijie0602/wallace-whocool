package com.wallace.whocool.controller;

import com.wallace.whocool.security.SessionPrincipal;
import com.wallace.whocool.service.AiSettingsService;
import com.wallace.whocool.vo.AiSettings;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 仅超级管理员可访问的全站 AI 调用限制。 */
@RestController
@RequestMapping("/admin/ai-settings")
public class AiSettingsController {
    private final AiSettingsService settings;

    public AiSettingsController(AiSettingsService settings) {
        this.settings = settings;
    }

    /** 返回当前生效的限制及编辑版本。 */
    @GetMapping
    public AiSettings get(@AuthenticationPrincipal SessionPrincipal actor) {
        return settings.get(actor.id());
    }

    /** 按版本保存全部限制，版本冲突时返回 409。 */
    @PutMapping
    public AiSettings save(@AuthenticationPrincipal SessionPrincipal actor, @Valid @RequestBody AiSettings request) {
        return settings.save(actor.id(), request);
    }
}

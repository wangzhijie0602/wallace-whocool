package com.wallace.whocool.controller;

import com.wallace.whocool.dto.ChangePasswordRequest;
import com.wallace.whocool.dto.UpdateProfileRequest;
import com.wallace.whocool.security.SessionPrincipal;
import com.wallace.whocool.service.ProfileService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/account")
public class ProfileController {
    private final ProfileService profiles;

    public ProfileController(ProfileService profiles) {
        this.profiles = profiles;
    }

    @PutMapping("/profile")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void update(@AuthenticationPrincipal SessionPrincipal principal,
            @Valid @RequestBody UpdateProfileRequest body, HttpServletRequest request) {
        profiles.update(principal, body);
        invalidate(request);
    }

    @PutMapping("/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void password(@AuthenticationPrincipal SessionPrincipal principal,
            @Valid @RequestBody ChangePasswordRequest body, HttpServletRequest request) {
        profiles.changePassword(principal, body);
        invalidate(request);
    }

    private void invalidate(HttpServletRequest request) {
        var session = request.getSession(false);
        if (session != null) {
            session.invalidate();
        }
        SecurityContextHolder.clearContext();
    }
}

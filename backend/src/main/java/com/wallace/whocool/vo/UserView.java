package com.wallace.whocool.vo;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

public record UserView(long id, String username, String email, String displayName, boolean enabled,
                       OffsetDateTime createdAt, List<String> roles, List<String> permissions,
                       List<String> directPermissions, boolean superAdmin, Map<String, String> roleNames) {
}

package com.wallace.whocool.vo;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import com.fasterxml.jackson.annotation.JsonInclude;

public record UserView(long id, String username, boolean enabled,
                       OffsetDateTime createdAt, List<String> roles, List<String> permissions,
                       List<String> directPermissions, boolean superAdmin, Map<String, String> roleNames,
                       Map<String, String> permissionNames,
                       @JsonInclude(JsonInclude.Include.NON_NULL) AccountOwnerView owner) {
}

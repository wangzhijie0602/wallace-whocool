package com.wallace.whocool.vo;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import com.fasterxml.jackson.annotation.JsonInclude;

/** 账号的公开资料和有效权限。无归属或调用者无权查看归属时，owner 为空。 */
public record UserView(long id, String username, boolean enabled,
                       OffsetDateTime createdAt, List<String> roles, List<String> permissions,
                       List<String> directPermissions, boolean superAdmin, Map<String, String> roleNames,
                       Map<String, String> permissionNames,
                       @JsonInclude(JsonInclude.Include.NON_NULL) AccountOwnerView owner) {
}

package com.wallace.whocool.vo;

import java.util.List;
import com.wallace.whocool.entity.Permission;

public record RoleView(long id, String code, String name, List<Permission> permissions) {
}
